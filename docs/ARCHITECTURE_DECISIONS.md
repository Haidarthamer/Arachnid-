# Architecture decisions

Each decision records the context, the choice, the alternatives that were
rejected, and the consequence. Dates: 2026-12-04 (v0.1.0).

## ADR-01 — Build the platform layer first, not a game wrapper

**Context.** The target is a general Windows compatibility platform, with one
title as the first goal.

**Decision.** Ship the inspect → plan → install → verify → launch pipeline as a
platform, with the game as data. The launch planner is generic.

**Rejected.** Hard-coding "The Amazing Spider-Man" paths and settings; that
would produce a demo that cannot grow.

**Consequence.** Today the app is useful for inspection and diagnostics but
cannot start a game. This is visible and documented rather than hidden.

## ADR-02 — Do not bundle Wine, Box64, FEX, DXVK, or Mesa

**Context.** No verified ARM64 Android build of these components exists in this
repository, and inventing a URL or digest is prohibited.

**Decision.** Describe them as *unbundled* manifest entries with licences,
homepages, dependencies, and limitations. Installation is only possible from a
user-supplied package whose digest matches a manifest value.

**Rejected.** Downloading from an unverified mirror; shipping binaries with a
guessed checksum; embedding GPL/LGPL code (Wine is LGPL-2.1-or-later and would
impose obligations on the whole application).

**Consequence.** The integration surface (`RuntimeComponentManifest`,
`NativeBridge.extractArchive`, `verifyIntegrity`) is real and exercised by tests
and by the installer path, even though no payload exists to install yet.

## ADR-03 — Native C++ for all untrusted binary parsing

**Decision.** PE, ZIP, DEFLATE, and process output are parsed in C++20 inside
`arachnid_core`, built as a static library that also compiles on a Linux host.

**Rejected.** Parsing PE in Kotlin (GC pressure on large files, weaker bounds
discipline), using zlib for DEFLATE (the NDK ships zlib, but the host test suite
would then need a matching zlib — a hand-written decoder keeps the tests
dependency-free), and using a third-party JSON library (a strict ~600-line
parser gives duplicate-key rejection and value/node budgets for free).

**Consequence.** 58 host tests run in seconds in CI without Android tooling.

## ADR-04 — JSON as the JNI boundary

**Decision.** Each JNI call returns a JSON document; Kotlin decodes it with
kotlinx.serialization and converts `{"ok": false}` into a typed failure.

**Rejected.** Hand-mapping dozens of JNI fields (brittle, verbose); passing
parcels or protobuf (extra dependency for no gain at this scale).

**Consequence.** A native crash cannot corrupt the UI state, and the same JSON
produced by a failing call is directly visible in diagnostics.

## ADR-05 — Do not attempt `execve()` from app storage as the execution model

**Context.** Android blocks execution of files in app-writable storage. The
diagnostics probe measures this instead of assuming POSIX behaviour.

**Decision.** `ProcessManager` remains a general `posix_spawn` wrapper (used for
probes and future system binaries), and the architecture documents that runtime
components must be in-process shared libraries or APK-packaged binaries.

**Rejected.** Copying a runtime into `/data/local/tmp` (blocked), requiring root
(forbidden by the brief), or pretending a spawn succeeded when it did not.

**Consequence.** The launch plan has an explicit "Process execution" step that
fails with the real errno-derived explanation (`EACCES` → W^X).

## ADR-06 — Evidence-gated compatibility labels

**Decision.** `CompatibilityRules` caps what an attempt can prove: a launch
attempt yields `LAUNCHES` at most; `MAIN_MENU`, `IN_GAME`, and `PLAYABLE`
require `frame:`, `gameplay:`, and `verified:` evidence strings.

**Rejected.** Deriving a status from "the APK built" or "the game is listed".

**Consequence.** The seeded Spider-Man entry stays `NOT_TESTED` until real
evidence exists, and the UI cannot drift from reality.

## ADR-07 — SAF-only file access, no storage permissions

**Decision.** Executables are opened with `OpenDocument` and passed to the
inspector by file descriptor; directories are scanned through
`OpenDocumentTree`/DocumentFile with depth and count limits.

**Rejected.** `READ_EXTERNAL_STORAGE`/`MANAGE_EXTERNAL_STORAGE` (unnecessary
permissions, Play policy problems), copying the whole install into app storage.

**Consequence.** Persisted URI permissions are taken at import; revoked access is
reported rather than silently failing.

## ADR-08 — Single Compose app module plus one pure-JVM module

**Decision.** `:app` (Android) and `:core` (JVM). Domain rules live in `:core`
with JUnit 5; the Android module keeps only Android-specific code with a small
JUnit 4 suite.

**Rejected.** Many thin Gradle modules (compile-time cost, ceremony without
benefit at this size), everything in `:app` (untestable without a device).

## ADR-09 — Manifest-driven runtime catalogue inside the APK

**Decision.** `runtime/manifests/runtime-catalog.json` is the source of truth and
is packaged as an asset; the Runtime Manager reads it at startup and validates it
(`RuntimeValidator.validate`) before displaying anything.

**Rejected.** A hard-coded Kotlin list (cannot be updated without a rebuild) and
network-fetched manifests (no signed manifest source exists).

**Consequence.** A malformed manifest produces listed problems on screen rather
than a crash or silent misbehaviour.
