// PROJECT ARACHNID - raw DEFLATE (RFC 1951) decoder.
//
// Independent implementation written from the specification; no zlib source is
// used. The decoder is strictly bounded: it never writes past the requested
// output size and never reads past the input buffer.
#pragma once

#include <cstdint>
#include <span>
#include <vector>

#include "arachnid/common/status.hpp"

namespace arachnid::archive {

struct InflateLimits {
    size_t maxOutputBytes = 256ull * 1024 * 1024;
};

// Decompresses a raw DEFLATE stream (no zlib/gzip wrapper).
// expectedSize is used as the initial allocation hint and as a hard equality
// check when non-zero: a mismatch is reported so truncated archives cannot be
// silently accepted.
Expected<std::vector<uint8_t>> inflateRaw(std::span<const uint8_t> input, size_t expectedSize,
                                         InflateLimits limits = {});

}  // namespace arachnid::archive
