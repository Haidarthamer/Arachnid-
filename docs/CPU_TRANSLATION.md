# CPU translation

## The problem

Android devices are ARM64. Windows PC games are overwhelmingly x86 or x86-64 PE
images. Running them requires dynamic binary translation (DBT): decode guest
instructions, map guest memory, emulate the Windows ABI that the translator
exposes, and JIT host code.

## What Android actually permits

Measured by this app's own probe (`native/src/process/`):

1. **`execve()` of files in app-writable storage is refused** (API 29+). The
   Diagnostics screen writes a tiny helper into `filesDir`, tries to spawn it, and
   reports `EACCES` with an explanation. A standalone `box64` ELF placed in app
   storage therefore cannot be launched, regardless of permissions bits.
2. **JIT memory works inside the app process.** `mmap(PROT_READ|PROT_WRITE)` then
   `mprotect(PROT_READ|PROT_EXEC)` is permitted for app-owned anonymous memory;
   that is what every Android JIT (ART included) relies on.
3. **`fork()` without `exec()` in a multi-threaded app is fragile.** The process
   manager uses `posix_spawn` and documents the limitation; a runtime that needs
   many threads must be started before the app becomes heavily threaded, or be
   loaded in-process.

**Consequence:** an Android runtime must be either
* **in-process**: translator and Windows layer built as `.so` libraries and
  loaded with `dlopen` inside the app process (the approach Winlator takes), or
* **APK-packaged binary**: shipped under `lib/arm64-v8a/` in the APK, where the
  loader extracts it to the read-only native library directory that *is*
  executable.

Both are architectural commitments that cannot be retrofitted onto a design that
assumes plain `exec`.

## Candidate backends

| Backend | Licence | Host | Notes |
| --- | --- | --- | --- |
| Box64 | MIT | ARM64, RV64, LoongArch | Mature, wrapped-library mechanism, maps Linux syscalls; a bionic build is required for Android. |
| FEX-Emu | MIT | ARM64 | Faster on some workloads; assumes a Linux rootfs and host thunking. |
| QEMU user mode | GPL-2.0 | many | Correct but slow, and GPL-2.0 prevents in-process embedding here. |
| Custom DBT | — | — | Not attempted; this project will not claim a translator it has not written. |

## Interface the runtime expects

`core/.../LaunchPlanner.kt` treats translation as a component named `box64*` or
`fex*` with `IntegrityState.VERIFIED`. When present and verified, the plan marks
the "CPU translation" step passed. When absent, the step fails with the exact
reason ("no x86 translation backend is installed").

That is the whole integration contract today. There is deliberately no
half-implemented translator: an unimplemented step that reports itself as
unimplemented is more useful than a stub that pretends.

## Instruction coverage and behaviour to validate (future work)

When a backend is integrated, the following must be verified before any
compatibility claim:

* integer/floating-point semantics (x87 80-bit behaviour, SSE/AVX subsets);
* atomic operations and memory ordering on ARM64 (`LDXR/STXR`, `DMB`);
* thread-local storage and `__thread` mapping;
* signal handling and Windows SEH translation;
* `mmap`/`mprotect` guest memory layout (32-bit images need low 4 GB addresses);
* syscall translation to bionic (no `vsyscall`, different `clone` flags);
* performance: warm-up cost, JIT cache reuse, and single-core overhead.

## Performance expectations

None are published. No benchmark has been run on the target device with a real
translator, and inventing numbers — even "expected" ranges — would be misleading.
The measurement plan (average FPS, frame-time consistency, CPU/GPU time, memory,
thermal behaviour, launch time) is defined in `docs/TESTING.md` for the day a
backend exists.
