// PROJECT ARACHNID - safe archive extraction policy and implementation.
//
// Every entry path is validated before any bytes are written:
//   * absolute paths, drive letters, UNC prefixes, and parent traversal fail
//   * Windows reserved device names fail
//   * symbolic links and hard links are refused
//   * per-entry, total-size, entry-count, and compression-ratio budgets apply
// Files are written to a temporary name inside the destination and renamed into
// place, so an interrupted extraction never leaves a half-written file that
// looks complete. Existing files are never overwritten unless explicitly asked.
#pragma once

#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

#include "arachnid/common/status.hpp"

namespace arachnid::archive {

struct ExtractLimits {
    size_t maxEntries = 50000;
    uint64_t maxTotalBytes = 16ull * 1024 * 1024 * 1024;
    uint64_t maxEntryBytes = 4ull * 1024 * 1024 * 1024;
    uint64_t maxCompressionRatio = 200;  // uncompressed / compressed, per entry
    size_t maxPathLength = 512;
    size_t maxPathComponents = 32;
    bool allowSymlinks = false;
};

struct ExtractedFile {
    std::string relativePath;
    uint64_t size = 0;
    std::string sha256;
};

struct SkippedEntry {
    std::string rawPath;
    std::string reason;
};

struct ExtractReport {
    bool ok = false;
    ErrorCode errorCode = ErrorCode::kOk;
    std::string errorDetail;
    std::string destination;
    std::vector<ExtractedFile> files;
    std::vector<SkippedEntry> skipped;
    uint64_t totalBytes = 0;

    [[nodiscard]] std::string toJson() const;
};

// Validates and normalises a single archive member path.
// On success the returned path uses '/' separators, contains no empty or ".."
// components, and is relative to the extraction root.
Expected<std::string> sanitizeArchivePath(std::string_view rawPath, size_t maxLength = 512,
                                         size_t maxComponents = 32);

bool isWindowsReservedName(std::string_view component);

// Extracts a ZIP archive into destinationDir, which is created if necessary.
// Nothing is extracted when any policy check fails before the first write.
Expected<ExtractReport> extractZip(const std::string& archivePath, const std::string& destinationDir,
                                   ExtractLimits limits = {}, bool overwriteExisting = false);

}  // namespace arachnid::archive
