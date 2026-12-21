/* SPDX-License-Identifier: GPL-3.0-or-later */
// Half-precision conversion for LSFG 4 shaders, adapted from MAKO's
// engine/mako-backend/src/extraction/spirv_fp16.cpp (commit 118f9a7),
// Copyright (C) 2025-2026 Eugenio Segala and contributors.

#pragma once

#include <cstdint>
#include <vector>

namespace LSFG_4_0 {

// Lossless Scaling runs image preparation (401), synthesis (404) and the shared
// upsampling stage (432) at full precision; every other stage asks for reduced.
constexpr bool keeps_fp32(uint32_t id) { return id == 401 || id == 404 || id == 432; }

// Returns an equivalent module that calculates in FP16 where that is safe. Texture
// coordinates stay FP32. Empty when the module cannot be converted.
std::vector<uint8_t> convert_to_fp16(const std::vector<uint8_t> &spirv);

} // namespace LSFG_4_0
