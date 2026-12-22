#pragma once

#include <volk.h>

#include <cstdint>
#include <cstdio>
#include <fstream>
#include <iterator>
#include <string>
#include <vector>

/// Keeps what the driver made of the shaders between restarts. Without it the driver compiles
/// all of them again every time frame generation starts, which can take seconds next to a game.
/// Used by one device at a time, from one thread at a time.
namespace LSFG::PipelineCache {

    inline std::string path;                      // set by the app; empty means no file
    inline VkPipelineCache handle = VK_NULL_HANDLE;
    inline size_t savedSize = 0;

    inline uint64_t checksum(const std::vector<char>& data) {
        uint64_t hash = 0xcbf29ce484222325ULL;
        for (const char c : data) hash = (hash ^ static_cast<uint8_t>(c)) * 0x100000001b3ULL;
        return hash;
    }

    inline void open(VkDevice device) {
        std::vector<char> data;
        if (!path.empty()) {
            std::ifstream file(path, std::ios::binary);
            uint64_t expected = 0;
            if (file.read(reinterpret_cast<char*>(&expected), sizeof(expected)))
                data.assign(std::istreambuf_iterator<char>(file), {});
            // A damaged file could crash a driver; one from another driver version is ignored by it.
            if (checksum(data) != expected) data.clear();
        }
        savedSize = data.size();
        const VkPipelineCacheCreateInfo info{
            .sType = VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO,
            .initialDataSize = data.size(),
            .pInitialData = data.data(),
        };
        if (vkCreatePipelineCache(device, &info, nullptr, &handle) != VK_SUCCESS) handle = VK_NULL_HANDLE;
    }

    /// Writes the file when there is something new in the cache.
    inline void save(VkDevice device) {
        if (handle == VK_NULL_HANDLE || path.empty()) return;
        size_t size = 0;
        if (vkGetPipelineCacheData(device, handle, &size, nullptr) != VK_SUCCESS || size == 0 || size == savedSize) return;
        std::vector<char> data(size);
        if (vkGetPipelineCacheData(device, handle, &size, data.data()) != VK_SUCCESS) return;
        data.resize(size);
        const std::string fresh = path + ".new";
        {
            std::ofstream file(fresh, std::ios::binary);
            const uint64_t sum = checksum(data);
            file.write(reinterpret_cast<const char*>(&sum), sizeof(sum));
            file.write(data.data(), static_cast<std::streamsize>(data.size()));
            file.flush();
            if (!file) { file.close(); std::remove(fresh.c_str()); return; }
        }
        if (std::rename(fresh.c_str(), path.c_str()) == 0) savedSize = size;
    }

    inline void close(VkDevice device) {
        if (handle != VK_NULL_HANDLE) vkDestroyPipelineCache(device, handle, nullptr);
        handle = VK_NULL_HANDLE;
    }

}
