// PROJECT ARACHNID - PE32 execution loader. See pe_loader.hpp for the contract.
#include "arachnid/pe/pe_loader.hpp"

#include <cstring>
#include <fstream>
#include <vector>

#include "arachnid/json/json.hpp"

namespace arachnid::win32 {
namespace {

constexpr uint16_t kMachineI386 = 0x014C;
constexpr uint16_t kMagicPe32 = 0x010B;
constexpr uint16_t kRelocHighLow = 3;

uint16_t read16(const uint8_t* p) { return static_cast<uint16_t>(p[0] | (p[1] << 8)); }

uint32_t read32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
}

void write32(uint8_t* p, uint32_t value) {
    p[0] = static_cast<uint8_t>(value & 0xFF);
    p[1] = static_cast<uint8_t>((value >> 8) & 0xFF);
    p[2] = static_cast<uint8_t>((value >> 16) & 0xFF);
    p[3] = static_cast<uint8_t>((value >> 24) & 0xFF);
}

std::string readCString(std::span<const uint8_t> data, size_t offset) {
    std::string text;
    while (offset < data.size() && data[offset] != 0 && text.size() < 128) {
        text.push_back(static_cast<char>(data[offset]));
        ++offset;
    }
    return text;
}

struct Section {
    std::string name;
    uint32_t virtualAddress = 0;
    uint32_t virtualSize = 0;
    uint32_t rawOffset = 0;
    uint32_t rawSize = 0;
    uint32_t characteristics = 0;
};

}  // namespace

std::vector<std::string> LoadedImage::missingImports() const {
    std::vector<std::string> missing;
    for (const auto& entry : imports) {
        if (entry.resolved) continue;
        missing.push_back(entry.function.empty()
                              ? entry.module + "!#" + std::to_string(entry.ordinal)
                              : entry.module + "!" + entry.function);
    }
    return missing;
}

std::string LoadedImage::toJson() const {
    auto root = json::Value::object();
    root->set("ok", json::Value::boolean(ok));
    root->set("errorCode", json::Value::string(errorCode));
    root->set("errorDetail", json::Value::string(errorDetail));
    root->set("preferredBase", json::Value::number(static_cast<double>(preferredBase)));
    root->set("mappedBase", json::Value::number(static_cast<double>(mappedBase)));
    root->set("entryPoint", json::Value::number(static_cast<double>(entryPoint)));
    root->set("sizeOfImage", json::Value::number(static_cast<double>(sizeOfImage)));
    root->set("stackReserve", json::Value::number(static_cast<double>(stackReserve)));
    root->set("stackCommit", json::Value::number(static_cast<double>(stackCommit)));
    root->set("subsystem", json::Value::number(static_cast<double>(subsystem)));
    root->set("mappedBytes", json::Value::number(static_cast<double>(mappedBytes)));
    root->set("relocatedCount", json::Value::number(static_cast<double>(relocatedCount)));
    root->set("importCount", json::Value::number(static_cast<double>(imports.size())));

    auto importArray = json::Value::array();
    for (const auto& entry : imports) {
        auto item = json::Value::object();
        item->set("module", json::Value::string(entry.module));
        item->set("function", json::Value::string(entry.function));
        item->set("ordinal", json::Value::number(static_cast<double>(entry.ordinal)));
        item->set("resolved", json::Value::boolean(entry.resolved));
        item->set("address", json::Value::number(static_cast<double>(entry.address)));
        importArray->push(item);
    }
    root->set("imports", importArray);

    auto missing = json::Value::array();
    for (const auto& name : missingImports()) missing->push(json::Value::string(name));
    root->set("missingImports", missing);
    return root->dump();
}

