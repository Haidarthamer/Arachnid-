# M1 — execution architecture

M1 asks one question: **can Arachnid execute a 32-bit x86 Windows program on
ARM64 Android using binaries it builds itself?**

This page records the architecture comparison, the decision, and the evidence.
The evidence is produced by `.github/workflows/runtime-build.yml`; every number
below is copied from `runtime/builds/*.json`, which CI commits to the repository.

## What the execution chain actually requires

| Requirement | Consequence for the design |
| --- | --- |
| 32-bit x86 PE (the game is `IMAGE_FILE_MACHINE_I386`) | A translator that handles **32-bit guest code**, or a 64-bit host layer that can load 32-bit PE images (Wine's WoW64 mode). |
| Android bionic, not glibc | A glibc build of anything is not usable in the APK, however well it builds. Two builds are needed: one to test on Linux, one for the device. |
| Android forbids `execve` of files in the app's data directory (targetSdk ≥ 29) | The runtime binary must live in `nativeLibraryDir`, i.e. be packaged as `lib/arm64-v8a/lib*.so` inside the APK. That is a packaging requirement, not a build one. |
| 16 KB page size on Android 15+ devices | Every `PT_LOAD` segment of anything we ship must be ≥ 0x4000 aligned, exactly like the app's own libraries (`verify_apk.sh` already enforces this for the APK). |
| Windows API surface (kernel32, user32, d3d9) | The translator alone cannot run a PE; it needs an implementation of Windows, i.e. Wine. |
| JNI + process management | The app already has `posix_spawn`, pipes and timeouts in native code; the runtime process can be driven the same way. |

## Candidates

### A. Box64 + Wine WoW64 — **chosen**

* Box64 translates x86-64 guest code to ARM64 with a dynarec, is MIT licensed, and
  builds for Android.
* Wine's WoW64 mode lets a 64-bit Wine host load 32-bit PE images, which removes
  the need for a separate 32-bit (box32) translator for most of the chain.
* Measured, in this repository:

| Build | Result | Size | SHA-256 |
| --- | --- | ---: | --- |
| Box64 v0.4.4, arm64 **Linux** (`aarch64-linux-gnu-gcc`) | built, **executed x86-64** (see below) | 76,997,056 B | `9d64747ffcdf…` |
| Box64 v0.4.4, arm64 **Android** (NDK r27d, `arm64-v8a`, API 29) | built, ELF PIE, interpreter `/system/bin/linker64` | 70,755,912 B | `9065a54be65c…` |

The Android artifact is a real Android binary — the build log records the NDK
version and the interpreter. It is *not* a source archive relabelled.

### B. FEX-Emu + Wine — rejected for M1

FEX is a strong x86-64 translator, but it targets Linux user space (guest
`libc`, signal frames, `/proc`), publishes no release assets
(`docs/COMPONENT_CATALOG.md`), and has no bionic port. Adopting it would mean
porting a second runtime before anything executes.

### C. QEMU user-mode TCG — rejected as the shipping path

QEMU can execute x86 on ARM64 without JIT-forbidden code, but it is far slower
than a dynarec for this workload and has the same bionic/exec constraints. It is
still the honest way to run an ARM64 Linux binary on a CI runner, so the build
workflow uses `qemu-aarch64` purely as a test harness.

### D. Hangover / ARM64EC (Windows-on-ARM) — not applicable

ARM64EC and x86-on-ARM Windows translation live inside Windows 11 on ARM. They
cannot be used from an Android app.

### E. Third-party packaged runtimes (Winlator's stack) — rejected

Extracting binaries out of someone else's APK is not a legitimate acquisition
path, and it would make licensing unverifiable. `docs/COMPONENT_CATALOG.md`
records the rejection.

## Reproducibility caveat

Builds are **not yet reproducible**: two runs of the same commit produced
different digests for the same binaries (Box64 arm64 Linux `6d7ddf35…` in run
`47520959867`, `9d64747f…` in run `47521833141`). Embedded build IDs, timestamps
and debug links all vary. So the recorded hash identifies *the exact binary that
was tested*, not a canonical one. Making the build bit-reproducible
(`-ffile-prefix-map`, `--build-id=sha1` derived from inputs, `SOURCE_DATE_EPOCH`)
is required before a digest can serve as a manifest pin.

## The blocker that architecture cannot fix: Wine on bionic

Box64 builds for Android today (evidence above). Wine does not: it has no
Android build, and Android refuses to `execve` binaries from the app data
directory, so "download Wine and run it" cannot work even in principle. Wine has
to be *linked into* the app or executed from `nativeLibraryDir`, and its POSIX
layer has to be adapted to bionic. That is a porting project measured in months,
not a download.

Consequence, stated plainly: **a 32-bit Windows PE cannot be executed by
Arachnid today**, because the Windows API implementation is missing. The
translator half of the chain is real and now measured; the Windows half is not.

## What the CI proves, and what it does not

Proved by `runtime-build.yml` (run `47521833141`, evidence in `runtime/builds/`):

1. The ARM64 translator builds from the measured source archive, for Linux and
   for Android (NDK r27d, bionic, `arm64-v8a`).
2. **The arm64 translator executes x86-64 code.** Under `qemu-aarch64` the
   Linux arm64 build ran `tests/linux/hello_x86_64.c`, exit code **42**,
   with this captured stdout:

   ```
   arachnid-m1: hello from x86-64
   arachnid-m1: sum=5050
   arachnid-m1: pointer=8 bytes
   arachnid-m1: clock=nonzero
   arachnid-m1: done
   ```

   The report records `"passed": true`, the translator's SHA-256
   (`9d64747ffcdf4da1…`) and the guest's
   (`d0372923b327fa53…`).
3. A 32-bit x86 Windows test program builds from `tests/win32/hello_x86.c`:
   PE32, i386, 114,973 B, `0a501a67828b…`.

Not proved, and not claimed:

* That the Android build of Box64 runs on a phone. It has never been executed on
  a device.
* That any PE runs. The test PE has never been executed, because no Windows API
  implementation is available.
* Anything about graphics. DXVK on Adreno is untouched by M1.

## Steam

The test program in `tests/win32/` is written for exactly this purpose and
contains no third-party code. The Amazing Spider-Man's Steam build is not
modified, patched or inspected for DRM. Even with a complete runtime, starting the
game requires a legitimately authenticated Steam client inside the same Windows
environment; Arachnid does not implement, and will not implement, any bypass. If
that requirement cannot be met with a legitimate client, the honest result is that
the title cannot be started, and it will be reported as such.
