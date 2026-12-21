/* SPDX-License-Identifier: GPL-3.0-or-later */

#include <algorithm>
#include <volk.h>

#include "lsfg_4_0.hpp"
#include "graph.hpp"

#include "common/exception.hpp"
#include "common/utils.hpp"
#include "core/commandbuffer.hpp"
#include "core/commandpool.hpp"
#include "core/fence.hpp"
#include "core/image.hpp"
#include "core/instance.hpp"

#include <cmath>
#include <memory>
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
    // recorded once: the prepass, then one buffer per generated frame.
    std::vector<Core::CommandBuffer> recorded[2];
    std::vector<float> positions;
    std::optional<Core::Fence> fence;
    uint64_t frame = 0;
};

std::unique_ptr<Session> session;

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

void recordPrepass(Session &s, const Core::CommandBuffer &cmd, size_t parity) {
    for (const auto &image : s.in) transfer(cmd, image, true, VK_ACCESS_2_SHADER_READ_BIT);
    s.graph->record_prepass(cmd, parity);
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
}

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
    auto &work = s.recorded[parity];
    if (work.empty()) {
        for (size_t i = 0; i <= s.outputs.size(); ++i) {
            auto &cmd = work.emplace_back(s.vk.device, s.vk.commandPool);
            cmd.begin(/*reusable*/ true);
            if (i == 0) {
                recordPrepass(s, cmd, parity);
            } else {
                transfer(cmd, s.outputs[i - 1], true, VK_ACCESS_2_SHADER_WRITE_BIT);
                s.graph->record_output(cmd, parity, i - 1);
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

void waitIdle() {
    if (session) vkDeviceWaitIdle(session->vk.device.handle());
}

void finalize() {
    if (!session) return;
    vkDeviceWaitIdle(session->vk.device.handle());
    session.reset();
}

} // namespace LSFG_4_0
