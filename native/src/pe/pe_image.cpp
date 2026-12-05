#include "arachnid/pe/pe_image.hpp"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <fstream>
#include <limits>
#include <sstream>
#include <type_traits>

#include "arachnid/crypto/sha256.hpp"
#include "arachnid/json/json.hpp"

namespace arachnid::pe {
namespace {

constexpr uint16_t kDosSignature = 0x5A4D;
constexpr uint32_t kPeSignature = 0x00004550;
constexpr uint16_t kOptMagicPe32 = 0x010B;
constexpr uint16_t kOptMagicPe32Plus = 0x020B;
constexpr uint16_t kFileDll = 0x2000;
constexpr uint16_t kFileLargeAddressAware = 0x0020;
constexpr uint16_t kFileSystem = 0x1000;
constexpr uint16_t kDllCharHighEntropyVa = 0x0020;
constexpr uint16_t kDllCharDynamicBase = 0x0040;
constexpr uint16_t kDllCharNxCompat = 0x0100;
constexpr uint16_t kDllCharNoSeh = 0x0400;
constexpr uint16_t kDllCharGuardCf = 0x4000;
constexpr size_t kSectionHeaderSize = 40;
constexpr size_t kImportDescriptorSize = 20;
constexpr size_t kExportDirectorySize = 40;
constexpr uint16_t kMaxSections = 96;
constexpr uint32_t kMaxImportDescriptors = 4096;
constexpr uint32_t kMaxImportedFunctions = 262144;
constexpr uint32_t kMaxExportNames = 262144;
constexpr size_t kMaxNameLength = 512;

bool rangeFits(size_t total, uint64_t offset, uint64_t length) {
    return offset <= total && length <= static_cast<uint64_t>(total) - offset;
}

template <typename T>
bool readLe(std::span<const uint8_t> bytes, uint64_t offset, T& out) {
    static_assert(std::is_integral_v<T>);
    if (!rangeFits(bytes.size(), offset, sizeof(T))) return false;
    using U = std::make_unsigned_t<T>;
    U value = 0;
    for (size_t i = 0; i < sizeof(T); ++i) {
        value |= static_cast<U>(bytes[static_cast<size_t>(offset) + i]) << (i * 8);
    }
    out = static_cast<T>(value);
    return true;
}

std::string decodeMachineName(uint16_t machine) {
    switch (static_cast<Machine>(machine)) {
        case Machine::kI386: return "x86 (IA-32)";
        case Machine::kAmd64: return "x86-64 (AMD64)";
        case Machine::kArm64: return "ARM64 (AArch64)";
        case Machine::kArmNt: return "ARM (32-bit)";
        case Machine::kArmThumb: return "ARM Thumb-2 (32-bit)";
        case Machine::kIa64: return "IA-64 (Itanium)";
        case Machine::kUnknown: return "Unknown";
    }
    static const char* kDigits = "0123456789abcdef";
    std::string hex = "0x";
    hex.push_back(kDigits[(machine >> 12) & 0xF]);
    hex.push_back(kDigits[(machine >> 8) & 0xF]);
    hex.push_back(kDigits[(machine >> 4) & 0xF]);
    hex.push_back(kDigits[machine & 0xF]);
    return "Unknown machine (" + hex + ")";
}

std::string decodeSubsystemName(uint16_t subsystem) {
    switch (subsystem) {
        case 0: return "Unknown";
        case 1: return "Native";
        case 2: return "Windows GUI";
        case 3: return "Windows Console";
        case 5: return "OS/2 Console";
        case 7: return "POSIX Console";
        case 9: return "Windows CE GUI";
        case 10: return "EFI Application";
        case 11: return "EFI Boot Service Driver";
        case 12: return "EFI Runtime Driver";
        case 13: return "EFI ROM";
        case 14: return "Xbox";
        case 16: return "Windows Boot Application";
        default: return "Other (" + std::to_string(subsystem) + ")";
    }
}

std::string readAsciiZ(std::span<const uint8_t> bytes, uint64_t offset, size_t maxLength = kMaxNameLength) {
    if (offset >= bytes.size()) return {};
    const size_t available = static_cast<size_t>(bytes.size() - offset);
    const size_t length = std::min(available, maxLength);
    std::string value;
    for (size_t i = 0; i < length; ++i) {
        const uint8_t c = bytes[static_cast<size_t>(offset) + i];
        if (c == 0) return value;
        if (c < 0x20 || c > 0x7E) return {};  // Reject non-printable names.
        value.push_back(static_cast<char>(c));
    }
    return {};  // Unterminated within the allowed window.
}

// Shannon entropy in bits per byte, computed over the raw section bytes.
double sectionEntropy(std::span<const uint8_t> bytes) {
    if (bytes.empty()) return 0.0;
    size_t histogram[256] = {0};
    for (const uint8_t byte : bytes) ++histogram[byte];
    double entropy = 0.0;
    const double total = static_cast<double>(bytes.size());
    for (const size_t count : histogram) {
        if (count == 0) continue;
        const double p = static_cast<double>(count) / total;
        entropy -= p * std::log2(p);
    }
    return entropy;
}

// Standard PE image checksum: 16-bit one's complement sum of the file with the
// CheckSum field treated as zero.
uint32_t computePeChecksum(std::span<const uint8_t> image, size_t checksumFieldOffset) {
    uint64_t sum = 0;
    const size_t length = image.size();
    for (size_t i = 0; i + 1 < length; i += 2) {
        uint16_t word = static_cast<uint16_t>(image[i] | (static_cast<uint16_t>(image[i + 1]) << 8));
        if (i >= checksumFieldOffset && i < checksumFieldOffset + 4) word = 0;
        sum += word;
        sum = (sum & 0xFFFF) + (sum >> 16);
    }
    if (length % 2 == 1) {
        uint16_t word = image[length - 1];
        if (length - 1 >= checksumFieldOffset && length - 1 < checksumFieldOffset + 4) word = 0;
        sum += word;
        sum = (sum & 0xFFFF) + (sum >> 16);
    }
    while (sum >> 16) sum = (sum & 0xFFFF) + (sum >> 16);
    return static_cast<uint32_t>(sum + image.size());
}

PeImageInfo failure(ErrorCode code, std::string detail) {
    PeImageInfo info;
    info.valid = false;
    info.errorCode = code;
    info.errorDetail = std::move(detail);
    return info;
}

}  // namespace

std::string PeImageInfo::machineName() const { return decodeMachineName(static_cast<uint16_t>(machine)); }

std::string PeImageInfo::formatName() const {
    switch (format) {
        case Format::kPe32: return "PE32";
        case Format::kPe32Plus: return "PE32+";
        case Format::kUnknown: return "Unknown";
    }
    return "Unknown";
}

std::string PeImageInfo::subsystemName() const { return decodeSubsystemName(subsystem); }

Expected<uint64_t> rvaToFileOffset(const PeImageInfo& info, uint32_t rva, size_t fileSize) {
    if (rva < info.sizeOfHeaders) {
        if (rva >= fileSize) {
            return makeError(ErrorCode::kOutOfBounds, "header RVA is beyond the end of the file");
        }
        return static_cast<uint64_t>(rva);
    }
    for (const auto& section : info.sections) {
        const uint64_t start = section.virtualAddress;
        const uint64_t span = std::max(section.virtualSize, section.rawSize);
        if (span == 0) continue;
        const uint64_t end = start + span;
        if (rva < start || rva >= end) continue;
        const uint64_t delta = rva - start;
        if (delta >= section.rawSize) {
            return makeError(ErrorCode::kOutOfBounds,
                             "RVA " + std::to_string(rva) + " lies in virtual-only data of section " +
                                 section.name);
        }
        const uint64_t fileOffset = section.rawOffset + delta;
        if (fileOffset >= fileSize) {
            return makeError(ErrorCode::kOutOfBounds, "section " + section.name + " points past the end of the file");
        }
        return fileOffset;
    }
    return makeError(ErrorCode::kOutOfBounds, "RVA " + std::to_string(rva) + " is not inside any section");
}

PeImageInfo inspectImage(std::span<const uint8_t> image) {
    if (image.size() < 64) {
        return failure(ErrorCode::kTruncated, "File is smaller than a DOS header (64 bytes).");
    }
    uint16_t dosMagic = 0;
    if (!readLe(image, 0, dosMagic) || dosMagic != kDosSignature) {
        return failure(ErrorCode::kBadMagic, "Missing MZ signature; this is not a Windows executable image.");
    }
    uint32_t peOffset32 = 0;
    if (!readLe(image, 0x3C, peOffset32)) {
        return failure(ErrorCode::kTruncated, "DOS header is truncated before e_lfanew.");
    }
    const uint64_t peOffset = peOffset32;
    if (peOffset < 64) {
        return failure(ErrorCode::kOutOfBounds, "e_lfanew points inside the DOS header.");
    }
    uint32_t signature = 0;
    if (!readLe(image, peOffset, signature)) {
        return failure(ErrorCode::kTruncated, "e_lfanew points past the end of the file.");
    }
    if (signature != kPeSignature) {
        return failure(ErrorCode::kBadMagic, "Missing PE signature ('PE\\0\\0').");
    }

    const uint64_t coffOffset = peOffset + 4;
    uint16_t machine = 0, numberOfSections = 0, optionalHeaderSize = 0, coffCharacteristics = 0;
    uint32_t timeDateStamp = 0;
    if (!readLe(image, coffOffset, machine) || !readLe(image, coffOffset + 2, numberOfSections) ||
        !readLe(image, coffOffset + 4, timeDateStamp) || !readLe(image, coffOffset + 16, optionalHeaderSize) ||
        !readLe(image, coffOffset + 18, coffCharacteristics)) {
        return failure(ErrorCode::kTruncated, "COFF file header is truncated.");
    }
    if (numberOfSections == 0) {
        return failure(ErrorCode::kInvalidArgument, "COFF header declares zero sections.");
    }
    if (numberOfSections > kMaxSections) {
        return failure(ErrorCode::kUnsupported,
                       "COFF header declares " + std::to_string(numberOfSections) +
                           " sections, above the supported maximum of " + std::to_string(kMaxSections) + ".");
    }

    const uint64_t optOffset = coffOffset + 20;
    if (optionalHeaderSize < 2) {
        return failure(ErrorCode::kTruncated, "Optional header is too small to contain a magic value.");
    }
    uint16_t optMagic = 0;
    if (!readLe(image, optOffset, optMagic)) {
        return failure(ErrorCode::kTruncated, "Optional header lies past the end of the file.");
    }
    Format format = Format::kUnknown;
    uint64_t checksumFieldOffset = 0;
    uint32_t totalDirectories = 0;
    uint64_t numberOfRvaAndSizesOffset = 0;
    uint64_t directoriesOffset = 0;
    if (optMagic == kOptMagicPe32) {
        format = Format::kPe32;
        checksumFieldOffset = optOffset + 64;
        numberOfRvaAndSizesOffset = optOffset + 92;
        directoriesOffset = optOffset + 96;
        if (optionalHeaderSize < 96) {
            return failure(ErrorCode::kTruncated, "PE32 optional header is smaller than the mandatory fields.");
        }
    } else if (optMagic == kOptMagicPe32Plus) {
        format = Format::kPe32Plus;
        checksumFieldOffset = optOffset + 64;
        numberOfRvaAndSizesOffset = optOffset + 108;
        directoriesOffset = optOffset + 112;
        if (optionalHeaderSize < 112) {
            return failure(ErrorCode::kTruncated, "PE32+ optional header is smaller than the mandatory fields.");
        }
    } else {
        return failure(ErrorCode::kUnsupported,
                       "Unknown optional header magic 0x" + std::to_string(optMagic) + ".");
    }

    PeImageInfo info;
    info.valid = true;
    info.machine = static_cast<Machine>(machine);
    info.format = format;
    info.numberOfSections = numberOfSections;
    info.timeDateStamp = timeDateStamp;
    info.characteristics = coffCharacteristics;
    info.isDll = (coffCharacteristics & kFileDll) != 0;
    info.isLargeAddressAware = (coffCharacteristics & kFileLargeAddressAware) != 0;
    info.isSystem = (coffCharacteristics & kFileSystem) != 0;

    uint16_t majorLinker = 0, minorLinker = 0;
    readLe(image, optOffset + 2, majorLinker);
    readLe(image, optOffset + 3, minorLinker);
    info.majorLinkerVersion = majorLinker;
    info.minorLinkerVersion = minorLinker;

    // ImageBase + entry point + alignments differ between PE32 and PE32+.
    if (format == Format::kPe32) {
        uint32_t imageBase32 = 0, baseOfCode = 0, baseOfData = 0, sizeOfImage = 0, headerSize = 0, checksum = 0;
        if (!readLe(image, optOffset + 28, imageBase32) || !readLe(image, optOffset + 20, baseOfCode) ||
            !readLe(image, optOffset + 24, baseOfData) || !readLe(image, optOffset + 56, sizeOfImage) ||
            !readLe(image, optOffset + 60, headerSize) || !readLe(image, optOffset + 64, checksum)) {
            return failure(ErrorCode::kTruncated, "PE32 standard fields are truncated.");
        }
        info.imageBase = imageBase32;
        info.sizeOfImage = sizeOfImage;
        info.sizeOfHeaders = headerSize;
        info.checksum = checksum;
    } else {
        uint64_t imageBase64 = 0;
        uint32_t sizeOfImage = 0, headerSize = 0, checksum = 0;
        if (!readLe(image, optOffset + 24, imageBase64) || !readLe(image, optOffset + 56, sizeOfImage) ||
            !readLe(image, optOffset + 60, headerSize) || !readLe(image, optOffset + 64, checksum)) {
            return failure(ErrorCode::kTruncated, "PE32+ standard fields are truncated.");
        }
        info.imageBase = imageBase64;
        info.sizeOfImage = sizeOfImage;
        info.sizeOfHeaders = headerSize;
        info.checksum = checksum;
    }

    uint32_t sectionAlignment = 0, fileAlignment = 0, entryPoint = 0;
    if (!readLe(image, optOffset + 16, entryPoint) || !readLe(image, optOffset + 32, sectionAlignment) ||
        !readLe(image, optOffset + 36, fileAlignment)) {
        return failure(ErrorCode::kTruncated, "Optional header alignment or entry point fields are truncated.");
    }
    info.entryPointRva = entryPoint;
    info.sectionAlignment = sectionAlignment;
    info.fileAlignment = fileAlignment;
    if (sectionAlignment == 0 || fileAlignment == 0) {
        info.warnings.push_back("SectionAlignment or FileAlignment is zero; the image is malformed.");
    } else if (fileAlignment > sectionAlignment) {
        info.warnings.push_back("FileAlignment exceeds SectionAlignment; loader behaviour is undefined.");
    }

    uint16_t majorOs = 0, minorOs = 0, subsystem = 0, dllCharacteristics = 0;
    if (!readLe(image, optOffset + 40, majorOs) || !readLe(image, optOffset + 42, minorOs) ||
        !readLe(image, optOffset + 68, subsystem) ||
        !readLe(image, optOffset + 70, dllCharacteristics)) {
        return failure(ErrorCode::kTruncated, "Optional header OS version, subsystem, or DllCharacteristics are truncated.");
    }
    info.majorOsVersion = majorOs;
    info.minorOsVersion = minorOs;
    info.subsystem = subsystem;
    info.dllCharacteristics = dllCharacteristics;
    info.aslrEnabled = (dllCharacteristics & kDllCharDynamicBase) != 0;
    info.depEnabled = (dllCharacteristics & kDllCharNxCompat) != 0;
    info.highEntropyVa = (dllCharacteristics & kDllCharHighEntropyVa) != 0;
    info.cfgEnabled = (dllCharacteristics & kDllCharGuardCf) != 0;
    info.sehEnabled = (dllCharacteristics & kDllCharNoSeh) == 0;
    if (info.subsystem == 14) {
        info.warnings.push_back("Subsystem is Xbox (14); this image is not a Windows desktop executable.");
    }

    // Section table
    const uint64_t sectionTableOffset = optOffset + optionalHeaderSize;
    if (!rangeFits(image.size(), sectionTableOffset, static_cast<uint64_t>(numberOfSections) * kSectionHeaderSize)) {
        return failure(ErrorCode::kTruncated, "Section table is truncated.");
    }
    info.sections.reserve(numberOfSections);
    for (uint16_t i = 0; i < numberOfSections; ++i) {
        const uint64_t base = sectionTableOffset + static_cast<uint64_t>(i) * kSectionHeaderSize;
        SectionInfo section;
        char name[9] = {0};
        for (size_t c = 0; c < 8; ++c) name[c] = static_cast<char>(image[static_cast<size_t>(base) + c]);
        section.name = std::string(name);
        if (!readLe(image, base + 8, section.virtualSize) || !readLe(image, base + 12, section.virtualAddress) ||
            !readLe(image, base + 16, section.rawSize) || !readLe(image, base + 20, section.rawOffset) ||
            !readLe(image, base + 36, section.characteristics)) {
            return failure(ErrorCode::kTruncated, "Section header " + std::to_string(i) + " is truncated.");
        }
        section.executable = (section.characteristics & 0x20000000u) != 0;
        section.writable = (section.characteristics & 0x80000000u) != 0;
        if (section.rawSize > 0) {
            if (!rangeFits(image.size(), section.rawOffset, section.rawSize)) {
                info.warnings.push_back("Section " + section.name + " raw data extends beyond the end of the file.");
            } else {
                section.entropy = sectionEntropy(
                    image.subspan(static_cast<size_t>(section.rawOffset), static_cast<size_t>(section.rawSize)));
                if (section.entropy > 7.5 && section.executable) {
                    info.warnings.push_back("Section " + section.name + " has very high entropy (" +
                                            std::to_string(static_cast<int>(section.entropy * 100) / 100.0) +
                                            "); the image may be packed or compressed.");
                }
            }
        }
        if (section.virtualAddress < info.sizeOfHeaders && section.virtualAddress != 0) {
            info.warnings.push_back("Section " + section.name + " overlaps the PE headers.");
        }
        info.sections.push_back(std::move(section));
    }

    // Data directories
    if (!readLe(image, numberOfRvaAndSizesOffset, totalDirectories)) {
        return failure(ErrorCode::kTruncated, "NumberOfRvaAndSizes is truncated.");
    }
    const uint64_t availableDirectories = (optionalHeaderSize - (directoriesOffset - optOffset)) / 8;
    if (totalDirectories > availableDirectories) {
        info.warnings.push_back("NumberOfRvaAndSizes declares more directories than the optional header contains; "
                                "using only the directories that fit.");
        totalDirectories = static_cast<uint32_t>(availableDirectories);
    }
    auto directory = [&](uint32_t index, uint32_t& rva, uint32_t& size) -> bool {
        if (index >= totalDirectories) return false;
        const uint64_t entry = directoriesOffset + static_cast<uint64_t>(index) * 8;
        if (!rangeFits(image.size(), entry, 8)) return false;
        return readLe(image, entry, rva) && readLe(image, entry + 4, size);
    };

    // Imports (directory index 1) and delay imports (index 13).
    uint64_t unusedChecksumOffset = checksumFieldOffset;
    (void)unusedChecksumOffset;
    auto readRvaString = [&](uint32_t rva) -> std::string {
        const auto offset = rvaToFileOffset(info, rva, image.size());
        if (!offset) return {};
        return readAsciiZ(image, *offset);
    };

    auto loadImports = [&](uint32_t directoryIndex, bool delayLoad) {
        uint32_t importRva = 0, importSize = 0;
        if (!directory(directoryIndex, importRva, importSize) || importRva == 0) return;
        const auto importOffset = rvaToFileOffset(info, importRva, image.size());
        if (!importOffset) {
            info.warnings.push_back("Import directory RVA cannot be mapped to file data.");
            return;
        }
        uint32_t seen = 0;
        for (uint64_t cursor = *importOffset; seen < kMaxImportDescriptors; ++seen) {
            if (!rangeFits(image.size(), cursor, kImportDescriptorSize)) {
                info.warnings.push_back("Import descriptor table is truncated.");
                return;
            }
            uint32_t originalFirstThunk = 0, nameRva = 0, firstThunk = 0;
            readLe(image, cursor, originalFirstThunk);
            readLe(image, cursor + 12, nameRva);
            readLe(image, cursor + 16, firstThunk);
            if (nameRva == 0 && firstThunk == 0) return;  // Terminator.
            ImportedLibrary library;
            library.module = readRvaString(nameRva);
            library.delayLoaded = delayLoad;
            if (library.module.empty()) {
                info.warnings.push_back("Import descriptor has an unreadable module name.");
                cursor += kImportDescriptorSize;
                continue;
            }
            // Count imported functions by walking the import lookup table.
            const uint32_t thunkRva = originalFirstThunk != 0 ? originalFirstThunk : firstThunk;
            if (thunkRva != 0) {
                const auto thunkOffset = rvaToFileOffset(info, thunkRva, image.size());
                if (thunkOffset) {
                    const size_t entrySize = info.format == Format::kPe32Plus ? 8 : 4;
                    uint64_t thunkCursor = *thunkOffset;
                    uint32_t count = 0;
                    while (count < kMaxImportedFunctions) {
                        if (!rangeFits(image.size(), thunkCursor, entrySize)) break;
                        uint64_t value = 0;
                        if (entrySize == 8) {
                            readLe(image, thunkCursor, value);
                        } else {
                            uint32_t narrow = 0;
                            readLe(image, thunkCursor, narrow);
                            value = narrow;
                        }
                        if (value == 0) break;
                        ++count;
                        thunkCursor += entrySize;
                    }
                    library.importedFunctionCount = count;
                }
            }
            if (library.importedFunctionCount == 0) {
                info.warnings.push_back("Imported library " + library.module + " declares no resolvable functions.");
            }
            info.importedLibraries.push_back(std::move(library));
            cursor += kImportDescriptorSize;
        }
        info.warnings.push_back("Import descriptor table exceeded the descriptor budget; inspection stopped early.");
    };

    loadImports(1, false);
    loadImports(13, true);
    std::stable_sort(info.importedLibraries.begin(), info.importedLibraries.end(),
                     [](const ImportedLibrary& a, const ImportedLibrary& b) { return a.module < b.module; });
    info.importedLibraries.erase(
        std::unique(info.importedLibraries.begin(), info.importedLibraries.end(),
                    [](const ImportedLibrary& a, const ImportedLibrary& b) {
                        return a.module == b.module && a.delayLoaded == b.delayLoaded;
                    }),
        info.importedLibraries.end());

    // Exports (directory index 0)
    uint32_t exportRva = 0, exportSize = 0;
    if (directory(0, exportRva, exportSize) && exportRva != 0) {
        const auto exportOffset = rvaToFileOffset(info, exportRva, image.size());
        if (exportOffset && rangeFits(image.size(), *exportOffset, kExportDirectorySize)) {
            uint32_t nameRva = 0, base = 0, numberOfFunctions = 0, numberOfNames = 0;
            readLe(image, *exportOffset + 12, nameRva);
            readLe(image, *exportOffset + 16, base);
            readLe(image, *exportOffset + 20, numberOfFunctions);
            readLe(image, *exportOffset + 24, numberOfNames);
            (void)base;
            info.exportName = readRvaString(nameRva);
            info.exportedFunctionCount = std::min(numberOfFunctions, kMaxExportNames);
            if (numberOfFunctions > kMaxExportNames) {
                info.warnings.push_back("Export count exceeds the inspection budget; the count is capped.");
            }
            if (numberOfNames > numberOfFunctions) {
                info.warnings.push_back("Export directory declares more names than functions.");
            }
        } else {
            info.warnings.push_back("Export directory RVA cannot be mapped to file data.");
        }
    }

    // Checksum verification (the field is often zero for non-driver images).
    info.checksumPresent = info.checksum != 0;
    if (checksumFieldOffset + 4 <= image.size()) {
        info.computedChecksum = computePeChecksum(image, static_cast<size_t>(checksumFieldOffset));
        info.checksumMatches = info.checksumPresent && info.computedChecksum == info.checksum;
        if (info.checksumPresent && !info.checksumMatches) {
            info.warnings.push_back("Stored PE checksum does not match the computed checksum; the file may have been "
                                    "modified after it was signed.");
        }
    }

    if (info.entryPointRva == 0 && !info.isDll) {
        info.warnings.push_back("Entry point RVA is zero for a non-DLL image.");
    }
    if (info.entryPointRva >= info.sizeOfImage) {
        info.warnings.push_back("Entry point lies outside SizeOfImage; the loader would reject this image.");
    }
    return info;
}

PeImageInfo inspectFile(const std::string& path, size_t maxBytes) {
    std::ifstream stream(path, std::ios::binary);
    if (!stream) return failure(ErrorCode::kIoError, "Cannot open " + path);
    stream.seekg(0, std::ios::end);
    const std::streamoff size = stream.tellg();
    if (size < 0) return failure(ErrorCode::kIoError, "Cannot determine the size of " + path);
    if (static_cast<uint64_t>(size) > maxBytes) {
        return failure(ErrorCode::kLimitExceeded,
                       "File is larger than the " + std::to_string(maxBytes / (1024 * 1024)) + " MiB inspection limit.");
    }
    stream.seekg(0, std::ios::beg);
    std::vector<uint8_t> buffer(static_cast<size_t>(size));
    if (size > 0) stream.read(reinterpret_cast<char*>(buffer.data()), size);
    if (!stream && !stream.eof()) return failure(ErrorCode::kIoError, "Cannot read " + path);
    return inspectImage(std::span<const uint8_t>(buffer.data(), buffer.size()));
}

std::string PeImageInfo::toJson() const {
    auto root = json::Value::object();
    root->set("valid", json::Value::boolean(valid));
    root->set("errorCode", json::Value::string(arachnid::toString(errorCode)));
    root->set("errorDetail", json::Value::string(errorDetail));
    root->set("machine", json::Value::string(machineName()));
    root->set("machineCode", json::Value::integer(static_cast<uint16_t>(machine)));
    root->set("format", json::Value::string(formatName()));
    root->set("numberOfSections", json::Value::integer(numberOfSections));
    root->set("timeDateStamp", json::Value::integer(timeDateStamp));
    root->set("characteristics", json::Value::integer(characteristics));
    root->set("isDll", json::Value::boolean(isDll));
    root->set("isLargeAddressAware", json::Value::boolean(isLargeAddressAware));
    root->set("isSystem", json::Value::boolean(isSystem));
    root->set("entryPointRva", json::Value::integer(entryPointRva));
    // Image base exceeds 2^53 for some images; emit it as a hex string too so no
    // precision is lost on the Kotlin side.
    root->set("imageBase", json::Value::number(static_cast<double>(imageBase)));
    {
        uint8_t raw[8];
        for (int i = 0; i < 8; ++i) raw[i] = static_cast<uint8_t>((imageBase >> (i * 8)) & 0xFF);
        std::string hex = "0x";
        for (int i = 7; i >= 0; --i) {
            static const char* kDigits = "0123456789abcdef";
            if (i == 7 && raw[i] == 0 && imageBase <= 0xFFFFFFFFull) continue;
            hex.push_back(kDigits[raw[i] >> 4]);
            hex.push_back(kDigits[raw[i] & 0x0F]);
        }
        root->set("imageBaseHex", json::Value::string(hex));
    }
    root->set("sectionAlignment", json::Value::integer(sectionAlignment));
    root->set("fileAlignment", json::Value::integer(fileAlignment));
    root->set("sizeOfImage", json::Value::integer(sizeOfImage));
    root->set("sizeOfHeaders", json::Value::integer(sizeOfHeaders));
    root->set("checksum", json::Value::integer(checksum));
    root->set("computedChecksum", json::Value::integer(computedChecksum));
    root->set("checksumPresent", json::Value::boolean(checksumPresent));
    root->set("checksumMatches", json::Value::boolean(checksumMatches));
    root->set("subsystem", json::Value::integer(subsystem));
    root->set("subsystemName", json::Value::string(subsystemName()));
    root->set("dllCharacteristics", json::Value::integer(dllCharacteristics));
    root->set("majorLinkerVersion", json::Value::integer(majorLinkerVersion));
    root->set("minorLinkerVersion", json::Value::integer(minorLinkerVersion));
    root->set("majorOsVersion", json::Value::integer(majorOsVersion));
    root->set("minorOsVersion", json::Value::integer(minorOsVersion));
    root->set("aslrEnabled", json::Value::boolean(aslrEnabled));
    root->set("depEnabled", json::Value::boolean(depEnabled));
    root->set("highEntropyVa", json::Value::boolean(highEntropyVa));
    root->set("cfgEnabled", json::Value::boolean(cfgEnabled));
    root->set("sehEnabled", json::Value::boolean(sehEnabled));
    root->set("exportName", json::Value::string(exportName));
    root->set("exportedFunctionCount", json::Value::integer(exportedFunctionCount));

    auto sectionArray = json::Value::array();
    for (const auto& section : sections) {
        auto item = json::Value::object();
        item->set("name", json::Value::string(section.name));
        item->set("virtualAddress", json::Value::integer(section.virtualAddress));
        item->set("virtualSize", json::Value::integer(section.virtualSize));
        item->set("rawOffset", json::Value::integer(section.rawOffset));
        item->set("rawSize", json::Value::integer(section.rawSize));
        item->set("characteristics", json::Value::integer(section.characteristics));
        item->set("executable", json::Value::boolean(section.executable));
        item->set("writable", json::Value::boolean(section.writable));
        item->set("entropy", json::Value::number(section.entropy));
        sectionArray->push(item);
    }
    root->set("sections", sectionArray);

    auto importArray = json::Value::array();
    for (const auto& library : importedLibraries) {
        auto item = json::Value::object();
        item->set("module", json::Value::string(library.module));
        item->set("functionCount", json::Value::integer(library.importedFunctionCount));
        item->set("delayLoaded", json::Value::boolean(library.delayLoaded));
        importArray->push(item);
    }
    root->set("importedLibraries", importArray);

    auto warningList = json::Value::array();
    for (const auto& warning : warnings) warningList->push(json::Value::string(warning));
    root->set("warnings", warningList);
    return root->dump();
}

}  // namespace arachnid::pe
