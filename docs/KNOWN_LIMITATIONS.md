# Known limitations

This document is deliberately blunt. A built APK is not a working Windows game
runtime, and this project will not describe itself as one until the missing
pieces exist and have been tested on hardware.

## Execution: nothing runs yet

1. **No Windows compatibility layer.** Wine/WoW64 is not bundled, built, or
   linked. The runtime catalogue lists `wine-wow64-arm64` as *unbundled* with no
   download URL, because no verified ARM64 build is recorded for this project.
2. **No CPU translation backend.** Box64 and FEX are listed as unbundled
   candidates. Their absence is reported by the launch planner as a blocking
   step, not worked around.
3. **No graphics translation.** DXVK is not present. Vulkan is probed and
   reported, but nothing translates Direct3D calls into it yet.
4. **Android blocks `execve()` from app-writable storage** (API 29+). The
   diagnostics screen runs a real probe and shows the result. Any future runtime
   must therefore be packaged inside the APK native library directory or loaded
   in-process as a shared library — a plain ELF executable placed in app storage
   cannot be started.
5. **No runtime launcher binary** exists, so even a fully satisfied plan has
   nothing to spawn. The launch planner reports this as a failing step.

## Compatibility reporting

* The Amazing Spider-Man (2012) is **not tested**. It is seeded in the
  compatibility catalogue with status `NOT_TESTED` and its known requirements.
* A launch attempt can raise a title to `LAUNCHES` at most. `MAIN_MENU`,
  `IN_GAME`, and `PLAYABLE` require evidence strings (`frame:`, `gameplay:`,
  `verified:`) that only come from real observation.
* No FPS, frame-time, temperature, or battery measurement is reported, because
  no frame is ever rendered.

## Device coverage

* Only `arm64-v8a` is built. There is no 32-bit x86 translation for 32-bit ARM
  hosts and no x86_64 host support.
* The Vulkan probe reads the platform loader. It cannot test vendor-specific
  behaviour (Adreno quirks, Mali differences) beyond advertised capabilities.
* Turnip is only mentioned; switching Vulkan drivers on a production device is
  not supported and is not attempted.
* Thermal readings depend on `/sys/class/thermal`, which some devices restrict.
* System properties such as `ro.soc.model` are read on a best-effort basis and
  may be empty on hardened builds.

## Import and storage

* Game files are accessed through the Storage Access Framework only. A tree that
  the user revokes access to becomes unreadable; the library reports the entry
  as unavailable rather than silently failing.
* Executables larger than 128 MiB are rejected by the inspector to bound memory
  use. Hashing is skipped above 256 MiB and reported as "not computed".
* Directory scans stop at depth 4 and 4000 entries, and at 200 executables.
* Archives are read from paths inside app storage; SAF URIs are copied in first.
  There is no streaming extraction straight from a content URI yet.
* Removing a library entry never deletes the user's game files.

## Runtime installation

* Only packages whose digest matches a manifest value are installed. The bundled
  manifest has no digests, so in practice no component can be installed yet —
  that is the correct behaviour, not a bug.
* There is no resumable download manager, because there is nothing to download.
* Rollback after a failed extraction is limited to removing the component
  directory; a partially extracted tree is never marked verified.

## Build and distribution

* The published APK is **debug-signed**. No release keystore is committed.
* Release builds enable R8 and resource shrinking but are not part of the default
  CI artifact path yet.
* There is no Gradle wrapper in the repository; CI installs Gradle 8.11.1.
* Instrumented (on-device) tests are not part of CI: no device is attached to the
  runner, and emulator results would not prove anything about an Adreno 750.

## Legal

* No copyrighted game data is included or downloaded. Users must supply their own
  legally obtained installation.
* No GPL/LGPL source is embedded. Wine (LGPL-2.1-or-later) is neither bundled nor
  linked; doing so would impose obligations this project has not taken on.
