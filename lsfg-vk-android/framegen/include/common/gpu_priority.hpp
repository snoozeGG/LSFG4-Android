#pragma once

#include <volk.h>

#include <atomic>

/// Asks the driver to run our short GPU jobs ahead of the game's long ones.
/// Without it, frame generation waits for whatever the game has already queued.
namespace LSFG::GpuPriority {

    /// Set before the devices are created.
    inline std::atomic<bool> wanted{true};
    /// Whether the last device that did frame generation got it.
    inline std::atomic<bool> granted{false};

    /// The extension to enable, or nullptr when there is none or the user turned this off.
    template <typename HasExtension>
    const char *extension(HasExtension has) {
        if (!wanted.load()) return nullptr;
        if (has("VK_KHR_global_priority")) return "VK_KHR_global_priority";
        if (has("VK_EXT_global_priority")) return "VK_EXT_global_priority";
        return nullptr;
    }

    /// Runs `create` with high priority, and again without it if the driver says no.
    template <typename Create>
    VkResult create(bool available, VkDeviceQueueCreateInfo &queue, bool &high, Create create) {
        const void *next = queue.pNext;
        const VkDeviceQueueGlobalPriorityCreateInfoKHR priority{
            .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_GLOBAL_PRIORITY_CREATE_INFO_KHR,
            .pNext = next,
            .globalPriority = VK_QUEUE_GLOBAL_PRIORITY_HIGH_KHR,
        };
        high = false;
        if (available) {
            queue.pNext = &priority;
            const VkResult res = create();
            queue.pNext = next;
            if (res == VK_SUCCESS) {
                high = true;
                return res;
            }
        }
        return create();
    }

}
