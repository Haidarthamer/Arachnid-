# Technical audit — The Amazing Spider-Man (2012) on ARM64 Android

**Date:** 2026-12-04
**Scope:** Phase 1 of the game-specific port, on top of Arachnid `v0.1.0`.
**Rule applied throughout:** a claim is only stated as fact if a source is cited
below. Anything unconfirmed is labelled unverified, including things that are
widely repeated in forum posts.

---

## 1. Verification of the existing build

The instructions supplied with this phase quoted `v0.1.0` results. Those were
re-checked against the repository and CI rather than trusted:

| Claim | Verified how | Result |
| --- | --- | --- |
| 58 native host tests | `bash scripts/build_host_tests.sh` on this checkout | **58 passed, 0 failed** |
| 40 JVM/Android unit tests | CI run `47427413694`, `:core:test` + `:app:testDebugUnitTest` | **40 passed, 0 failed (5 suites)** |
| APK built and packaged | CI run `47427413694`, `scripts/verify_apk.sh` | **success**, `app-debug.apk`, 58,629,685 bytes |
| Release exists | `gh release view v0.1.0` | **`v0.1.0`**, asset `app-debug.apk`, SHA-256 `34f3fd88…920c2d` |
| Native core, JNI, Compose app present | `git ls-files`, source read | **present**, 100 tracked files, 708 KB |
| PR state | `gh pr list` | **#2 open**, head `arena/0858fe2e-arachnid`, never merged |

Everything quoted by the brief holds. The repository was cloned fresh during
this phase; the working tree was confirmed byte-identical to the pushed commit
`a0f1a3f` before any edit, so no existing work was at risk.

### What `v0.1.0` actually contains

* Native C++20 core: PE inspection, ZIP/inflate, safe extraction, SHA-256, JSON,
  device/Vulkan probing, process manager, W^X execution probe (11 JNI entry
  points, JSON boundary).
* Kotlin domain layer: path policy, digests, compatibility rules with evidence
  gates, runtime catalogue validation, profile validation, launch planning.
* Compose app: Home, Library, Game Details, Runtime Manager, Settings,
  Diagnostics, About.
* CI: native tests, core JVM tests, app build + unit tests, APK structural
  verification, artifact upload, release publish.

**It cannot run any Windows program.** No Wine, no x86 translation, no D3D9
translation is bundled, and no verified download source exists for them.

---

## 2. The game, as far as it can be established

### 2.1 Confirmed facts

All of the following come from the PCGamingWiki page for the 2012 title
(retrieved 2026-12-04):

| Fact | Value | Where it appears on that page |
| --- | --- | --- |
| Developer / publisher | Beenox / Activision | Infobox |
| Engine | **Goliath Engine** | Infobox "Engines" |
| Graphics API | **Direct3D 9.0c** | "API" table |
| Executable architecture | **32-bit** (with a note that the LAA flag may be needed) | "API" table |
| Main executable | **`Game.exe`** (written `game.exe` in the hex-edit instructions) | "High frame rate", "Game crashes on launch" |
| Launcher | **`ASMLauncher.exe`** | "Skip launcher" |
| Engine library | **`GameLogic.dll`** (contains the same frame-rate constants) | "High frame rate" |
| GPU detection library | **`VideoDetection.dll`** | "Launch game button greyed out" |
| Intro videos | `Video\LogosIntros\*.usm` (`ActivisionIntro`, `BeenoxIntro`, `ColumbiaIntro`, `Intro`, `MarvelIntro`) | "Skip intro videos" — the wiki itself marks the instruction *citation needed* |
| Audio middleware | **Wwise** | "Middleware" table |
| Cutscene middleware | **Criware** (`.usm` is the CRI Sofdec2 container) | "Middleware" table + video paths |
| Configuration | Registry: `HKEY_CURRENT_USER\Software\Activision\ASM\Settings\Display` | "Configuration file location", "Widescreen" |
| Saves | Steam userdata `…/userdata/<id>/212580/remote` | "Save game location" |
| DRM | **Steam, on every edition** | "Availability" |
| Frame pacing | Capped at 60 fps, fixed 60 Hz tick; streaming stutter, possible crash | "High frame rate" |
| Install size | 7.5 GB minimum / 8 GB recommended | "System requirements" |
| Input | Keyboard/mouse with remapping; XInput and DirectInput controllers; one controller preset | "Input" |

### 2.2 Two independent confirmations worth noting

