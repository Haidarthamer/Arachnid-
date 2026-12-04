#include "arachnid/archive/deflate.hpp"

#include <algorithm>
#include <array>
#include <cstring>

namespace arachnid::archive {
namespace {

constexpr int kMaxBits = 15;
constexpr int kMaxLitLenSymbols = 288;
constexpr int kMaxDistSymbols = 32;
constexpr int kCodeLengthSymbols = 19;

constexpr std::array<int, 29> kLengthBase = {3,  4,  5,  6,  7,  8,  9,  10, 11,  13,  15,  17,  19,  23, 27,
                                             31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258};
constexpr std::array<int, 29> kLengthExtra = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2,
                                              2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0};
constexpr std::array<int, 30> kDistBase = {1,    2,    3,    4,    5,    7,     9,     13,    17,   25,
                                           33,   49,   65,   97,   129,  193,   257,   385,   513,  769,
                                           1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577};
constexpr std::array<int, 30> kDistExtra = {0, 0, 0, 0, 1, 1, 2, 2,  3,  3,  4,  4,  5,  5,  6,
                                            6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13};
constexpr std::array<int, kCodeLengthSymbols> kCodeLengthOrder = {16, 17, 18, 0, 8,  7, 9,  6, 10, 5,
                                                                  11, 4,  12, 3, 13, 2, 14, 1, 15};

class BitReader {
  public:
    BitReader(std::span<const uint8_t> data) : data_(data) {}

    // Returns -1 when the stream ends inside the requested field.
    int readBits(int count) {
        if (count == 0) return 0;
        while (bitCount_ < count) {
            if (pos_ >= data_.size()) return -1;
            buffer_ |= static_cast<uint64_t>(data_[pos_++]) << bitCount_;
            bitCount_ += 8;
        }
        const uint64_t mask = (count == 64) ? ~0ull : ((1ull << count) - 1ull);
        const int value = static_cast<int>(buffer_ & mask);
        buffer_ >>= count;
        bitCount_ -= count;
        return value;
    }

    void alignToByte() {
        const int drop = bitCount_ % 8;
        buffer_ >>= drop;
        bitCount_ -= drop;
    }

    // Byte position of the next unread byte, only valid while byte aligned.
    [[nodiscard]] size_t bytePosition() const { return pos_ - static_cast<size_t>(bitCount_ / 8); }

    void skipToByte(size_t absolutePosition) {
        // Discard any buffered bits, then jump forward.
        buffer_ = 0;
        bitCount_ = 0;
        pos_ = absolutePosition;
    }

    [[nodiscard]] size_t size() const { return data_.size(); }

  private:
    std::span<const uint8_t> data_;
    size_t pos_ = 0;
    uint64_t buffer_ = 0;
    int bitCount_ = 0;
};

class HuffmanTable {
  public:
    // Builds a canonical Huffman decoding table from code lengths.
    // Returns false for over-subscribed or incomplete codes.
    bool build(const std::array<uint8_t, kMaxLitLenSymbols>& lengths, int symbolCount, bool allowSingleSymbol) {
        count_.fill(0);
        symbol_.fill(0);
        for (int i = 0; i < symbolCount; ++i) {
            const int length = lengths[static_cast<size_t>(i)];
            if (length > kMaxBits) return false;
            count_[static_cast<size_t>(length)]++;
        }
        if (count_[0] == symbolCount) {
            // No symbols at all: only legal for the distance table when unused.
            return allowSingleSymbol;
        }
        int left = 1;
        for (int len = 1; len <= kMaxBits; ++len) {
            left <<= 1;
            left -= count_[static_cast<size_t>(len)];
            if (left < 0) return false;  // Over-subscribed.
        }
        if (left > 0 && !allowSingleSymbol) return false;  // Incomplete code.

        std::array<int, kMaxBits + 1> offsets{};
        offsets[1] = 0;
        for (int len = 1; len < kMaxBits; ++len) {
            offsets[static_cast<size_t>(len) + 1] = offsets[static_cast<size_t>(len)] + count_[static_cast<size_t>(len)];
        }
        for (int i = 0; i < symbolCount; ++i) {
            const int length = lengths[static_cast<size_t>(i)];
            if (length == 0) continue;
            symbol_[static_cast<size_t>(offsets[static_cast<size_t>(length)]++)] = static_cast<uint16_t>(i);
        }
        return true;
    }

