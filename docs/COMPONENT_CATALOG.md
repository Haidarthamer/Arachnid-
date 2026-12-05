# Runtime component catalogue

This file and `runtime/manifests/runtime-catalog.json` describe the components the
port needs, where they come from, and — most importantly — which of them can be
obtained and verified at all.

Every digest below was read from an official release channel on **2026-12-05**.
None was computed by this project, because this project never downloaded the
artifacts (see "What was and was not verified").

## Measured artifacts

Every digest below was produced by downloading the artifact and hashing the bytes
that arrived. The measurement is performed by
[`scripts/audit_components.py`](../scripts/audit_components.py) inside GitHub
Actions and written to [`runtime/manifests/component-audit.json`](../runtime/manifests/component-audit.json).

| Last audit | Artifacts | Run |
| --- | --- | --- |
| 2026-12-05T11:46:23Z | 4 downloaded, 1 of which is an installable binary | `47516143051` |

| Component | Artifact kind | Catalogue status | Measured bytes | Measured SHA-256 |
| --- | --- | --- | ---: | --- |
| `dxvk-arm64` | RELEASE_BINARY | AVAILABLE | 18,662,088 | `17449ed216023779…` |
| `box64-arm64` | SOURCE_ARCHIVE | SOURCE_BUILD_REQUIRED | 19,670,099 | `99c6de4f509e46ab…` |
| `fex-arm64` | SOURCE_ARCHIVE | NO_RELEASE_ARTIFACT | 2,953,373 | `27f30e979ec29473…` |
| `wine-wow64-arm64` | SOURCE_ARCHIVE | NO_OFFICIAL_ANDROID_BUILD | 51,935,194 | `b3edf134a5698d55…` |
| `turnip-adreno` | NONE | NO_OFFICIAL_ANDROID_BUILD | — | `none measured` |

For DXVK the measured digest is **identical** to the digest GitHub publishes for
the asset (`MATCHED_PUBLISHED_DIGEST`): two independent sources agree, and one of
them is the bytes themselves. The archive listing also shows
`dxvk-3.2/x32/d3d9.dll` inside it, which is exactly the file the install
self-test inspects with the native PE reader.

Source archives are deliberately **not installable**: `AcquisitionPolicy.decide`
refuses them with the reason "published as a source archive only … a source build
has to be produced for Android". Box64, FEX and Wine therefore have provenance
without pretending to be runtime binaries.

## Summary

| Component | Upstream | Version | Licence | ARM64 Android | Obtainable | State |
| --- | --- | --- | --- | --- | --- | --- |
| DXVK (D3D9→Vulkan, x86 DLLs) | `doitsujin/dxvk` | 3.2 | Zlib | n/a (guest DLLs) | **Yes** | `AVAILABLE` |
| Box64 (x86→ARM64) | `ptitSeb/box64` | 0.4.4 | MIT | source build | No artifact | `SOURCE_BUILD_REQUIRED` |
| FEX-Emu (x86-64→ARM64) | `FEX-Emu/FEX` | FEX-2612 | MIT | not packaged | No artifact | `NO_RELEASE_ARTIFACT` |
| Wine + WoW64 | `winehq/wine` | — | LGPL-2.1-or-later | source build | No official Android build | `NO_OFFICIAL_ANDROID_BUILD` |
| Mesa Turnip (Adreno Vulkan) | `mesa/mesa` | — | MIT | source build | No Android binary | `NO_OFFICIAL_ANDROID_BUILD` |

## The one obtainable artifact

**DXVK 3.2** — `https://github.com/doitsujin/dxvk/releases/download/v3.2/dxvk-3.2.tar.gz`

| Field | Value |
| --- | --- |
| Size | 18,662,088 bytes |
| SHA-256 | `17449ed21602377971289eb2984750699825ac1bac3bbfa2426b2bba0f355692` |
| Digest source | GitHub release API `assets[].digest` (published by GitHub, computed from the uploaded asset) |
| Release commit | `1011dd97474a1c8c2608f3466429e4df45b36b7c` (`v3.2`, published 2026-11-26) |
| Licence | Zlib (permissive, redistributable with attribution) |
| Format | `.tar.gz` |
| Contents expected | `dxvk-3.2/x32/*.dll` and `x64/*.dll` — 32-bit `d3d9.dll` is what a 32-bit Windows game loads |

Why this matters for the title: PCGamingWiki documents DXVK being used with *The
Amazing Spider-Man (2012)* on x86 Windows (`d3d9.dll` from DXVK's `x32` folder
placed next to the executable). That is evidence the game's D3D9 usage suits
DXVK's implementation. It is **not** evidence about Adreno.

## Why the others are blocked

