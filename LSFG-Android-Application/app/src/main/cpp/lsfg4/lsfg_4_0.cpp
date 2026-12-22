/* SPDX-License-Identifier: GPL-3.0-or-later */

#include <algorithm>
#include <volk.h>

#include "lsfg_4_0.hpp"
#include "graph.hpp"
#include "text_fix.hpp"

#include "common/exception.hpp"
#include "common/pipeline_cache.hpp"
#include "common/utils.hpp"
#include "core/commandbuffer.hpp"
#include "core/commandpool.hpp"
#include "core/fence.hpp"
#include "core/image.hpp"
#include "core/instance.hpp"

#include <array>
#include <atomic>
#include <cmath>
#include <memory>
#include <mutex>
#include <optional>
#include <stdexcept>

using namespace LSFG;

namespace LSFG_4_0 {

namespace {

struct Session {
    Core::Instance instance;
    Vulkan vk;
    Core::Image in[2];
    std::vector<Core::Image> outputs;
    std::unique_ptr<Graph> graph;
    // Kept alive until the GPU is done with them.
    std::vector<Core::CommandBuffer> commands;
    // The work of a frame only depends on which input is the new one, so each side is
    // recorded once for each mode: the prepass, then one buffer per generated frame.
    // Text fix: off, looking for text, taking it out, or both.
    enum Mode : uint8_t { Plain, Looking, Fixing, LookingAndFixing };
    std::array<std::array<std::vector<Core::CommandBuffer>, 4>, 2> recorded;
    std::unique_ptr<TextFix> text;
    bool textUsed = false;
    int looked = -1; // the side whose brightness is ready for the text finder
    std::vector<float> positions;
    std::optional<Core::Fence> fence;
    uint64_t frame = 0;
};

std::unique_ptr<Session> session;

std::atomic<bool> textWanted{false}, textRests{false};
std::mutex textMutex; // for the status, which other threads ask for
TextStatus textState;

// The app owns these buffers and hands them over in GENERAL layout.
void transfer(const Core::CommandBuffer &cmd, const Core::Image &image, bool acquire,
              VkAccessFlags2 access) {
    const uint32_t ours = session->vk.device.getComputeFamilyIdx();
    const VkImageMemoryBarrier2 barrier{
        .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER_2,
        .srcStageMask = acquire ? VK_PIPELINE_STAGE_2_TOP_OF_PIPE_BIT : VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
        .srcAccessMask = acquire ? 0 : access,
        .dstStageMask = acquire ? VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT : VK_PIPELINE_STAGE_2_BOTTOM_OF_PIPE_BIT,
        .dstAccessMask = acquire ? access : 0,
        .oldLayout = VK_IMAGE_LAYOUT_GENERAL,
        .newLayout = VK_IMAGE_LAYOUT_GENERAL,
        .srcQueueFamilyIndex = acquire ? VK_QUEUE_FAMILY_EXTERNAL : ours,
        .dstQueueFamilyIndex = acquire ? ours : VK_QUEUE_FAMILY_EXTERNAL,
        .image = image.handle(),
        .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1},
    };
    const VkDependencyInfo info{
        .sType = VK_STRUCTURE_TYPE_DEPENDENCY_INFO,
        .imageMemoryBarrierCount = 1,
        .pImageMemoryBarriers = &barrier,
    };
    Utils::cmdPipelineBarrier2(cmd.handle(), &info);
}

template <typename Record>
void submit(Session &s, std::optional<Core::Fence> fence, Record record) {
    auto &cmd = s.commands.emplace_back(s.vk.device, s.vk.commandPool);
    cmd.begin();
    record(cmd);
    cmd.end();
    cmd.submit(s.vk.device.getComputeQueue(), fence);
}

void recordPrepass(Session &s, const Core::CommandBuffer &cmd, size_t parity, Session::Mode mode = Session::Plain) {
    for (const auto &image : s.in) transfer(cmd, image, true, VK_ACCESS_2_SHADER_READ_BIT);
    const bool fix = (mode & Session::Fixing) != 0;
    if ((mode & Session::Looking) != 0) s.text->record_look(cmd, parity);
    if (fix) s.text->record_take_out(cmd, parity);
    s.graph->record_prepass(cmd, parity, fix);
    for (const auto &image : s.in) transfer(cmd, image, false, VK_ACCESS_2_SHADER_READ_BIT);
}

} // namespace

