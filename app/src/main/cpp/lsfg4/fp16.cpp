/* SPDX-License-Identifier: GPL-3.0-or-later */
// See fp16.hpp for origin and attribution.

#include "fp16.hpp"

#include <spirv-tools/libspirv.hpp>
#include <spirv-tools/optimizer.hpp>
#include <spirv/unified1/spirv.hpp11>

#include <cstring>
#include <set>
#include <unordered_map>
#include <utility>

namespace {

// The translated modules are SPIR-V 1.5 with the Vulkan memory model.
constexpr spv_target_env kEnv = SPV_ENV_VULKAN_1_2;

// Optimizer messages can quote shader instructions, so they are dropped.
void silent(spv_message_level_t, const char *, const spv_position_t &, const char *) {}

struct ValueDependencies {
    spv::Op opcode;
    std::vector<uint32_t> inputs;
};

struct PrecisionDependencies {
    std::unordered_map<uint32_t, ValueDependencies> values;
    std::set<uint32_t> exact;
    std::vector<std::pair<uint32_t, uint32_t>> stores;
};

bool imageRead(const spv::Op opcode) {
    switch (opcode) {
        case spv::Op::OpImageSampleImplicitLod:
        case spv::Op::OpImageSampleExplicitLod:
        case spv::Op::OpImageSampleDrefImplicitLod:
        case spv::Op::OpImageSampleDrefExplicitLod:
        case spv::Op::OpImageSampleProjImplicitLod:
        case spv::Op::OpImageSampleProjExplicitLod:
        case spv::Op::OpImageSampleProjDrefImplicitLod:
        case spv::Op::OpImageSampleProjDrefExplicitLod:
        case spv::Op::OpImageFetch:
        case spv::Op::OpImageGather:
        case spv::Op::OpImageDrefGather:
        case spv::Op::OpImageRead:
            return true;
        default: return false;
    }
}

spv_result_t collectDependencies(void* user, const spv_parsed_instruction_t* inst) {
    auto& dependencies = *static_cast<PrecisionDependencies*>(user);
    const auto opcode = static_cast<spv::Op>(inst->opcode);
    ValueDependencies value{opcode, {}};
    if (opcode == spv::Op::OpStore)
        dependencies.stores.emplace_back(inst->words[1], inst->words[2]);
    for (uint16_t i = 0; i < inst->num_operands; ++i) {
        const auto& operand = inst->operands[i];
        if (operand.type != SPV_OPERAND_TYPE_ID) continue;
        const auto id = inst->words[operand.offset];
        value.inputs.push_back(id);
        // Sampling coordinates, LODs and offsets must not be rounded to
        // half before the image instruction expands them back to FP32.
        if ((imageRead(opcode) && operand.offset >= 4) ||
                (opcode == spv::Op::OpImageWrite && operand.offset == 2) ||
                opcode == spv::Op::OpBitcast)
            dependencies.exact.insert(id);
    }
    if (inst->result_id)
        dependencies.values.emplace(inst->result_id, std::move(value));
    return SPV_SUCCESS;
}

bool preserveExactInputs(std::vector<uint32_t>& words) {
    PrecisionDependencies dependencies;
    const auto context = spvContextCreate(kEnv);
    spv_diagnostic diagnostic = nullptr;
    const auto status = spvBinaryParse(context, &dependencies, words.data(), words.size(),
        nullptr, collectDependencies, &diagnostic);
    spvDiagnosticDestroy(diagnostic);
    spvContextDestroy(context);
    if (status != SPV_SUCCESS)
        return false;

    // Translated shaders can keep coordinates in private/function memory.
    // Following an OpLoad's pointer alone misses the arithmetic stored there.
    for (const auto [pointer, object] : dependencies.stores) {
        auto base = pointer;
        for (;;) {
            const auto value = dependencies.values.find(base);
            if (value == dependencies.values.end() || value->second.inputs.empty()) break;
            const auto opcode = value->second.opcode;
            if (opcode != spv::Op::OpAccessChain && opcode != spv::Op::OpInBoundsAccessChain &&
                    opcode != spv::Op::OpPtrAccessChain &&
                    opcode != spv::Op::OpInBoundsPtrAccessChain &&
                    opcode != spv::Op::OpCopyObject) break;
            base = value->second.inputs.front();
        }
        if (const auto value = dependencies.values.find(base); value != dependencies.values.end())
            value->second.inputs.push_back(object);
    }

    std::vector<uint32_t> pending(dependencies.exact.begin(), dependencies.exact.end());
    while (!pending.empty()) {
        const auto id = pending.back();
        pending.pop_back();
        const auto value = dependencies.values.find(id);
        if (value == dependencies.values.end() || imageRead(value->second.opcode)) continue;
        for (const auto input : value->second.inputs)
            if (dependencies.exact.insert(input).second) pending.push_back(input);
    }

    size_t output = 5;
    for (size_t index = 5; index < words.size();) {
        const auto count = words[index] >> 16;
        const auto opcode = static_cast<spv::Op>(words[index] & 0xffffU);
        if (!(opcode == spv::Op::OpDecorate && count == 3 &&
                words[index + 2] == static_cast<uint32_t>(spv::Decoration::RelaxedPrecision) &&
                dependencies.exact.contains(words[index + 1]))) {
            std::memmove(words.data() + output, words.data() + index, count * sizeof(uint32_t));
            output += count;
        }
        index += count;
    }
    words.resize(output);
    return true;
}

/// DXBC translators keep shader registers in Private variables and copies them with
/// OpCopyMemory and InBounds access chains, which SPIRV-Tools' private-to-
/// local and SSA passes do not accept. Rewrite both into their plain
/// equivalents so registers become SSA values; otherwise every half
/// operation is wrapped in FP32 conversions and FP16 runs no faster.
void makeRegistersPromotable(std::vector<uint32_t>& words) {
    std::unordered_map<uint32_t, uint32_t> pointee;
    std::unordered_map<uint32_t, uint32_t> resultType;
    for (size_t index = 5; index < words.size();) {
        const auto count = words[index] >> 16;
        const auto opcode = static_cast<spv::Op>(words[index] & 0xffffU);
        if (opcode == spv::Op::OpTypePointer && count >= 4)
            pointee[words[index + 1]] = words[index + 3];
        if ((opcode == spv::Op::OpVariable || opcode == spv::Op::OpAccessChain ||
                opcode == spv::Op::OpInBoundsAccessChain) && count >= 3)
            resultType[words[index + 2]] = words[index + 1];
        index += count;
    }
    std::vector<uint32_t> output(words.begin(), words.begin() + 5);
    uint32_t bound = words[3];
    for (size_t index = 5; index < words.size();) {
        const auto count = words[index] >> 16;
        const auto opcode = static_cast<spv::Op>(words[index] & 0xffffU);
        if (opcode == spv::Op::OpInBoundsAccessChain) {
            output.push_back((count << 16U) | static_cast<uint32_t>(spv::Op::OpAccessChain));
            output.insert(output.end(), words.begin() + index + 1, words.begin() + index + count);
        } else if (opcode == spv::Op::OpCopyMemory && count == 3 &&
                resultType.contains(words[index + 2]) &&
                pointee.contains(resultType.at(words[index + 2]))) {
            const auto target = words[index + 1];
            const auto source = words[index + 2];
            const auto value = bound++;
            output.insert(output.end(), {
                (4U << 16U) | static_cast<uint32_t>(spv::Op::OpLoad),
                pointee.at(resultType.at(source)), value, source,
                (3U << 16U) | static_cast<uint32_t>(spv::Op::OpStore), target, value});
        } else {
            output.insert(output.end(), words.begin() + index, words.begin() + index + count);
        }
        index += count;
    }
    output[3] = bound;
    words = std::move(output);
}

bool hasHalfArithmetic(const std::vector<uint32_t>& words) {
    std::set<uint32_t> halfTypes;
    for (size_t index = 5; index < words.size();) {
        const auto count = words[index] >> 16;
        const auto opcode = words[index] & 0xffffU;
        if (count == 3 && opcode == 22 && words[index + 2] == 16)
            halfTypes.insert(words[index + 1]); // OpTypeFloat
        if (count == 4 && opcode == 23 && halfTypes.contains(words[index + 2]))
            halfTypes.insert(words[index + 1]); // OpTypeVector
        // Arithmetic result types, excluding mere FP16 conversion/storage.
        if (count >= 4 && halfTypes.contains(words[index + 1]) &&
                (opcode == 12 || opcode == 127 || opcode == 129 ||
                 opcode == 131 || opcode == 133 || opcode == 136 ||
                 opcode == 140 || opcode == 141 || opcode == 142 || opcode == 148))
            return true;
        index += count;
    }
    return false;
}

} // namespace

