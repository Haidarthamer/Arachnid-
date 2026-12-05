# Changelog

All notable changes to Project Arachnid. Versions follow semantic versioning;
the project is pre-1.0, so the platform contract is still moving.

## [1.0.0-beta.1] — 2026-12-05

First beta build with container management. Experimental; no PE has executed.

### Added

- Container screen: import a user-supplied rootfs archive (tar.gz) through SAF,
  digest the copied bytes, extract with the native tar.gz reader, and report the
  file count; initialise the container layout; show the launch preflight computed
  from files that actually exist on disk (`usr/local/bin/box64`, the wine loader).
- `ContainerState` persisted in `state/container.json`.
- `ArachnidController.importRootfs`, `initializeContainer`, `diagnoseExecutable`
  (maps a PE and reports unresolvable imports via the native loader).

### Released

| Item | Value |
| --- | --- |
| File | `app-debug.apk`, 59,144,854 bytes |
| SHA-256 | `2572948b4cc1c8402a8d7367a55adb1ff4704b804a1e06f60942915083a62b4f` |
| Built from | commit `af7c72d`, workflow run `47534276115` |
| Release | `v1.0.0-beta.1` |

### Honest status

- No rootfs is bundled or redistributed: Arachnid does not ship a Linux userland.
- No PE has executed; the beta says so on the launch preflight card.
- The Amazing Spider-Man remains `NOT_TESTED`.

## [0.7.0] — 2026-12-05

Upstream integration, grounded in the actual Winlator commit rather than a summary.

### Added

- `core/.../ContainerRuntime.kt`: `UpstreamPins` (winlator commit
  `30aafbd`, box64 0.4.5 archive + binary digests, MIT), container layout,
  the exact glibc-loader launch argv, box64 dynarec/Vulkan environment and a
  preflight that names missing pieces. Four JVM tests.
- `docs/UPSTREAM_INTEGRATION.md`: measured facts about the pinned components and
  the consequence — Winlator's box64 is a **glibc** binary
  (`interpreter …/rootfs/lib/ld-linux-aarch64.so.1`, `NEEDED libc.so.6`), so it
  cannot run inside an app process; the rootfs is mandatory.

### Not claimed

The rootfs and Wine are not present, so no container can start and no PE has
executed. The game remains `NOT_TESTED`.

## [0.6.0] — 2026-12-05

Wine + WoW64 feasibility, measured. Wine builds with 32-bit PE support; the probe
still does not execute.

### Results

- Wine 10.0 built from the audited tag archive (digest `b3edf134…`, matches the
  audit), configured `--enable-win64 --enable-archs=i386`, `make` and
  `make install` both exit 0, 32-bit `i386-windows` PE modules present.
- Executing `hello_x86.exe`: Wine mapped the image and logged
  "experimental wow64 mode", then failed with
  `failed to load …/x86_64-unix/ntdll.dll.so error c0000135`. Exit 1, no output.
  **The PE did not execute.**
- aarch64 cross-configure succeeds with `--with-wine-tools`; the aarch64 `make`
  fails (exit 2). Configure is not a port.

### Added

- `scripts/build_wine.py` + two workflow stages, with recorded configure
  arguments, toolchain, `wow64Enabled` evidence from built modules, and a
  `WINEDEBUG=+loaddll` trace when execution fails.

### Not claimed

No PE has executed anywhere, nothing has run on Android, and the game remains
`NOT_TESTED`.

## [0.5.0] — 2026-12-05

M1 implementation: a PE32 execution loader, a measured attempt to run the probe,
and an honest result — no PE has executed yet.

### Added

- `native/src/pe/pe_loader.cpp`: maps a PE32 image (sections, base relocations,
  import directory), binds imports through a resolver and returns the exact list
  of symbols the host could not provide. Five host tests cover mapping, IAT
  patching, relocation at a non-preferred base, unresolved imports, and refusal
  of PE32+ / unrelocated images. Native suite: 77 tests.
- JNI `nativeLoadPe32File` (14 entry points) and `NativeBridge.loadPe32Image`,
  decoding into `PeLoadReport`.
- `runtime-build.yml` now attempts to execute the PE32 probe through the ARM64
  translator and through the host loader, recording both exit codes and messages
  in `runtime/builds/pe-attempt.json`.
- `docs/M1_EXECUTION_ARCHITECTURE.md`: approach A vs B checked against the
  platform (bionic symbols, linker namespaces, `execve`, `nativeLibraryDir`,
  16 KB pages), with the smallest next experiment stated.

### Results

| Item | Value |
| --- | --- |
| Box64 arm64 Linux, executes x86-64 | pass, exit 42 (run `47524608238`) |
| Box64 arm64 Android (NDK r27d) | built, 70,755,912 B |
| PE32 probe built | PE32/i386, 114,973 B |
| PE32 probe executed | **no** — `peExecuted: false` |

