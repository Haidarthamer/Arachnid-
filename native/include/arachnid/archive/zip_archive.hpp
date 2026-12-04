// PROJECT ARACHNID - bounded ZIP reader (stored + DEFLATE entries).
//
// Supports the classic ZIP central directory and ZIP64 end-of-central-directory
// records. Encrypted entries, unicode path extra fields, and multi-disk
// archives are rejected with explicit errors instead of being guessed at.
#pragma once

#include <cstdint>
#include <fstream>
#include <span>
#include <string>
#include <vector>

#include "arachnid/common/status.hpp"

namespace arachnid::archive {

struct ZipLimits {
    size_t maxEntries = 200000;
    uint64_t maxArchiveBytes = 8ull * 1024 * 1024 * 1024;
    uint64_t maxEntryUncompressedBytes = 4ull * 1024 * 1024 * 1024;
};

struct ZipEntry {
    std::string rawPath;        // Exactly as stored in the archive.
    uint64_t compressedSize = 0;
    uint64_t uncompressedSize = 0;
    uint32_t crc32 = 0;
    uint16_t method = 0;        // 0 = stored, 8 = deflate.
    uint16_t flags = 0;
    uint64_t localHeaderOffset = 0;
    bool isDirectory = false;
    bool isSymlink = false;     // Detected via the high 16 bits of the external attributes.
    uint32_t unixMode = 0;
    bool utf8Name = false;
};

class ZipArchive {
  public:
    ZipArchive() = default;
    ZipArchive(ZipArchive&&) noexcept = default;
    ZipArchive& operator=(ZipArchive&&) noexcept = default;
    ZipArchive(const ZipArchive&) = delete;
    ZipArchive& operator=(const ZipArchive&) = delete;

    static Expected<ZipArchive> open(const std::string& path, ZipLimits limits = {});

    [[nodiscard]] const std::vector<ZipEntry>& entries() const { return entries_; }
    [[nodiscard]] const std::string& path() const { return path_; }

    // Reads and decompresses one entry. The declared size and CRC-32 are both
    // verified; a mismatch is reported as an integrity failure.
    Expected<std::vector<uint8_t>> readEntry(const ZipEntry& entry, uint64_t maxBytes) const;

  private:
    std::string path_;
    mutable std::ifstream stream_;
    std::vector<ZipEntry> entries_;
};

// CRC-32 (IEEE 802.3, polynomial 0xEDB88320) used by ZIP.
uint32_t crc32(std::span<const uint8_t> data);

}  // namespace arachnid::archive
