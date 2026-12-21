#include "lossless_dll_report.hpp"

#include <algorithm>
#include <array>
#include <cstring>

namespace lsfg_android {

bool blob_is(const std::vector<uint8_t> &blob, BlobKind kind) {
    constexpr std::array<uint8_t, 4> dxbc{'D', 'X', 'B', 'C'};
    constexpr std::array<uint8_t, 4> spirv{0x03, 0x02, 0x23, 0x07};
    const auto &magic = kind == BlobKind::Dxbc ? dxbc : spirv;
    // Both formats have a header longer than this; anything shorter is not a shader.
    return blob.size() >= 20 && std::equal(magic.begin(), magic.end(), blob.begin());
}

uint32_t count_present(const ResourceMap &resources, const ShaderTable &table) {
    uint32_t n = 0;
    for (uint32_t id = table.first; id <= table.last; ++id) {
        const auto it = resources.find(id);
        if (it != resources.end() && blob_is(it->second, table.kind)) ++n;
    }
    return n;
}

std::string parse_file_version(const std::vector<uint8_t> &res) {
    // VS_FIXEDFILEINFO: signature, struct version, file version MS, file version LS.
    constexpr uint32_t kSignature = 0xFEEF04BDu;
    for (size_t i = 0; i + 16 <= res.size(); i += 4) {
        uint32_t w[4];
        std::memcpy(w, res.data() + i, sizeof(w));
        if (w[0] != kSignature) continue;
        return std::to_string(w[2] >> 16) + "." + std::to_string(w[2] & 0xFFFFu) + "." +
               std::to_string(w[3] >> 16) + "." + std::to_string(w[3] & 0xFFFFu);
    }
    return {};
}

DllReport inspect_resources(const ResourceMap &resources,
                            const std::vector<uint8_t> &versionResource) {
    DllReport r;
    r.appVersion = parse_file_version(versionResource);
    r.lsfg31Dxbc = count_present(resources, kLsfg31Dxbc);
    r.lsfg31Fp16 = count_present(resources, kLsfg31Fp16);
    r.lsfg31Fp32 = count_present(resources, kLsfg31Fp32);
    r.lsfg40Dxbc = count_present(resources, kLsfg40Dxbc);
    return r;
}

std::string serialize_report(const DllReport &r) {
    std::string s;
    const auto line = [&s](const char *key, const std::string &value) {
        s.append(key).append("=").append(value).append("\n");
    };
    line("app_version", r.appVersion);
    line("lsfg31_dxbc", std::to_string(r.lsfg31Dxbc));
    line("lsfg31_fp16", std::to_string(r.lsfg31Fp16));
    line("lsfg31_fp32", std::to_string(r.lsfg31Fp32));
    line("lsfg40_dxbc", std::to_string(r.lsfg40Dxbc));
    line("lsfg40_translated", std::to_string(r.lsfg40Translated));
    return s;
}

} // namespace lsfg_android
