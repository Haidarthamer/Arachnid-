// PROJECT ARACHNID - PE32 execution loader.
//
// The inspector in pe/pe_image.hpp answers "what is this file?". This file
// answers a different question: "can this image be laid out in memory and had
// its imports bound?". That is the boundary between analysing a program and
// running one, and it is where the Windows API requirement becomes concrete:
// every import this loader cannot resolve is one symbol the runtime has to
// provide.
//
// Scope, stated honestly: this maps and binds. It does not execute x86 code and
// it does not implement Windows. Execution still needs a translator plus a
// Win32 host; the import list this returns is the size of that host.
#pragma once

#include <cstdint>
#include <functional>
#include <span>
#include <string>
#include <vector>

#include "arachnid/common/status.hpp"

namespace arachnid::win32 {

struct ResolvedImport {
    std::string module;
    std::string function;      // Empty when imported by ordinal.
    uint16_t ordinal = 0;
    uint32_t iatAddress = 0;   // Absolute address of the slot inside the mapping.
    bool resolved = false;
    uint32_t address = 0;      // Value written into the slot when resolved.
};

struct LoadedImage {
    bool ok = false;
    std::string errorCode;
    std::string errorDetail;

    uint32_t preferredBase = 0;
    uint32_t mappedBase = 0;
    uint32_t entryPoint = 0;   // Absolute address of the PE entry point.
    uint32_t sizeOfImage = 0;
    uint32_t sizeOfHeaders = 0;
    uint32_t stackReserve = 0;
    uint32_t stackCommit = 0;
    uint16_t subsystem = 0;
    size_t mappedBytes = 0;
    size_t relocatedCount = 0;

    std::vector<ResolvedImport> imports;

    /** The mapped image, after relocation and import binding. */
    std::vector<uint8_t> mapped;

    /** Imports that no symbol table entry satisfied, in "module!function" form. */
    [[nodiscard]] std::vector<std::string> missingImports() const;
    [[nodiscard]] std::string toJson() const;
};

/**
 * Resolves one import. Returning false means "this host cannot provide it",
 * which is a normal answer: it is exactly how the missing Win32 surface is
 * reported instead of guessed.
 */
using SymbolResolver = std::function<bool(const std::string& module, const std::string& function,
                                          uint16_t ordinal, uint32_t* address)>;

struct LoadOptions {
    /** Where to place the image. Zero means "use the preferred base". */
    uint32_t mapBase = 0;
    /** Refuse anything larger than this, so a malformed header cannot exhaust RAM. */
    uint32_t maxImageBytes = 256u * 1024u * 1024u;
};

/**
 * Maps a PE32 (i386) image and binds its imports.
 *
 * Fails with kUnsupported for a non-i386 or PE32+ image, kBadMagic for a
 * non-PE file, kTruncated/kOutOfBounds for malformed headers, and
 * kLimitExceeded when the declared image is larger than the cap.
 *
 * A successful result with unresolved imports is returned as success: the image
 * *is* mapped, and [LoadedImage::missingImports] names what the host still owes.
 */
Expected<LoadedImage> loadPe32Image(std::span<const uint8_t> file, const SymbolResolver& resolver,
                                    const LoadOptions& options = {});

/** Loads an image from disk. See [loadPe32Image] for the mapping rules. */
Expected<LoadedImage> loadPe32File(const std::string& path, const SymbolResolver& resolver,
                                   const LoadOptions& options = {});

}  // namespace arachnid::win32
