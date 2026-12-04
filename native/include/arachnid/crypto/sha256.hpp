// PROJECT ARACHNID - SHA-256 (FIPS 180-4) implemented from the specification.
#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <span>
#include <string>
#include <string_view>

namespace arachnid::crypto {

class Sha256 {
  public:
    Sha256() { reset(); }
    void reset();
    void update(std::span<const uint8_t> data);
    void update(std::string_view data);
    [[nodiscard]] std::array<uint8_t, 32> finish();

  private:
    void processBlock(const uint8_t* block);
    std::array<uint32_t, 8> state_{};
    std::array<uint8_t, 64> buffer_{};
    size_t buffered_ = 0;
    uint64_t totalBytes_ = 0;
};

[[nodiscard]] std::array<uint8_t, 32> sha256(std::span<const uint8_t> data);
[[nodiscard]] std::string toHex(std::span<const uint8_t> bytes);
[[nodiscard]] std::string sha256Hex(std::span<const uint8_t> data);
// Lowercase hexadecimal digest of a file read in bounded chunks.
// Returns an empty string when the file cannot be opened.
[[nodiscard]] std::string sha256FileHex(const std::string& path);

}  // namespace arachnid::crypto
