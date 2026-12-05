# Reference projects

These projects were studied to understand architecture, licensing, and Android
integration constraints. **No source code, binary, or asset from them is
included in this repository.** Licence identifiers were checked against each
repository's own metadata.

| # | Project | Repository | Licence | Architectures |
| --- | --- | --- | --- | --- |
| 1 | Winlator | github.com/brunodev85/Winlator | LGPL-2.1 | arm64-v8a, x86_64 (host builds) |
| 2 | GameNative | github.com/GameNative/GameNative | see repository (application-level) | arm64-v8a |
| 3 | Box64 | github.com/ptitSeb/box64 | MIT | arm64, arm, rv64, loongarch64 |
| 4 | FEX-Emu | github.com/FEX-Emu/FEX | MIT | arm64 host, x86/x86-64 guest |
| 5 | DXVK | github.com/doitsujin/dxvk | Zlib | x86, x86-64, arm64ec (Windows PE) |
| 6 | Wine | gitlab.winehq.org/wine/wine | LGPL-2.1-or-later | x86, x86-64, arm, arm64 |
| 7 | Mesa | gitlab.freedesktop.org/mesa/mesa | MIT | many; Turnip targets Adreno |
| 8 | Turnip (Mesa) | gitlab.freedesktop.org/mesa/mesa (src/freedreno/vulkan) | MIT | arm64 userspace driver |
| 9 | Xenia | github.com/xenia-project/xenia | BSD-3-Clause plus project notices | x86-64 host only |
| 10 | Cemu | github.com/cemu-project/Cemu | MPL-2.0 | x86-64 host; arm64 experiments |
| 11 | RPCS3 | github.com/RPCS3/rpcs3 | GPL-2.0 | x86-64, arm64 host |

## 1. Winlator

* **What it is.** An Android app that runs Windows applications using Wine plus
  Box86/Box64, with a prebuilt rootfs and an XServer implementation for Android.
* **Relevant components.** Component packaging, Wine prefix management, input
  overlay, container configuration UI.
* **Android compatibility.** Ships as an APK; runtime pieces live inside the app
  and are loaded in-process rather than executed as standalone programs.
* **Reusable concepts (architecture only).** The container/prefix model; the
  observation that a runtime must be loaded in-process because Android blocks
  execution from app storage; keeping graphics driver selection explicit.
* **Licence constraint.** LGPL-2.1. Reusing its code would require careful
  linking compliance; Arachnid therefore re-implements its own storage,
  manifest, and process layers and reuses no code.
* **Integration feasibility.** Not integrated. It is a complete application, not
  a library, and its components are not published as separate verified artifacts.

## 2. GameNative

* **What it is.** A front-end for managing Wine/Proton-style containers on
  Android (Steam-oriented).
* **Relevant components.** Library management, per-game configuration, download
  and update flows.
* **Reusable concepts.** Separating library metadata from game data; explicit
  component version pinning.
* **Limitations.** Application-level project; no reusable runtime library.
* **Integration feasibility.** Studied for UX and data-model ideas only.

## 3. Box64

* **What it is.** A userspace x86-64 (and partly x86) emulator/JIT that maps guest
  code onto ARM64/RV64 hosts.
* **Build requirements.** CMake; produces a host ELF executable by default, with
  optional shared-library mode used by Android integrations.
* **Relevant components.** DynaRec, wrapped native library handling, syscall
  passthrough, memory mapping (`mmap`-based guest memory).
* **Android constraints.** JIT needs `PROT_EXEC` on anonymous memory; Android
  permits this inside an app process but a standalone binary in app storage
  cannot be executed at all. Signalling and thread management map reasonably
  well onto bionic.
* **Licence.** MIT — bundling a build is permitted with attribution.
* **Integration feasibility.** Candidate for a future phase; requires a bionic
  build and in-process activation. Not bundled now because no verified artifact
  exists for this project to reference.

## 4. FEX-Emu

* **What it is.** A fast x86/x86-64 emulator for arm64 Linux with a
  JIT ("FEXCore") and thunking for host libraries.
* **Relevant components.** RootFS-based guest environment, thunking, JIT cache.
* **Android constraints.** Designed around a Linux userspace rootfs; 16 KB page
  support and bionic differences need work. JIT memory handling again requires
  in-process execution.
* **Licence.** MIT.
* **Integration feasibility.** Higher integration cost than Box64 for Android; a
  candidate, not a drop-in.

## 5. DXVK