### Not claimed

No PE has run on any platform, no runtime has run on a device, and the APK does
not contain the runtime binary. The Amazing Spider-Man remains `NOT_TESTED`.

## [0.4.0] — 2026-12-05

Digests are now measured, not copied. Every runtime artifact in the catalogue was
downloaded, hashed and listed, and the loader refuses anything whose digest was
never measured.

### Added

- `.github/workflows/component-audit.yml` + `scripts/audit_components.py`: downloads
  each listed artifact, hashes the bytes that arrive, records size, entry count,
  the DLLs and licence files inside the archive, and commits
  `runtime/manifests/component-audit.json`. A digest that disagrees with the
  published expectation fails the job; an unreachable artifact is recorded as
  unreachable and gets no digest.
- Audit run `47516143051` measured four artifacts: DXVK 3.2 (18,662,088 B,
  `17449ed2…5692`, identical to the published digest, archive contains
  `x32/d3d9.dll`), Box64 v0.4.4 (19,670,099 B), FEX-2612 (2,953,373 B) and
  Wine 10.0 (51,935,194 B), each with its licence file listed.
- `ArtifactKind`: release binaries are installable; source archives are refused
  with a reason, because a source build has to be produced for Android.
- `AcquisitionPolicy` now requires a measured digest that agrees with the manifest,
  and refuses a disagreement rather than picking a winner.
- `RuntimeStackPreflight` / `StackReadiness`: per-component readiness computed from
  installed integrity and policy, shown as a "Runtime stack" card that cannot be
  green while anything is unverified.
- `ComponentAuditRecord` decoding plus tests that fail if the catalogue and the
  audit record ever disagree on a digest, size, or the self-test path.
- [docs/BOOT_MILESTONE.md](docs/BOOT_MILESTONE.md): the next milestone defined as
  "the game's executable starts and a frame is captured", with every blocker
  (B1–B6) and its evidence.

### Changed

- Catalogue schema 3 records `verifiedSha256`, `verifiedBytes`, `verifiedAt`,
  `verifiedBy`, `verificationRun`, `auditStatus`, `archiveMembers` and
  `archiveEntryCount` per component. Schema 1 and 2 stay readable.
- The runtime screen shows artifact kind, measured digest, who measured it, the
  audit result and the licence file found inside the archive.

### Released

| Item | Value |
| --- | --- |
| File | `app-debug.apk`, 59,037,313 bytes |
| SHA-256 | `612478f9b6c460510ac916037b74aceac045e55dc4efa02ca0b2525096c3a028` |
| Built from | commit `0cd5c67`, workflow run `47517777983` |
| Gating tests | 72 native host tests; 82 JVM unit tests in 8 suites |

### Not claimed

The game still does not run. DXVK is obtainable and its digest is real; Wine, Box64
and FEX exist only as source archives, so the stack preflight reports the launch
path as blocked.

## [0.3.0] — 2026-12-05

### Added

- Native `.tar.gz` reader (`tar_gz.cpp`): gzip CRC-32/ISIZE verification, POSIX
  ustar and GNU long-name support, PAX refused, entry paths routed through the
  existing archive path policy. Nine host tests; native suite is now 72 tests.
- Native ELF inspector (`elf_image.cpp`): class, machine, type, entry point,
  `PT_LOAD` minimum alignment and the 16 KB page-size check. Five host tests.
- JNI `nativeInspectElfFile` (13 entry points) and `NativeBridge.inspectElfFile`.
- `Acquisition` domain layer: provenance, allow-listed HTTPS policy, mandatory
  SHA-256, 512 MiB cap, `InstallTransaction` with `DIGEST_REJECTED`,
  `SELF_TEST_FAILED` and `ROLLED_BACK` that keep the previous version, and
  per-component self-tests (PE32 i386 for DXVK, AArch64 ELF for the rest).
- `ComponentDownloader`: hand-followed redirects, host re-checked per hop,
  streaming digest, `.part` staging, size cap, short-read detection.
- Runtime screen shows upstream project, artifact, digest source, acquisition
  state and a "Download and verify" action **only** for components with a real
  published artifact.
- [docs/COMPONENT_CATALOG.md](docs/COMPONENT_CATALOG.md): what exists upstream,
  with sizes and digests, and why four of five components cannot be acquired.

### Changed

- Runtime catalogue is schema 2 with acquisition provenance per component; schema 1
  entries remain readable (they simply have no acquisition data).

### Not claimed

The game still does not run. No component has been downloaded, extracted or
launched inside Arachnid, and no screenshot or frame exists.

## [0.2.0] — 2026-12-04

Game-specific layer: Phase 1 audit and the first compliance gates of the
Spider-Man (2012) port. The title still does not run; the runtime components
remain unbundled and unverified.

