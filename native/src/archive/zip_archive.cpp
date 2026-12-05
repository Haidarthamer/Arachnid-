#include "arachnid/archive/zip_archive.hpp"

#include <array>
#include <cstring>

#include "arachnid/archive/deflate.hpp"

namespace arachnid::archive {
namespace {

constexpr uint32_t kEocdSignature = 0x06054b50;
constexpr uint32_t kZip64EocdSignature = 0x06064b50;
constexpr uint32_t kZip64LocatorSignature = 0x07064b50;
constexpr uint32_t kCentralHeaderSignature = 0x02014b50;
constexpr uint32_t kLocalHeaderSignature = 0x04034b50;
constexpr size_t kEocdSize = 22;
constexpr size_t kCentralHeaderSize = 46;
constexpr size_t kLocalHeaderSize = 30;
constexpr size_t kMaxComment = 65535;

uint16_t read16(const std::vector<uint8_t>& data, size_t offset) {
    return static_cast<uint16_t>(data[offset] | (data[offset + 1] << 8));
}

uint32_t read32(const std::vector<uint8_t>& data, size_t offset) {
    return static_cast<uint32_t>(data[offset]) | (static_cast<uint32_t>(data[offset + 1]) << 8) |
           (static_cast<uint32_t>(data[offset + 2]) << 16) | (static_cast<uint32_t>(data[offset + 3]) << 24);
}

uint64_t read64(const std::vector<uint8_t>& data, size_t offset) {
    uint64_t value = 0;
    for (int i = 0; i < 8; ++i) value |= static_cast<uint64_t>(data[offset + static_cast<size_t>(i)]) << (i * 8);
    return value;
}

bool readAt(std::ifstream& stream, uint64_t offset, size_t length, std::vector<uint8_t>& out) {
    out.assign(length, 0);
    stream.clear();
    stream.seekg(static_cast<std::streamoff>(offset), std::ios::beg);
    if (!stream) return false;
    if (length == 0) return true;
    stream.read(reinterpret_cast<char*>(out.data()), static_cast<std::streamsize>(length));
    return stream.gcount() == static_cast<std::streamsize>(length);
}

}  // namespace

uint32_t crc32(std::span<const uint8_t> data) {
    static std::array<uint32_t, 256> table{};
    static bool initialised = false;
    if (!initialised) {
        for (uint32_t i = 0; i < 256; ++i) {
            uint32_t value = i;
            for (int bit = 0; bit < 8; ++bit) {
                value = (value & 1u) ? (0xEDB88320u ^ (value >> 1)) : (value >> 1);
            }
            table[i] = value;
        }
        initialised = true;
    }
    uint32_t crc = 0xFFFFFFFFu;
    for (const uint8_t byte : data) crc = table[(crc ^ byte) & 0xFFu] ^ (crc >> 8);
    return crc ^ 0xFFFFFFFFu;
}

Expected<ZipArchive> ZipArchive::open(const std::string& path, ZipLimits limits) {
    ZipArchive archive;
    archive.path_ = path;
    archive.stream_.open(path, std::ios::binary);
    if (!archive.stream_) return makeError(ErrorCode::kIoError, "Cannot open archive: " + path);
    archive.stream_.seekg(0, std::ios::end);
    const std::streamoff size = archive.stream_.tellg();
    if (size <= 0) return makeError(ErrorCode::kIoError, "Archive is empty or unreadable: " + path);
    const uint64_t fileSize = static_cast<uint64_t>(size);
    if (fileSize > limits.maxArchiveBytes) {
        return makeError(ErrorCode::kLimitExceeded, "Archive exceeds the configured byte limit.");
    }

    // Locate the end-of-central-directory record.
    const uint64_t tailLength = std::min<uint64_t>(fileSize, kEocdSize + kMaxComment);
    std::vector<uint8_t> tail;
    if (!readAt(archive.stream_, fileSize - tailLength, static_cast<size_t>(tailLength), tail)) {
        return makeError(ErrorCode::kIoError, "Cannot read the end of the archive.");
    }
    int64_t eocdIndex = -1;
    for (int64_t i = static_cast<int64_t>(tail.size()) - static_cast<int64_t>(kEocdSize); i >= 0; --i) {
        if (read32(tail, static_cast<size_t>(i)) == kEocdSignature) {
            eocdIndex = i;
            break;
        }
    }
    if (eocdIndex < 0) {
        return makeError(ErrorCode::kBadMagic, "No ZIP end-of-central-directory record found.");
    }
    const uint64_t eocdOffset = fileSize - tailLength + static_cast<uint64_t>(eocdIndex);
    const size_t e = static_cast<size_t>(eocdIndex);
    uint64_t entryCount = read16(tail, e + 10);
    uint64_t centralSize = read32(tail, e + 12);
    uint64_t centralOffset = read32(tail, e + 16);

    // ZIP64: when any classic field is saturated, read the ZIP64 record.
    if (entryCount == 0xFFFF || centralSize == 0xFFFFFFFFull || centralOffset == 0xFFFFFFFFull) {
        if (eocdOffset < 20) return makeError(ErrorCode::kTruncated, "ZIP64 locator is missing.");
        std::vector<uint8_t> locator;
        if (!readAt(archive.stream_, eocdOffset - 20, 20, locator) || read32(locator, 0) != kZip64LocatorSignature) {
            return makeError(ErrorCode::kUnsupported, "ZIP64 archive is missing its locator record.");
        }
        const uint64_t zip64Offset = read64(locator, 8);
        std::vector<uint8_t> record;
        if (!readAt(archive.stream_, zip64Offset, 56, record) || read32(record, 0) != kZip64EocdSignature) {
            return makeError(ErrorCode::kUnsupported, "ZIP64 end-of-central-directory record is invalid.");
        }
        entryCount = read64(record, 32);
        centralSize = read64(record, 40);
        centralOffset = read64(record, 48);
    }

    if (entryCount > limits.maxEntries) {
        return makeError(ErrorCode::kLimitExceeded, "Archive declares more entries than the configured limit.");
    }
    if (centralOffset > fileSize || centralSize > fileSize - centralOffset) {
        return makeError(ErrorCode::kTruncated, "Central directory lies outside the archive.");
    }
    std::vector<uint8_t> central;
    if (!readAt(archive.stream_, centralOffset, static_cast<size_t>(centralSize), central)) {
        return makeError(ErrorCode::kIoError, "Cannot read the ZIP central directory.");
    }

    size_t cursor = 0;
    archive.entries_.reserve(static_cast<size_t>(entryCount));
    for (uint64_t i = 0; i < entryCount; ++i) {
        if (cursor + kCentralHeaderSize > central.size()) {
            return makeError(ErrorCode::kTruncated, "Central directory entry is truncated.");
        }
        if (read32(central, cursor) != kCentralHeaderSignature) {
            return makeError(ErrorCode::kBadMagic, "Central directory entry has a bad signature.");
        }
        const uint16_t nameLength = read16(central, cursor + 28);
        const uint16_t extraLength = read16(central, cursor + 30);
        const uint16_t commentLength = read16(central, cursor + 32);
        const size_t entryEnd = cursor + kCentralHeaderSize + nameLength + extraLength + commentLength;
        if (entryEnd > central.size()) {
            return makeError(ErrorCode::kTruncated, "Central directory entry name or extra field is truncated.");
        }

        ZipEntry entry;
        entry.flags = read16(central, cursor + 8);
        entry.method = read16(central, cursor + 10);
        entry.crc32 = read32(central, cursor + 16);
        entry.compressedSize = read32(central, cursor + 20);
        entry.uncompressedSize = read32(central, cursor + 24);
        entry.localHeaderOffset = read32(central, cursor + 42);
        const uint32_t externalAttributes = read32(central, cursor + 38);
        entry.unixMode = static_cast<uint32_t>(externalAttributes >> 16);
        entry.isSymlink = (entry.unixMode & 0xF000u) == 0xA000u;
        entry.utf8Name = (entry.flags & 0x0800) != 0;
        entry.rawPath.assign(reinterpret_cast<const char*>(central.data() + cursor + kCentralHeaderSize), nameLength);

        // ZIP64 extended information extra field (0x0001).
        size_t extraCursor = cursor + kCentralHeaderSize + nameLength;
        const size_t extraEnd = extraCursor + extraLength;
        while (extraCursor + 4 <= extraEnd) {
            const uint16_t headerId = read16(central, extraCursor);
            const uint16_t dataSize = read16(central, extraCursor + 2);
            if (extraCursor + 4 + dataSize > extraEnd) break;
            if (headerId == 0x0001) {
                size_t fieldCursor = extraCursor + 4;
                auto take64 = [&](uint64_t& target, uint64_t current, uint64_t sentinel) {
                    if (current == sentinel && fieldCursor + 8 <= extraCursor + 4 + dataSize) {
                        target = read64(central, fieldCursor);
                        fieldCursor += 8;
                    }
                };
                take64(entry.uncompressedSize, entry.uncompressedSize, 0xFFFFFFFFull);
                take64(entry.compressedSize, entry.compressedSize, 0xFFFFFFFFull);
                take64(entry.localHeaderOffset, entry.localHeaderOffset, 0xFFFFFFFFull);
            }
            extraCursor += 4 + dataSize;
        }

        entry.isDirectory = !entry.rawPath.empty() && entry.rawPath.back() == '/';
        if ((entry.flags & 0x0001) != 0) {
            return makeError(ErrorCode::kUnsupported, "Encrypted ZIP entries are not supported: " + entry.rawPath);
        }
        if (entry.method != 0 && entry.method != 8) {
            return makeError(ErrorCode::kUnsupported,
                             "Unsupported ZIP compression method " + std::to_string(entry.method) + " for " +
                                 entry.rawPath);
        }
        if (!entry.isDirectory && entry.uncompressedSize > limits.maxEntryUncompressedBytes) {
            return makeError(ErrorCode::kLimitExceeded, "ZIP entry exceeds the per-entry size limit: " + entry.rawPath);
        }
        archive.entries_.push_back(std::move(entry));
        cursor = entryEnd;
    }
    if (archive.entries_.empty()) {
        return makeError(ErrorCode::kInvalidArgument, "Archive contains no entries.");
    }
    return archive;
}

Expected<std::vector<uint8_t>> ZipArchive::readEntry(const ZipEntry& entry, uint64_t maxBytes) const {
    std::vector<uint8_t> localHeader;
    if (!readAt(stream_, entry.localHeaderOffset, kLocalHeaderSize, localHeader)) {
        return makeError(ErrorCode::kTruncated, "Local file header is truncated: " + entry.rawPath);
    }
    if (read32(localHeader, 0) != kLocalHeaderSignature) {
        return makeError(ErrorCode::kBadMagic, "Local file header has a bad signature: " + entry.rawPath);
    }
    const uint16_t nameLength = read16(localHeader, 26);
    const uint16_t extraLength = read16(localHeader, 28);
    const uint64_t dataOffset = entry.localHeaderOffset + kLocalHeaderSize + nameLength + extraLength;
    const uint64_t archiveSize = [&] {
        stream_.clear();
        stream_.seekg(0, std::ios::end);
        return static_cast<uint64_t>(stream_.tellg());
    }();
    if (dataOffset > archiveSize || entry.compressedSize > archiveSize - dataOffset) {
        return makeError(ErrorCode::kTruncated, "Entry data lies outside the archive: " + entry.rawPath);
    }
    if (entry.uncompressedSize > maxBytes) {
        return makeError(ErrorCode::kLimitExceeded, "Entry exceeds the per-entry read limit: " + entry.rawPath);
    }
    std::vector<uint8_t> compressed;
    if (!readAt(stream_, dataOffset, static_cast<size_t>(entry.compressedSize), compressed)) {
        return makeError(ErrorCode::kIoError, "Cannot read entry data: " + entry.rawPath);
    }

    std::vector<uint8_t> output;
    if (entry.method == 0) {
        if (compressed.size() != entry.uncompressedSize) {
            return makeError(ErrorCode::kIntegrityFailure, "Stored entry size mismatch: " + entry.rawPath);
        }
        output = std::move(compressed);
    } else {
        InflateLimits limits;
        limits.maxOutputBytes = static_cast<size_t>(std::min<uint64_t>(maxBytes, entry.uncompressedSize + 1));
        auto inflated = inflateRaw(compressed, static_cast<size_t>(entry.uncompressedSize), limits);
        if (!inflated) return inflated.error();
        output = std::move(*inflated);
    }
    const uint32_t actualCrc = crc32(output);
    if (actualCrc != entry.crc32) {
        return makeError(ErrorCode::kIntegrityFailure,
                         "CRC-32 mismatch for " + entry.rawPath + " (expected " + std::to_string(entry.crc32) +
                             ", got " + std::to_string(actualCrc) + ").");
    }
    return output;
}

}  // namespace arachnid::archive
