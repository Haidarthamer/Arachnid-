# Compatibility matrix

Every row carries exactly one state. A row may only move to a higher state when
the evidence named in the right-hand column exists. Nothing in this file is a
prediction.

## States

| State | Meaning |
| --- | --- |
| `NOT_IMPLEMENTED` | No code exists for this. |
| `IMPLEMENTED` | Code exists and compiles, but nothing tests its behaviour. |
| `UNIT_TESTED` | Behaviour is covered by automated tests that run in CI. |
| `INTEGRATION_TESTED` | Two or more real components were exercised together (e.g. JNI + PE inspector). |
| `DEVICE_TESTED` | It ran on physical ARM64 Android hardware. |
| `GAME_VERIFIED` | It was shown to work *for this game*, with captured evidence. |
| `BLOCKED` | It cannot progress until an external dependency is resolved; the blocking reason is named. |

## Runtime platform

| Component | State | Evidence / blocking reason |
| --- | --- | --- |
| Native core build (C++20, NDK 27) | `UNIT_TESTED` | 72 host tests locally (`scripts/build_host_tests.sh`); APK packages `libarachnid_native.so` (CI run `47427413694`) |
| PE32/PE32+ inspection | `UNIT_TESTED` | `pe_image.cpp` + host tests; used on real files only when a user imports one |
| Safe archive extraction | `UNIT_TESTED` | traversal/symlink/bomb/overwrite tests; `.tar.gz` added with CRC-32/ISIZE, ustar + GNU long names, PAX refused |
| ELF header inspection | `UNIT_TESTED` | `elf_image.cpp`; AArch64 vs x86-64, 4 KB vs 16 KB `PT_LOAD` alignment, truncated and non-ELF input |
| ARM64 translator build (Box64 v0.4.4) | `INTEGRATION_TESTED` | ndk r27d + aarch64-linux-gnu builds in CI run `47521833141`; the arm64 Linux build executed an x86-64 program (exit 42, stdout captured) under qemu-aarch64 |
| Android arm64 runtime binary in the APK | `NOT_IMPLEMENTED` | the NDK build succeeds, but the binary is not packaged and has never run on a device |
| PE32 execution loader (map, relocate, bind imports) | `UNIT_TESTED` | `native/src/pe/pe_loader.cpp`; 5 host tests against a synthetic i386 image with real imports and relocations; suite is 77 tests |
| PE32 probe handed to Box64 / host loader | `INTEGRATION_TESTED` (failure recorded) | run `47524608238`: `BOX64 Error: Reading elf header … Try to launch natively instead`; host loader `Exec format error`; `runtime/builds/pe-attempt.json` |
| Wine 10.0 built with WoW64 (x86-64 host) | `INTEGRATION_TESTED` | run `47528857540`: configure/make/install exit 0; `i386-windows` PE modules present |
| Wine 10.0 cross-configured for aarch64 | `IMPLEMENTED` (configure only) | configure exit 0 with `--with-wine-tools`; `make` exit 2 — not a port |
| PE32 executed under Wine | `BLOCKED` | Wine mapped the PE and entered "experimental wow64 mode", then failed loading its own `ntdll.dll.so` (`c0000135`), exit 1, no probe output |
| 32-bit x86 Windows PE execution | `BLOCKED` | no Windows API implementation exists for Android; Wine has no bionic build — see `docs/M1_EXECUTION_ARCHITECTURE.md` |
| 32-bit x86 test program (`tests/win32`) | `UNIT_TESTED` | builds as PE32/i386 in CI with a recorded digest; **never executed** |
| Component acquisition policy | `UNIT_TESTED` | allow-listed HTTPS hosts, mandatory measured SHA-256, 512 MiB cap, source archives refused, `DOWNLOADED` never equals verified |
| Stack readiness preflight | `UNIT_TESTED` | per-component readiness from installed integrity + policy; cannot report ready while anything is unverified |
| Component downloader (redirects, streaming digest, size cap) | `IMPLEMENTED` | code complete; **never executed**, because this environment cannot reach the release hosts |
| Artifact audit (download + SHA-256 + contents) | `INTEGRATION_TESTED` | workflows/component-audit.yml run `47516143051` downloaded 4 artifacts and committed `component-audit.json`; DXVK matched its published digest |
| DXVK 3.2 acquisition | `IMPLEMENTED` | digest measured from real bytes and cross-checked; no on-device download yet |
| Box64 / FEX / Wine / Turnip acquisition | `BLOCKED` | no ARM64 Android artifact published — see `COMPONENT_CATALOG.md` |
| SHA-256 | `UNIT_TESTED` | NIST vectors in host tests |
| Device / CPU / memory / storage probe | `IMPLEMENTED` | compiles and runs on device only; **no device result recorded yet** |
| Vulkan capability probe | `IMPLEMENTED` | compiles for arm64; `VK_KHR_swapchain`/maintenance1/queue checks unit-tested at the rules level; **never executed on Adreno 750** |
| Process manager (posix_spawn, pipes, timeouts) | `UNIT_TESTED` | host tests; working-directory override returns `UNSUPPORTED` below API 34 |
| Android W^X execution probe | `IMPLEMENTED` | code path exists; result on Android 16 unknown |
| JNI bridge (13 JSON functions) | `IMPLEMENTED` | compiled into the APK and called by the app at startup; no device log captured yet, so it is not promoted |

