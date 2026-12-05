# Next game-boot milestone, and every blocker on the way

The component layer is now measurable: each runtime artifact has a digest taken
from bytes this project downloaded (`runtime/manifests/component-audit.json`,
produced by `.github/workflows/component-audit.yml`). That is *not* a boot, and
the game has still never been executed.

This page defines the next milestone precisely, so progress can be judged instead
of asserted.

## The milestone

> **M1 — The game's own executable starts under Arachnid and a frame of its
> rendering is captured, with the capture method stated.**

M1 is not "the APK builds", not "DXVK is installed", not "a process spawned".
It requires, in order, all of the following to be *observed*:

1. `Game.exe` (32-bit PE, Steam-wrapped) reaches its entry point inside a Wine
   prefix managed by Arachnid.
2. That prefix contains a working x86→ARM64 translator and a working D3D9→Vulkan
   path.
3. DXVK initialises against the device's Vulkan driver without falling back to
   `wine3d`/llvmpipe.
4. A frame is produced that can be saved as an image, and the image is attached
   with the method used to capture it.

## Blockers, in dependency order

### B1 — Translator: build solved, device execution not (partially resolved)

**Update 2026-12-05:** Box64 v0.4.4 now builds in CI for both targets and the
arm64 Linux build **executes x86-64 code** (run `47521833141`, exit code 42,
stdout captured in `runtime/builds/execute.json`). The Android NDK build also
produces a real bionic `box64` ELF. What is still missing is execution *on a
device*, and the Windows API layer below.

Original blocker, kept for the record:

| Fact | Evidence |
| --- | --- |
| Box64 `v0.4.4` publishes no ARM64 Android binary; its three assets are x86 guest library bundles | GitHub release API, recorded in `component-audit.json` |
| Box64 source measured: 19,670,099 B, tag archive `99c6de4f…`, MIT `LICENSE` inside | audit run `47516143051` |
| FEX `FEX-2612` publishes zero assets and targets Linux user space, not bionic | GitHub release API |
| No NDK, CMake or arm64 toolchain is available in the environment where this branch is built | toolchain probe |

**Next concrete step:** add a CI job that builds Box64 from the measured source
archive with `ndk-build`/CMake for `arm64-v8a`, publishes the resulting
`libbox64.so` (or equivalent) as a workflow artifact, and records *its* digest in
the catalogue as a project-built artifact with provenance
(`artifactKind: PROJECT_BUILD`). Until such a file exists, nothing can be
translated.

### B2 — No Wine that can be loaded inside an Android app (blocks M1 step 1) — **now the first blocker**

This is the single reason a PE cannot run today. The translator works; there is
nothing to translate *into* Windows APIs. See
[`M1_EXECUTION_ARCHITECTURE.md`](M1_EXECUTION_ARCHITECTURE.md) for why this is a
porting project (bionic + no `execve` from app data) rather than a download.

| Fact | Evidence |
| --- | --- |
| `wine-mirror/wine` has no releases; WineHQ publishes through GitLab | GitHub API |
| Wine 10.0 source measured: 51,935,194 B, tag archive `b3edf134…`, LGPL-2.1-or-later `LICENSE` inside | audit run `47516143051` |
| Android refuses `execve` of binaries stored in app data on target API levels | `probe_exec_capability`, `docs/TECHNICAL_AUDIT.md` |

**Next concrete step:** decide and document the Wine delivery mechanism — an
in-process port (Wine as a shared library loaded by the app) versus a translation
of the POSIX layer. This environment cannot produce either; the decision must be
made explicitly rather than deferred.

### B3 — Steam is required to start the game (blocks M1 step 1)

The retail and Steam builds ship Steam DRM. Starting the game requires a signed-in
Steam client inside the same Windows environment. Arachnid **will not** implement
circumvention, a fake Steam client, or an authentication bypass. If a legitimate
Steam client cannot run in the same prefix, the title cannot be booted by this
project at all, and that is the honest outcome to report.

### B4 — `VideoDetection.dll` gates the launcher above 2 GB VRAM

PCGamingWiki documents the launcher disabling "Launch Game" when detected VRAM
exceeds 2 GB (`VideoDetection.dll`). Any modern phone exceeds that. Deleting or
renaming that DLL is a documented, game-authored workaround — not a DRM bypass —
but it is a manual user step, so it must be surfaced in the UI as an instruction
and never performed silently.

### B5 — Vulkan on Adreno 750 is unproven (blocks M1 step 3)

`docs/RISKS.md` R3. The native probe exists but has never run on hardware. Turnip
is not obtainable as an Android binary and replacing the system driver needs root.

**Next concrete step:** run the existing probe on the POCO F7 Pro and record the
result, including `VK_KHR_swapchain`, maintenance1 and the reported driver
version. A no-frame render is not evidence either way.

### B6 — The 60 fps / 32-bit / streaming constraints are still unknown on ARM64

The game's tick is tied to 60 Hz and its streaming is documented as fragile at
high frame rates. Neither can be characterised before B1–B3 are solved, so no
performance claim is made.

## What "the audit" does and does not prove

**Proves:** for each component, the exact bytes this project fetched, their
SHA-256, their size, the archive entry count, the DLLs inside the archive, and
which licence files are present. DXVK's archive demonstrably contains
`dxvk-3.2/x32/d3d9.dll`, which is the file the install self-test inspects.

**Does not prove:** that any of it runs on a phone, that the DLL loads, that the
translator is fast enough, or that the game starts.

## Order of work from here

1. CI build of Box64 for `arm64-v8a` from the measured archive (B1).
2. A written, reviewed decision on Wine delivery (B2).
3. A stated position on Steam (B3) — including the case where the answer is "not
   possible without circumvention, therefore not supported".
4. Device probe run recorded in `docs/COMPATIBILITY_MATRIX.md` (B5).
5. Only then: a launch attempt, and the first honest boot report.
