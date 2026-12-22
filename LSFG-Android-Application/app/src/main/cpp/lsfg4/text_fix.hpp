/* SPDX-License-Identifier: GPL-3.0-or-later */
// Keeps HUD text from doubling. The text is painted over before LSFG 4 sees a frame and put
// back on every generated one, so the model never has to guess which way a letter moves.
//
// The GPU hands a small brightness picture of each real frame to a thread that looks for text.
// What it finds is used from the next frame on, so nothing ever waits for it.

#pragma once

#include "text_finder.hpp"

#include "core/commandbuffer.hpp"
#include "core/device.hpp"
#include "core/image.hpp"

#include <array>
#include <condition_variable>
#include <cstdint>
#include <mutex>
#include <thread>
#include <vector>

#include <vulkan/vulkan_core.h>

namespace LSFG_4_0 {

struct TextFixStatus {
    bool running = false;
    bool found = false;
    float covered = 0; // part of the screen, 0..1
    float findMs = 0;  // time the finder takes per frame, averaged
};

class TextFix {
public:
    // Inputs and outputs have to be RGBA8.
    TextFix(const LSFG::Core::Device &device, const LSFG::Core::Image &in0, const LSFG::Core::Image &in1,
            const std::vector<LSFG::Core::Image> &outputs);
    ~TextFix();
    TextFix(const TextFix &) = delete;
    TextFix &operator=(const TextFix &) = delete;

    // The frames as LSFG 4 should see them. Written by record_take_out.
    [[nodiscard]] const LSFG::Core::Image &clean(size_t parity) const { return clean_.at(parity); }

    void initialize(const LSFG::Core::CommandBuffer &cmd);
    void record_look(const LSFG::Core::CommandBuffer &cmd, size_t parity) const;
    void record_take_out(const LSFG::Core::CommandBuffer &cmd, size_t parity) const;
    void record_put_back(const LSFG::Core::CommandBuffer &cmd, size_t parity, size_t output) const;

    // Once per real frame while the GPU is idle. looked: which side record_look last ran for, or
    // -1. Returns whether there is text to take out of the coming frame.
    bool update(int looked);
    void forget(); // the next frame has nothing to do with the last one
    [[nodiscard]] TextFixStatus status();

private:
    struct Shared { // a buffer the CPU and the GPU both use
        VkBuffer buffer = VK_NULL_HANDLE;
        VkDeviceMemory memory = VK_NULL_HANDLE;
        uint8_t *bytes = nullptr;
        bool coherent = true;
    };
    struct Step {
        VkPipeline pipeline = VK_NULL_HANDLE;
        VkDescriptorSet set = VK_NULL_HANDLE;
        VkExtent2D size{};
        int perTile = 0; // work groups along one side of a tile; 0 covers the whole image
    };
    struct Pictures { const LSFG::Core::Image *a = nullptr, *b = nullptr, *c = nullptr, *out = nullptr; };

    void build(const LSFG::Core::Image &in0, const LSFG::Core::Image &in1,
               const std::vector<LSFG::Core::Image> &outputs);
    void release();
    Shared share(size_t bytes, VkBufferUsageFlags usage = 0);
    void flush(const Shared &shared) const;
    VkPipeline pipeline(const uint32_t *code, size_t bytes);
    Step step(VkPipeline pipeline, const Pictures &pictures, const Shared *shared, VkExtent2D size, int perTile = 0);
    void run(const LSFG::Core::CommandBuffer &cmd, const Step &step) const;
    void find();

    LSFG::Core::Device device_;
    VkExtent2D half_{};
    int stride_ = 0; // bytes per row of the shared buffers
    std::array<LSFG::Core::Image, 2> clean_;
    std::vector<LSFG::Core::Image> levels_;
    std::array<Shared, 2> luma_;
    Shared mask_;
    Shared tiles_; // where there is text: the sizes of the indirect dispatches, then the tiles
    VkSampler sampler_ = VK_NULL_HANDLE;
    VkDescriptorSetLayout setLayout_ = VK_NULL_HANDLE;
    VkPipelineLayout layout_ = VK_NULL_HANDLE;
    VkDescriptorPool pool_ = VK_NULL_HANDLE;
    std::vector<VkPipeline> pipelines_;
    std::array<Step, 2> look_{}, first_{}, takeOut_{};
    std::vector<Step> pyramid_;
    std::array<std::vector<Step>, 2> putBack_;

    // Shared with the finder thread, all under mutex_.
    std::mutex mutex_;
    std::condition_variable wake_;
    std::vector<uint8_t> frame_, marks_;
    std::vector<uint32_t> places_; // the tiles with marks
    bool frameReady_ = false, marksReady_ = false, restart_ = false, stop_ = false, marksFound_ = false;
    TextFixStatus status_;
    bool found_ = false; // what mask_ holds; only used by update()
    std::thread thread_;
};

} // namespace LSFG_4_0
