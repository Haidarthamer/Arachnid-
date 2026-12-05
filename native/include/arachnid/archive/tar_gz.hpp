// PROJECT ARACHNID - gzip (RFC 1952) and tar (POSIX ustar) reading.
//
// Written from the specifications. No zlib, no libarchive: the repository hosts
// no compression library and the NDK build must stay dependency free.
//
// The reader exists because upstream release artifacts (for example DXVK's
// dxvk-<version>.tar.gz) are tar.gz, while the existing extractor only reads
// ZIP. Every extraction goes through the same path policy as the ZIP path
// (sanitizeArchivePath), so traversal, absolute paths, reserved device names and
// oversized entries are refused identically.
#pragma once

#include <cstdint>
#include <span>
#include <string>
#include <vector>

#include "arachnid/archive/safe_extract.hpp"
#include "arachnid/common/status.hpp"

namespace arachnid::archive {

struct GzipLimits {
    size_t maxOutputBytes = 1024ull * 1024 * 1024;  // 1 GiB decompressed
};

/// CRC-32 (IEEE 802.3), used to validate the gzip trailer.
uint32_t crc32(std::span<const uint8_t> data, uint32_t seed = 0);

/// Decompresses a single-member gzip stream and verifies its CRC-32 and ISIZE.
/// A mismatch is an error: a truncated or corrupted artifact must never be
/// treated as extracted.
Expected<std::vector<uint8_t>> gunzip(std::span<const uint8_t> input, GzipLimits limits = {});

/// Extracts a tar archive contained in a gzip stream.
///
/// Supported: POSIX ustar headers and GNU long-name ('L') entries.
/// Refused with a stated reason: PAX extended headers ('x'/'g'), base-256 sizes,
/// symbolic and hard links, and any entry whose path fails the archive policy.
Expected<ExtractReport> extractTarGz(const std::string& archivePath, const std::string& destination,
                                     ExtractLimits limits = {}, bool overwrite = false);

/// Extracts a tar archive already held in memory (used by tests and by the
/// gzip path above).
Expected<ExtractReport> extractTar(std::span<const uint8_t> tar, const std::string& destination,
                                   ExtractLimits limits = {}, bool overwrite = false);

}  // namespace arachnid::archive