## Game-specific layer (this phase)

| Component | State | Evidence / blocking reason |
| --- | --- | --- |
| Game definition for The Amazing Spider-Man (2012) | `UNIT_TESTED` | `runtime/games/the-amazing-spider-man-2012.json`, parsed by the controller |
| Installation validator (six-stage ladder) | `UNIT_TESTED` | 16 tests in `GameInstallValidatorTest` |
| Bounded folder inventory | `IMPLEMENTED` | code written; no instrumented test yet |
| Validation screen | `IMPLEMENTED` | Compose UI, built and packaged in CI; never seen on a device |
| Launch planner game gates (installation + Steam) | `UNIT_TESTED` | `GameLaunchGateTest`, 5 tests |
| Version identification | `IMPLEMENTED` | mechanism works and is tested; **zero fingerprints are bundled**, so every real installation reports `Unknown` |
| Game file import (SAF) | `IMPLEMENTED` | existing `v0.1.0` path; unit-tested indirectly |
| Save-system compatibility | `BLOCKED` | saves go through Steam Cloud (`userdata/212580/remote`) |
| Graphics settings that affect the game | `NOT_IMPLEMENTED` | the app's profiles are not consumed by any renderer |
| Touch controls | `NOT_IMPLEMENTED` | no input backend exists |
| Controller mapping | `NOT_IMPLEMENTED` | no input backend exists |
| Audio | `NOT_IMPLEMENTED` | no audio backend; Wwise is not present |
| Cutscene playback (CRI Sofdec2) | `NOT_IMPLEMENTED` | decode path unknown, needs a legally owned copy to investigate |

## Execution stack

| Layer | State | Blocking reason |
| --- | --- | --- |
| x86 → ARM64 translation (Box64/FEX) | `BLOCKED` | no verified ARM64 build recorded in the catalogue; nothing is bundled |
| Windows compatibility layer (Wine lineage) | `BLOCKED` | same reason: `wine-wow64-arm64` is `0.0.0-unbundled`, `downloadUrl: null` |
| Direct3D 9 → Vulkan (DXVK) | `BLOCKED` | `dxvk-arm64` unbundled; Adreno 750 behaviour unknown |
| Vulkan driver (Turnip or stock Adreno) | `BLOCKED` | `turnip-adreno` unbundled; stock Adreno driver capabilities unmeasured |
| **Steam DRM / authentication** | `BLOCKED` | Arachnid does not bypass DRM; a signed-in Steam client inside the prefix is required |
| Launch attempt for this title | `BLOCKED` | everything above |
| Game boot (frames rendered) | `NOT_IMPLEMENTED` | **never attempted** |
| Gameplay verified | `NOT_IMPLEMENTED` | — |

## Compatibility status of the title itself

| Field | Value |
| --- | --- |
| Status | `NOT_TESTED` |
| Evidence | none |
| Known issues (documented, from PC sources) | 60 fps cap with fixed 60 Hz tick, streaming stutter and crashes, FOV value tied to bugs, mouse speed tied to frame rate |
| Last tested runtime | `v0.1.0` platform — cannot launch Windows programs |
| Recommended preset | `BALANCED` (a default, not a recommendation that the game runs) |

## How a row gets promoted

1. `IMPLEMENTED` → `UNIT_TESTED`: add tests that run in CI, then quote the run id.
2. `UNIT_TESTED` → `INTEGRATION_TESTED`: exercise the real pair (e.g. import a
   PE and validate it) and attach the log or screenshot to the PR.
3. `INTEGRATION_TESTED` → `DEVICE_TESTED`: install the APK on the POCO F7 Pro and
   record `adb logcat` output.
4. → `GAME_VERIFIED`: only with a captured frame plus a stated capture method.
   Process start alone is not a boot; a file scan is not a launch.

No row in this file currently exceeds `UNIT_TESTED`, and none is ever promoted by
a successful build.