### Added

* `runtime/games/the-amazing-spider-man-2012.json` — evidence-bearing game
  definition: main executable, launcher, `GameLogic.dll`, `VideoDetection.dll`,
  intro videos, D3D9 import, Steam DRM, Wwise/Criware middleware, registry keys.
  Rows are marked `confirmed: false` where the source itself is uncertain.
* `core/.../GameInstall.kt` — installation validator with a six-stage evidence
  ladder (`NO_FILES` → `FILES_DETECTED` → `INSTALLATION_VALIDATED` →
  `RUNTIME_READY` → `LAUNCH_ATTEMPTED` → `BOOTED`). A launch attempt can never
  reach `BOOTED` without captured `frame:` evidence.
* Bounded folder inventory (6 levels, 20 000 files, truncation reported).
* Validation screen: stage ladder, missing/optional files, runtime readiness,
  graphics imports, DRM and middleware warnings, evidence list.
* Docs: `TECHNICAL_AUDIT.md`, `COMPATIBILITY_MATRIX.md`, `RISKS.md`, and a second
  part in `ARCHITECTURE.md`.

* `LaunchPlanner` game gates: an incomplete installation fails with the missing
  file names, and a Steam-protected title always yields a `Steam authentication`
  step that states Arachnid does not bypass DRM. 5 new JVM tests.

### Released

`v0.2.0` — `app-debug.apk`, 58,842,454 bytes, SHA-256
`4e3fe7f6…17b4b5`, built from commit `987c591` by run `47512115985`; 58 native
tests and 60 JVM/Android tests (7 suites) passed before upload.

### Unchanged

The `v0.1.0` platform, its native core, JNI bridge, tests and release.

## [0.1.0] — 2026-12-04

First honest foundation release. Game execution is **not** available in this
build; see `docs/KNOWN_LIMITATIONS.md`.

### Built

First artifact: debug APK `app-debug.apk` (58,629,685 bytes, SHA-256
`34f3fd88…920c2d`) attached to release `v0.1.0`, produced by workflow run
`47427413694` from commit `bdac0c2`. Native host tests 58/58, JVM and Android
unit tests 40/40, APK structure verified before upload. See
[docs/BUILD_REPORT.md](docs/BUILD_REPORT.md).

### Added

* Native C++20 core (`native/`) with a portable, host-testable library:
  * Defensive PE32/PE32+ inspector: DOS/COFF/optional headers, sections with
    Shannon entropy, RVA→file-offset mapping, import and delay-import tables
    with function counts, export table, stored-vs-computed checksum, subsystem
    and DllCharacteristics decoding, explicit error codes.
  * ZIP reader with ZIP64 support plus an independent RFC 1951 DEFLATE decoder,
    CRC-32 verification, and stored/deflate entries.
  * Safe archive extraction: traversal, drive-letter, UNC, reserved-name,
    symlink, entry-count, per-entry, total-size, and compression-ratio limits;
    atomic writes; no silent overwrite.
  * SHA-256 (FIPS 180-4) with NIST vectors in the test suite.
  * Strict JSON reader/writer used for manifests and JNI payloads.
  * Process manager using `posix_spawn` with pipe capture, timeout kill, process
    group teardown, zombie prevention, and output caps.
  * Device/CPU/memory/thermal/storage introspection.
  * Vulkan capability probing (instance, physical device, extensions, features,
    queue families, memory heaps, driver properties).
  * Runtime component integrity verification against manifest digests.
  * JNI bridge with per-call exception containment.
* JVM `:core` module: models, path policy, digest verification, runtime
  catalogue validation and planning, profile validation, launch planner,
  evidence-gated compatibility rules, and bundled seed catalogue.
* Android Compose application with Home, Game Library, Game Details, Runtime
  Manager, Settings, Diagnostics, and About screens; SAF-only file access.
* Runtime manifest (`runtime/manifests/runtime-catalog.json`) describing Wine,
  Box64, DXVK, and Turnip as *unbundled* components with explicit limitations.
* GitHub Actions pipeline: native host tests, JVM unit tests, APK build, APK
  structural verification (ABI, assets, 16 KB page alignment), artifact upload,
  release attachment, and failure reporting to the pull request.
* Documentation set under `docs/`.

### Changed

* Replaced the previous zip-archive prototype workflow with a source-based
  build. `PROJECT_ARACHNID_FIXED.zip` and the archive-extracting workflow were
  removed; the prototype's PE parser lived on as a rewritten, extended native
  component.

### Known gaps

* No Wine/WoW64, CPU translation, or DXVK integration, therefore no Windows
  process can be started. The launch planner reports this instead of failing
  silently.
* No audio or input runtime path; settings are stored but unused by a backend.
* The Amazing Spider-Man (2012) remains **not tested**.
