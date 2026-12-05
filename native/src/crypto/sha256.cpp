#include "arachnid/crypto/sha256.hpp"

#include <cstdio>
#include <fstream>
#include <vector>

namespace arachnid::crypto {
namespace {

constexpr std::array<uint32_t, 64> kK = {
    0x428a2f98u, 0x71374491u, 0xb5c0fbcfu, 0xe9b5dba5u, 0x3956c25bu, 0x59f111f1u, 0x923f82a4u, 0xab1c5ed5u,
    0xd807aa98u, 0x12835b01u, 0x243185beu, 0x550c7dc3u, 0x72be5d74u, 0x80deb1feu, 0x9bdc06a7u, 0xc19bf174u,
    0xe49b69c1u, 0xefbe4786u, 0x0fc19dc6u, 0x240ca1ccu, 0x2de92c6fu, 0x4a7484aau, 0x5cb0a9dcu, 0x76f988dau,
    0x983e5152u, 0xa831c66du, 0xb00327c8u, 0xbf597fc7u, 0xc6e00bf3u, 0xd5a79147u, 0x06ca6351u, 0x14292967u,
    0x27b70a85u, 0x2e1b2138u, 0x4d2c6dfcu, 0x53380d13u, 0x650a7354u, 0x766a0abbu, 0x81c2c92eu, 0x92722c85u,
    0xa2bfe8a1u, 0xa81a664bu, 0xc24b8b70u, 0xc76c51a3u, 0xd192e819u, 0xd6990624u, 0xf40e3585u, 0x106aa070u,
    0x19a4c116u, 0x1e376c08u, 0x2748774cu, 0x34b0bcb5u, 0x391c0cb3u, 0x4ed8aa4au, 0x5b9cca4fu, 0x682e6ff3u,
    0x748f82eeu, 0x78a5636fu, 0x84c87814u, 0x8cc70208u, 0x90befffau, 0xa4506cebu, 0xbef9a3f7u, 0xc67178f2u};

inline uint32_t rotr(uint32_t value, int bits) {
    return (value >> bits) | (value << (32 - bits));
}

inline uint32_t loadBigEndian(const uint8_t* p) {
    return (static_cast<uint32_t>(p[0]) << 24) | (static_cast<uint32_t>(p[1]) << 16) |
           (static_cast<uint32_t>(p[2]) << 8) | static_cast<uint32_t>(p[3]);
}

inline void storeBigEndian(uint8_t* p, uint32_t value) {
    p[0] = static_cast<uint8_t>(value >> 24);
    p[1] = static_cast<uint8_t>(value >> 16);
    p[2] = static_cast<uint8_t>(value >> 8);
    p[3] = static_cast<uint8_t>(value);
}

}  // namespace

void Sha256::reset() {
    state_ = {0x6a09e667u, 0xbb67ae85u, 0x3c6ef372u, 0xa54ff53au,
              0x510e527fu, 0x9b05688cu, 0x1f83d9abu, 0x5be0cd19u};
    buffer_.fill(0);
    buffered_ = 0;
    totalBytes_ = 0;
}

void Sha256::update(std::string_view data) {
    update(std::span<const uint8_t>(reinterpret_cast<const uint8_t*>(data.data()), data.size()));
}

void Sha256::update(std::span<const uint8_t> data) {
    totalBytes_ += data.size();
    size_t offset = 0;
    if (buffered_ > 0) {
        const size_t need = 64 - buffered_;
        const size_t take = need < data.size() ? need : data.size();
        for (size_t i = 0; i < take; ++i) buffer_[buffered_ + i] = data[i];
        buffered_ += take;
        offset += take;
        if (buffered_ == 64) {
            processBlock(buffer_.data());
            buffered_ = 0;
        }
    }
    while (data.size() - offset >= 64) {
        processBlock(data.data() + offset);
        offset += 64;
    }
    while (offset < data.size()) {
        buffer_[buffered_++] = data[offset++];
    }
}

void Sha256::processBlock(const uint8_t* block) {
    std::array<uint32_t, 64> w{};
    for (int i = 0; i < 16; ++i) w[static_cast<size_t>(i)] = loadBigEndian(block + i * 4);
    for (int i = 16; i < 64; ++i) {
        const uint32_t s0 = rotr(w[static_cast<size_t>(i) - 15], 7) ^ rotr(w[static_cast<size_t>(i) - 15], 18) ^
                            (w[static_cast<size_t>(i) - 15] >> 3);
        const uint32_t s1 = rotr(w[static_cast<size_t>(i) - 2], 17) ^ rotr(w[static_cast<size_t>(i) - 2], 19) ^
                            (w[static_cast<size_t>(i) - 2] >> 10);
        w[static_cast<size_t>(i)] = w[static_cast<size_t>(i) - 16] + s0 + w[static_cast<size_t>(i) - 7] + s1;
    }

    uint32_t a = state_[0], b = state_[1], c = state_[2], d = state_[3];
    uint32_t e = state_[4], f = state_[5], g = state_[6], h = state_[7];

    for (int i = 0; i < 64; ++i) {
        const uint32_t s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
        const uint32_t ch = (e & f) ^ ((~e) & g);
        const uint32_t temp1 = h + s1 + ch + kK[static_cast<size_t>(i)] + w[static_cast<size_t>(i)];
        const uint32_t s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
        const uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
        const uint32_t temp2 = s0 + maj;
        h = g;
        g = f;
        f = e;
        e = d + temp1;
        d = c;
        c = b;
        b = a;
        a = temp1 + temp2;
    }

    state_[0] += a;
    state_[1] += b;
    state_[2] += c;
    state_[3] += d;
    state_[4] += e;
    state_[5] += f;
    state_[6] += g;
    state_[7] += h;
}

std::array<uint8_t, 32> Sha256::finish() {
    const uint64_t bitLength = totalBytes_ * 8u;
    const uint8_t pad = 0x80;
    update(std::span<const uint8_t>(&pad, 1));
    const uint8_t zero = 0x00;
    while (buffered_ != 56) {
        update(std::span<const uint8_t>(&zero, 1));
    }
    uint8_t lengthBytes[8];
    for (int i = 0; i < 8; ++i) {
        lengthBytes[i] = static_cast<uint8_t>((bitLength >> (56 - i * 8)) & 0xffu);
    }
    update(std::span<const uint8_t>(lengthBytes, 8));

    std::array<uint8_t, 32> digest{};
    for (size_t i = 0; i < 8; ++i) storeBigEndian(digest.data() + i * 4, state_[i]);
    return digest;
}

std::array<uint8_t, 32> sha256(std::span<const uint8_t> data) {
    Sha256 hasher;
    hasher.update(data);
    return hasher.finish();
}

std::string toHex(std::span<const uint8_t> bytes) {
    static const char* kDigits = "0123456789abcdef";
    std::string out;
    out.reserve(bytes.size() * 2);
    for (uint8_t byte : bytes) {
        out.push_back(kDigits[byte >> 4]);
        out.push_back(kDigits[byte & 0x0f]);
    }
    return out;
}

std::string sha256Hex(std::span<const uint8_t> data) { return toHex(sha256(data)); }

std::string sha256FileHex(const std::string& path) {
    std::ifstream stream(path, std::ios::binary);
    if (!stream) return {};
    Sha256 hasher;
    std::vector<uint8_t> buffer(64 * 1024);
    while (stream) {
        stream.read(reinterpret_cast<char*>(buffer.data()), static_cast<std::streamsize>(buffer.size()));
        const std::streamsize read = stream.gcount();
        if (read <= 0) break;
        hasher.update(std::span<const uint8_t>(buffer.data(), static_cast<size_t>(read)));
    }
    if (!stream.eof()) return {};
    return toHex(hasher.finish());
}

}  // namespace arachnid::crypto
