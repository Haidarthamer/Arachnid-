# PROJECT ARACHNID

Arachnid is an Android ARM64 application for inspecting, preparing, and eventually
running Windows PC games on Android hardware. It is built as a modular
compatibility platform, not a single-game wrapper.

**Current state: the platform foundation is implemented and verified; game
execution is not.** This repository contains no Wine, Box64, FEX, DXVK, or Mesa
binaries, and the app deliberately refuses to claim a game can run until a
verified translation stack exists on the device. See
[docs/KNOWN_LIMITATIONS.md](docs/KNOWN_LIMITATIONS.md) for the precise list of
what is and is not working.

> **The Amazing Spider-Man (2012) compatibility has not been verified.**
> The title cannot be started with this build: no x86 translation backend and no
> Windows compatibility layer are installed, so the launch planner blocks the
> attempt and records why.

## Status of the target title

Arachnid is being developed as a compatibility runtime for **The Amazing
Spider-Man (2012)** (Beenox / Activision, Goliath Engine, 32-bit x86, Direct3D
9.0c, Wwise audio, Criware cutscenes, Steam DRM). The user supplies their own
legally obtained copy; nothing is downloaded or redistributed.

| Question | Answer today |
| --- | --- |
| Detects and validates a game folder | Yes — six-stage evidence ladder, `docs/COMPATIBILITY_MATRIX.md` |
| Runs the game | **No.** Wine, x86 translation and DXVK are missing; the planner blocks |
| Can download any runtime component | One of five — DXVK 3.2, with a digest measured from real bytes. See [`docs/COMPONENT_CATALOG.md`](docs/COMPONENT_CATALOG.md) |
| Component digests come from actual downloads | Yes — `.github/workflows/component-audit.yml` hashes what it fetches and commits the record |
| Next boot milestone | Defined, with blockers, in [`docs/BOOT_MILESTONE.md`](docs/BOOT_MILESTONE.md) |
| Compatibility status | `NOT_TESTED` — it has never been executed by Arachnid |

Read [`docs/TECHNICAL_AUDIT.md`](docs/TECHNICAL_AUDIT.md) for the evidence-based
investigation and [`docs/RISKS.md`](docs/RISKS.md) for what is likely to break
first.

## What works today

| Area | Status | Where |
| --- | --- | --- |
| Native C++20 core (PE, ELF, ZIP, tar.gz, SHA-256, JSON, processes) | Implemented, 72 host tests passing | `native/`, `scripts/build_host_tests.sh` |
| Windows PE32/PE32+ inspection | Implemented (headers, sections, RVA map, imports, exports, checksum, entropy) | `native/src/pe/pe_image.cpp` |
| Safe archive extraction | Implemented (traversal, symlink, bomb, overwrite protection) | `native/src/archive/` |
| Device, CPU, memory, thermal, storage detection | Implemented | `native/src/device/` |
| Vulkan capability probing | Implemented (instance, device, extensions, features, memory) | `native/src/gpu/vulkan_probe.cpp` |
| Native process management | Implemented, including Android W^X probing | `native/src/process/` |
| Runtime manifest + integrity verification | Implemented, manifest-driven, refuses unverifiable packages | `runtime/manifests/`, `core/`, `native/src/runtime/` |
| Game library, PE metadata, per-game profiles | Implemented | `app/` |
| Game-specific installation validation (Spider-Man 2012) | Implemented, 16 JVM tests | `core/.../GameInstall.kt`, `runtime/games/` |
| Compose UI (Home, Library, Details, Runtime, Settings, Diagnostics, About) | Implemented | `app/src/main/java/com/arachnid/runtime/ui/` |
| Wine / WoW64 integration | **Not present** | — |
| x86/x86-64 CPU translation | **Not present** | — |
| DXVK / D3D9 translation | **Not present** | — |
| Audio and controller runtime path | **Not present** (settings stored, no backend consumes them) | — |

## Download

