#include <numeric>
#include <string>
#include <vector>

#include "arachnid/json/json.hpp"
#include "arachnid/pe/pe_image.hpp"
#include "pe_builder.hpp"
#include "test_framework.hpp"

using namespace arachnid;
using namespace arachnid::pe;
using namespace arachnid::test;

namespace {

PeImageInfo inspect(const std::vector<uint8_t>& image) {
    return pe::inspectImage(std::span<const uint8_t>(image.data(), image.size()));
}

}  // namespace

ARACHNID_TEST(pe, parses_pe32_x86) {
    PeSpec spec;
    spec.pe32Plus = false;
    spec.machine = 0x014C;
    spec.imageBase = 0x400000;
    const auto info = inspect(buildPe(spec));
    CHECK_TRUE(info.valid);
    CHECK_EQ(info.machineName(), std::string("x86 (IA-32)"));
    CHECK_EQ(info.formatName(), std::string("PE32"));
    CHECK_EQ(info.imageBase, 0x400000ull);
    CHECK_EQ(info.numberOfSections, uint16_t(2));
    CHECK_EQ(info.sections.size(), size_t(2));
    CHECK_TRUE(info.aslrEnabled);
    CHECK_TRUE(info.depEnabled);
    CHECK_EQ(info.subsystemName(), std::string("Windows GUI"));
    CHECK_EQ(info.entryPointRva, 0x1000u);
}

ARACHNID_TEST(pe, parses_pe32_plus_x64_with_imports) {
    PeSpec spec;
    spec.pe32Plus = true;
    spec.machine = 0x8664;
    const auto info = inspect(buildPe(spec));
    CHECK_TRUE(info.valid);
    CHECK_EQ(info.formatName(), std::string("PE32+"));
    CHECK_EQ(info.machineName(), std::string("x86-64 (AMD64)"));
    CHECK_EQ(info.imageBase, 0x140000000ull);
    CHECK_EQ(info.importedLibraries.size(), size_t(1));
    CHECK_EQ(info.importedLibraries[0].module, std::string("KERNEL32.dll"));
    CHECK_EQ(info.importedLibraries[0].importedFunctionCount, uint32_t(2));
    CHECK_FALSE(info.importedLibraries[0].delayLoaded);
    CHECK_FALSE(info.isDll);
}

ARACHNID_TEST(pe, detects_dll_flag) {
    PeSpec spec;
    spec.dll = true;
    const auto info = inspect(buildPe(spec));
    CHECK_TRUE(info.valid);
    CHECK_TRUE(info.isDll);
}

ARACHNID_TEST(pe, rejects_missing_dos_header) {
    std::vector<uint8_t> image = buildPe({});
    image[0] = 'X';
    const auto info = inspect(image);
    CHECK_FALSE(info.valid);
    CHECK_EQ(arachnid::toString(info.errorCode), std::string("BAD_MAGIC"));
}

ARACHNID_TEST(pe, rejects_missing_pe_signature) {
    std::vector<uint8_t> image = buildPe({});
    image[0x80] = 0;
    const auto info = inspect(image);
    CHECK_FALSE(info.valid);
    CHECK_EQ(arachnid::toString(info.errorCode), std::string("BAD_MAGIC"));
}

ARACHNID_TEST(pe, rejects_truncated_file) {
    std::vector<uint8_t> image = buildPe({});
    image.resize(0x190);
    const auto info = inspect(image);
    CHECK_FALSE(info.valid);
    CHECK_EQ(arachnid::toString(info.errorCode), std::string("TRUNCATED"));
}

ARACHNID_TEST(pe, rejects_tiny_and_empty_buffers) {
    CHECK_FALSE(pe::inspectImage({}).valid);
    std::vector<uint8_t> tiny(12);
    CHECK_FALSE(inspect(tiny).valid);
}

ARACHNID_TEST(pe, rejects_unknown_optional_magic) {
    std::vector<uint8_t> image = buildPe({});
    image[0x84 + 20] = 0x99;
    image[0x84 + 21] = 0x01;
    const auto info = inspect(image);
    CHECK_FALSE(info.valid);
    CHECK_EQ(arachnid::toString(info.errorCode), std::string("UNSUPPORTED"));
}

