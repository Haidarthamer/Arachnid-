// PROJECT ARACHNID - ELF header inspection. See elf_image.hpp.
#include "arachnid/elf/elf_image.hpp"

#include <fstream>
#include <vector>

#include "arachnid/json/json.hpp"

namespace arachnid::elf {
namespace {

constexpr uint16_t kMachineAArch64 = 183;
constexpr uint16_t kMachineX86 = 3;
constexpr uint16_t kMachineX86_64 = 62;
constexpr uint16_t kMachineArm = 40;
constexpr uint64_t kSixteenK = 0x4000;

uint16_t read16(const uint8_t* p, bool little) {
    return little ? static_cast<uint16_t>(p[0] | (p[1] << 8)) : static_cast<uint16_t>((p[0] << 8) | p[1]);
}

uint64_t read32(const uint8_t* p, bool little) {
    uint64_t value = 0;
    for (int i = 0; i < 4; ++i) {
        const int index = little ? i : 3 - i;
        value |= static_cast<uint64_t>(p[index]) << (8 * i);
    }
    return value;
}

uint64_t read64(const uint8_t* p, bool little) {
    uint64_t value = 0;
    for (int i = 0; i < 8; ++i) {
        const int index = little ? i : 7 - i;
        value |= static_cast<uint64_t>(p[index]) << (8 * i);
    }
    return value;
}

std::string machineNameOf(uint16_t machine) {
    switch (machine) {
        case kMachineAArch64: return "AArch64";
        case kMachineX86: return "i386";
        case kMachineX86_64: return "x86-64";
        case kMachineArm: return "ARM";
        default: return "unknown (" + std::to_string(machine) + ")";
    }
}

std::string typeNameOf(ElfType type) {
    switch (type) {
        case ElfType::kRelocatable: return "ET_REL";
        case ElfType::kExecutable: return "ET_EXEC";
        case ElfType::kShared: return "ET_DYN";
        case ElfType::kCore: return "ET_CORE";
        default: return "unknown";
    }
}

}  // namespace

ElfInspection inspectElfBytes(const uint8_t* data, size_t size) {
    ElfInspection inspection;
    if (data == nullptr || size < 64) {
        inspection.errorCode = "TRUNCATED";
        inspection.errorDetail = "The file is smaller than an ELF64 header.";
        return inspection;
    }
    if (data[0] != 0x7F || data[1] != 'E' || data[2] != 'L' || data[3] != 'F') {
        inspection.errorCode = "BAD_MAGIC";
        inspection.errorDetail = "Not an ELF object: the magic bytes are missing.";
        return inspection;
    }
    const uint8_t classByte = data[4];
    const uint8_t dataByte = data[5];
    if (classByte != 1 && classByte != 2) {
        inspection.errorCode = "BAD_CLASS";
        inspection.errorDetail = "Unknown ELF class.";
        return inspection;
    }
    if (dataByte != 1 && dataByte != 2) {
        inspection.errorCode = "BAD_ENCODING";
        inspection.errorDetail = "Unknown ELF data encoding.";
        return inspection;
    }
    const bool little = dataByte == 1;
    inspection.elfClass = classByte == 2 ? ElfClass::kElf64 : ElfClass::kElf32;
    inspection.is64Bit = classByte == 2;
    inspection.className = inspection.is64Bit ? "ELF64" : "ELF32";
    inspection.machine = read16(data + 18, little);
    inspection.machineName = machineNameOf(inspection.machine);
    const uint16_t typeValue = read16(data + 16, little);
    inspection.type = static_cast<ElfType>(typeValue > 4 ? 0 : typeValue);
    inspection.typeName = typeNameOf(inspection.type);
    inspection.isAarch64 = inspection.machine == kMachineAArch64;

    uint64_t programOffset = 0;
    uint16_t programEntrySize = 0;
    uint16_t programCount = 0;
    if (inspection.is64Bit) {
        inspection.entryPoint = read64(data + 24, little);
        programOffset = read64(data + 32, little);
        programEntrySize = read16(data + 54, little);
        programCount = read16(data + 56, little);
    } else {
        inspection.entryPoint = read32(data + 24, little);
        programOffset = read32(data + 28, little);
        programEntrySize = read16(data + 42, little);
        programCount = read16(data + 44, little);
    }
    inspection.programHeaderCount = programCount;

    // Walk the program header table only when it lies inside the buffer, so a
    // malformed header can never cause an out-of-bounds read.
    if (programCount > 0 && programEntrySize >= 32 &&
        programOffset + static_cast<uint64_t>(programEntrySize) * programCount <= size) {
        uint64_t minimumAlignment = 0;
        for (uint16_t index = 0; index < programCount; ++index) {
            const uint8_t* entry = data + programOffset + static_cast<uint64_t>(index) * programEntrySize;
            const uint64_t type = read32(entry, little);
            if (type != 1) continue;  // PT_LOAD
            const uint64_t alignment = inspection.is64Bit ? read64(entry + 48, little) : read32(entry + 28, little);
            if (alignment != 0 && (minimumAlignment == 0 || alignment < minimumAlignment)) {
                minimumAlignment = alignment;
            }
        }
        inspection.minimumLoadAlignment = minimumAlignment;
        inspection.meets16kPageRequirement = minimumAlignment == 0 || minimumAlignment >= kSixteenK;
    }

    inspection.valid = true;
    return inspection;
}

Expected<ElfInspection> inspectElfFile(const std::string& path) {
    std::ifstream stream(path, std::ios::binary);
    if (!stream) {
        return makeError(ErrorCode::kIoError, "The ELF object could not be opened: " + path);
    }
    std::vector<uint8_t> buffer(64 * 1024);
    stream.read(reinterpret_cast<char*>(buffer.data()), static_cast<std::streamsize>(buffer.size()));
    const auto read = static_cast<size_t>(stream.gcount());
    if (read == 0) {
        return makeError(ErrorCode::kIoError, "The ELF object is empty: " + path);
    }
    buffer.resize(read);
    auto inspection = inspectElfBytes(buffer.data(), buffer.size());
    if (!inspection.valid) {
        return makeError(ErrorCode::kBadMagic, inspection.errorDetail);
    }
    return inspection;
}

std::string ElfInspection::toJson() const {
    auto root = json::Value::object();
    root->set("ok", json::Value::boolean(valid));
    root->set("errorCode", json::Value::string(errorCode));
    root->set("errorDetail", json::Value::string(errorDetail));
    root->set("elfClass", json::Value::string(className));
    root->set("is64Bit", json::Value::boolean(is64Bit));
    root->set("machine", json::Value::number(static_cast<double>(machine)));
    root->set("machineName", json::Value::string(machineName));
    root->set("type", json::Value::string(typeName));
    root->set("entryPoint", json::Value::number(static_cast<double>(entryPoint)));
    root->set("isAarch64", json::Value::boolean(isAarch64));
    root->set("programHeaderCount", json::Value::number(static_cast<double>(programHeaderCount)));
    root->set("minimumLoadAlignment", json::Value::number(static_cast<double>(minimumLoadAlignment)));
    root->set("meets16kPageRequirement", json::Value::boolean(meets16kPageRequirement));
    return root->dump();
}

}  // namespace arachnid::elf
