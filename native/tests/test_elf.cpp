// PROJECT ARACHNID - ELF header inspection tests.
#include <cstdint>
#include <vector>

#include "arachnid/elf/elf_image.hpp"
#include "test_framework.hpp"

using namespace arachnid;

namespace {

void put16(std::vector<uint8_t>& out, size_t at, uint16_t value) {
    out[at] = static_cast<uint8_t>(value & 0xFF);
    out[at + 1] = static_cast<uint8_t>((value >> 8) & 0xFF);
}

void put32(std::vector<uint8_t>& out, size_t at, uint32_t value) {
    for (int i = 0; i < 4; ++i) out[at + static_cast<size_t>(i)] = static_cast<uint8_t>((value >> (8 * i)) & 0xFF);
}

void put64(std::vector<uint8_t>& out, size_t at, uint64_t value) {
    for (int i = 0; i < 8; ++i) out[at + static_cast<size_t>(i)] = static_cast<uint8_t>((value >> (8 * i)) & 0xFF);
}

/// Builds a little-endian ELF64 image with one PT_LOAD program header.
std::vector<uint8_t> makeElf64(uint16_t machine, uint8_t type, uint64_t loadAlignment) {
    std::vector<uint8_t> image(64 + 56, 0);
    image[0] = 0x7F; image[1] = 'E'; image[2] = 'L'; image[3] = 'F';
    image[4] = 2;  // ELF64
    image[5] = 1;  // little endian
    image[6] = 1;  // version
    put16(image, 16, type);
    put16(image, 18, machine);
    put32(image, 20, 1);
    put64(image, 24, 0x400000);
    put64(image, 32, 64);   // e_phoff
    put16(image, 52, 64);   // e_ehsize
    put16(image, 54, 56);   // e_phentsize
    put16(image, 56, 1);    // e_phnum
    put32(image, 64, 1);    // p_type = PT_LOAD
    put64(image, 64 + 48, loadAlignment);
    return image;
}

}  // namespace

ARACHNID_TEST(elf, recognises_aarch64) {
    const auto image = makeElf64(183, 3, 0x4000);
    const auto inspection = elf::inspectElfBytes(image.data(), image.size());
    CHECK_TRUE(inspection.valid);
    CHECK_TRUE(inspection.isAarch64);
    CHECK_TRUE(inspection.is64Bit);
    CHECK_EQ(static_cast<int>(183), static_cast<int>(inspection.machine));
    CHECK_EQ(0x400000ull, inspection.entryPoint);
    CHECK_TRUE(inspection.meets16kPageRequirement);
}

ARACHNID_TEST(elf, rejects_other_architectures) {
    const auto image = makeElf64(62, 2, 0x4000);  // x86-64
    const auto inspection = elf::inspectElfBytes(image.data(), image.size());
    CHECK_TRUE(inspection.valid);
    CHECK_FALSE(inspection.isAarch64);
    CHECK_EQ(static_cast<int>(62), static_cast<int>(inspection.machine));
}

ARACHNID_TEST(elf, flags_a_4k_page_load_segment) {
    const auto image = makeElf64(183, 3, 0x1000);
    const auto inspection = elf::inspectElfBytes(image.data(), image.size());
    CHECK_TRUE(inspection.valid);
    CHECK_EQ(0x1000ull, inspection.minimumLoadAlignment);
    CHECK_FALSE(inspection.meets16kPageRequirement);
}

ARACHNID_TEST(elf, rejects_non_elf_and_truncated_input) {
    const std::vector<uint8_t> text = {'M', 'Z', 0x90, 0, 0, 0};
    const auto notElf = elf::inspectElfBytes(text.data(), text.size());
    CHECK_FALSE(notElf.valid);

    auto image = makeElf64(183, 3, 0x4000);
    image.resize(32);
    const auto shortImage = elf::inspectElfBytes(image.data(), image.size());
    CHECK_FALSE(shortImage.valid);
    CHECK_EQ(std::string("TRUNCATED"), shortImage.errorCode);
}

ARACHNID_TEST(elf, survives_a_program_header_table_outside_the_buffer) {
    auto image = makeElf64(183, 3, 0x4000);
    put64(image, 32, 0xFFFF0);   // e_phoff beyond the buffer
    put16(image, 56, 4);         // several entries
    const auto inspection = elf::inspectElfBytes(image.data(), image.size());
    CHECK_TRUE(inspection.valid);
    CHECK_EQ(static_cast<uint64_t>(0), inspection.minimumLoadAlignment);
}