ARACHNID_TEST(pe, rejects_absurd_section_count) {
    std::vector<uint8_t> image = buildPe({});
    put<uint16_t>(image, 0x84 + 2, 500);
    const auto info = inspect(image);
    CHECK_FALSE(info.valid);
    CHECK_EQ(arachnid::toString(info.errorCode), std::string("UNSUPPORTED"));
}

ARACHNID_TEST(pe, flags_high_entropy_section) {
    PeSpec spec;
    spec.randomSection = true;
    const auto info = inspect(buildPe(spec));
    CHECK_TRUE(info.valid);
    bool foundEntropyWarning = false;
    for (const auto& warning : info.warnings) {
        if (warning.find("high entropy") != std::string::npos) foundEntropyWarning = true;
    }
    CHECK_TRUE(foundEntropyWarning);
}

ARACHNID_TEST(pe, maps_rva_to_file_offset) {
    PeSpec spec;
    spec.pe32Plus = false;
    const auto image = buildPe(spec);
    const auto info = inspect(image);
    CHECK_TRUE(info.valid);
    auto headerOffset = pe::rvaToFileOffset(info, 0x100, image.size());
    CHECK_TRUE(headerOffset.hasValue());
    CHECK_EQ(*headerOffset, 0x100ull);

    auto textOffset = pe::rvaToFileOffset(info, 0x1010, image.size());
    CHECK_TRUE(textOffset.hasValue());
    CHECK_EQ(*textOffset, 0x210ull);

    // 0x1050 lies inside .text virtual size but past the raw data (rawSize 0x200 from 0x1000 => up to 0x1200).
    auto virtualOnly = pe::rvaToFileOffset(info, 0x1200, image.size());
    CHECK_FALSE(virtualOnly.hasValue());
    CHECK_EQ(arachnid::toString(virtualOnly.error().code), std::string("OUT_OF_BOUNDS"));

    auto outside = pe::rvaToFileOffset(info, 0x90000, image.size());
    CHECK_FALSE(outside.hasValue());
}

ARACHNID_TEST(pe, computes_and_compares_checksum) {
    std::vector<uint8_t> image = buildPe({});
    PeImageInfo withoutChecksum = inspect(image);
    CHECK_FALSE(withoutChecksum.checksumPresent);
    // Write the computed checksum into the header field and re-inspect.
    const size_t checksumOffset = 0x84 + 20 + 64;
    put<uint32_t>(image, checksumOffset, withoutChecksum.computedChecksum);
    const auto withChecksum = inspect(image);
    CHECK_TRUE(withChecksum.checksumPresent);
    CHECK_TRUE(withChecksum.checksumMatches);
}

ARACHNID_TEST(pe, flags_corrupted_checksum) {
    std::vector<uint8_t> image = buildPe({});
    const PeImageInfo baseline = inspect(image);
    const size_t checksumOffset = 0x84 + 20 + 64;
    put<uint32_t>(image, checksumOffset, baseline.computedChecksum);
    image[0x210] ^= 0xFF;  // Corrupt .text after the checksum was stored.
    const auto info = inspect(image);
    CHECK_TRUE(info.valid);
    CHECK_TRUE(info.checksumPresent);
    CHECK_FALSE(info.checksumMatches);
}

ARACHNID_TEST(pe, flags_xbox_subsystem) {
    PeSpec spec;
    spec.subsystem = 14;
    const auto info = inspect(buildPe(spec));
    CHECK_TRUE(info.valid);
    CHECK_EQ(info.subsystemName(), std::string("Xbox"));
    bool warned = false;
    for (const auto& warning : info.warnings) {
        if (warning.find("Xbox") != std::string::npos) warned = true;
    }
    CHECK_TRUE(warned);
}

ARACHNID_TEST(pe, json_serialisation_is_parseable) {
    const auto info = inspect(buildPe({}));
    const std::string document = info.toJson();
    auto parsed = arachnid::json::parse(document);
    CHECK_TRUE(parsed.hasValue());
    CHECK_TRUE((*parsed)->boolOr("valid"));
    CHECK_EQ((*parsed)->stringOr("machine"), std::string("x86-64 (AMD64)"));
    CHECK_EQ((*parsed)->get("sections")->asArray().size(), size_t(2));
    CHECK_EQ((*parsed)->get("importedLibraries")->asArray().size(), size_t(1));
}