* **What it is.** Reimplementation of Direct3D 8/9/10/11 on top of Vulkan,
  delivered as Windows PE DLLs (`d3d9.dll`, `dxgi.dll`, `d3d11.dll`) that are
  placed inside a Wine prefix.
* **Relevant components.** State tracking, render-pass compatibility, pipeline
  caching (`.dxvk-cache`), memory allocator.
* **Requirements for D3D9.** Vulkan 1.1+ with `VK_KHR_swapchain`; optional
  `VK_EXT_transform_feedback` and geometry shading improve fidelity.
* **Known issues.** Shader compilation stutter without a warm cache; some Adreno
  drivers show pipeline-cache and barrier bugs.
* **Licence.** Zlib — permissive; bundling is allowed with attribution.
* **Integration feasibility.** Only meaningful once a Wine prefix exists, hence
  `requiresComponents: ["wine-wow64-arm64"]` in the manifest.

## 6. Wine (and WoW64)

* **What it is.** A Windows API implementation for POSIX systems. WoW64 is the
  subsystem that lets one binary layout host 32-bit and 64-bit Windows processes.
* **Relevant components.** PE loader, ntdll, kernel32, win32u, registry, DLL
  search paths, exception handling (SEH on x86), wineserver.
* **Android constraints.** Requires a bionic port (Winlator maintains one) and
  in-process loading; `wineserver`-style IPC must be replaced or emulated.
* **Licence.** LGPL-2.1-or-later. Linking obligations apply; Arachnid does not
  link or bundle Wine.
* **Integration feasibility.** Mandatory for any Windows execution; currently a
  documented gap.

## 7–8. Mesa and Turnip

* **What it is.** Mesa is the userspace graphics stack; Turnip is its Vulkan
  driver for Adreno (Freedreno).
* **Relevant components.** Turnip's Vulkan implementation; PanVK for Mali.
* **Android constraints.** The system Vulkan driver is provided by the vendor and
  loaded by `libvulkan.so`. Substituting a driver requires either a vendor
  mechanism, root, or an in-process loader with an explicit driver handle. None
  of those is assumed here.
* **Relevant to Arachnid.** The Vulkan probe reports the real driver (vendor,
  version, driver info, conformance) so a user can see whether the OEM driver is
  adequate before considering alternatives.
* **Licence.** MIT.
* **Integration feasibility.** Turnip is listed as an optional component and is
  never offered on non-Adreno hardware.

## 9. Xenia (Xbox 360)

* **Architecture.** PowerPC (Xenon) JIT, Xbox 360 kernel reimplementation, D3D12
  or Vulkan backends on a desktop OS.
* **Android/ARM64 support.** Not an Android project; there is no supported ARM64
  Android build. Xenia's guest is big-endian PPC with a very different memory
  model from x86 Windows.
* **Licence.** BSD-3-Clause with additional project notices.
* **Feasibility.** Research only. Mixing it with the Windows runtime would be
  architecturally wrong; console backends must remain separate.

## 10. Cemu (Wii U)

* **Architecture.** PowerPC (Espresso) interpreter/JIT, GX2 → OpenGL/Vulkan
  translation, full OS HLE.
* **Android/ARM64 support.** Cemu is a desktop application; there is no supported
  Android ARM64 build.
* **Licence.** MPL-2.0 (file-level copyleft; embedding would require publishing
  modifications to MPL files).
* **Feasibility.** Research only.

## 11. RPCS3 (PS3)

* **Architecture.** Cell (PPU + SPU) recompilers, RSX → Vulkan translation.
* **Android/ARM64 support.** Experimental ARM64 desktop builds exist; there is no
  officially supported Android app and its JIT assumptions do not map cleanly onto
  Android's process model.
* **Licence.** GPL-2.0 — cannot be embedded in a permissively licensed app.
* **Feasibility.** Not feasible for this project; documented for completeness.

## Lessons carried into Arachnid's architecture

1. **In-process loading is mandatory on Android**, not a preference (Winlator).
2. **Component packaging must be versioned and verifiable**; unverified blobs are
   the most common failure mode in this space.
3. **Graphics driver choice is device-specific.** The probe reports what exists;
   nothing is assumed about a vendor.
4. **Console emulation is a separate architecture.** It is not a "Windows
   backend" and is not mixed into this runtime.
5. **Licence hygiene matters.** LGPL/GPL components must be linked in a way that
   satisfies their terms or not at all — hence the manifest's explicit
   "unbundled" entries.