* **D3D9 translation is proven feasible on Windows**: the same wiki page
  documents running the game through DXVK (`d3d9.dll` from DXVK's x32 folder
  placed next to the executable) to fix stutter on AMD hardware. This does not
  prove anything about Adreno, but it does prove the game's D3D9 usage is
  compatible with DXVK's implementation on x86 Windows.
* **The engine is known to be fragile under streaming**: stutter and crashes
  during asset streaming are documented for every Beenox Spider-Man title of
  that era. Any ARM64 port will inherit that behaviour, and it will be visible
  earlier because storage and CPU translation are slower.

### 2.3 Unverified but relevant

* **A community video claims the game boots under Winlator** on a Snapdragon 680
  with DXVK 1.10.3 at 854×480 (`youtube.com/watch?v=Q6EgARHQGcw`, listed in
  search results, **not watched or reproduced here**). If accurate it means
  Wine + Box64 + DXVK can execute this title on ARM64. It says nothing about
  playability, stability on Adreno 750, or Steam authentication.
  *Do not treat this as evidence for any status above `NOT_IMPLEMENTED`.*
* **Pirate "Winlator" download sites** advertise pre-installed copies of this
  game with performance claims (e.g. "40–55 FPS"). They distribute copyrighted
  game data. Nothing from those pages is used here, no URL from them is linked
  from this repository, and Arachnid must never depend on them.
* Exact asset archive names, texture/model formats, shader bytecode version,
  Wwise sound-bank layout, and the number of threads the engine spawns are **all
  unknown**. They can only be established by inspecting a legally owned copy,
  which this project does not have and must not obtain.

### 2.4 What that means for the port

The title needs, at minimum:

1. x86 (32-bit) → ARM64 execution of `Game.exe` and its x86 DLLs.
2. A Windows environment good enough for Win32, the registry, thread/TLS APIs,
   DirectInput/XInput, and a 32-bit address space that the engine can grow (LAA).
3. Direct3D 9 → Vulkan translation, including shader translation and FXAA.
4. **Steamworks** for DRM and for the cloud save path.
5. Wwise's own x86 DLLs (shipped with the game) running under translation, plus
   an audio backend; and CRI Sofdec2 playback for cutscenes.
6. ~8 GB of game data, read through the Android Storage Access Framework.

---

## 3. Runtime approach comparison

| Approach | Verdict | Reasoning |
| --- | --- | --- |
| **A. Static recompilation** of `Game.exe` to ARM64 | **Rejected** | The executable is Steam-DRM wrapped, so the real code is decrypted at runtime by Steam's stub; a static translator cannot see it, and decrypting it ourselves would be DRM circumvention. Even without DRM, the game only works together with `GameLogic.dll`, Wwise's x86 DLLs and CRI's runtime, each of which would need its own translation, plus a Win32 emulation layer anyway. Cost is enormous, evidence for feasibility is zero. |
| **B. Game-specific Windows compatibility runtime** (Wine-lineage, x86) | **Chosen (with C)** | Wine already implements the Win32 surface this engine uses, including the registry keys the launcher writes and the audio backends Wwise expects. Reusing it is legally clean (LGPL-2.1) and technically the only realistic route. "Game-specific" means we ship a curated prefix, a validated game definition and a narrow set of supported components — not a general-purpose emulator UI. |
| **C. Direct3D 9 → Vulkan translation** (DXVK) | **Chosen (with B)** | DXVK implements D3D9 on Vulkan, is Zlib licensed, has an ARM64-capable build path, and is already proven against this exact title on x86 Windows. On Adreno the open question is driver quality, which is what the existing Vulkan probe exists to measure. |
| **D. Engine reimplementation** (recreate the game on top of its assets) | **Rejected for now** | Asset formats are undocumented, no specification exists, and it would be a decade-scale reverse-engineering effort that produces a different game, not a port. It also cannot be validated without the original data. Only revisit if A/B/C all fail for reasons that are not licensing or DRM. |

### 3.1 The chosen architecture, in one line

> A curated Wine prefix (x86 Windows) running the user's own Steam-authenticated
> game, with Box64/FEX translating x86 to ARM64 and DXVK translating D3D9 to
> Vulkan on Adreno, supervised by Arachnid's native process manager and gated by
> a game-specific installation validator.

Each of those components is a *separately obtained, licence-compatible,
hash-verified* runtime component. Arachnid's existing rule — never bundle, never
invent a URL or digest, refuse to install anything unverifiable — applies
unchanged. Today the catalogue contains all four with `downloadUrl: null` and
`version: 0.0.0-unbundled`, which is why the app blocks a launch.

