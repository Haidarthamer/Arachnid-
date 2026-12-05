// Helpers that synthesise minimal but structurally valid PE images for tests.
#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace arachnid::test {

template <typename T>
inline void put(std::vector<uint8_t>& buffer, size_t offset, T value) {
    for (size_t i = 0; i < sizeof(T); ++i) {
        buffer[offset + i] = static_cast<uint8_t>((static_cast<uint64_t>(value) >> (i * 8)) & 0xFF);
    }
}

struct PeSpec {
    bool pe32Plus = false;
    uint16_t machine = 0x8664;
    bool addImport = true;
    bool randomSection = false;
    bool dll = false;
    bool aslr = true;
    bool dep = true;
    uint32_t entryPoint = 0x1000;
    uint64_t imageBase = 0x140000000ull;
    uint16_t subsystem = 2;
};

// Builds an image with two sections: .text (executable) and .rdata (imports).
inline std::vector<uint8_t> buildPe(const PeSpec& spec) {
    const size_t fileSize = 0x600;
    std::vector<uint8_t> image(fileSize, 0);
    const uint16_t optionalSize = spec.pe32Plus ? 240 : 224;

    put<uint16_t>(image, 0, 0x5A4D);
    put<uint32_t>(image, 0x3C, 0x80);
    put<uint32_t>(image, 0x80, 0x00004550);

    const size_t coff = 0x84;
    put<uint16_t>(image, coff, spec.machine);
    put<uint16_t>(image, coff + 2, 2);
    put<uint32_t>(image, coff + 4, 0x6553F100);  // 2023-11-15T09:04:00Z
    put<uint16_t>(image, coff + 16, optionalSize);
    put<uint16_t>(image, coff + 18, static_cast<uint16_t>(0x0022 | (spec.dll ? 0x2000 : 0)));

    const size_t optional = coff + 20;
    put<uint16_t>(image, optional, spec.pe32Plus ? 0x020B : 0x010B);
    image[optional + 2] = 14;  // MajorLinkerVersion
    put<uint32_t>(image, optional + 16, spec.entryPoint);
    const size_t imageBaseOffset = spec.pe32Plus ? optional + 24 : optional + 28;
    if (spec.pe32Plus) {
        put<uint64_t>(image, imageBaseOffset, spec.imageBase);
    } else {
        put<uint32_t>(image, imageBaseOffset, static_cast<uint32_t>(spec.imageBase));
    }
    put<uint32_t>(image, optional + 32, 0x1000);  // SectionAlignment
    put<uint32_t>(image, optional + 36, 0x200);   // FileAlignment
    put<uint16_t>(image, optional + 40, 6);       // MajorOperatingSystemVersion
    put<uint32_t>(image, optional + 56, 0x3000);  // SizeOfImage
    put<uint32_t>(image, optional + 60, 0x200);   // SizeOfHeaders
    put<uint16_t>(image, optional + 68, spec.subsystem);
    uint16_t dllCharacteristics = 0;
    if (spec.aslr) dllCharacteristics |= 0x0040;
    if (spec.dep) dllCharacteristics |= 0x0100;
    put<uint16_t>(image, optional + 70, dllCharacteristics);

    const size_t directoryCountOffset = spec.pe32Plus ? optional + 108 : optional + 92;
    const size_t directoryOffset = spec.pe32Plus ? optional + 112 : optional + 96;
    put<uint32_t>(image, directoryCountOffset, 16);
    if (spec.addImport) {
        put<uint32_t>(image, directoryOffset + 8, 0x2000);  // Import directory RVA
        put<uint32_t>(image, directoryOffset + 12, 40);
    }

    const size_t sectionTable = optional + optionalSize;
    const char textName[] = ".text";
    for (int i = 0; i < 5; ++i) image[sectionTable + i] = static_cast<uint8_t>(textName[i]);
    put<uint32_t>(image, sectionTable + 8, 0x100);
    put<uint32_t>(image, sectionTable + 12, 0x1000);
    put<uint32_t>(image, sectionTable + 16, 0x200);
    put<uint32_t>(image, sectionTable + 20, 0x200);
    put<uint32_t>(image, sectionTable + 36, 0x60000020);

    const size_t second = sectionTable + 40;
    const char rdataName[] = ".rdata";
    for (int i = 0; i < 6; ++i) image[second + i] = static_cast<uint8_t>(rdataName[i]);
    put<uint32_t>(image, second + 8, 0x100);
    put<uint32_t>(image, second + 12, 0x2000);
    put<uint32_t>(image, second + 16, 0x200);
    put<uint32_t>(image, second + 20, 0x400);
    put<uint32_t>(image, second + 36, 0x40000040);

    if (spec.randomSection) {
        uint32_t state = 0x12345;
        for (size_t i = 0x200; i < 0x400; ++i) {
            state = state * 1103515245u + 12345u;
            image[i] = static_cast<uint8_t>(state >> 16);
        }
    }

    if (spec.addImport) {
        // Import descriptor at RVA 0x2000 -> file offset 0x400.
        put<uint32_t>(image, 0x400, 0x2050);   // OriginalFirstThunk
        put<uint32_t>(image, 0x40C, 0x2040);   // Name
        put<uint32_t>(image, 0x410, 0x2050);   // FirstThunk
        const char dllName[] = "KERNEL32.dll";
        for (size_t i = 0; i < sizeof(dllName); ++i) image[0x440 + i] = static_cast<uint8_t>(dllName[i]);
        // Thunk array with two entries then terminator (4 bytes each for PE32, 8 for PE32+).
        const size_t thunkStride = spec.pe32Plus ? 8 : 4;
        put<uint32_t>(image, 0x450, 0x2060);
        put<uint32_t>(image, 0x450 + thunkStride, 0x2070);
    }
    return image;
}

}  // namespace arachnid::test
