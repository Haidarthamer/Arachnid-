# Architecture

Arachnid separates four concerns so each can be tested and replaced
independently: **native primitives**, **domain rules**, **Android presentation**,
and **runtime components** (which are supplied by the user, never bundled).

```
┌──────────────────────────────────────────────────────────────────────┐
│ :app  (Kotlin, Compose, Android)                                     │
│  ui/*        screens, navigation, theme                              │
│  data/*      ArachnidController, JsonStore, LogStore, ImportService   │
│  nativebridge/NativeBridge.kt → JNI (defensive, JSON payloads)        │
└───────────────┬──────────────────────────────┬───────────────────────┘
                │ JNI                          │ Kotlin API
┌───────────────▼──────────────────┐  ┌────────▼──────────────────────┐
│ libarachnid_native.so            │  │ :core (plain JVM)             │
│  arachnid_native (JNI bridge)    │  │  Model                        │
│  arachnid_core  (static, C++20)  │  │  PathPolicy / Digest          │
│    pe/ archive/ crypto/ json/    │  │  RuntimeCatalog / Validator   │
│    process/ device/ gpu/ runtime/│  │  LaunchPlanner                │
└──────────────────────────────────┘  │  Compatibility rules          │
                                      └───────────────────────────────┘
┌──────────────────────────────────────────────────────────────────────┐
│ runtime/manifests  — component descriptions, digests, limitations     │
│ runtime/profiles   — reserved for per-game profile presets            │
└──────────────────────────────────────────────────────────────────────┘
```

## Why this split

* **Native for untrusted bytes.** PE headers, ZIP central directories, DEFLATE
  streams and process output are parsed in C++ where bounds checking is explicit
  and allocation is controllable. The Kotlin layer never parses binary formats.
* **JVM for rules.** Manifest validation, install planning, profile validation
  and compatibility gating are pure functions over data. They run in
  milliseconds on a JVM, are unit-tested without a device, and can be reused by a
  future desktop companion tool.
* **Presentation stays dumb.** Screens render state and call controller methods.
  They do not decide whether something is installable or launchable.

## The native core

| Module | Responsibility | Notable constraints |
| --- | --- | --- |
| `pe/pe_image` | PE32/PE32+ inspection | Section cap 96, import descriptor cap 4096, no mapping or execution |
| `archive/deflate` | RFC 1951 decoder | Output bounded by an explicit byte limit; no zlib dependency |
| `archive/zip_archive` | Central directory + ZIP64 | Encrypted entries rejected; CRC-32 verified on read |
| `archive/safe_extract` | Path policy + extraction | Fails closed before the first write; atomic rename per file |
| `crypto/sha256` | FIPS 180-4 | Tested against NIST vectors and a 1 MB case |
| `json` | Strict parser/writer | Duplicate keys, control chars, trailing data rejected |
| `process` | `posix_spawn` + pipe capture | Timeout kills the process group; children are always reaped |
| `device` | `/proc`, `/sys`, `uname`, `statvfs` | Pure parsers are separated from file access for testability |
| `gpu/vulkan_probe` | Instance + physical device enumeration | Read-only: no device, swapchain, or surface is created |
| `runtime/integrity` | Manifest digest verification | Paths validated; unrelated files ignored |

`arachnid_core` builds on a normal Linux host, which is how the 58 native tests
run in CI without an Android device.

## The Android layer

`ArachnidController` is the single source of truth. It owns:

* settings (`state/settings.json`), library (`state/games.json`), profiles
  (`state/profiles.json`), installed components (`state/installed.json`), launch
  history (`state/launch-attempts.json`), all written through `JsonStore`
  (temp-file + rename, corrupt files preserved as `*.corrupt`);
* the bundled runtime catalogue, read from `assets/runtime-catalog.json`, which
  is copied straight from `runtime/manifests/` at build time;
* diagnostics state populated by real probes at startup and on demand;
* launch orchestration through `LaunchPlanner`, which produces a step list where
  every failing step carries its reason.

Logging is append-only with a 2 MiB rotation and an in-memory ring for the
Diagnostics screen. Every state change the user can see is logged first.

## Process and execution model (and why it is honest)

Android (API 29+) refuses `execve()` for files in app-writable storage. The app
does not assume otherwise: the Diagnostics screen runs a probe that writes a small
helper into `filesDir`, tries to spawn it, and reports the result. Today on a
modern device the probe fails, and the report says so.

Consequently, a future Wine/Box64 integration must either ship inside the APK's
native library directory or be loaded in-process as a shared library. That
constraint is documented in `docs/CPU_TRANSLATION.md` and drives the manifest
design: components carry an `architecture` and an explicit limitation list
rather than an assumed "it will just work".

## Data flow of a launch attempt

```
user taps Launch
  → LaunchPlanner.plan(peInspection, installedComponents, execCapability, vulkan, profile)
      steps: Inspect · CPU translation · Windows compatibility · Vulkan · Process execution
  → if every step passed: look for runtime/launcher/arachnid-launcher, run it
  → record LaunchAttempt (steps + optional process outcome) in state and log
  → compatibility status = CompatibilityRules.statusFromAttempt(attempt)
```

Because no component in the bundled manifest can be installed, the plan stops at
"CPU translation" and the attempt is recorded as `BLOCKED`. The UI shows the
reason, and the game stays `NOT_TESTED`/`INCOMPATIBLE` — never "playable".