void initialize(uint64_t deviceUUID, bool isHdr, float flowScale,
                const std::function<std::vector<uint8_t>(const std::string &)> &loader,
                AHardwareBuffer *in0, AHardwareBuffer *in1,
                const std::vector<AHardwareBuffer *> &outputs,
                VkExtent2D extent, VkFormat format) {
    if (session) throw std::logic_error("LSFG 4 is already initialized");
    Core::Instance instance;
    const Core::Device device(instance, deviceUUID);
    PipelineCache::open(device.handle());
    session = std::unique_ptr<Session>(new Session{
        .instance = instance,
        .vk = Vulkan{
            .device = device,
            .commandPool = Core::CommandPool(device),
            .generationCount = outputs.size(),
            .flowScale = flowScale,
            .isHdr = isHdr,
            .shaders = Pool::ShaderPool(loader),
            .resources = Pool::ResourcePool(isHdr, flowScale),
        },
    });
    auto &s = *session;
    const auto import = [&](AHardwareBuffer *buffer) {
        return Core::Image(s.vk.device, extent, format,
            VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
            VK_IMAGE_ASPECT_COLOR_BIT, buffer);
    };
    s.in[0] = import(in0);
    s.in[1] = import(in1);
    for (auto *buffer : outputs) s.outputs.push_back(import(buffer));
    s.graph = std::make_unique<Graph>(s.vk, s.in[0], s.in[1], s.outputs, isHdr);

    s.fence.emplace(s.vk.device);
    submit(s, s.fence, [&](const Core::CommandBuffer &cmd) { s.graph->initialize(cmd); });
    if (!s.fence->wait(s.vk.device)) throw std::runtime_error("LSFG 4 initialization timed out");
    PipelineCache::save(s.vk.device.handle());
}

namespace {

// Which way to run this frame. The GPU is idle.
Session::Mode textMode(Session &s) {
    TextStatus state;
    state.enabled = textWanted.load(std::memory_order_relaxed);
    state.resting = state.enabled && textRests.load(std::memory_order_relaxed);
    {
        const std::scoped_lock lock(textMutex);
        state.error = state.enabled ? textState.error : ""; // off and on again tries once more
    }
    auto mode = Session::Plain;
    if (state.enabled && !state.resting && state.error.empty()) {
        try {
            if (!s.text) {
                auto text = std::make_unique<TextFix>(s.vk.device, s.in[0], s.in[1], s.outputs);
                s.graph->add_inputs(s.vk, text->clean(0), text->clean(1));
                Core::Fence done(s.vk.device);
                submit(s, done, [&](const Core::CommandBuffer &cmd) { text->initialize(cmd); });
                if (!done.wait(s.vk.device)) throw std::runtime_error("the text fix timed out");
                for (auto &side : s.recorded)
                    for (auto m : {Session::Looking, Session::Fixing, Session::LookingAndFixing}) side.at(m).clear();
                s.text = std::move(text);
                s.looked = -1;
                PipelineCache::save(s.vk.device.handle());
            }
            // HUD text stays for long, so every other frame is enough to find it.
            const bool look = s.frame % 2 == 0;
            mode = static_cast<Session::Mode>((s.text->update(s.looked) ? Session::Fixing : 0) | (look ? Session::Looking : 0));
            s.looked = look ? static_cast<int>(s.frame % 2) : -1;
            s.textUsed = true;
            const auto now = s.text->status();
            state.running = now.running;
            state.found = now.found;
            state.covered = now.covered;
            state.findMs = now.findMs;
        } catch (const std::exception &e) {
            vkDeviceWaitIdle(s.vk.device.handle());
            s.text.reset();
            state.error = e.what();
            mode = Session::Plain;
        }
    } else if (s.text && s.textUsed) {
        s.text->forget(); // switched off: start fresh when it comes back
        s.textUsed = false;
        s.looked = -1;
    }
    const std::scoped_lock lock(textMutex);
    textState = state;
    return mode;
}

} // namespace

