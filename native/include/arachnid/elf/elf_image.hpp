// PROJECT ARACHNID - ELF header inspection.
//
// Runtime components that are Android binaries (translators, Vulkan drivers,
// Wine's unix side) are ELF objects. Before such a file is installed, its
// architecture must be proven from its own header rather than assumed from the
// file name. Only the fixed header and the program header table are read.
#pragma once

#include <cstdint>
#include <string>

#include "arachnid/common/status.hpp"

namespace arachnid::elf {

enum class ElfClass { kNone = 0, kElf32 = 1, kElf64 = 2 };

enum class ElfType { kNone = 0, kRelocatable = 1, kExecutable = 2, kShared = 3, kCore = 4 };

struct ElfInspection {
    bool valid = false;
    std::string errorCode;
    std::string errorDetail;
    ElfClass elfClass = ElfClass::kNone;
    std::string className;
    uint16_t machine = 0;
    std::string machineName;
    ElfType type = ElfType::kNone;
    std::string typeName;
    uint64_t entryPoint = 0;
    bool isAarch64 = false;
    bool is64Bit = false;
    uint16_t programHeaderCount = 0;
    uint64_t minimumLoadAlignment = 0;
    bool meets16kPageRequirement = false;
    std::string toJson() const;
};

Expected<ElfInspection> inspectElfFile(const std::string& path);
ElfInspection inspectElfBytes(const uint8_t* data, size_t size);

}  // namespace arachnid::elf
