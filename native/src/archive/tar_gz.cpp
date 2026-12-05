// PROJECT ARACHNID - gzip and tar reading. See tar_gz.hpp for the contract.
#include "arachnid/archive/tar_gz.hpp"

#include <array>
#include <cstring>
#include <filesystem>
#include <fstream>

#include "arachnid/archive/deflate.hpp"
#include "arachnid/crypto/sha256.hpp"

namespace arachnid::archive {
namespace fs = std::filesystem;

namespace {

constexpr size_t kTarBlock = 512;
constexpr size_t kMaxGzipHeader = 1024;

bool readFile(const std::string& path, std::vector<uint8_t>& out, uint64_t maxBytes) {
    std::error_code ec;
    const auto size = fs::file_size(path, ec);
    if (ec || size > maxBytes) return false;
    std::ifstream stream(path, std::ios::binary);
    if (!stream) return false;
    out.resize(static_cast<size_t>(size));
    if (size > 0) stream.read(reinterpret_cast<char*>(out.data()), static_cast<std::streamsize>(size));
    return stream.good() || stream.eof();
}

uint64_t parseOctal(const uint8_t* field, size_t length) {
    uint64_t value = 0;
    size_t index = 0;
    while (index < length && (field[index] == ' ' || field[index] == '\0')) ++index;
    for (; index < length; ++index) {
        const uint8_t c = field[index];
        if (c == '\0' || c == ' ') break;
        if (c < '0' || c > '7') return UINT64_MAX;  // base-256 or garbage
        value = (value << 3) + static_cast<uint64_t>(c - '0');
    }
    return value;
}

std::string fieldString(const uint8_t* field, size_t length) {
    size_t actual = 0;
    while (actual < length && field[actual] != '\0') ++actual;
    return std::string(reinterpret_cast<const char*>(field), actual);
}

bool allZero(const uint8_t* block) {
    for (size_t index = 0; index < kTarBlock; ++index) {
        if (block[index] != 0) return false;
    }
    return true;
}

}  // namespace

uint32_t crc32(std::span<const uint8_t> data, uint32_t seed) {
    uint32_t crc = seed ^ 0xFFFFFFFFu;
    for (const uint8_t byte : data) {
        crc ^= byte;
        for (int bit = 0; bit < 8; ++bit) {
            const uint32_t mask = (crc & 1u) != 0 ? 0xEDB88320u : 0u;
            crc = (crc >> 1) ^ mask;
        }
    }
    return crc ^ 0xFFFFFFFFu;
}

Expected<std::vector<uint8_t>> gunzip(std::span<const uint8_t> input, GzipLimits limits) {
    if (input.size() < 18) {
        return makeError(ErrorCode::kBadMagic, "gzip stream is shorter than the minimum header and trailer.");
    }
    if (input[0] != 0x1F || input[1] != 0x8B) {
        return makeError(ErrorCode::kBadMagic, "Not a gzip stream: bad magic bytes.");
    }
    if (input[2] != 0x08) {
        return makeError(ErrorCode::kUnsupported, "Unsupported gzip compression method (only deflate is defined).");
    }
    const uint8_t flags = input[3];
    if ((flags & 0xE0) != 0) {
        return makeError(ErrorCode::kBadMagic, "gzip header sets reserved flags.");
    }

    size_t offset = 10;
    if ((flags & 0x04) != 0) {  // FEXTRA
        if (offset + 2 > input.size()) return makeError(ErrorCode::kTruncated, "gzip FEXTRA length is truncated.");
        const size_t extraLength = static_cast<size_t>(input[offset]) | (static_cast<size_t>(input[offset + 1]) << 8);
        offset += 2 + extraLength;
    }
    if ((flags & 0x08) != 0) {  // FNAME
        while (offset < input.size() && input[offset] != 0) ++offset;
        ++offset;
    }
    if ((flags & 0x10) != 0) {  // FCOMMENT
        while (offset < input.size() && input[offset] != 0) ++offset;
        ++offset;
    }
    if ((flags & 0x02) != 0) {  // FHCRC
        offset += 2;
    }
    if (offset >= input.size() || offset > kMaxGzipHeader) {
        return makeError(ErrorCode::kBadMagic, "gzip header is malformed or larger than the accepted limit.");
    }

    if (input.size() < 8) return makeError(ErrorCode::kTruncated, "gzip trailer is missing.");
    const size_t trailerAt = input.size() - 8;
    if (trailerAt <= offset) {
        return makeError(ErrorCode::kTruncated, "gzip stream contains no deflate payload.");
    }
    const uint32_t expectedCrc = static_cast<uint32_t>(input[trailerAt]) |
                                 (static_cast<uint32_t>(input[trailerAt + 1]) << 8) |
                                 (static_cast<uint32_t>(input[trailerAt + 2]) << 16) |
                                 (static_cast<uint32_t>(input[trailerAt + 3]) << 24);
    const uint32_t expectedSize = static_cast<uint32_t>(input[trailerAt + 4]) |
                                  (static_cast<uint32_t>(input[trailerAt + 5]) << 8) |
                                  (static_cast<uint32_t>(input[trailerAt + 6]) << 16) |
                                  (static_cast<uint32_t>(input[trailerAt + 7]) << 24);

    InflateLimits inflateLimits;
    inflateLimits.maxOutputBytes = limits.maxOutputBytes;
    auto inflated = inflateRaw(input.subspan(offset, trailerAt - offset), 0, inflateLimits);
    if (!inflated) return inflated.error();

    const auto& bytes = *inflated;
    if (static_cast<uint32_t>(bytes.size() & 0xFFFFFFFFu) != expectedSize || crc32(bytes) != expectedCrc) {
        return makeError(ErrorCode::kIntegrityFailure,
                         "gzip integrity check failed: the CRC-32 or the declared length does not match the payload.");
    }
    return bytes;
}

Expected<ExtractReport> extractTar(std::span<const uint8_t> tar, const std::string& destination,
                                   ExtractLimits limits, bool overwrite) {
    ExtractReport report;
    report.destination = destination;

    std::error_code ec;
    fs::create_directories(destination, ec);
    if (!fs::is_directory(destination)) {
        return makeError(ErrorCode::kIoError, "The extraction destination could not be created: " + destination);
    }

    std::string pendingLongName;
    size_t offset = 0;
    size_t entries = 0;
    uint64_t totalBytes = 0;

    while (offset + kTarBlock <= tar.size()) {
        const uint8_t* header = tar.data() + offset;
        if (allZero(header)) break;  // end-of-archive marker

        ++entries;
        if (entries > limits.maxEntries) {
            return makeError(ErrorCode::kLimitExceeded, "Archive contains more entries than the configured limit.");
        }

        char typeflag = static_cast<char>(header[156]);
        uint64_t size = parseOctal(header + 124, 12);
        if (size == UINT64_MAX) {
            return makeError(ErrorCode::kUnsupported, "Tar entry uses a base-256 size field, which is not supported.");
        }
        const size_t dataOffset = offset + kTarBlock;
        if (size > tar.size() || dataOffset + size > tar.size()) {
            return makeError(ErrorCode::kTruncated, "Tar entry declares more data than the archive contains.");
        }
        const auto payload = tar.subspan(dataOffset, static_cast<size_t>(size));
        const size_t padded = dataOffset + static_cast<size_t>((size + kTarBlock - 1) / kTarBlock * kTarBlock);
        offset = padded;

        if (typeflag == 'L') {  // GNU long name: payload carries the next entry's name
            pendingLongName = std::string(reinterpret_cast<const char*>(payload.data()), payload.size());
            while (!pendingLongName.empty() && pendingLongName.back() == '\0') pendingLongName.pop_back();
            continue;
        }
        if (typeflag == 'x' || typeflag == 'g') {
            return makeError(ErrorCode::kUnsupported,
                             "Archive uses PAX extended headers, which this extractor does not accept.");
        }

        std::string rawPath = fieldString(header, 100);
        const std::string prefix = fieldString(header + 345, 155);
        if (!pendingLongName.empty()) {
            rawPath = pendingLongName;
            pendingLongName.clear();
        } else if (!prefix.empty()) {
            rawPath = prefix + "/" + rawPath;
        }

        if (typeflag == '2' || typeflag == '1') {
            report.skipped.push_back({rawPath, "Links are not extracted."});
            continue;
        }
        if (typeflag != '0' && typeflag != '\0' && typeflag != '5') {
            report.skipped.push_back({rawPath, "Unsupported tar entry type."});
            continue;
        }

        const bool isDirectory = typeflag == '5';
        auto sanitizedPath = sanitizeArchivePath(rawPath, limits.maxPathLength, limits.maxPathComponents);
        if (!sanitizedPath) {
            report.ok = false;
            report.errorCode = sanitizedPath.error().code;
            report.errorDetail = sanitizedPath.error().detail;
            return report;
        }
        const std::string relative = *sanitizedPath;
        const fs::path target = fs::path(destination) / fs::path(relative);

        if (isDirectory) {
            fs::create_directories(target, ec);
            continue;
        }
        if (size > limits.maxEntryBytes) {
            report.skipped.push_back({rawPath, "Entry exceeds the per-file size limit."});
            continue;
        }
        if (totalBytes + size > limits.maxTotalBytes) {
            return makeError(ErrorCode::kLimitExceeded, "Archive exceeds the total extraction budget.");
        }
        if (!overwrite && fs::exists(target)) {
            report.skipped.push_back({rawPath, "A file already exists at this path."});
            continue;
        }

        fs::create_directories(target.parent_path(), ec);
        const fs::path temporary = target.string() + ".arachnid-part";
        {
            std::ofstream stream(temporary, std::ios::binary | std::ios::trunc);
            if (!stream) {
                return makeError(ErrorCode::kIoError, "Could not write " + relative);
            }
            if (!payload.empty()) {
                stream.write(reinterpret_cast<const char*>(payload.data()),
                             static_cast<std::streamsize>(payload.size()));
            }
            if (!stream) {
                fs::remove(temporary, ec);
                return makeError(ErrorCode::kIoError, "Write failed for " + relative);
            }
        }
        fs::rename(temporary, target, ec);
        if (ec) {
            fs::remove(temporary, ec);
            return makeError(ErrorCode::kIoError, "Could not move " + relative + " into place.");
        }

        ExtractedFile file;
        file.relativePath = relative;
        file.size = size;
        file.sha256 = crypto::sha256Hex(payload);
        report.files.push_back(file);
        totalBytes += size;
    }

    report.ok = true;
    report.totalBytes = totalBytes;
    return report;
}

Expected<ExtractReport> extractTarGz(const std::string& archivePath, const std::string& destination,
                                     ExtractLimits limits, bool overwrite) {
    std::vector<uint8_t> compressed;
    if (!readFile(archivePath, compressed, limits.maxTotalBytes / 2 + (64ull * 1024 * 1024))) {
        return makeError(ErrorCode::kIoError, "The archive could not be read, or it exceeds the size limit.");
    }
    GzipLimits gzipLimits;
    gzipLimits.maxOutputBytes = static_cast<size_t>(limits.maxTotalBytes);
    auto inflated = gunzip(compressed, gzipLimits);
    if (!inflated) return inflated.error();
    return extractTar(*inflated, destination, limits, overwrite);
}

}  // namespace arachnid::archive
