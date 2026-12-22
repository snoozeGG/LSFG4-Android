/* SPDX-License-Identifier: GPL-3.0-or-later */

#include <volk.h>

#include "text_fix.hpp"
#include "text_fix/spirv.hpp"

#include "common/exception.hpp"
#include "common/pipeline_cache.hpp"

#include <algorithm>
#include <chrono>
#include <cstring>
#include <stdexcept>

#ifdef __ANDROID__
#include <sys/resource.h>
#endif

using namespace LSFG;

namespace LSFG_4_0 {

namespace {

constexpr uint32_t kLevels = 6; // letters up to about 64 pixels wide get filled in smoothly

// Text covers little of the screen, so most passes only run on tiles of 64x64 pixels with text in
// or next to them. For each size of a pass there is one indirect dispatch, over all tiles.
constexpr int kTile = 64;
constexpr size_t kDispatches = 4; // tiles 8, 4, 2 and 1 work groups wide
constexpr size_t kTilesAt = kDispatches * 3;
size_t dispatch_of(int perTile) { return perTile == 8 ? 0 : perTile == 4 ? 1 : perTile == 2 ? 2 : 3; }

// marks: half size. Returns y << 16 | x of the tiles to work on.
std::vector<uint32_t> tiles_with_marks(const std::vector<uint8_t> &marks, int stride, int height) {
    constexpr int half = kTile / 2;
    const int across = (stride + half - 1) / half, down = (height + half - 1) / half;
    std::vector<uint8_t> marked(static_cast<size_t>(across) * static_cast<size_t>(down), 0);
    for (int y = 0; y < height; ++y)
        for (int x = 0; x < stride; ++x)
            if (marks[static_cast<size_t>(y) * static_cast<size_t>(stride) + static_cast<size_t>(x)] != 0) {
                marked[static_cast<size_t>(y / half) * static_cast<size_t>(across) + static_cast<size_t>(x / half)] = 1;
                x |= half - 1; // on to the next tile
            }
    std::vector<uint32_t> tiles;
    for (int y = 0; y < down; ++y)
        for (int x = 0; x < across; ++x) {
            bool use = false;
            for (int j = std::max(0, y - 1); j <= std::min(down - 1, y + 1); ++j)
                for (int i = std::max(0, x - 1); i <= std::min(across - 1, x + 1); ++i)
                    use |= marked[static_cast<size_t>(j) * static_cast<size_t>(across) + static_cast<size_t>(i)] != 0;
            if (use) tiles.push_back(static_cast<uint32_t>(y) << 16 | static_cast<uint32_t>(x));
        }
    return tiles;
}

struct Push {
    int32_t width, height, stride; // half size; stride in words
    int32_t perTile;
};

void check(VkResult result, const char *what) {
    if (result != VK_SUCCESS) throw vulkan_error(result, what);
}

void wait_for(VkCommandBuffer cmd, VkPipelineStageFlags from, VkAccessFlags wrote, VkPipelineStageFlags to, VkAccessFlags needs) {
    const VkMemoryBarrier barrier{
        .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
        .srcAccessMask = wrote,
        .dstAccessMask = needs,
    };
    vkCmdPipelineBarrier(cmd, from, to, 0, 1, &barrier, 0, nullptr, 0, nullptr);
}

void next_step(const Core::CommandBuffer &cmd) {
    wait_for(cmd.handle(), VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_WRITE_BIT,
             VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
}

} // namespace

TextFix::TextFix(const Core::Device &device, const Core::Image &in0, const Core::Image &in1,
                 const std::vector<Core::Image> &outputs)
        : device_(device) {
    const VkExtent2D size = in0.getExtent();
    if (in0.getFormat() != VK_FORMAT_R8G8B8A8_UNORM) throw std::runtime_error("the text fix needs RGBA8 frames");
    half_ = {(size.width + 1) / 2, (size.height + 1) / 2};
    if (half_.width < 64 || half_.height < 64) throw std::runtime_error("the picture is too small for the text fix");
    stride_ = static_cast<int>((half_.width + 3) / 4 * 4);
    try {
        build(in0, in1, outputs);
    } catch (...) {
        release();
        throw;
    }
    thread_ = std::thread([this] { find(); });
}

TextFix::~TextFix() {
    {
        const std::scoped_lock lock(mutex_);
        stop_ = true;
    }
    wake_.notify_all();
    if (thread_.joinable()) thread_.join();
    release(); // the owner has waited for the GPU
}

void TextFix::release() {
    const VkDevice dev = device_.handle();
    for (auto *s : {&luma_[0], &luma_[1], &mask_, &tiles_}) {
        if (s->bytes != nullptr) vkUnmapMemory(dev, s->memory);
        if (s->buffer != VK_NULL_HANDLE) vkDestroyBuffer(dev, s->buffer, nullptr);
        if (s->memory != VK_NULL_HANDLE) vkFreeMemory(dev, s->memory, nullptr);
        *s = {};
    }
    for (auto p : pipelines_) vkDestroyPipeline(dev, p, nullptr);
    pipelines_.clear();
    if (pool_ != VK_NULL_HANDLE) vkDestroyDescriptorPool(dev, pool_, nullptr);
    if (layout_ != VK_NULL_HANDLE) vkDestroyPipelineLayout(dev, layout_, nullptr);
    if (setLayout_ != VK_NULL_HANDLE) vkDestroyDescriptorSetLayout(dev, setLayout_, nullptr);
    if (sampler_ != VK_NULL_HANDLE) vkDestroySampler(dev, sampler_, nullptr);
    pool_ = VK_NULL_HANDLE;
    layout_ = VK_NULL_HANDLE;
    setLayout_ = VK_NULL_HANDLE;
    sampler_ = VK_NULL_HANDLE;
}

void TextFix::flush(const Shared &shared) const {
    if (shared.coherent) return;
    const VkMappedMemoryRange range{
        .sType = VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE, .memory = shared.memory, .size = VK_WHOLE_SIZE};
    vkFlushMappedMemoryRanges(device_.handle(), 1, &range);
}

TextFix::Shared TextFix::share(size_t bytes, VkBufferUsageFlags usage) {
    const VkDevice dev = device_.handle();
    Shared s;
    const VkBufferCreateInfo info{
        .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
        .size = bytes,
        .usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | usage,
        .sharingMode = VK_SHARING_MODE_EXCLUSIVE,
    };
    check(vkCreateBuffer(dev, &info, nullptr, &s.buffer), "text fix: buffer");
    const auto fail = [&](VkResult result, const char *what) {
        if (result == VK_SUCCESS) return;
        vkDestroyBuffer(dev, s.buffer, nullptr);
        if (s.memory != VK_NULL_HANDLE) vkFreeMemory(dev, s.memory, nullptr);
        throw vulkan_error(result, what);
    };
    VkMemoryRequirements needs{};
    vkGetBufferMemoryRequirements(dev, s.buffer, &needs);
    VkPhysicalDeviceMemoryProperties memory{};
    vkGetPhysicalDeviceMemoryProperties(device_.getPhysicalDevice(), &memory);
    // The CPU reads all of it, which is very slow from uncached memory.
    uint32_t best = VK_MAX_MEMORY_TYPES;
    int bestScore = -1;
    for (uint32_t i = 0; i < memory.memoryTypeCount; ++i) {
        const auto flags = memory.memoryTypes[i].propertyFlags;
        if ((needs.memoryTypeBits >> i & 1U) == 0 || (flags & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) == 0) continue;
        const int score = ((flags & VK_MEMORY_PROPERTY_HOST_CACHED_BIT) != 0 ? 2 : 0) +
                          ((flags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) != 0 ? 1 : 0);
        if (score > bestScore) {
            best = i;
            bestScore = score;
            s.coherent = (flags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) != 0;
        }
    }
    if (bestScore < 0) fail(VK_ERROR_MEMORY_MAP_FAILED, "text fix: no shared memory");
    const VkMemoryAllocateInfo allocate{
        .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
        .allocationSize = needs.size,
        .memoryTypeIndex = best,
    };
    fail(vkAllocateMemory(dev, &allocate, nullptr, &s.memory), "text fix: memory");
    fail(vkBindBufferMemory(dev, s.buffer, s.memory, 0), "text fix: memory");
    void *mapped = nullptr;
    fail(vkMapMemory(dev, s.memory, 0, VK_WHOLE_SIZE, 0, &mapped), "text fix: memory");
    s.bytes = static_cast<uint8_t *>(mapped);
    std::memset(s.bytes, 0, bytes);
    return s;
}

VkPipeline TextFix::pipeline(const uint32_t *code, size_t bytes) {
    const VkDevice dev = device_.handle();
    const VkShaderModuleCreateInfo moduleInfo{
        .sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
        .codeSize = bytes,
        .pCode = code,
    };
    VkShaderModule module = VK_NULL_HANDLE;
    check(vkCreateShaderModule(dev, &moduleInfo, nullptr, &module), "text fix: shader");
    const VkComputePipelineCreateInfo info{
        .sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
        .stage = {
            .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
            .stage = VK_SHADER_STAGE_COMPUTE_BIT,
            .module = module,
            .pName = "main",
        },
        .layout = layout_,
    };
    VkPipeline result = VK_NULL_HANDLE;
    const auto made = vkCreateComputePipelines(dev, PipelineCache::handle, 1, &info, nullptr, &result);
    vkDestroyShaderModule(dev, module, nullptr);
    check(made, "text fix: pipeline");
    pipelines_.push_back(result);
    return result;
}

TextFix::Step TextFix::step(VkPipeline pipeline, const Pictures &pictures, const Shared *shared, VkExtent2D size, int perTile) {
    const VkDevice dev = device_.handle();
    Step s{.pipeline = pipeline, .size = size, .perTile = perTile};
    const VkDescriptorSetAllocateInfo allocate{
        .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,
        .descriptorPool = pool_,
        .descriptorSetCount = 1,
        .pSetLayouts = &setLayout_,
    };
    check(vkAllocateDescriptorSets(dev, &allocate, &s.set), "text fix: descriptors");
    std::array<VkDescriptorImageInfo, 5> images{};
    const VkDescriptorBufferInfo tiles{tiles_.buffer, 0, VK_WHOLE_SIZE};
    const VkDescriptorBufferInfo buffer{shared != nullptr ? shared->buffer : VK_NULL_HANDLE, 0, VK_WHOLE_SIZE};
    std::vector<VkWriteDescriptorSet> writes;
    const auto write = [&](uint32_t binding, VkDescriptorType type) {
        writes.push_back({
            .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,
            .dstSet = s.set,
            .dstBinding = binding,
            .descriptorCount = 1,
            .descriptorType = type,
            .pImageInfo = binding < 5 ? &images.at(binding) : nullptr,
            .pBufferInfo = binding == 5 ? &buffer : binding == 6 ? &tiles : nullptr,
        });
    };
    images[0].sampler = sampler_;
    write(0, VK_DESCRIPTOR_TYPE_SAMPLER);
    const std::array<const Core::Image *, 4> given{pictures.a, pictures.b, pictures.c, pictures.out};
    for (uint32_t i = 0; i < given.size(); ++i) {
        if (given.at(i) == nullptr) continue;
        images.at(i + 1).imageView = given.at(i)->getView();
        images.at(i + 1).imageLayout = VK_IMAGE_LAYOUT_GENERAL;
        write(i + 1, i == 3 ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE : VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE);
    }
    if (shared != nullptr) write(5, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER);
    write(6, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER);
    vkUpdateDescriptorSets(dev, static_cast<uint32_t>(writes.size()), writes.data(), 0, nullptr);
    return s;
}

void TextFix::build(const Core::Image &in0, const Core::Image &in1, const std::vector<Core::Image> &outputs) {
    const VkDevice dev = device_.handle();
    const VkExtent2D size = in0.getExtent();
    constexpr VkImageUsageFlags usage = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    for (auto &c : clean_) c = Core::Image(device_, size, VK_FORMAT_R8G8B8A8_UNORM, usage);
    VkExtent2D at = half_;
    for (uint32_t i = 0; i < kLevels; ++i) {
        levels_.emplace_back(device_, at, VK_FORMAT_R16G16B16A16_SFLOAT, usage);
        at = {(at.width + 1) / 2, (at.height + 1) / 2};
    }
    const size_t bytes = static_cast<size_t>(stride_) * half_.height;
    luma_[0] = share(bytes);
    luma_[1] = share(bytes);
    mask_ = share(bytes);
    const size_t most = ((size.width + kTile - 1) / kTile + 1) * ((size.height + kTile - 1) / kTile + 1);
    tiles_ = share((kTilesAt + most) * sizeof(uint32_t), VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT);

    const VkSamplerCreateInfo samplerInfo{
        .sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO,
        .magFilter = VK_FILTER_LINEAR,
        .minFilter = VK_FILTER_LINEAR,
        .addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
        .addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
        .addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
    };
    check(vkCreateSampler(dev, &samplerInfo, nullptr, &sampler_), "text fix: sampler");

    constexpr std::array<VkDescriptorType, 7> types{
        VK_DESCRIPTOR_TYPE_SAMPLER, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
        VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
        VK_DESCRIPTOR_TYPE_STORAGE_BUFFER};
    std::array<VkDescriptorSetLayoutBinding, 7> bindings{};
    for (uint32_t i = 0; i < bindings.size(); ++i)
        bindings.at(i) = {.binding = i, .descriptorType = types.at(i), .descriptorCount = 1,
                          .stageFlags = VK_SHADER_STAGE_COMPUTE_BIT};
    const VkDescriptorSetLayoutCreateInfo setInfo{
        .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,
        .bindingCount = static_cast<uint32_t>(bindings.size()),
        .pBindings = bindings.data(),
    };
    check(vkCreateDescriptorSetLayout(dev, &setInfo, nullptr, &setLayout_), "text fix: layout");
    const VkPushConstantRange push{VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(Push)};
    const VkPipelineLayoutCreateInfo layoutInfo{
        .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
        .setLayoutCount = 1,
        .pSetLayouts = &setLayout_,
        .pushConstantRangeCount = 1,
        .pPushConstantRanges = &push,
    };
    check(vkCreatePipelineLayout(dev, &layoutInfo, nullptr, &layout_), "text fix: layout");

    const uint32_t sets = 3 * 2 + 2 * (kLevels - 1) + 2 * static_cast<uint32_t>(outputs.size());
    const std::array<VkDescriptorPoolSize, 4> sizes{{
        {VK_DESCRIPTOR_TYPE_SAMPLER, sets},
        {VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, sets * 3},
        {VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, sets},
        {VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, sets * 2},
    }};
    const VkDescriptorPoolCreateInfo poolInfo{
        .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,
        .maxSets = sets,
        .poolSizeCount = static_cast<uint32_t>(sizes.size()),
        .pPoolSizes = sizes.data(),
    };
    check(vkCreateDescriptorPool(dev, &poolInfo, nullptr, &pool_), "text fix: descriptors");

    using namespace text_fix_spirv;
    const auto lumaPipe = pipeline(luma, sizeof(luma)), firstPipe = pipeline(first, sizeof(first));
    const auto downPipe = pipeline(down, sizeof(down)), upPipe = pipeline(up, sizeof(up));
    const auto edgePipe = pipeline(edge, sizeof(edge));
    const auto takePipe = pipeline(take_out, sizeof(take_out)), putPipe = pipeline(put_back, sizeof(put_back));
    const std::array<const Core::Image *, 2> in{&in0, &in1};
    for (size_t p = 0; p < 2; ++p) {
        look_.at(p) = step(lumaPipe, {.a = in.at(p)}, &luma_.at(p), {static_cast<uint32_t>(stride_ / 4), half_.height});
        first_.at(p) = step(firstPipe, {.a = in.at(p), .out = &levels_[0]}, &mask_, half_, 4);
        takeOut_.at(p) = step(takePipe, {.a = in.at(p), .b = &levels_[0], .out = &clean_.at(p)}, &mask_, size);
        for (const auto &o : outputs)
            putBack_.at(p).push_back(step(putPipe, {.a = in.at(1 - p), .b = in.at(p), .c = &clean_.at(p), .out = &o}, &mask_, size, 8));
    }
    // A tile is 4, 2 and 1 groups wide on the first three levels. The rest are tiny.
    const auto perTile = [](size_t l) { return l < 3 ? 4 >> l : 0; };
    for (size_t l = 1; l < kLevels; ++l)
        pyramid_.push_back(step(l == 3 ? edgePipe : downPipe, {.a = &levels_[l - 1], .out = &levels_[l]}, nullptr,
                                levels_[l].getExtent(), perTile(l)));
    for (size_t l = kLevels - 1; l-- > 0;)
        pyramid_.push_back(step(upPipe, {.a = &levels_[l + 1], .out = &levels_[l]}, nullptr,
                                levels_[l].getExtent(), perTile(l)));
}

void TextFix::initialize(const Core::CommandBuffer &cmd) {
    std::vector<VkImageMemoryBarrier> barriers;
    const auto add = [&](Core::Image &image) {
        barriers.push_back({
            .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
            .dstAccessMask = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT,
            .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED,
            .newLayout = VK_IMAGE_LAYOUT_GENERAL,
            .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
            .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
            .image = image.handle(),
            .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1},
        });
        image.setLayout(VK_IMAGE_LAYOUT_GENERAL);
    };
    for (auto &c : clean_) add(c);
    for (auto &l : levels_) add(l);
    vkCmdPipelineBarrier(cmd.handle(), VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
        0, 0, nullptr, 0, nullptr, static_cast<uint32_t>(barriers.size()), barriers.data());
}

void TextFix::run(const Core::CommandBuffer &cmd, const Step &s) const {
    const Push push{static_cast<int32_t>(half_.width), static_cast<int32_t>(half_.height), stride_ / 4, s.perTile};
    vkCmdBindPipeline(cmd.handle(), VK_PIPELINE_BIND_POINT_COMPUTE, s.pipeline);
    vkCmdBindDescriptorSets(cmd.handle(), VK_PIPELINE_BIND_POINT_COMPUTE, layout_, 0, 1, &s.set, 0, nullptr);
    vkCmdPushConstants(cmd.handle(), layout_, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(push), &push);
    if (s.perTile != 0) {
        vkCmdDispatchIndirect(cmd.handle(), tiles_.buffer, dispatch_of(s.perTile) * 3 * sizeof(uint32_t));
        return;
    }
    vkCmdDispatch(cmd.handle(), (s.size.width + 7) / 8, (s.size.height + 7) / 8, 1);
}

void TextFix::record_look(const Core::CommandBuffer &cmd, size_t parity) const {
    run(cmd, look_.at(parity));
    wait_for(cmd.handle(), VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_WRITE_BIT,
             VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_HOST_READ_BIT);
}

void TextFix::record_take_out(const Core::CommandBuffer &cmd, size_t parity) const {
    run(cmd, first_.at(parity));
    for (const auto &s : pyramid_) {
        next_step(cmd);
        run(cmd, s);
    }
    next_step(cmd);
    run(cmd, takeOut_.at(parity));
}

void TextFix::record_put_back(const Core::CommandBuffer &cmd, size_t parity, size_t output) const {
    next_step(cmd);
    run(cmd, putBack_.at(parity).at(output));
}

bool TextFix::update(int looked) {
    const VkDevice dev = device_.handle();
    const auto range = [](const Shared &s) {
        return VkMappedMemoryRange{.sType = VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE, .memory = s.memory, .size = VK_WHOLE_SIZE};
    };
    const size_t bytes = static_cast<size_t>(stride_) * half_.height;
    bool wake = false;
    {
        const std::scoped_lock lock(mutex_);
        if (marksReady_) {
            marksReady_ = false;
            found_ = marksFound_;
            if (found_) {
                std::memcpy(mask_.bytes, marks_.data(), bytes);
                flush(mask_);
                auto *words = reinterpret_cast<uint32_t *>(tiles_.bytes);
                const auto count = static_cast<uint32_t>(places_.size());
                for (const int perTile : {8, 4, 2, 1}) {
                    auto *command = words + dispatch_of(perTile) * 3;
                    command[0] = count * static_cast<uint32_t>(perTile * perTile);
                    command[1] = command[2] = 1;
                }
                std::copy(places_.begin(), places_.end(), words + kTilesAt);
                flush(tiles_);
            }
        }
        // If the finder is still busy with an older frame, a newer one simply takes its place.
        if (looked >= 0) {
            const auto &from = luma_.at(static_cast<size_t>(looked));
            if (!from.coherent) {
                const auto r = range(from);
                vkInvalidateMappedMemoryRanges(dev, 1, &r);
            }
            frame_.assign(from.bytes, from.bytes + bytes);
            frameReady_ = wake = true;
        }
    }
    if (wake) wake_.notify_one();
    return found_;
}

void TextFix::forget() {
    const std::scoped_lock lock(mutex_);
    restart_ = true;
    frameReady_ = marksReady_ = false;
    found_ = false;
    status_ = {};
}

TextFixStatus TextFix::status() {
    const std::scoped_lock lock(mutex_);
    return status_;
}

void TextFix::find() {
#ifdef __ANDROID__
    // Helpful, never urgent: the game and the frames themselves go first.
    setpriority(PRIO_PROCESS, 0, 5);
#endif
    const auto make = [this] { return TextFinder(stride_, static_cast<int>(half_.height)); };
    TextFinder finder = make();
    std::vector<uint8_t> frame;
    float ms = 0;
    std::unique_lock lock(mutex_);
    while (true) {
        wake_.wait(lock, [this] { return stop_ || frameReady_; });
        if (stop_) return;
        frameReady_ = false;
        frame.swap(frame_);
        if (restart_) {
            restart_ = false;
            finder = make();
            ms = 0;
        }
        lock.unlock();
        const auto began = std::chrono::steady_clock::now();
        const auto &marks = finder.step(frame.data());
        std::vector<uint32_t> places;
        if (finder.found()) places = tiles_with_marks(marks, stride_, static_cast<int>(half_.height));
        const float took = std::chrono::duration<float, std::milli>(std::chrono::steady_clock::now() - began).count();
        ms = ms == 0 ? took : ms + (took - ms) * .05F;
        lock.lock();
        if (restart_) continue; // meant for frames that no longer count
        marksFound_ = finder.found();
        if (marksFound_) {
            marks_.assign(marks.begin(), marks.end());
            places_.swap(places);
        }
        marksReady_ = true;
        status_ = {.running = true, .found = marksFound_, .covered = finder.covered(), .findMs = ms};
    }
}

} // namespace LSFG_4_0
