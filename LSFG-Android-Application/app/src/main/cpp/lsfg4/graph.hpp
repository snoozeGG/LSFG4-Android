/* SPDX-License-Identifier: GPL-3.0-or-later */
// LSFG 4 compute graph.
//
// Ported from MAKO (https://github.com/eugeniosegala/MAKO, commit 118f9a7),
// engine/mako-backend/src/shaderchains/lsfg40.{hpp,cpp},
// Copyright (C) 2025-2026 Eugenio Segala and contributors.
// Changed to run on the lsfg-vk framegen core classes and to take shaders with
// densely numbered bindings. No Lossless Scaling code or shaders are included.

#pragma once

#include "common/utils.hpp"
#include "core/buffer.hpp"
#include "core/commandbuffer.hpp"
#include "core/descriptorpool.hpp"
#include "core/descriptorset.hpp"
#include "core/image.hpp"
#include "core/pipeline.hpp"

#include <array>
#include <cstddef>
#include <cstdint>
#include <vector>

#include <vulkan/vulkan_core.h>

namespace LSFG_4_0 {

// The interface of one LSFG 4 shader, resources 401 to 432.
struct ShaderSpec {
    uint32_t id;
    uint32_t sampled;
    uint32_t storage;
    uint32_t buffers;
    uint32_t samplers;      // registers s0..samplers-1
    bool onlySecondSampler; // declares s1 but not s0
};

const std::array<ShaderSpec, 32> &shader_specs();

class Graph {
public:
    // Inputs and outputs are RGBA8. flowScale is the reciprocal of the user's setting.
    Graph(LSFG::Vulkan &vk, const LSFG::Core::Image &in0, const LSFG::Core::Image &in1,
          const std::vector<LSFG::Core::Image> &outputs, bool hdr);

    // Zero every internal image. Must run once before anything else.
    void initialize(const LSFG::Core::CommandBuffer &cmd);
    // Image preparation and motion for a real frame. parity 0 reads in0, 1 reads in1.
    // other: read the images given to add_inputs instead.
    void record_prepass(const LSFG::Core::CommandBuffer &cmd, size_t parity, bool other = false);
    // A second pair of inputs, of the same size and format, to choose from.
    void add_inputs(LSFG::Vulkan &vk, const LSFG::Core::Image &in0, const LSFG::Core::Image &in1);
    // One generated frame between the previous and current real frames.
    void record_output(const LSFG::Core::CommandBuffer &cmd, size_t parity, size_t index);

    // Where a generated frame sits between the previous (0) and the current (1) real frame.
    // Recorded commands pick it up. The GPU must be idle.
    void set_position(const LSFG::Core::Device &device, size_t index, float position);

    [[nodiscard]] uint32_t levels() const { return levels_; }
    [[nodiscard]] size_t prepass_dispatches() const { return prepass_[0].size(); }

private:
    struct Pass {
        LSFG::Core::Pipeline pipeline;
        LSFG::Core::DescriptorSet set;
        std::vector<LSFG::Core::Image> sampled;
        std::vector<LSFG::Core::Image> storage;
        VkExtent2D groups{};
        uint32_t batch = 1; // this and the next batch-1 passes are independent
    };

    static void record_batch(const LSFG::Core::CommandBuffer &cmd, Pass *first, size_t count);

    uint32_t levels_ = 0;
    LSFG::Core::DescriptorPool pool_;
    std::vector<LSFG::Core::Image> internal_;
    std::vector<LSFG::Core::Buffer> constants_;
    bool hdr_ = false;
    float invFlowScale_ = 1.F;
    std::array<std::vector<Pass>, 2> prepass_;
    std::vector<Pass> otherFirst_; // the only pass that reads the inputs, for add_inputs
    std::array<std::vector<Pass>, 2> outputs_;
};

} // namespace LSFG_4_0
