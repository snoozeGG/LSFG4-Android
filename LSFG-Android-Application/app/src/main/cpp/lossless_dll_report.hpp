#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <unordered_map>
#include <vector>

namespace lsfg_android {

using ResourceMap = std::unordered_map<uint32_t, std::vector<uint8_t>>;

enum class BlobKind { Dxbc, Spirv };

// One contiguous block of shader resources inside Lossless.dll. Each LSFG model
// has its own table, so a DLL can carry one model without the other.
struct ShaderTable {
    uint32_t first;
    uint32_t last;
    BlobKind kind;
    [[nodiscard]] constexpr uint32_t count() const { return last - first + 1; }
};

inline constexpr ShaderTable kLsfg31Dxbc{255, 302, BlobKind::Dxbc};
inline constexpr ShaderTable kLsfg31Fp16{304, 351, BlobKind::Spirv};
inline constexpr ShaderTable kLsfg31Fp32{353, 400, BlobKind::Spirv};
// Layout verified against Lossless.dll 3.3.0.0.
inline constexpr ShaderTable kLsfg40Dxbc{401, 432, BlobKind::Dxbc};

bool blob_is(const std::vector<uint8_t> &blob, BlobKind kind);

// Number of resources in the table that exist and have the expected format.
uint32_t count_present(const ResourceMap &resources, const ShaderTable &table);

// "3.3.0.0" from a raw RT_VERSION resource, or "" when it cannot be read. This is
// the Windows application version. It never decides which LSFG model is present.
std::string parse_file_version(const std::vector<uint8_t> &versionResource);

struct DllReport {
    std::string appVersion;
    uint32_t lsfg31Dxbc = 0;
    uint32_t lsfg31Fp16 = 0;
    uint32_t lsfg31Fp32 = 0;
    uint32_t lsfg40Dxbc = 0;
    uint32_t lsfg40Translated = 0;
};

DllReport inspect_resources(const ResourceMap &resources,
                            const std::vector<uint8_t> &versionResource);

// key=value lines, read back by DllReport.kt. Holds counts only, no DLL content.
std::string serialize_report(const DllReport &report);

} // namespace lsfg_android
