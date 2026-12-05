// PROJECT ARACHNID - PE32 execution loader tests.
//
// The fixture is a hand-built PE32 image with a real import directory (one
// by-name import and one by-ordinal import) and a real base-relocation block, so
// the tests exercise mapping, relocation and binding rather than a happy path.
#include <cstdint>
#include <string>
#include <vector>

#include "arachnid/pe/pe_loader.hpp"
#include "test_framework.hpp"

using namespace arachnid;
using arachnid::win32::LoadOptions;
using arachnid::win32::LoadedImage;

namespace {

void put16(std::vector<uint8_t>& out, size_t at, uint16_t value) {
    out[at] = static_cast<uint8_t>(value & 0xFF);
    out[at + 1] = static_cast<uint8_t>((value >> 8) & 0xFF);
}

void put32(std::vector<uint8_t>& out, size_t at, uint32_t value) {
    for (int i = 0; i < 4; ++i) out[at + static_cast<size_t>(i)] = static_cast<uint8_t>((value >> (8 * i)) & 0xFF);
}

void putText(std::vector<uint8_t>& out, size_t at, const std::string& text) {
    for (size_t i = 0; i < text.size(); ++i) out[at + i] = static_cast<uint8_t>(text[i]);
}

struct Spec {
    bool pe32Plus = false;
    bool includeImports = true;
    bool includeRelocations = true;
    size_t length = 0x800;
};

/**
 * File layout: headers at 0x0, .text at 0x200/0x1000, .idata at 0x400/0x2000,
 * .reloc at 0x600/0x3000, SizeOfImage 0x4000.
 */
std::vector<uint8_t> buildProbe(const Spec& spec) {
    std::vector<uint8_t> file(spec.length, 0);
    put16(file, 0, 0x5A4D);
    put32(file, 0x3C, 0x80);
    put32(file, 0x80, 0x00004550);

    const size_t coff = 0x84;
    put16(file, coff, 0x014C);            // i386
    put16(file, coff + 2, 3);             // three sections
    put16(file, coff + 16, 224);          // size of optional header
    put16(file, coff + 18, 0x0102);

    const size_t optional = coff + 20;
    put16(file, optional, spec.pe32Plus ? 0x020B : 0x010B);
    put32(file, optional + 16, 0x1000);   // entry point RVA
    put32(file, optional + 28, 0x400000); // image base
    put32(file, optional + 32, 0x1000);   // section alignment
    put32(file, optional + 36, 0x200);    // file alignment
    put32(file, optional + 56, 0x4000);   // size of image
    put32(file, optional + 60, 0x200);    // size of headers
    put16(file, optional + 68, 3);        // console subsystem
    put32(file, optional + 72, 0x100000); // stack reserve
    put32(file, optional + 76, 0x1000);   // stack commit
    put32(file, optional + 92, 16);       // number of directories

    if (spec.includeImports) {
        put32(file, optional + 96 + 1 * 8, 0x2000);      // import directory RVA
        put32(file, optional + 96 + 1 * 8 + 4, 40);
    }
    if (spec.includeRelocations) {
        put32(file, optional + 96 + 5 * 8, 0x3000);      // relocation directory RVA
        put32(file, optional + 96 + 5 * 8 + 4, 12);
    }

    const size_t sections = optional + 224;
    putText(file, sections, ".text");
    put32(file, sections + 8, 0x200);
    put32(file, sections + 12, 0x1000);
    put32(file, sections + 16, 0x200);
    put32(file, sections + 20, 0x200);
    put32(file, sections + 36, 0x60000020);

    putText(file, sections + 40, ".idata");
    put32(file, sections + 40 + 8, 0x200);
    put32(file, sections + 40 + 12, 0x2000);
    put32(file, sections + 40 + 16, 0x200);
    put32(file, sections + 40 + 20, 0x400);

    putText(file, sections + 80, ".reloc");
    put32(file, sections + 80 + 8, 0x200);
    put32(file, sections + 80 + 12, 0x3000);
    put32(file, sections + 80 + 16, 0x200);
    put32(file, sections + 80 + 20, 0x600);

    // .text: two absolute pointers that the relocation block will adjust.
    put32(file, 0x200 + 0x10, 0x401234);
    put32(file, 0x200 + 0x20, 0x402000);

    // .idata
    put32(file, 0x400, 0x2040);   // OriginalFirstThunk
    put32(file, 0x400 + 12, 0x2060);  // Name
    put32(file, 0x400 + 16, 0x2080);  // FirstThunk
    put32(file, 0x440, 0x2070);   // ILT[0]: by name
    put32(file, 0x444, 0x80000007);  // ILT[1]: by ordinal 7
    put32(file, 0x448, 0);
    putText(file, 0x460, "KERNEL32.dll");
    put16(file, 0x470, 0);        // hint
    putText(file, 0x472, "WriteFile");
    put32(file, 0x480, 0x2070);   // IAT copy of ILT[0]
    put32(file, 0x484, 0x80000007);
    put32(file, 0x488, 0);

    // .reloc: one block at page 0x1000 with two HIGHLOW entries.
    put32(file, 0x600, 0x1000);
    put32(file, 0x604, 12);
    put16(file, 0x608, static_cast<uint16_t>((3 << 12) | 0x10));
    put16(file, 0x60A, static_cast<uint16_t>((3 << 12) | 0x20));

    return file;
}

constexpr uint32_t kWriteFileAddress = 0xDEADBEEFu;
constexpr uint32_t kOrdinalAddress = 0xCAFEBABEu;

bool resolver(const std::string& module, const std::string& function, uint16_t ordinal, uint32_t* address) {
    if (module != "KERNEL32.dll") return false;
    if (function == "WriteFile") {
        *address = kWriteFileAddress;
        return true;
    }
    if (function.empty() && ordinal == 7) {
        *address = kOrdinalAddress;
        return true;
    }
    return false;
}

bool refusing(const std::string&, const std::string&, uint16_t, uint32_t*) { return false; }

}  // namespace