A debug-signed APK is attached to
[release `v1.0.0-beta.1`](https://github.com/Haidarthamer/Arachnid-/releases/tag/v1.0.0-beta.1)
(beta: container import, initialisation and preflight — experimental, no PE has executed),
to [`v0.4.0`](https://github.com/Haidarthamer/Arachnid-/releases/tag/v0.4.0)
(measured component acquisition) and to the earlier
[`v0.3.0`](https://github.com/Haidarthamer/Arachnid-/releases/tag/v0.3.0),
[`v0.2.0`](https://github.com/Haidarthamer/Arachnid-/releases/tag/v0.2.0) and
[`v0.1.0`](https://github.com/Haidarthamer/Arachnid-/releases/tag/v0.1.0).

### v0.4.0

| Item | Value |
| --- | --- |
| File | `app-debug.apk`, 59,037,313 bytes |
| SHA-256 | `612478f9b6c460510ac916037b74aceac045e55dc4efa02ca0b2525096c3a028` |
| Built from | commit `0cd5c67` by workflow run `47517777983` |
| Tests that gated the upload | 72 native host tests, 82 JVM/Android unit tests (8 suites) |

### v0.2.0

| Item | Value |
| --- | --- |
| File | `app-debug.apk`, 58,842,454 bytes |
| SHA-256 | `4e3fe7f6154aad731ddba995f5b19b8b0d3a0e27bab0b2aa7c694476ba17b4b5` |
| Built from | commit `987c591` by workflow run `47512115985` |
| Tests that gated the upload | 58 native host tests, 60 JVM/Android unit tests (7 suites) |

### v0.1.0 (historical)

The first release, kept as a milestone. `app-debug.apk`, 58,629,685 bytes,

| Item | Value |
| --- | --- |
| SHA-256 | `34f3fd88655d2005825999ccaa22f55b0617d9adfc0cc670519731376a920c2d` |
| Built from | commit `bdac0c2` by workflow run `47427413694` |
| ABIs | `arm64-v8a` only; every `PT_LOAD` segment is 16 KB-page aligned |
| Tests that gated the upload | 58 native host tests, 40 JVM/Android unit tests |

Install it with `adb install app-debug.apk`, or copy it to the phone and allow
installation from unknown sources. It is signed with the Android debug key, so it
is suitable for testing only. `docs/BUILD_REPORT.md` records exactly what CI ran
and what it verified.

**What the APK will and will not do:** it installs, it probes your device, GPU and
Vulkan driver, it inspects Windows executables you import, and it manages runtime
components. It will *not* start a Windows game, because no translation stack is
bundled. The Amazing Spider-Man (2012) remains unverified.

## Build

The build runs on Linux or macOS with JDK 17, the Android SDK (platform 36,
build-tools 36.0.0), NDK 27.2.12479018, and CMake 3.22.1. Gradle 8.11.1 is used
by CI; a wrapper is not committed.

```sh
# Native host tests (no Android tooling required)
bash scripts/build_host_tests.sh

# Android build + JVM unit tests
gradle :core:test :app:testDebugUnitTest :app:assembleDebug
bash scripts/verify_apk.sh app/build/outputs/apk/debug/app-debug.apk
```

CI (`.github/workflows/build.yml`) runs the same steps, uploads
`arachnid-debug-apk`, and on a tag or a manual dispatch with `publish_tag` it
attaches the verified APK to a GitHub release. The APK is debug-signed; no
release key is committed. [`docs/BUILD_REPORT.md`](docs/BUILD_REPORT.md) holds
the measured results of the run that produced the published APK.

## Design rules this repository follows

1. No invented download URLs and no invented checksums. A component without a
   verified digest cannot be installed from the network.
2. No fake integrations. Wine, Box64, DXVK, and Turnip appear in the runtime
   manifest as *unbundled* components with an explanation, not as working
   features.
3. No compatibility claim without evidence. A launch attempt can raise a title
   to "Launches" at most; rendering and gameplay labels require matching
   evidence strings (`core/.../Compatibility.kt`).
4. Imported files are untrusted input: every path, header, and archive member is
   bounds checked before use.

## Documentation

* [Technical audit](docs/TECHNICAL_AUDIT.md)
* [Compatibility matrix](docs/COMPATIBILITY_MATRIX.md)
* [Risks](docs/RISKS.md)
* [Architecture](docs/ARCHITECTURE.md)
* [Architecture decisions](docs/ARCHITECTURE_DECISIONS.md)
* [Reference projects](docs/REFERENCE_PROJECTS.md)
* [Building](docs/BUILDING.md)
* [Installation](docs/INSTALLATION.md)
* [Runtime guide](docs/RUNTIME_GUIDE.md)
* [GPU compatibility](docs/GPU_COMPATIBILITY.md)
* [CPU translation](docs/CPU_TRANSLATION.md)
* [Game compatibility](docs/GAME_COMPATIBILITY.md)
* [Testing](docs/TESTING.md)
* [Build report](docs/BUILD_REPORT.md)
* [Known limitations](docs/KNOWN_LIMITATIONS.md)
* [Third-party licences](THIRD-PARTY-LICENSES.md)
* [Changelog](CHANGELOG.md)

## Licence

Project Arachnid's own source is MIT licensed. Third-party components keep their
own licences; see [THIRD-PARTY-LICENSES.md](THIRD-PARTY-LICENSES.md).