std::vector<uint8_t> LSFG_4_0::convert_to_fp16(const std::vector<uint8_t> &spirv) {
    if (spirv.size() < 20 || spirv.size() % 4 != 0) return {};
    std::vector<uint32_t> words(spirv.size() / 4);
    std::memcpy(words.data(), spirv.data(), spirv.size());
    makeRegistersPromotable(words);

    spvtools::OptimizerOptions options;
    options.set_preserve_bindings(true);

    spvtools::Optimizer relax(kEnv);
    relax.SetMessageConsumer(silent);
    relax.RegisterPass(spvtools::CreatePrivateToLocalPass());
    relax.RegisterPerformancePasses(true);
    relax.RegisterPass(spvtools::CreateRelaxFloatOpsPass());
    std::vector<uint32_t> relaxed;
    if (!relax.Run(words.data(), words.size(), &relaxed, options)) return {};
    if (!preserveExactInputs(relaxed)) return {};

    spvtools::Optimizer convert(kEnv);
    convert.SetMessageConsumer(silent);
    convert.RegisterPass(spvtools::CreateConvertRelaxedToHalfPass());
    convert.RegisterPerformancePasses(true);
    std::vector<uint32_t> half;
    if (!convert.Run(relaxed.data(), relaxed.size(), &half, options)) return {};
    if (!spvtools::SpirvTools(kEnv).Validate(half) || !hasHalfArithmetic(half)) return {};

    std::vector<uint8_t> result(half.size() * 4);
    std::memcpy(result.data(), half.data(), result.size());
    return result;
}