    // Returns the decoded symbol, or -1 for an invalid or truncated code.
    int decode(BitReader& reader) const {
        int code = 0;
        int first = 0;
        int index = 0;
        for (int len = 1; len <= kMaxBits; ++len) {
            const int bit = reader.readBits(1);
            if (bit < 0) return -1;
            code |= bit;
            const int count = count_[static_cast<size_t>(len)];
            if (code - first < count) {
                return symbol_[static_cast<size_t>(index + (code - first))];
            }
            index += count;
            first = (first + count) << 1;
            code <<= 1;
        }
        return -1;
    }

  private:
    std::array<uint16_t, kMaxBits + 1> count_{};
    std::array<uint16_t, kMaxLitLenSymbols> symbol_{};
};

bool buildFixedTables(HuffmanTable& literal, HuffmanTable& distance) {
    std::array<uint8_t, kMaxLitLenSymbols> litLengths{};
    for (int i = 0; i < 144; ++i) litLengths[static_cast<size_t>(i)] = 8;
    for (int i = 144; i < 256; ++i) litLengths[static_cast<size_t>(i)] = 9;
    for (int i = 256; i < 280; ++i) litLengths[static_cast<size_t>(i)] = 7;
    for (int i = 280; i < kMaxLitLenSymbols; ++i) litLengths[static_cast<size_t>(i)] = 8;
    std::array<uint8_t, kMaxLitLenSymbols> distLengths{};
    for (int i = 0; i < kMaxDistSymbols; ++i) distLengths[static_cast<size_t>(i)] = 5;
    if (!literal.build(litLengths, kMaxLitLenSymbols, false)) return false;
    return distance.build(distLengths, kMaxDistSymbols, false);
}

bool buildDynamicTables(BitReader& reader, HuffmanTable& literal, HuffmanTable& distance, Error& error) {
    const int hlit = reader.readBits(5);
    const int hdist = reader.readBits(5);
    const int hclen = reader.readBits(4);
    if (hlit < 0 || hdist < 0 || hclen < 0) {
        error = makeError(ErrorCode::kTruncated, "DEFLATE dynamic header is truncated.");
        return false;
    }
    const int litCount = hlit + 257;
    const int distCount = hdist + 1;
    const int clenCount = hclen + 4;
    if (litCount > kMaxLitLenSymbols || distCount > kMaxDistSymbols || clenCount > kCodeLengthSymbols) {
        error = makeError(ErrorCode::kInvalidArgument, "DEFLATE dynamic header declares out-of-range table sizes.");
        return false;
    }

    std::array<uint8_t, kMaxLitLenSymbols> codeLengthLengths{};
    for (int i = 0; i < clenCount; ++i) {
        const int value = reader.readBits(3);
        if (value < 0) {
            error = makeError(ErrorCode::kTruncated, "DEFLATE code-length table is truncated.");
            return false;
        }
        codeLengthLengths[static_cast<size_t>(kCodeLengthOrder[static_cast<size_t>(i)])] = static_cast<uint8_t>(value);
    }
    HuffmanTable codeLengthTable;
    if (!codeLengthTable.build(codeLengthLengths, kCodeLengthSymbols, true)) {
        error = makeError(ErrorCode::kInvalidArgument, "DEFLATE code-length table is not a valid Huffman code.");
        return false;
    }

    std::array<uint8_t, kMaxLitLenSymbols> lengths{};
    int index = 0;
    while (index < litCount + distCount) {
        const int symbol = codeLengthTable.decode(reader);
        if (symbol < 0) {
            error = makeError(ErrorCode::kTruncated, "DEFLATE code-length sequence is truncated or invalid.");
            return false;
        }
        if (symbol < 16) {
            lengths[static_cast<size_t>(index++)] = static_cast<uint8_t>(symbol);
            continue;
        }
        int repeat = 0;
        uint8_t value = 0;
        if (symbol == 16) {
            if (index == 0) {
                error = makeError(ErrorCode::kInvalidArgument, "DEFLATE repeat code 16 has no previous length.");
                return false;
            }
            value = lengths[static_cast<size_t>(index - 1)];
            const int extra = reader.readBits(2);
            if (extra < 0) {
                error = makeError(ErrorCode::kTruncated, "DEFLATE repeat count is truncated.");
                return false;
            }
            repeat = 3 + extra;
        } else if (symbol == 17) {
            const int extra = reader.readBits(3);
            if (extra < 0) {
                error = makeError(ErrorCode::kTruncated, "DEFLATE repeat count is truncated.");
                return false;
            }
            repeat = 3 + extra;
        } else {
            const int extra = reader.readBits(7);
            if (extra < 0) {
                error = makeError(ErrorCode::kTruncated, "DEFLATE repeat count is truncated.");
                return false;
            }
            repeat = 11 + extra;
        }
        if (index + repeat > litCount + distCount) {
            error = makeError(ErrorCode::kInvalidArgument, "DEFLATE repeat run overflows the code-length tables.");
            return false;
        }
        for (int i = 0; i < repeat; ++i) lengths[static_cast<size_t>(index++)] = value;
    }

    std::array<uint8_t, kMaxLitLenSymbols> litLengths{};
    for (int i = 0; i < litCount; ++i) litLengths[static_cast<size_t>(i)] = lengths[static_cast<size_t>(i)];
    if (litLengths[256] == 0) {
        error = makeError(ErrorCode::kInvalidArgument, "DEFLATE literal table has no end-of-block code.");
        return false;
    }
    if (!literal.build(litLengths, kMaxLitLenSymbols, false)) {
        error = makeError(ErrorCode::kInvalidArgument, "DEFLATE literal table is not a valid Huffman code.");
        return false;
    }
    std::array<uint8_t, kMaxLitLenSymbols> distLengths{};
    for (int i = 0; i < distCount; ++i) {
        distLengths[static_cast<size_t>(i)] = lengths[static_cast<size_t>(litCount + i)];
    }
    int nonZeroDistances = 0;
    for (int i = 0; i < distCount; ++i) nonZeroDistances += distLengths[static_cast<size_t>(i)] != 0 ? 1 : 0;
    if (!distance.build(distLengths, kMaxDistSymbols, nonZeroDistances <= 1)) {
        error = makeError(ErrorCode::kInvalidArgument, "DEFLATE distance table is not a valid Huffman code.");
        return false;
    }
    return true;
}

}  // namespace

