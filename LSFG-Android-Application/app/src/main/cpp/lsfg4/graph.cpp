/* SPDX-License-Identifier: GPL-3.0-or-later */
// See graph.hpp for origin and attribution.

#include <volk.h>

#include "graph.hpp"

#include "common/exception.hpp"
#include "core/sampler.hpp"
#include "core/shadermodule.hpp"

#include <algorithm>
#include <cmath>
#include <stdexcept>
#include <string>
#include <utility>

using namespace LSFG;

namespace LSFG_4_0 {

namespace {

constexpr std::array<ShaderSpec, 32> kSpecs{{
    {401, 1, 8, 1, 2, true},   {402, 1, 3, 0, 2, true},   {403, 4, 2, 0, 2, false},
    {404, 13, 1, 1, 2, false}, {405, 9, 3, 0, 2, false},  {406, 3, 4, 0, 1, false},
    {407, 4, 4, 0, 1, false},  {408, 4, 4, 0, 1, false},  {409, 4, 4, 0, 1, false},
    {410, 5, 1, 0, 2, false},  {411, 9, 4, 0, 2, false},  {412, 4, 4, 0, 1, false},
    {413, 4, 4, 0, 1, false},  {414, 4, 4, 0, 1, false},  {415, 5, 1, 0, 2, false},
    {416, 1, 2, 0, 1, false},  {417, 2, 2, 0, 1, false},  {418, 4, 2, 0, 1, false},
    {419, 2, 4, 0, 1, false},  {420, 6, 4, 0, 1, false},  {421, 4, 4, 0, 1, false},
    {422, 10, 2, 0, 2, false}, {423, 2, 2, 0, 1, false},  {424, 2, 2, 0, 1, false},
    {425, 2, 2, 0, 1, false},  {426, 4, 2, 0, 2, false},  {427, 4, 2, 0, 1, false},
    {428, 3, 2, 0, 1, false},  {429, 2, 2, 0, 1, false},  {430, 2, 2, 0, 1, false},
    {431, 2, 2, 0, 1, false},  {432, 4, 4, 0, 2, true},
}};

// LSFG 4's constant buffer. It is not the one LSFG 3.1 uses.
struct Constants {
    std::array<int32_t, 2> inputOffset{};
    uint32_t advancedColorKind{};
    uint32_t hdrSupport{};
    float resolutionInvScale{};
    float timestamp{};
    std::array<uint32_t, 2> pad{};
};
static_assert(sizeof(Constants) == 32);

constexpr VkImageUsageFlags kInternalUsage = VK_IMAGE_USAGE_STORAGE_BIT |
    VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
constexpr uint32_t kMaxLevels = 10;
constexpr uint32_t kMaxRefinedLevels = 3;

uint32_t ceil_div(uint32_t value, uint32_t divisor) {
    return std::max(1U, (value + divisor - 1U) / divisor);
}

VkExtent2D level_extent(VkExtent2D flow, uint32_t level) {
    return {ceil_div(flow.width, 1U << level), ceil_div(flow.height, 1U << level)};
}

VkExtent2D scaled(VkExtent2D flow, float scale) {
    return {
        std::max(1U, static_cast<uint32_t>(std::ceil(static_cast<float>(flow.width) * scale))),
        std::max(1U, static_cast<uint32_t>(std::ceil(static_cast<float>(flow.height) * scale))),
    };
}

VkExtent2D groups(VkExtent2D extent, uint32_t x, uint32_t y) {
    return {ceil_div(extent.width, x), ceil_div(extent.height, y)};
}

// The deepest level whose shorter side still spans two texels one level further down.
uint32_t pyramid_levels(VkExtent2D flow) {
    const uint32_t shorter = std::min(flow.width, flow.height);
    uint32_t levels = kMaxLevels;
    while (levels > 1U && ceil_div(shorter, 1U << (levels + 1U)) < 2U) --levels;
    return levels;
}

using Refs = std::vector<const Core::Image *>;

Refs join(Refs a, const Refs &b) {
    a.insert(a.end(), b.begin(), b.end());
    return a;
}

struct PassSpec {
    uint32_t stage;
    Refs sampled;
    Refs storage;
    const Core::Buffer *constants;
    VkExtent2D groups;
    uint32_t batch = 1;
};

const ShaderSpec &spec_of(uint32_t id) {
    if (id < 401 || id > 432) throw std::runtime_error("unknown LSFG 4 stage");
    return kSpecs[id - 401];
}

std::vector<Core::Image> copy_images(const Refs &refs) {
    std::vector<Core::Image> images; // Core::Image is a shared handle
    images.reserve(refs.size());
    for (const auto *ref : refs) images.push_back(*ref);
    return images;
}

} // namespace

const std::array<ShaderSpec, 32> &shader_specs() { return kSpecs; }

Graph::Graph(Vulkan &vk, const Core::Image &in0, const Core::Image &in1,
             const std::vector<Core::Image> &destImages, bool hdr)
        : pool_(vk.device) {
    // The shaders write storage images without declaring a format, and the translated
    // modules are SPIR-V 1.5 with the Vulkan memory model. Check rather than crash later.
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(vk.device.getPhysicalDevice(), &props);
    if (props.apiVersion < VK_API_VERSION_1_2)
        throw std::runtime_error("LSFG 4 needs Vulkan 1.2");
    VkPhysicalDeviceVulkan12Features vk12{
        .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES};
    VkPhysicalDeviceFeatures2 features{
        .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, .pNext = &vk12};
    vkGetPhysicalDeviceFeatures2(vk.device.getPhysicalDevice(), &features);
    if (vk12.vulkanMemoryModel != VK_TRUE)
        throw std::runtime_error("LSFG 4 needs the vulkanMemoryModel feature");
    if (features.features.shaderStorageImageWriteWithoutFormat != VK_TRUE)
        throw std::runtime_error("LSFG 4 needs shaderStorageImageWriteWithoutFormat");
    if (features.features.shaderStorageImageExtendedFormats != VK_TRUE)
        throw std::runtime_error("LSFG 4 needs shaderStorageImageExtendedFormats");

    const VkExtent2D source = in0.getExtent();
    const VkExtent2D flow{
        std::max(1U, static_cast<uint32_t>(static_cast<float>(source.width) / vk.flowScale)),
        std::max(1U, static_cast<uint32_t>(static_cast<float>(source.height) / vk.flowScale)),
    };
    levels_ = pyramid_levels(flow);
    const uint32_t L = levels_;
    const uint32_t R = std::min(kMaxRefinedLevels, L);
    const size_t count = destImages.size();

    const auto make = [&](VkExtent2D extent, VkFormat format) {
        internal_.emplace_back(vk.device, extent, format, kInternalUsage,
                               VK_IMAGE_ASPECT_COLOR_BIT);
        return internal_.back();
    };
    const auto make_levels = [&](uint32_t n, uint32_t first, VkFormat format) {
        std::vector<Core::Image> images;
        for (uint32_t l = 0; l < n; ++l) images.push_back(make(level_extent(flow, l + first), format));
        return images;
    };
    const auto make_set = [&](size_t n, VkExtent2D extent) {
        std::vector<Core::Image> images;
        for (size_t k = 0; k < n; ++k) images.push_back(make(extent, VK_FORMAT_R8G8B8A8_UNORM));
        return images;
    };

    const std::vector<Core::Image> frameCopies = make_set(2, source);
    const std::vector<Core::Image> pyramid = make_levels(L, 0, VK_FORMAT_R8G8B8A8_UNORM);
    std::array<std::vector<std::vector<Core::Image>>, 2> features_; // [parity][level][4]
    for (auto &perParity : features_)
        for (uint32_t l = 0; l < L; ++l) perParity.push_back(make_set(4, level_extent(flow, l + 2)));
    const std::vector<Core::Image> globalFeatures = make_set(4, scaled(flow, 0.5F)); // [parity][2]
    std::vector<std::vector<Core::Image>> scratch;  // direction A, and features
    std::vector<std::vector<Core::Image>> scratchB; // direction B, levels 1 and up
    for (uint32_t u = 0; u < L + 2; ++u) {
        scratch.push_back(make_set(u == 0 ? 6 : 8, level_extent(flow, u + 1)));
        scratchB.push_back(u == 0 ? std::vector<Core::Image>{} : make_set(8, level_extent(flow, u + 1)));
    }
    std::vector<std::vector<Core::Image>> featureScratch;
    for (uint32_t l = 0; l < L; ++l) featureScratch.push_back(make_set(8, level_extent(flow, l + 2)));
    const auto motionA = make_levels(L, 2, VK_FORMAT_R16G16_SFLOAT);
    const auto motionB = make_levels(L, 2, VK_FORMAT_R16G16_SFLOAT);
    const auto refinedA = make_levels(R, 2, VK_FORMAT_R16G16_SFLOAT);
    const auto refinedB = make_levels(R, 2, VK_FORMAT_R16G16_SFLOAT);
    const auto blendA0 = make_levels(L, 2, VK_FORMAT_R16_SFLOAT);
    const auto blendA1 = make_levels(L, 2, VK_FORMAT_R16_SFLOAT);
    const auto blendB0 = make_levels(L, 2, VK_FORMAT_R16_SFLOAT);
    const auto blendB1 = make_levels(L, 2, VK_FORMAT_R16_SFLOAT);
    const Core::Image tail0 = make(scaled(flow, 0.25F), VK_FORMAT_R16_SFLOAT);
    const Core::Image tail1 = make(scaled(flow, 0.25F), VK_FORMAT_R16_SFLOAT);
    const Core::Image uiMask = make(scaled(flow, 0.5F), VK_FORMAT_R8_UNORM);
    const Core::Image uiHistory = make(scaled(flow, 0.5F), VK_FORMAT_R16_SFLOAT);
    // Stand-ins for inputs and outputs Lossless Scaling leaves unbound.
    const VkExtent2D helper = level_extent(flow, std::min(2U, L));
    const Core::Image zero = make(helper, VK_FORMAT_R8G8B8A8_UNORM);  // never written
    const Core::Image sink = make(helper, VK_FORMAT_R8G8B8A8_UNORM);  // never read
    const Core::Image sinkB = make(helper, VK_FORMAT_R8G8B8A8_UNORM); // never read

    Constants defaults{
        .advancedColorKind = hdr ? 2U : 0U,
        .hdrSupport = hdr ? 1U : 0U,
        .resolutionInvScale = vk.flowScale,
        .timestamp = 0.5F,
    };
    hdr_ = hdr;
    invFlowScale_ = vk.flowScale;
    constants_.reserve(count + 1);
    constants_.emplace_back(vk.device, defaults, VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT);
    for (size_t i = 0; i < count; ++i) {
        auto c = defaults;
        c.timestamp = static_cast<float>(i + 1) / static_cast<float>(count + 1);
        constants_.emplace_back(vk.device, c, VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT);
    }

    const auto range = [](const std::vector<Core::Image> &images, size_t first, size_t n) {
        Refs refs;
        for (size_t k = 0; k < n; ++k) refs.push_back(&images.at(first + k));
        return refs;
    };
    const auto at = [&zero](const std::vector<Core::Image> &images, uint32_t level) {
        return level < images.size() ? &images[level] : &zero;
    };
    const auto motion_groups = [flow](uint32_t level) { return groups(level_extent(flow, level), 8, 4); };

    std::array<std::vector<PassSpec>, 2> prepassSpecs;
    std::array<std::vector<PassSpec>, 2> outputSpecs;
    for (size_t p = 0; p < 2; ++p) {
        const size_t q = 1 - p; // the previous real frame
        auto &passes = prepassSpecs[p];

        // 401/402: copy the frame and build the image pyramid.
        Refs outs{&frameCopies[p]};
        for (uint32_t l = 0; l < 7; ++l) outs.push_back(l < L ? &pyramid[l] : &sink);
        passes.push_back({401, {p == 0 ? &in0 : &in1}, outs, &constants_[0], groups(source, 64, 64)});
        if (L > 7) {
            Refs deeper;
            for (uint32_t l = 7; l < 10; ++l) deeper.push_back(l < L ? &pyramid[l] : &sink);
            passes.push_back({402, {&pyramid[6]}, deeper, nullptr, groups(flow, 512, 512)});
        }

        // 416-421: features. Every level is independent, so each step covers all levels.
        std::array<std::vector<PassSpec>, 6> steps;
        for (uint32_t i = 0; i < L; ++i) {
            const uint32_t l = L - 1 - i;
            const auto here = groups(level_extent(flow, l + 1), 8, 8);
            const auto below = groups(level_extent(flow, l + 2), 8, 8);
            const auto &low = featureScratch[l];
            const Refs edges = l == 0 ? range(globalFeatures, p * 2, 2) : range(scratch[l], 4, 2);
            steps[0].push_back({416, {&pyramid[l]}, range(scratch[l], 0, 2), nullptr, here});
            steps[1].push_back({417, range(scratch[l], 0, 2), range(scratch[l], 2, 2), nullptr, here});
            steps[2].push_back({418, range(scratch[l], 0, 4), edges, nullptr, here});
            steps[3].push_back({419, edges, range(low, 0, 4), nullptr, below});
            steps[4].push_back({420, join(edges, range(low, 0, 4)), range(low, 4, 4), nullptr, below});
            steps[5].push_back({421, range(low, 4, 4), range(features_[p][l], 0, 4), nullptr, below});
        }
        for (auto &step : steps) {
            step.front().batch = static_cast<uint32_t>(step.size());
            passes.insert(passes.end(), step.begin(), step.end());
        }

        // 427-431: UI detection. Runs beside the coarsest motion level when it can.
        const auto half = groups(scaled(flow, 0.5F), 8, 8);
        const auto quarter = groups(scaled(flow, 0.25F), 8, 8);
        const std::vector<PassSpec> ui{
            {427, join(range(globalFeatures, q * 2, 2), range(globalFeatures, p * 2, 2)),
             range(scratch[0], 0, 2), nullptr, half},
            {428, join(range(scratch[0], 0, 2), {&uiHistory}), range(scratch[1], 2, 2), nullptr, quarter},
            {429, range(scratch[1], 2, 2), range(scratch[1], 0, 2), nullptr, quarter},
            {430, range(scratch[1], 0, 2), range(scratch[1], 2, 2), nullptr, quarter},
            {431, range(scratch[1], 2, 2), {&uiMask, &uiHistory}, nullptr, half},
        };

        // 405-415, 422-426, 432: motion in both directions, coarse to fine.
        for (uint32_t i = 0; i < L; ++i) {
            const uint32_t l = L - 1 - i;
            const auto direction = [&](bool forward) {
                const auto &set = forward ? scratch : scratchB;
                const auto *none = forward ? &sink : &sinkB;
                const auto &motion = forward ? motionA : motionB;
                const auto &refined = forward ? refinedA : refinedB;
                const auto &blend0 = forward ? blendA0 : blendB0;
                const auto &blend1 = forward ? blendA1 : blendB1;
                const auto &up = set[l + 1];
                const auto &down = set[l + 2];
                const Refs prev = range(features_[q][l], 0, 4);
                const Refs cur = range(features_[p][l], 0, 4);
                const Refs ordered = forward ? join(prev, cur) : join(cur, prev);
                const auto g2 = motion_groups(l + 2);
                const auto g3 = motion_groups(l + 3);

                std::vector<PassSpec> out{
                    {405, join(ordered, {at(motion, l + 1)}), range(up, 0, 3), nullptr, g2},
                    {406, range(up, 0, 3), range(down, 0, 4), nullptr, g3},
                    {407, range(down, 0, 4), range(down, 4, 4), nullptr, g3},
                    {408, range(down, 4, 4), range(down, 0, 4), nullptr, g3},
                    {409, range(down, 0, 4), range(down, 4, 4), nullptr, g3},
                    {432, range(down, 4, 4), range(up, 0, 4), nullptr, g2},
                    {410, join(range(up, 0, 4), {at(motion, l + 1)}), {&motion[l]}, nullptr, g2},
                };
                if (l < R) {
                    out.push_back({411, join(ordered, {at(refined, l + 1)}), range(up, 0, 4), nullptr, g2});
                    out.push_back({412, range(up, 0, 4), range(down, 0, 4), nullptr, g3});
                    out.push_back({413, range(down, 0, 4), range(down, 4, 4), nullptr, g3});
                    out.push_back({414, range(down, 4, 4), range(down, 0, 4), nullptr, g3});
                    out.push_back({432, range(down, 0, 4), range(up, 0, 4), nullptr, g2});
                    out.push_back({415, join(range(up, 0, 4), {at(refined, l + 1)}), {&refined[l]}, nullptr, g2});
                }
                out.push_back({422, join(ordered, {&motion[l], at(refined, l)}), range(up, 0, 2), nullptr, g2});
                out.push_back({423, range(up, 0, 2), range(down, 0, 2), nullptr, g3});
                out.push_back({424, range(down, 0, 2), range(down, 2, 2), nullptr, g3});
                out.push_back({425, range(down, 2, 2), range(down, 0, 2), nullptr, g3});
                out.push_back({432, join(range(down, 0, 2), {&zero, &zero}),
                               join(range(up, 0, 2), {none, none}), nullptr, g2});
                out.push_back({426, join(range(up, 0, 2), {at(blend0, l + 1), at(blend1, l + 1)}),
                               {&blend0[l], &blend1[l]}, nullptr, g2});
                return out;
            };
            const auto forward = direction(true);
            const auto backward = direction(false);
            const bool overlapUi = i == 0 && L >= 2;
            if (i == 0 && !overlapUi) passes.insert(passes.end(), ui.begin(), ui.end());
            for (size_t k = 0; k < forward.size(); ++k) {
                const bool withUi = overlapUi && k < ui.size();
                passes.push_back(forward[k]);
                passes.back().batch = withUi ? 3 : 2;
                passes.push_back(backward[k]);
                if (withUi) passes.push_back(ui[k]);
            }
        }

        // 403: occlusion.
        passes.push_back({403, {&refinedA[0], &refinedB[0], &blendA1[0], &blendB1[0]},
                          {&tail0, &tail1}, nullptr, groups(source, 64, 64)});

        // 404: synthesis, once per generated frame.
        for (size_t i = 0; i < count; ++i)
            outputSpecs[p].push_back({404,
                {&frameCopies[q], &frameCopies[p], &motionA[0], &motionB[0], &refinedA[0], &refinedB[0],
                 &blendA0[0], &blendB0[0], &blendA1[0], &blendB1[0], &tail0, &tail1, &uiMask},
                {&destImages[i]}, &constants_[i + 1], groups(source, 16, 16)});
    }

    // Register s0 is the border sampler, s1 the clamping one.
    const auto border = vk.resources.getSampler(vk.device,
        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER, VK_COMPARE_OP_NEVER, false);
    const auto clamp = vk.resources.getSampler(vk.device,
        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, VK_COMPARE_OP_ALWAYS, false);

    const auto build = [&](const PassSpec &pass) {
        const auto &spec = spec_of(pass.stage);
        if (pass.sampled.size() != spec.sampled || pass.storage.size() != spec.storage ||
                (pass.constants != nullptr) != (spec.buffers == 1))
            throw std::runtime_error("LSFG 4 stage " + std::to_string(pass.stage) + " is wired wrongly");
        const uint32_t samplerCount = spec.onlySecondSampler ? 1 : spec.samplers;
        const auto name = std::to_string(pass.stage);
        const auto module = vk.shaders.getShader(vk.device, name, {
            {spec.buffers, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER},
            {samplerCount, VK_DESCRIPTOR_TYPE_SAMPLER},
            {spec.sampled, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE},
            {spec.storage, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE},
        });
        Pass result{
            .pipeline = vk.shaders.getPipeline(vk.device, name),
            .set = Core::DescriptorSet(vk.device, pool_, module),
            .sampled = copy_images(pass.sampled),
            .storage = copy_images(pass.storage),
            .groups = pass.groups,
            .batch = pass.batch,
        };
        auto update = result.set.update(vk.device);
        if (pass.constants != nullptr) update.add(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, *pass.constants);
        if (!spec.onlySecondSampler) update.add(VK_DESCRIPTOR_TYPE_SAMPLER, border);
        if (spec.samplers > 1) update.add(VK_DESCRIPTOR_TYPE_SAMPLER, clamp);
        update.add(VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, result.sampled)
              .add(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, result.storage)
              .build();
        return result;
    };
    for (size_t p = 0; p < 2; ++p) {
        for (const auto &s : prepassSpecs[p]) prepass_[p].push_back(build(s));
        for (const auto &s : outputSpecs[p]) outputs_[p].push_back(build(s));
    }
}

void Graph::initialize(const Core::CommandBuffer &cmd) {
    std::vector<VkImageMemoryBarrier> barriers;
    barriers.reserve(internal_.size());
    for (auto &image : internal_) {
        barriers.push_back({
            .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
            .dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
            .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED,
            .newLayout = VK_IMAGE_LAYOUT_GENERAL,
            .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
            .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
            .image = image.handle(),
            .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1},
        });
        image.setLayout(VK_IMAGE_LAYOUT_GENERAL);
    }
    vkCmdPipelineBarrier(cmd.handle(), VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
        VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0, nullptr,
        static_cast<uint32_t>(barriers.size()), barriers.data());
    const VkClearColorValue clear{};
    const VkImageSubresourceRange whole{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    for (const auto &image : internal_)
        vkCmdClearColorImage(cmd.handle(), image.handle(), VK_IMAGE_LAYOUT_GENERAL, &clear, 1, &whole);
    for (auto &b : barriers) {
        b.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        b.dstAccessMask = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT;
        b.oldLayout = VK_IMAGE_LAYOUT_GENERAL;
    }
    vkCmdPipelineBarrier(cmd.handle(), VK_PIPELINE_STAGE_TRANSFER_BIT,
        VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, 0, nullptr, 0, nullptr,
        static_cast<uint32_t>(barriers.size()), barriers.data());
}

void Graph::record_batch(const Core::CommandBuffer &cmd, Pass *first, size_t count) {
    // Every image stays in GENERAL, so one memory barrier covers the whole batch. That is
    // far cheaper than one barrier per image across the ~250 dispatches of a frame.
    const VkMemoryBarrier barrier{
        .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
        .srcAccessMask = VK_ACCESS_SHADER_WRITE_BIT,
        .dstAccessMask = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT,
    };
    vkCmdPipelineBarrier(cmd.handle(), VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
        VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, 1, &barrier, 0, nullptr, 0, nullptr);
    for (size_t i = 0; i < count; ++i) {
        first[i].pipeline.bind(cmd);
        first[i].set.bind(cmd, first[i].pipeline);
        cmd.dispatch(first[i].groups.width, first[i].groups.height, 1);
    }
}

void Graph::record_prepass(const Core::CommandBuffer &cmd, size_t parity, bool other) {
    auto &passes = prepass_.at(parity % 2);
    size_t i = 0;
    if (other) {
        record_batch(cmd, &otherFirst_.at(parity % 2), 1);
        i = 1;
    }
    for (; i < passes.size(); i += passes[i].batch)
        record_batch(cmd, &passes[i], passes[i].batch);
}

void Graph::add_inputs(Vulkan &vk, const Core::Image &in0, const Core::Image &in1) {
    // Pass 401 again, with everything but its input as it was.
    const auto &spec = spec_of(401);
    const auto module = vk.shaders.getShader(vk.device, "401", {
        {spec.buffers, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER},
        {1, VK_DESCRIPTOR_TYPE_SAMPLER},
        {spec.sampled, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE},
        {spec.storage, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE},
    });
    const auto clamp = vk.resources.getSampler(vk.device,
        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, VK_COMPARE_OP_ALWAYS, false);
    otherFirst_.clear();
    for (size_t p = 0; p < 2; ++p) {
        Pass pass = prepass_.at(p).front();
        pass.set = Core::DescriptorSet(vk.device, pool_, module);
        pass.sampled = {p == 0 ? in0 : in1};
        pass.set.update(vk.device)
            .add(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, constants_.front())
            .add(VK_DESCRIPTOR_TYPE_SAMPLER, clamp)
            .add(VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, pass.sampled)
            .add(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, pass.storage)
            .build();
        otherFirst_.push_back(std::move(pass));
    }
}

void Graph::set_position(const Core::Device &device, size_t index, float position) {
    // Only the last pass of each output reads this.
    Constants c{
        .advancedColorKind = hdr_ ? 2U : 0U,
        .hdrSupport = hdr_ ? 1U : 0U,
        .resolutionInvScale = invFlowScale_,
        .timestamp = position,
    };
    constants_.at(index + 1).update(device, c);
}

void Graph::record_output(const Core::CommandBuffer &cmd, size_t parity, size_t index) {
    record_batch(cmd, &outputs_.at(parity % 2).at(index), 1);
}

} // namespace LSFG_4_0