### 3.2 Honest statement of the hard blockers

1. **Steam DRM.** No version of this game runs without Steam. Arachnid will not
   implement a bypass. The realistic path is a Steam client inside the same Wine
   prefix, signed in to the user's own account — feasible (Winlator users do it)
   but heavy: Steam's x86 client under Box64 is slow and network-dependent.
2. **No verified ARM64 runtime components exist in the catalogue.** Until a
   trusted manifest with real SHA-256 digests is curated, the launch planner
   blocks by design.
3. **Adreno 750 + DXVK is unproven for this title.** The Vulkan probe can state
   whether the driver exposes what DXVK needs; it cannot state whether the game
   will render correctly.
4. **The 32-bit address-space requirement.** The engine is 32-bit; if it needs
   the LAA flag it needs it under translation too, and Box64/Wine memory layout
   becomes a factor.
5. **Wwise and Criware.** Both ship x86 DLLs with the game; both must run under
   translation. Audio latency and video decode are the likely first regressions.

---

## 4. What was implemented in this phase

Adding to `v0.1.0` (nothing removed, nothing rewritten):

| Addition | Where | Tests |
| --- | --- | --- |
| Game definition for this title, with per-file evidence and `confirmed` flags | `runtime/games/the-amazing-spider-man-2012.json` | loaded at runtime; parsed by `ArachnidController` |
| Installation validator with the six-stage evidence ladder | `core/src/main/kotlin/com/arachnid/core/GameInstall.kt` | 15 JVM tests (`GameInstallValidatorTest`) |
| Bounded folder inventory (6 levels, 20 000 files, truncation reported) | `app/.../data/ImportService.kt` | exercised via the validator tests with synthetic inventories |
| Validation state, persistence of the chosen folder, re-validation on start | `app/.../data/ArachnidController.kt` | — (UI path; see matrix) |
| Validation screen showing stage ladder, missing files, runtime readiness, DRM warning | `app/.../ui/screens/ValidationScreen.kt` | — |
| Library entry point to validation | `app/.../ui/screens/LibraryScreen.kt` | — |

The validator's job is to be *stricter* than a human reading a folder listing.
It refuses to call a folder an installation when `Game.exe` is absent, refuses
to accept an x86-64 build, refuses to advance to runtime-ready while any required
component lacks a `VERIFIED` integrity state, and cannot reach the launch or boot
stages without a recorded attempt.

---

## 5. Phase 2 start: the launch planner now speaks the game's language

Implemented on top of the validator (merge commit `1b6b5f2`, CI run
`47510806611`):

* `LaunchPlanner.plan(requirements, installation, steamRequired)` evaluates the
  *game-specific* gates before any component check, and `plan(requirements)`
  keeps its old behaviour and step names (regression-tested).
* A folder below `INSTALLATION_VALIDATED` fails with the missing file names in
  the step detail; an x86-64 or launcher-only folder is refused the same way.
* `steamRequired` produces a `Steam authentication` step that is always
  `FAILED` with the sentence "Arachnid does not bypass DRM, and it cannot verify
  a Steam session, so the launch is refused rather than attempted and failed."
* 5 new JVM tests (`GameLaunchGateTest`) pin the order and the wording.

The controller passes the last validated installation report and the DRM kind of
the bundled definition into every launch plan, so the reason a launch is blocked
is now the game's own reason.

## 5.1 Next concrete task

Curate a real, hash-verified runtime component manifest: Wine (LGPL-2.1),
Box64/FEX (MIT), DXVK (Zlib) and, if the Vulkan probe shows the stock Adreno
driver lacking required features, Turnip (MIT). Each entry needs a digest
computed from an actual download, a licence entry in `THIRD-PARTY-LICENSES.md`,
and an `install` path that the existing verifier already enforces. That is the
gate between this repository and a first real launch attempt, and it cannot be
faked with a placeholder URL.

---

## 6. Sources

1. PCGamingWiki, *The Amazing Spider-Man (2012)* —
   <https://www.pcgamingwiki.com/wiki/The_Amazing_Spider-Man_(2012)> (retrieved
   2026-12-04). Used for: engine, API, executables, DLLs, middleware, DRM,
   registry, save path, frame-rate behaviour, system requirements.
2. This repository: `git log`, `gh run list`, `gh run view 47427413694`,
   `gh release view v0.1.0`, `scripts/build_host_tests.sh` output.
3. Search results referencing a Winlator + Snapdragon 680 video (unverified,
   not reproduced, not linked as a source of truth).
