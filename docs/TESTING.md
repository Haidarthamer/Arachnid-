# Testing

Testing is split by what can be verified without a device, what needs one, and
what can only be claimed after a real observation.

## 1. Native host tests — implemented, 58 cases

```sh
bash scripts/build_host_tests.sh
```

Compiled with `-std=c++20 -Wall -Wextra -Wpedantic -Werror`, run on the host. The
suite is dependency-free (custom harness in `native/tests/test_framework.hpp`).

| Suite | Cases | What is covered |
| --- | --- | --- |
| `sha256` | 3 | NIST vectors (empty, "abc", two-block message), incremental vs one-shot, 1,000,000 × "a" |
| `json` | 6 | nested documents, malformed input (trailing data, duplicate keys, leading zeros, bad escapes, lone surrogates), depth limit, round-trip, `\u` decoding |
| `pe` | 15 | PE32/PE32+ parsing, machine/subsystem decoding, DLL flag, imports with function counts, RVA→offset mapping, virtual-only ranges, checksum compute/compare/corruption, high-entropy warning, Xbox subsystem warning, rejection of bad magic/truncation/tiny input/unknown magic/absurd section counts, JSON shape |
| `safe_path` | 4 | accepted paths, separator normalisation, traversal/absolute/drive/UNC/reserved-name rejection, control characters, length and component limits |
| `zip` | 10 | deflate and stored entries, CRC mismatch detection, extraction, refusal of traversal/absolute/backslash/reserved/symlink archives, entry-count limit, overwrite protection, non-ZIP input |
| `deflate` | 2 | truncated stream rejection, stored-block round trip |
| `process_manager` | 8 | stdout/stderr capture, exit codes, timeout + reaping, output truncation, missing executable, relative path rejection, working directory, JSON shape |
| `device_parsing` | 4 | ARM64 `/proc/cpuinfo`, `/proc/meminfo` (including the pre-3.14 fallback), thermal millidegrees and plausibility bounds |
| `device_snapshot` | 1 | full snapshot JSON parses and contains the expected sections |
| `integrity` | 6 | verified tree, missing/corrupted files, unverifiable manifests, unsafe manifest paths, missing root |
| `gpu` | 1 | host builds report Vulkan as unavailable with a reason (stub path) |

Fixtures (`native/tests/make_fixtures.py`) are generated at test time — real ZIP
files written by Python's `zipfile`, plus hand-corrupted and hostile archives — so
no binary blobs are committed.

## 2. JVM domain tests — `:core`

```sh
gradle :core:test
```

JUnit 5 coverage of `PathPolicy` (parity with the native rules), `Digest`
(vectors, tree verification, digest-less manifests, unsafe paths),
`RuntimeValidator` (schema, duplicates, unknown deps, malformed digests,
download-without-digest, version comparison, install/update/keep/block plans,
disk-space planning, JSON parsing of a catalogue), `CompatibilityRules`
(evidence gating), `LaunchPlanner` (blocked on missing translator, ARM64 path,
unverified components, missing inspection), `ProfileValidator`, and
`InstallPlanner`.

## 3. Android unit tests — `:app`

```sh
gradle :app:testDebugUnitTest
```

Small JUnit 4 suite asserting that a blocked launch can never be reported as
playable and that a `LaunchAttempt` survives JSON round-trip.

## 4. APK structural verification — `scripts/verify_apk.sh`

Run in CI after the build. Checks ABI presence and exclusivity, required assets,
and that every packaged `.so` has `PT_LOAD` alignment ≥ `0x4000` (16 KB pages).

## 5. Device tests — not performed

**No on-device test has been run for this release.** Everything above is
host-side or CI-side. In particular:

* the Vulkan probe has not been executed against an Adreno 750;
* the process-execution probe has not been observed on Android 16;
* the SAF import flow has not been exercised with a real game installation;
* no game has been launched.

These are listed as gaps, not as passed tests. The planned procedure, once a
device is available:

1. Install the APK, open Diagnostics, export the log.
2. Confirm Vulkan fields are populated and `supportsD3D9Translation` state.
3. Confirm the "Process execution" card shows the real probe result.
4. Import a legally owned game (`Scan a folder`), then inspect the entry against
   a desktop PE tool.
5. Attempt a launch and export the resulting step list.

## 6. Performance measurement — not performed

No FPS, frame-time, thermal, or battery figures are published. When a rendering
path exists, record: average FPS, 1% low, frame-time standard deviation, CPU/GPU
time, RSS, SoC temperature over 15 minutes, launch time to first frame, and crash
rate. Presets ("Compatibility", "Balanced", "Performance", "Quality") must be
derived from those measurements, not chosen in advance — which is why
`ProfileValidator.applyPreset` only encodes conservative, explainable values.

## What "green CI" does and does not prove

* **Proves:** the native code compiles and its unit tests pass; the Kotlin modules
  compile; the APK assembles; the APK contains the expected ABI and assets with
  16 KB page-safe ELF load alignment.
* **Does not prove:** that the app runs on a phone, that Vulkan is usable on a
  specific driver, that process execution works on a specific Android build, or
  that any game launches.

## Last recorded CI result

Two green runs are on record:

| Milestone | Run | Tests |
| --- | --- | --- |
| `v0.1.0` release build (commit `8f72c0d`) | dispatch `47423840649` | 58 native, 40 JVM/Android (5 suites) |
| Game-specific validation layer (commit `ce85b99`) | push `47510806611`, PR `47510810137` | 58 native, **55 JVM/Android (6 suites)** |
| Launch planner game gates (commit `630fc29`) | push `47511250927`, PR `47511255687` | 58 native, **60 JVM/Android (7 suites)** |

Both runs also passed `scripts/verify_apk.sh` (required assets, arm64-v8a only,
16 KB page alignment) and uploaded the APK artifact.

Full detail, including every defect CI caught on the way, is in
[BUILD_REPORT.md](BUILD_REPORT.md). No device test exists yet: the APK has never
been installed on a physical phone by this project.