void present(const std::vector<float> &positions) {
    if (!session || !session->graph) throw std::logic_error("LSFG 4 is not initialized");
    auto &s = *session;
    if (s.fence && !s.fence->wait(s.vk.device)) throw std::runtime_error("LSFG 4 frame timed out");
    s.commands.clear();
    // Skip changes too small to see; the buffers are only written while the GPU is idle.
    s.positions.resize(s.outputs.size(), -1.F);
    for (size_t i = 0; i < s.outputs.size() && i < positions.size(); ++i) {
        if (std::abs(positions[i] - s.positions[i]) < 0.02F) continue;
        s.graph->set_position(s.vk.device, i, positions[i]);
        s.positions[i] = positions[i];
    }
    s.fence.emplace(s.vk.device);

    const size_t parity = s.frame % 2;
    // The graph keeps its own copy of the previous frame, which is black at first.
    // The app fills both inputs with the first frame, so run the other side once.
    if (s.frame == 0) {
        submit(s, std::nullopt, [&](const Core::CommandBuffer &cmd) { recordPrepass(s, cmd, 1); });
    }
    const auto mode = textMode(s);
    auto &work = s.recorded.at(parity).at(mode);
    if (work.empty()) {
        for (size_t i = 0; i <= s.outputs.size(); ++i) {
            auto &cmd = work.emplace_back(s.vk.device, s.vk.commandPool);
            cmd.begin(/*reusable*/ true);
            if (i == 0) {
                recordPrepass(s, cmd, parity, mode);
            } else {
                const bool fix = (mode & Session::Fixing) != 0;
                if (fix) // the real frames, which the text comes from
                    for (const auto &image : s.in) transfer(cmd, image, true, VK_ACCESS_2_SHADER_READ_BIT);
                transfer(cmd, s.outputs[i - 1], true, VK_ACCESS_2_SHADER_WRITE_BIT);
                s.graph->record_output(cmd, parity, i - 1);
                if (fix) {
                    s.text->record_put_back(cmd, parity, i - 1);
                    for (const auto &image : s.in) transfer(cmd, image, false, VK_ACCESS_2_SHADER_READ_BIT);
                }
                transfer(cmd, s.outputs[i - 1], false, VK_ACCESS_2_SHADER_WRITE_BIT);
            }
            cmd.end();
        }
    }
    // Adaptive mode asks for fewer frames than there are outputs; run only those.
    const size_t count = 1 + std::min(positions.size(), s.outputs.size());
    for (size_t i = 0; i < count; ++i) {
        const bool last = i + 1 == count;
        work[i].submit(s.vk.device.getComputeQueue(), last ? s.fence : std::nullopt);
    }
    ++s.frame;
}

void setTextFix(bool enabled) { textWanted.store(enabled, std::memory_order_relaxed); }

void restTextFix(bool rest) { textRests.store(rest, std::memory_order_relaxed); }

TextStatus textStatus() {
    const std::scoped_lock lock(textMutex);
    return textState;
}

void waitIdle() {
    if (session) vkDeviceWaitIdle(session->vk.device.handle());
}

void finalize() {
    if (!session) return;
    vkDeviceWaitIdle(session->vk.device.handle());
    PipelineCache::close(session->vk.device.handle());
    session.reset();
    const std::scoped_lock lock(textMutex);
    textState = {};
}

} // namespace LSFG_4_0
