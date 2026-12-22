/* SPDX-License-Identifier: GPL-3.0-or-later */
// LSFG 4 session on Android. Same shape as LSFG_3_1's public API, for one context.

#pragma once

#include <cstdint>
#include <functional>
#include <string>
#include <vector>

#include <vulkan/vulkan_core.h>

struct AHardwareBuffer;

namespace LSFG_4_0 {

// Creates the device, imports the buffers and builds the graph. The loader is called
// with "401" to "432". Throws std::exception; call finalize() afterwards in any case.
void initialize(uint64_t deviceUUID, bool isHdr, float flowScale,
                const std::function<std::vector<uint8_t>(const std::string &)> &loader,
                AHardwareBuffer *in0, AHardwareBuffer *in1,
                const std::vector<AHardwareBuffer *> &outputs,
                VkExtent2D extent, VkFormat format);

// Generates one output per position (at most all of them) from the newest real frame,
// alternating in0 and in1.
// positions says where each one sits between the previous (0) and the newest (1) real frame.
void present(const std::vector<float> &positions);
// Keeps HUD text from doubling, see text_fix.hpp. Can be switched at any time, from any thread;
// takes effect with the next frame.
void setTextFix(bool enabled);
// Leaves the fix out for a while when the phone has no time for it.
void restTextFix(bool rest);
struct TextStatus {
    bool enabled = false, running = false, found = false, resting = false;
    float covered = 0, findMs = 0;
    std::string error; // why it could not start
};
TextStatus textStatus();
void waitIdle();
void finalize();

} // namespace LSFG_4_0
