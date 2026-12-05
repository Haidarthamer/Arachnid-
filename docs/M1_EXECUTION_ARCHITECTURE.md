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

## Approach A vs B, checked against the actual platform

Two deliveries were compared, and the checks below are the ones that decide
between them. "Not verified" means exactly that: nobody has measured it.

| Check | A: Wine integrated/ported to bionic | B: Wine bits as shared libraries loaded by an app host | How it was checked |
| --- | --- | --- | --- |
| Bionic vs glibc symbols (`execinfo`, `backtrace`, `dlopen` paths) | Wine assumes a glibc/Linux userland; no bionic build exists upstream | Same assumption inside each library — packaging does not change it | no Android build exists in `wine-mirror/wine` (0 releases); source measured at 51,935,194 B |
| Wine loader / WoW64 for 32-bit PE | Needs a 64-bit unix side plus 32-bit PE support; on Linux/arm64 that 32-bit side has to come from a translator | Same | Wine 10.0 source inspected; no arm64 wow64 32-bit emulation ships with it |
| Box64 integration | Works: arm64 build executes x86-64 (proved) | `libbox64.so` has no documented library API for hosting PE images | Box64 builds and runs; loader API absent from the source tree |
| Android linker namespaces | System libs only; app-provided `.so` must not shadow vendor libs | Loading from `nativeLibraryDir` is fine, but Wine's interposition (its own `ntdll`/`kernel32`) collides with the namespace rules | Android linker behaviour, not measured on device |
| `execve` from app data | Forbidden for targetSdk ≥ 29 | Not needed: libraries load, they do not exec | platform rule; the 70 MB NDK binary therefore cannot simply be spawned |
| `nativeLibraryDir` executables | n/a | Usable: libraries there are extracted and executable | documented Android behaviour, not verified on device |
| 16 KB pages | Any shipped `.so` must be 0x4000-aligned | same | `verify_apk.sh` already enforces it for the APK |
| Remaining Linux userspace need | `/proc`, `mmap` W^X, threads, signals | same, inside the app sandbox | not measured |

Neither approach is deliverable today, and the reason is the same in both:
**there is no Wine for Android in any packaging**. Approach B (packaging as
shared libraries) removes the `execve` problem but not the porting problem, so it
is the right target shape once a bionic-capable Wine exists — and it is what the
next experiment below assumes.

## The PE attempt: exact result (run `47524608238`)

`runtime/builds/pe-attempt.json` records both attempts with their real output:

| Loader | Exit | Message |
| --- | --- | --- |
| `qemu-aarch64` + Box64 (arm64 Linux build) | 2 | `[BOX64] Error: Reading elf header of hello_x86.exe, Try to launch natively instead` |
| host Linux loader (x86-64 runner) | 126 | `cannot execute binary file: Exec format error` |

`"peExecuted": false`. Box64 loads ELF objects; a PE image needs a Windows
loader and a Windows API implementation. No compatibility status changes because
of this attempt.


## Wine + WoW64: what was actually built and what happened

Run `47528857540` (`runtime/builds/wine-wow64.json`, `wine-cross.json`).

### Stage 1 — build (pass)

| Item | Value |
| --- | --- |
| Source | `wine-10.0` tag archive, 51,935,194 B, `b3edf134…3ff7` — **matches the audit digest** |
| Configure | `--prefix=… --enable-win64 --enable-archs=i386`, exit 0 |
| Compiler | system gcc (x86-64) + `i686-w64-mingw32-gcc` for the PE side |
| `make` | exit 0 |
| `make install` | exit 0 |
| WoW64 proof | 32-bit PE modules really exist: `dlls/*/i386-windows/*.dll` (e.g. `acledit.dll`, `aclui.dll`, `activeds.dll`) |
| `wine` binary | ELF 64-bit x86-64 PIE, 27,384 B, `d458ab4d…2a1f` |

A successful configure was not treated as proof: the check is the presence of
built `i386-windows` PE modules, and they are there.

### Stage 2 — execute (fail, with a named cause)

Wine's own loader reached the probe and said so in the trace:

```
trace:module:map_image_into_view mapping L"\\??\Z:\…\hello_x86.exe" section /110 at 0x41e000 …
err:environ:init_peb starting L"Z:\…\hello_x86.exe" in experimental wow64 mode
wine: failed to load …/lib/wine/x86_64-unix/ntdll.dll.so error c0000135
```

So: the PE32 image was **mapped**, the process was created in **experimental
wow64 mode**, and Wine then failed on its own unix-side `ntdll`, with
`c0000135` = `STATUS_DLL_NOT_FOUND`. Exit code 1, no probe output,
`peExecuted: false`. This is Wine failing to initialise, not the probe executing.

### Cross-build for aarch64 (partial)

| Step | Result |
| --- | --- |
| Native wine-tools (`make tools`, x86-64) | configure 0, build 0 |
| aarch64 configure (`--host=aarch64-linux-gnu --with-wine-tools=…`) | **exit 0** |
| aarch64 `make` | **exit 2** — the build fails after configure |

Configure succeeding for aarch64 but `make` failing is exactly the trap the brief
warned about: configuration is not a port.

### Next smallest experiment

Reproduce the wow64 bootstrap failure in isolation: install the same build to a
clean prefix, run `wineboot` alone, and check whether
`lib/wine/x86_64-unix/ntdll.dll.so` exists in the install tree. If the file is
missing, the wow64 layout is wrong (likely needs `--enable-archs=i386,x86_64`
rather than `--enable-win64`); if it exists, the failure is a dependency of that
`ntdll` (unwind/`libwine`) and `ldd` on it names the missing library. Only after
`wineboot` succeeds on x86-64 does the same probe become a meaningful ARM64 test,
and only after an aarch64 `make` succeeds does qemu execution mean anything.

## The smallest next experiment (superseded by the section above)

1. Build Wine 10.0 for **aarch64 Linux** in the same CI job and run
   `wine hello_x86.exe` under `qemu-aarch64`. This is the smallest thing that
   could actually execute the probe, and it answers one question precisely:
   whether Wine's arm64 build can load a 32-bit PE at all.
2. If it refuses (expected: no 32-bit support in an arm64 build without a
   wow64 emulation layer), the next step is Wine's `--enable-wow64` path with a
   translator plugged in underneath, not more packaging work.
3. Only after a PE executes on Linux/arm64 does the bionic port become the next
   milestone — with the same probe and the same assertions.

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