Expected<LoadedImage> loadPe32Image(std::span<const uint8_t> file, const SymbolResolver& resolver,
                                    const LoadOptions& options) {
    if (file.size() < 0x40) {
        return makeError(ErrorCode::kTruncated, "The file is smaller than a DOS header.");
    }
    if (read16(file.data()) != 0x5A4D) {
        return makeError(ErrorCode::kBadMagic, "Not a PE image: the MZ signature is missing.");
    }
    const uint32_t peOffset = read32(file.data() + 0x3C);
    if (peOffset + 24 > file.size()) {
        return makeError(ErrorCode::kTruncated, "The PE header lies outside the file.");
    }
    const uint8_t* pe = file.data() + peOffset;
    if (read32(pe) != 0x00004550) {
        return makeError(ErrorCode::kBadMagic, "Not a PE image: the PE\\0\\0 signature is missing.");
    }
    const uint16_t machine = read16(pe + 4);
    if (machine != kMachineI386) {
        return makeError(ErrorCode::kUnsupported,
                         "The image is not 32-bit x86 (machine 0x" + std::to_string(machine) +
                             "); this loader only maps i386 images.");
    }
    const uint16_t sectionCount = read16(pe + 6);
    const uint16_t optionalSize = read16(pe + 20);
    const uint8_t* optional = pe + 24;
    if (peOffset + 24 + optionalSize > file.size() || optionalSize < 96) {
        return makeError(ErrorCode::kTruncated, "The optional header is truncated.");
    }
    if (read16(optional) != kMagicPe32) {
        return makeError(ErrorCode::kUnsupported, "The optional header is not PE32.");
    }

    LoadedImage image;
    image.preferredBase = read32(optional + 28);
    image.entryPoint = read32(optional + 16);
    image.sizeOfImage = read32(optional + 56);
    image.sizeOfHeaders = read32(optional + 60);
    image.subsystem = read16(optional + 68);
    image.stackReserve = read32(optional + 72);
    image.stackCommit = read32(optional + 76);

    if (image.sizeOfImage == 0 || image.sizeOfImage > options.maxImageBytes) {
        return makeError(ErrorCode::kLimitExceeded,
                         "The declared image size (" + std::to_string(image.sizeOfImage) +
                             " bytes) is zero or above the " + std::to_string(options.maxImageBytes) + "-byte cap.");
    }
    image.mappedBase = options.mapBase != 0 ? options.mapBase : image.preferredBase;
    const uint32_t delta = image.mappedBase - image.preferredBase;

    std::vector<uint8_t> mapping(image.sizeOfImage, 0);
    const size_t headerBytes = image.sizeOfHeaders < file.size() ? image.sizeOfHeaders : file.size();
    std::memcpy(mapping.data(), file.data(), headerBytes);

    const size_t sectionTable = peOffset + 24 + optionalSize;
    if (sectionTable + static_cast<size_t>(sectionCount) * 40 > file.size()) {
        return makeError(ErrorCode::kTruncated, "The section table is truncated.");
    }
    std::vector<Section> sections;
    sections.reserve(sectionCount);
    for (uint16_t index = 0; index < sectionCount; ++index) {
        const uint8_t* entry = file.data() + sectionTable + static_cast<size_t>(index) * 40;
        Section section;
        section.name = readCString(file, static_cast<size_t>(entry - file.data()));
        section.virtualSize = read32(entry + 8);
        section.virtualAddress = read32(entry + 12);
        section.rawSize = read32(entry + 16);
        section.rawOffset = read32(entry + 20);
        section.characteristics = read32(entry + 36);
        if (section.virtualAddress + section.virtualSize > image.sizeOfImage) {
            return makeError(ErrorCode::kOutOfBounds,
                             "Section '" + section.name + "' extends past the declared image size.");
        }
        const size_t copyBytes = std::min<size_t>(section.rawSize, section.virtualSize);
        if (section.rawOffset + copyBytes > file.size()) {
            return makeError(ErrorCode::kTruncated,
                             "Section '" + section.name + "' raw data lies outside the file.");
        }
        if (copyBytes > 0) {
            std::memcpy(mapping.data() + section.virtualAddress, file.data() + section.rawOffset, copyBytes);
        }
        sections.push_back(std::move(section));
    }
    image.mappedBytes = mapping.size();

    // Base relocations: only HIGHLOW matters for PE32.
    const uint32_t relocRva = read32(optional + 96 + 5 * 8);
    const uint32_t relocSize = read32(optional + 96 + 5 * 8 + 4);
    if (delta != 0 && relocRva != 0 && relocSize != 0) {
        if (static_cast<size_t>(relocRva) + relocSize > mapping.size()) {
            return makeError(ErrorCode::kOutOfBounds, "The relocation table extends past the image.");
        }
        size_t cursor = relocRva;
        const size_t end = static_cast<size_t>(relocRva) + relocSize;
        while (cursor + 8 <= end) {
            const uint32_t pageRva = read32(mapping.data() + cursor);
            const uint32_t blockSize = read32(mapping.data() + cursor + 4);
            if (blockSize < 8 || cursor + blockSize > end) break;
            const size_t entryCount = (blockSize - 8) / 2;
            for (size_t index = 0; index < entryCount; ++index) {
                const uint16_t entry = read16(mapping.data() + cursor + 8 + index * 2);
                const uint32_t type = entry >> 12;
                const uint32_t offset = entry & 0x0FFF;
                if (type != kRelocHighLow) continue;  // Type 0 is padding; others are unsupported for PE32.
                const size_t target = static_cast<size_t>(pageRva) + offset;
                if (target + 4 > mapping.size()) {
                    return makeError(ErrorCode::kOutOfBounds, "A relocation points outside the image.");
                }
                write32(mapping.data() + target, read32(mapping.data() + target) + delta);
                ++image.relocatedCount;
            }
            cursor += blockSize;
        }
    } else if (delta != 0) {
        // The image cannot be placed away from its preferred base: refuse rather
        // than hand back an image whose absolute references are wrong.
        return makeError(ErrorCode::kUnsupported,
                         "The image has no base relocations, so it cannot be mapped at the requested base.");
    }

    // Import directory: one 20-byte descriptor per module, terminated by zeros.
    const uint32_t importRva = read32(optional + 96 + 1 * 8);
    if (importRva != 0) {
        size_t descriptor = importRva;
        while (descriptor + 20 <= mapping.size()) {
            const uint32_t originalFirstThunk = read32(mapping.data() + descriptor);
            const uint32_t nameRva = read32(mapping.data() + descriptor + 12);
            const uint32_t firstThunk = read32(mapping.data() + descriptor + 16);
            if (nameRva == 0 || firstThunk == 0) break;
            const std::string module = readCString(mapping, nameRva);
            const uint32_t lookupRva = originalFirstThunk != 0 ? originalFirstThunk : firstThunk;

            for (uint32_t slot = 0;; ++slot) {
                const size_t lookupAt = static_cast<size_t>(lookupRva) + slot * 4;
                const size_t thunkAt = static_cast<size_t>(firstThunk) + slot * 4;
                if (lookupAt + 4 > mapping.size() || thunkAt + 4 > mapping.size()) break;
                const uint32_t lookup = read32(mapping.data() + lookupAt);
                if (lookup == 0) break;

                ResolvedImport request;
                request.module = module;
                request.iatAddress = image.mappedBase + static_cast<uint32_t>(thunkAt);
                if ((lookup & 0x80000000u) != 0) {
                    request.ordinal = static_cast<uint16_t>(lookup & 0xFFFF);
                } else {
                    const size_t nameAt = static_cast<size_t>(lookup) + 2;  // Skip the hint word.
                    request.function = readCString(mapping, nameAt);
                }

                uint32_t address = 0;
                if (resolver) {
                    request.resolved = resolver(request.module, request.function, request.ordinal, &address);
                }
                if (request.resolved) {
                    request.address = address;
                    if (thunkAt + 4 <= mapping.size()) write32(mapping.data() + thunkAt, address);
                }
                image.imports.push_back(std::move(request));
            }
            descriptor += 20;
        }
    }

    image.entryPoint = image.mappedBase + image.entryPoint;
    image.mapped = std::move(mapping);
    image.ok = true;
    return image;
}

Expected<LoadedImage> loadPe32File(const std::string& path, const SymbolResolver& resolver,
                                   const LoadOptions& options) {
    std::ifstream stream(path, std::ios::binary);
    if (!stream) {
        return makeError(ErrorCode::kIoError, "The image could not be opened: " + path);
    }
    std::vector<uint8_t> data((std::istreambuf_iterator<char>(stream)), std::istreambuf_iterator<char>());
    if (data.empty()) {
        return makeError(ErrorCode::kIoError, "The image is empty: " + path);
    }
    return loadPe32Image(data, resolver, options);
}

}  // namespace arachnid::win32
