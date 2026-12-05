// PROJECT ARACHNID - defensive Windows PE (PE32 / PE32+) inspector.
//
// Inspects only. Nothing in this file maps, relocates, or executes an image.
// Every read is bounds checked against the supplied buffer; malformed input
// produces an explanatory error instead of an exception or partial result.
#pragma once

#include <cstdint>
#include <span>
#include <string>
#include <vector>

#include "arachnid/common/status.hpp"

namespace arachnid::pe {

enum class Machine : uint16_t {
    kUnknown = 0x0000,
    kI386 = 0x014C,
    kArmNt = 0x01C0,
    kArmThumb = 0x01C4,
    kAmd64 = 0x8664,
    kArm64 = 0xAA64,
    kIa64 = 0x0200,
};

enum class Format { kUnknown, kPe32, kPe32Plus };

struct SectionInfo {
    std::string name;
    uint32_t virtualAddress = 0;
    uint32_t virtualSize = 0;
    uint32_t rawOffset = 0;
    uint32_t rawSize = 0;
    uint32_t characteristics = 0;
    bool executable = false;
    bool writable = false;
    double entropy = 0.0;  // Shannon entropy of the raw bytes, 0..8 bits per byte.
};

struct ImportedLibrary {
    std::string module;
    uint32_t importedFunctionCount = 0;
    bool delayLoaded = false;
};

struct PeImageInfo {
    bool valid = false;
    ErrorCode errorCode = ErrorCode::kOk;
    std::string errorDetail;

    Machine machine = Machine::kUnknown;
    Format format = Format::kUnknown;
    uint16_t numberOfSections = 0;
    uint32_t timeDateStamp = 0;  // Unix seconds; 0 means the field was not set.
    uint16_t characteristics = 0;
    bool isDll = false;
    bool isLargeAddressAware = false;
    bool isSystem = false;

    uint32_t entryPointRva = 0;
    uint64_t imageBase = 0;
    uint32_t sectionAlignment = 0;
    uint32_t fileAlignment = 0;
    uint32_t sizeOfImage = 0;
    uint32_t sizeOfHeaders = 0;
    uint32_t checksum = 0;
    uint32_t computedChecksum = 0;
    bool checksumMatches = false;
    bool checksumPresent = false;
    uint16_t subsystem = 0;
    uint16_t dllCharacteristics = 0;
    uint16_t majorLinkerVersion = 0;
    uint16_t minorLinkerVersion = 0;
    uint16_t majorOsVersion = 0;
    uint16_t minorOsVersion = 0;

    bool aslrEnabled = false;
    bool depEnabled = false;
    bool highEntropyVa = false;
    bool cfgEnabled = false;
    bool sehEnabled = false;

    std::vector<SectionInfo> sections;
    std::vector<ImportedLibrary> importedLibraries;
    std::string exportName;
    uint32_t exportedFunctionCount = 0;
    std::vector<std::string> warnings;

    [[nodiscard]] std::string machineName() const;
    [[nodiscard]] std::string formatName() const;
    [[nodiscard]] std::string subsystemName() const;
    // Serialised form consumed by the Kotlin layer and the diagnostics screen.
    [[nodiscard]] std::string toJson() const;
};

// Inspects a complete PE image held in memory.
PeImageInfo inspectImage(std::span<const uint8_t> image);

// Inspects an on-disk image. Files larger than maxBytes are rejected before
// allocation; the cap prevents unbounded memory use on mobile devices.
PeImageInfo inspectFile(const std::string& path, size_t maxBytes = 128ull * 1024 * 1024);

// Maps a relative virtual address to a file offset. Virtual-only ranges (such
// as uninitialised data) report OUT_OF_BOUNDS because they have no file bytes.
Expected<uint64_t> rvaToFileOffset(const PeImageInfo& info, uint32_t rva, size_t fileSize);

}  // namespace arachnid::pe
