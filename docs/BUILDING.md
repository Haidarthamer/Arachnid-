# Building

## Requirements

| Tool | Version used | Notes |
| --- | --- | --- |
| JDK | 17 | AGP 8.9.2 requires 17+ |
| Android SDK platform | 36 | `compileSdk`/`targetSdk` |
| Android build-tools | 36.0.0 | |
| Android NDK | 27.2.12479018 | pinned in `app/build.gradle.kts` |
| CMake | 3.22.1 | pinned via `externalNativeBuild` |
| Gradle | 8.11.1 | no wrapper is committed; CI installs this version |
| C++ compiler (host tests) | GCC 12+ / Clang 15+ | C++20 |
| Python | 3.8+ | generates archive fixtures for the native tests |
| binutils (`readelf`) | any | used by `scripts/verify_apk.sh` |

## Native host tests (no Android tooling)

```sh
bash scripts/build_host_tests.sh
```

This compiles `native/src/**` plus `native/tests/**` with `-std=c++20 -Wall
-Wextra -Wpedantic -Werror`, generates ZIP fixtures with
`native/tests/make_fixtures.py`, and runs the suite. Expected output ends with:

```
58 passed, 0 failed, 58 total
```

The same sources build inside the APK through `native/CMakeLists.txt`; the host
build deliberately excludes `src/jni/jni_bridge.cpp` (Android-only) and uses the
`vulkan_probe.cpp` stub branch.

## Android build

```sh
# JVM domain tests
gradle :core:test

# Android unit tests and debug APK
gradle :app:testDebugUnitTest :app:assembleDebug

# Structural verification
bash scripts/verify_apk.sh app/build/outputs/apk/debug/app-debug.apk
```

Outputs:

* `app/build/outputs/apk/debug/app-debug.apk` — debug-signed, installable
* `app/build/intermediates/merged_native_libs/.../libarachnid_native.so` — arm64-v8a

### What the verification script checks

1. `lib/arm64-v8a/libarachnid_native.so` exists and no other ABI is packaged.
2. `assets/runtime-catalog.json` and `assets/KNOWN_LIMITATIONS.md` are present.
3. Every `PT_LOAD` segment of every packaged `.so` has alignment ≥ `0x4000`
   (16 KB), which Android 16 devices and Play's 16 KB requirement need.
4. The manifest binary is present and readable.

If a check fails the script exits non-zero, so CI fails instead of publishing an
APK that would be rejected at install or run time.

## CI pipeline

`.github/workflows/build.yml` has three jobs:

1. **native-tests** — host C++ suite, uploads `native-tests.log`.
2. **build-apk** — JDK 17, SDK/NDK/CMake install, `:core:test`, app build and
   unit tests, APK verification, artifact upload (`arachnid-debug-apk`),
   diagnostics upload. On failure, the log tail is posted as a pull-request
   comment (see `.github/actions/report-failure`).
3. **publish** — on a tag or a published release, attaches the APK to the GitHub
   release. The APK stays debug-signed; no key material is stored in the
   repository.

## Release builds

```sh
gradle :app:assembleRelease
```

R8 and resource shrinking are enabled. The release variant currently uses the
debug signing config so an installable artifact can be produced without
committing secrets. Supply your own keystore through `signingConfigs` before any
public distribution.

## Troubleshooting

| Symptom | Cause | Action |
| --- | --- | --- |
| `NDK not configured` | `ndkVersion` not installed | `sdkmanager "ndk;27.2.12479018"` |
| `CMake 3.22.1 not found` | missing SDK CMake | `sdkmanager "cmake;3.22.1"` |
| `libarachnid_native.so` missing from APK | CMake configure failed | run with `--stacktrace` and read the `externalNativeBuild` output |
| Native tests fail only in CI | compiler version differences | headers must include what they use (`<cstdint>`, `<algorithm>`, …) |