ARACHNID_TEST(pe_loader, maps_the_image_and_binds_imports) {
    const auto file = buildProbe({});
    const auto loaded = win32::loadPe32Image(file, resolver);
    CHECK_TRUE(loaded.hasValue());
    const LoadedImage& image = *loaded;
    CHECK_TRUE(image.ok);
    CHECK_EQ(0x400000u, image.mappedBase);
    CHECK_EQ(0x401000u, image.entryPoint);
    CHECK_EQ(0x4000u, image.sizeOfImage);
    CHECK_EQ(static_cast<size_t>(2), image.imports.size());
    CHECK_EQ(std::string("KERNEL32.dll"), image.imports[0].module);
    CHECK_EQ(std::string("WriteFile"), image.imports[0].function);
    CHECK_TRUE(image.imports[0].resolved);
    CHECK_EQ(kWriteFileAddress, image.imports[0].address);
    CHECK_TRUE(image.missingImports().empty());
}

ARACHNID_TEST(pe_loader, writes_resolved_addresses_into_the_iat) {
    const auto file = buildProbe({});
    const auto loaded = win32::loadPe32Image(file, resolver);
    CHECK_TRUE(loaded.hasValue());
    const auto& mapped = loaded->mapped;
    const size_t iat = 0x2080;
    const uint32_t first = static_cast<uint32_t>(mapped[iat]) | (static_cast<uint32_t>(mapped[iat + 1]) << 8) |
                           (static_cast<uint32_t>(mapped[iat + 2]) << 16) |
                           (static_cast<uint32_t>(mapped[iat + 3]) << 24);
    CHECK_EQ(kWriteFileAddress, first);
    const size_t second = iat + 4;
    const uint32_t ordinalSlot = static_cast<uint32_t>(mapped[second]) |
                                 (static_cast<uint32_t>(mapped[second + 1]) << 8) |
                                 (static_cast<uint32_t>(mapped[second + 2]) << 16) |
                                 (static_cast<uint32_t>(mapped[second + 3]) << 24);
    CHECK_EQ(kOrdinalAddress, ordinalSlot);
}

ARACHNID_TEST(pe_loader, applies_base_relocations_when_mapped_elsewhere) {
    const auto file = buildProbe({});
    LoadOptions options;
    options.mapBase = 0x500000;
    const auto loaded = win32::loadPe32Image(file, resolver, options);
    CHECK_TRUE(loaded.hasValue());
    CHECK_EQ(0x500000u, loaded->mappedBase);
    CHECK_EQ(2u, static_cast<unsigned>(loaded->relocatedCount));
    CHECK_EQ(0x501000u, loaded->entryPoint);
    const auto& mapped = loaded->mapped;
    auto readAt = [&mapped](size_t at) {
        return static_cast<uint32_t>(mapped[at]) | (static_cast<uint32_t>(mapped[at + 1]) << 8) |
               (static_cast<uint32_t>(mapped[at + 2]) << 16) | (static_cast<uint32_t>(mapped[at + 3]) << 24);
    };
    CHECK_EQ(0x501234u, readAt(0x1010));
    CHECK_EQ(0x502000u, readAt(0x1020));
}

ARACHNID_TEST(pe_loader, reports_unresolved_imports_instead_of_failing_silently) {
    const auto file = buildProbe({});
    const auto loaded = win32::loadPe32Image(file, refusing);
    CHECK_TRUE(loaded.hasValue());
    CHECK_EQ(static_cast<size_t>(2), loaded->missingImports().size());
    CHECK_EQ(std::string("KERNEL32.dll!WriteFile"), loaded->missingImports()[0]);
    CHECK_EQ(std::string("KERNEL32.dll!#7"), loaded->missingImports()[1]);
    CHECK_FALSE(loaded->imports[0].resolved);
}

ARACHNID_TEST(pe_loader, refuses_images_it_cannot_map_correctly) {
    auto pe32Plus = buildProbe({});
    put16(pe32Plus, 0x98, 0x020B);
    const auto plusResult = win32::loadPe32Image(pe32Plus, resolver);
    CHECK_FALSE(plusResult.hasValue());
    CHECK_TRUE(plusResult.error().code == ErrorCode::kUnsupported);

    auto noRelocations = buildProbe({.includeRelocations = false});
    LoadOptions options;
    options.mapBase = 0x600000;
    const auto moveResult = win32::loadPe32Image(noRelocations, resolver, options);
    CHECK_FALSE(moveResult.hasValue());
    CHECK_TRUE(moveResult.error().code == ErrorCode::kUnsupported);

    // Built at full size, then cut: writing into a 0x100-byte vector at the
    // section-table offsets would corrupt the heap before the loader ever saw it.
    auto truncated = buildProbe({});
    truncated.resize(0x100);
    const auto shortResult = win32::loadPe32Image(truncated, resolver);
    CHECK_FALSE(shortResult.hasValue());

    std::vector<uint8_t> notPe(64, 0);
    const auto badResult = win32::loadPe32Image(notPe, resolver);
    CHECK_FALSE(badResult.hasValue());
    CHECK_TRUE(badResult.error().code == ErrorCode::kBadMagic);
}