Expected<std::vector<uint8_t>> inflateRaw(std::span<const uint8_t> input, size_t expectedSize,
                                          InflateLimits limits) {
    if (input.empty()) return makeError(ErrorCode::kTruncated, "DEFLATE stream is empty.");
    const size_t capacity = expectedSize != 0 ? expectedSize : std::min<size_t>(limits.maxOutputBytes, 64 * 1024);
    if (capacity > limits.maxOutputBytes) {
        return makeError(ErrorCode::kLimitExceeded, "Declared uncompressed size exceeds the inflate limit.");
    }

    std::vector<uint8_t> output;
    output.reserve(std::min<size_t>(capacity, 8 * 1024 * 1024));

    BitReader reader(input);
    bool lastBlock = false;
    while (!lastBlock) {
        const int finalFlag = reader.readBits(1);
        const int blockType = reader.readBits(2);
        if (finalFlag < 0 || blockType < 0) {
            return makeError(ErrorCode::kTruncated, "DEFLATE stream ends before the final block header.");
        }
        lastBlock = finalFlag != 0;
        if (blockType == 0) {
            reader.alignToByte();
            const size_t start = reader.bytePosition();
            if (start + 4 > input.size()) {
                return makeError(ErrorCode::kTruncated, "Stored block header is truncated.");
            }
            const uint16_t length = static_cast<uint16_t>(input[start] | (input[start + 1] << 8));
            const uint16_t complement = static_cast<uint16_t>(input[start + 2] | (input[start + 3] << 8));
            if (static_cast<uint16_t>(~length) != complement) {
                return makeError(ErrorCode::kInvalidArgument, "Stored block length/complement do not match.");
            }
            if (start + 4 + length > input.size()) {
                return makeError(ErrorCode::kTruncated, "Stored block payload is truncated.");
            }
            if (output.size() + length > limits.maxOutputBytes) {
                return makeError(ErrorCode::kLimitExceeded, "Inflated output exceeds the size limit.");
            }
            output.insert(output.end(), input.begin() + static_cast<ptrdiff_t>(start + 4),
                          input.begin() + static_cast<ptrdiff_t>(start + 4 + length));
            reader.skipToByte(start + 4 + length);
            continue;
        }
        if (blockType != 1 && blockType != 2) {
            return makeError(ErrorCode::kInvalidArgument, "Reserved DEFLATE block type.");
        }

        HuffmanTable literalTable;
        HuffmanTable distanceTable;
        if (blockType == 1) {
            if (!buildFixedTables(literalTable, distanceTable)) {
                return makeError(ErrorCode::kInternal, "Failed to build the fixed Huffman tables.");
            }
        } else {
            Error buildError{};
            if (!buildDynamicTables(reader, literalTable, distanceTable, buildError)) return buildError;
        }

        while (true) {
            const int symbol = literalTable.decode(reader);
            if (symbol < 0) {
                return makeError(ErrorCode::kTruncated, "DEFLATE literal stream is truncated.");
            }
            if (symbol == 256) break;  // End of block.
            if (symbol < 256) {
                if (output.size() >= limits.maxOutputBytes) {
                    return makeError(ErrorCode::kLimitExceeded, "Inflated output exceeds the size limit.");
                }
                output.push_back(static_cast<uint8_t>(symbol));
                continue;
            }
            const int lengthIndex = symbol - 257;
            if (lengthIndex >= static_cast<int>(kLengthBase.size())) {
                return makeError(ErrorCode::kInvalidArgument, "Invalid DEFLATE length symbol.");
            }
            int length = kLengthBase[static_cast<size_t>(lengthIndex)];
            const int lengthExtra = kLengthExtra[static_cast<size_t>(lengthIndex)];
            if (lengthExtra > 0) {
                const int extra = reader.readBits(lengthExtra);
                if (extra < 0) return makeError(ErrorCode::kTruncated, "DEFLATE length extra bits are truncated.");
                length += extra;
            }
            const int distSymbol = distanceTable.decode(reader);
            if (distSymbol < 0 || distSymbol >= 30) {
                return makeError(ErrorCode::kInvalidArgument, "Invalid DEFLATE distance symbol.");
            }
            int distance = kDistBase[static_cast<size_t>(distSymbol)];
            const int distExtra = kDistExtra[static_cast<size_t>(distSymbol)];
            if (distExtra > 0) {
                const int extra = reader.readBits(distExtra);
                if (extra < 0) return makeError(ErrorCode::kTruncated, "DEFLATE distance extra bits are truncated.");
                distance += extra;
            }
            if (distance <= 0 || static_cast<size_t>(distance) > output.size()) {
                return makeError(ErrorCode::kInvalidArgument, "DEFLATE back-reference points before the output start.");
            }
            if (output.size() + static_cast<size_t>(length) > limits.maxOutputBytes) {
                return makeError(ErrorCode::kLimitExceeded, "Inflated output exceeds the size limit.");
            }
            const size_t sourceStart = output.size() - static_cast<size_t>(distance);
            for (int i = 0; i < length; ++i) output.push_back(output[sourceStart + static_cast<size_t>(i)]);
        }
    }

    if (expectedSize != 0 && output.size() != expectedSize) {
        return makeError(ErrorCode::kIntegrityFailure,
                         "Inflated size " + std::to_string(output.size()) + " does not match the declared size " +
                             std::to_string(expectedSize) + ".");
    }
    return output;
}

}  // namespace arachnid::archive
