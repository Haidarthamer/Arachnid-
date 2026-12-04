// PROJECT ARACHNID - /proc and /sys parsing helpers (pure functions).
#pragma once

#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

#include "arachnid/common/status.hpp"

namespace arachnid::device {

struct CpuInfo {
    int logicalProcessorCount = 0;      // Distinct "processor" entries in /proc/cpuinfo.
    std::vector<std::string> features;  // ARM64 ISA features reported by the kernel.
    std::string implementer;
    std::string architecture;
    std::string modelName;              // "Hardware" on ARM, "model name" on x86.
    std::string partNumber;             // MIDR part number when the kernel exports it.
};

struct MemoryInfo {
    uint64_t totalKb = 0;
    uint64_t availableKb = 0;
    uint64_t freeKb = 0;
    uint64_t swapTotalKb = 0;
    uint64_t swapFreeKb = 0;

    [[nodiscard]] double availableFraction() const {
        return totalKb == 0 ? 0.0 : static_cast<double>(availableKb) / static_cast<double>(totalKb);
    }
};

struct ThermalZone {
    std::string type;
    double celsius = 0.0;
    bool valid = false;
};

CpuInfo parseProcCpuInfo(std::string_view text);
MemoryInfo parseProcMemInfo(std::string_view text);
// Converts a millidegree Celsius value (as written by the Linux thermal class).
Expected<double> parseThermalMillidegrees(std::string_view text);
// Parses one thermal_zone directory worth of attributes.
ThermalZone parseThermalZone(std::string_view type, std::string_view tempMillidegrees);

}  // namespace arachnid::device