| Component | Exact blocker |
| --- | --- |
| Box64 | Release `v0.4.4` publishes three assets, all x86 guest library bundles (`box64-bundle-x86-libs`, `box64-bundle-x86-pkgs` and a checksum file). No ARM64 Android binary. It has to be compiled with the NDK by this project. |
| FEX-Emu | Release `FEX-2612` (2026-12-04) publishes **zero** assets. FEX also targets Linux user space, not Android bionic. |
| Wine | WineHQ publishes through GitLab, not GitHub; the GitHub mirror `wine-mirror/wine` has **zero** releases. There is no official ARM64 Android Wine build to download or to hash. Android also refuses `execve` of app-storage binaries, so a shell-style Wine port would not be usable as-is. |
| Turnip | Mesa publishes source, not Android `vulkan.*.so` binaries. Replacing the system Vulkan driver on a retail device needs root, which this project does not require. |

**Deliberately rejected source:** Winlator `v11.2.0` ships its components **inside**
a single 157,549,075-byte APK (SHA-256 `ea5c81bf…f1d100a`). Extracting binaries out
of someone else's packaged application is not a legitimate acquisition path — and
those binaries carry the same obligations as their upstream projects — so
Arachnid does not use it.

## What acquisition does, in code

`core/.../Acquisition.kt` enforces the rules; `app/.../ComponentDownloader.kt`
performs the transfer.

1. **Policy** (`AcquisitionPolicy.decide`) — refuses a component when it has no
   published artifact, no SHA-256, no size, a non-HTTPS URL, or a host outside
   `github.com`, `objects.githubusercontent.com`,
   `release-assets.githubusercontent.com`, `codeload.github.com`. Every refusal
   carries a sentence the UI shows verbatim.
2. **Transfer** (`ComponentDownloader`) — follows redirects by hand (max 5),
   re-checks the host on every hop, streams to `.part`, hashes while writing,
   aborts past the recorded size, deletes partial files, and only renames into
   place when the byte count matches what the server declared.
3. **Transaction** (`InstallTransaction`) — `PLANNED → DOWNLOADING → DOWNLOADED →
   EXTRACTED → COMMITTED`, with `DIGEST_REJECTED`, `SELF_TEST_FAILED` and
   `ROLLED_BACK` terminal states. A **finished download is `DOWNLOADED`, not
   verified**: `integrity()` returns `UNVERIFIED` until the digest matched *and*
   the self-test passed.
4. **Extraction** — `.tar.gz` via the new native reader (`tar_gz.cpp`: gzip
   CRC-32/ISIZE verification, POSIX ustar + GNU long names, PAX refused). Entry
   paths go through the same `sanitizeArchivePath` policy as ZIP: traversal,
   absolute paths, drive letters, reserved device names and links are refused.
5. **Self-test per component** (`ComponentSelfTests`):
   * DXVK → `x32/d3d9.dll` must be a **PE32 i386 DLL** (machine `0x014C`), proven
     by the native PE inspector.
   * translators, Wine, drivers → must be an **AArch64 ELF** (`e_machine` 183),
     proven by the new native ELF inspector (`elf_image.cpp`).
   * a failed self-test rolls the component back and keeps the previous version.

## What was and was not verified

* **Verified here:** the manifest's internal consistency (a unit test parses the
  shipped JSON, checks schema, licences, and that exactly one component is
  downloadable); digest *format* validation; refusal paths; the tar.gz reader and
  ELF inspector against synthetic fixtures built by the tests.
* **Verified by download:** `dxvk-3.2.tar.gz` really is 18,662,088 bytes and its
  bytes hash to `17449ed2…5692`, identical to the published digest. The measuring
  job runs in GitHub Actions, because this development sandbox cannot reach
  `release-assets.githubusercontent.com` (the audit there records the artifact as
  `UNREACHABLE` rather than inventing a value).
* **Not verified anywhere yet:** that DXVK on Adreno 750 renders this game, that
  Box64/Wine can run it at all, and that Steam authenticates inside the prefix.

## Next milestone towards a first boot

See [BOOT_MILESTONE.md](BOOT_MILESTONE.md) for the milestone definition and every
blocker with its evidence. In short, in dependency order:

1. **Build Box64 from source with the NDK** — the only translator with a plausible
   Android path, since release assets do not exist. Blocked until that build is
   reproducible here (needs a toolchain this environment does not have).
2. **Produce or obtain a Wine build that runs inside an APK** — Wine cannot be
   `execve`'d from app storage; it must be loaded in-process, which is a
   substantial porting project, not a download.
3. **Pass the on-device Vulkan probe** — decide whether stock Adreno 750 exposes
   what DXVK needs before considering Turnip.
4. **Steam** — the game cannot start without a signed-in Steam client in the same
   Windows environment, and Arachnid will not bypass that.
5. Only then: launch `Game.exe`, capture a frame, and record the first honest
   boot attempt.

Until steps 1–4 are real, the compatibility matrix keeps the title at `NOT_TESTED`.
