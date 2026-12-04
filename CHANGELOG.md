# Changelog

All notable changes to Project Arachnid. Versions follow semantic versioning;
the project is pre-1.0, so the platform contract is still moving.

## [0.1.0] — 2026-12-04

First honest foundation release. Game execution is **not** available in this
build; see `docs/KNOWN_LIMITATIONS.md`.

### Built

First artifact: debug APK `app-debug.apk` (58,625,929 bytes, SHA-256
`6ace98d6…4202948a5`) attached to release `v0.1.0`, produced by workflow run
`47423840649` from commit `8f72c0d`. Native host tests 58/58, JVM and Android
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
