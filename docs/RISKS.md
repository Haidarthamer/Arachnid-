# Risk register

Risks are ordered by how likely they are to stop this project from reaching a
verified boot. Each has a named mitigation and, where relevant, the point at
which the project should stop and re-plan rather than push on.

## Blocking risks

### R1 — Steam DRM (likelihood: certain, impact: blocking)

Every edition of the game requires Steam. Arachnid will not implement or ship a
DRM bypass, so the game can only start inside a Windows environment where a
signed-in Steam client is running.

* **Consequence:** the "user supplies a game folder" flow is necessary but not
  sufficient. A full launch requires Steam under x86 translation, which is slow,
  network-dependent and fragile.
* **Mitigation:** treat the Steam-in-prefix workflow as an explicit, documented
  requirement rather than an implementation detail. The validation screen already
  states it. Test Steam's own startup as a milestone *before* attempting the game.
* **Stop condition:** if Steam's client cannot reach a usable state under
  Box64/FEX on the target device, the project cannot reach `GAME_VERIFIED` on
  legal terms and should say so publicly instead of relaxing the DRM rule.

### R2 — No verified ARM64 runtime components in the catalogue

`wine-wow64-arm64`, `box64-arm64`, `dxvk-arm64` and `turnip-adreno` are all
`0.0.0-unbundled` with `downloadUrl: null`. Arachnid's own rule forbids installing
anything without a trusted SHA-256, and it forbids inventing one.

* **Consequence:** nothing can be launched today. This is the honest state, not
  an oversight.
* **Update (2026-12-05):** the catalogue was audited against the real release
  APIs. Only **DXVK 3.2** is obtainable (18,662,088 B, digest published by GitHub).
  Box64 publishes no ARM64 Android binary, FEX-2612 publishes no assets at all,
  `wine-mirror/wine` has no releases, and Mesa ships no Android Vulkan binary.
  See [COMPONENT_CATALOG.md](COMPONENT_CATALOG.md). So acquisition is implemented
  and unit-tested, but it can only ever fetch one of the five components.
* **Mitigation:** build Box64 from source with the NDK; decide the Wine path
  deliberately (an in-process port, not a download). Each entry needs a real
  digest from a real artifact, never a guess.
* **Stop condition:** none — this is ordinary engineering work, but it must be
  done with real hashes.
* **Update (2026-12-05, audit run `47516143051`):** every artifact the catalogue
  mentions has now been downloaded and hashed. DXVK 3.2's measured digest matches
  the published one; Box64, FEX and Wine exist only as measured source archives,
  so **R2 is not resolved for installation**, only for provenance. The remaining
  work is a build, not a fetch — see `docs/BOOT_MILESTONE.md` B1/B2.

### R3 — Adreno 750 driver behaviour under DXVK (likelihood: medium-high, impact: high)

DXVK on x86 Windows against this title is documented. DXVK on Adreno is not.
Adreno's Vulkan driver has a history of gaps around descriptor indexing, sparse
resources and some format support that D3D9 translation leans on.

* **Mitigation:** the existing Vulkan probe already records instance/device
  versions, extensions, queue families, memory heaps, and the specific features
  D3D9 translation needs. Measure first, then decide whether a different driver
  (Turnip) is required.
* **Stop condition:** if required features are absent on stock Adreno and Turnip
  cannot be loaded without root, document the requirement rather than claiming
  compatibility.

### R4 — Licensing of redistributed components (likelihood: low, impact: high)

Bundling Wine (LGPL-2.1), Box64 (MIT), DXVK (Zlib) or Turnip (MIT) has
obligations: source availability for LGPL, attribution for all.

* **Mitigation:** `THIRD-PARTY-LICENSES.md` already tracks every referenced
  project with its SPDX identifier. Any bundled binary must have its exact
  version, source URL and licence text recorded before it ships.
* **Stop condition:** no component ships without an entry.

## Serious technical risks

### R5 — x86 translation performance (likelihood: high, impact: high)

The game is 32-bit x86 with a fixed 60 Hz tick and asset streaming. Box64/FEX
overhead on top of Wine's overhead on top of D3D9→Vulkan translation is a lot of
indirection for a mid-2010s open-world engine.

* **Mitigation:** measure rather than assume. The engine caps at 60 fps and its
  tick is fixed, so a *stable* 30 may be more achievable than an unstable 60.
  The documented PC stutter during streaming is the real enemy.
* **Stop condition:** no FPS claim may be published without device measurements.

### R6 — 32-bit address space and LAA (likelihood: medium, impact: medium)

PC sources note the executable may need the Large Address Aware flag to behave on
modern systems. Under translation, address-space layout is decided by Wine and
Box64, so the fix cannot be applied the PC way.

* **Mitigation:** keep it as an explicit, testable configuration of the prefix
  rather than an invisible hack.

### R7 — Wwise audio and CRI cutscenes (likelihood: medium-high, impact: medium)

Both are proprietary middleware whose x86 DLLs ship with the game. They must run
under translation; audio latency and video decode are the likely first
regressions.

* **Mitigation:** investigate with a legally owned copy during Phase 6. Do not
  ship alternative middleware or substitute assets.

### R8 — Storage and file access on Android (likelihood: medium, impact: medium)

An ~8 GB installation read through SAF is slow, and SAF URIs are not filesystem
paths. Wine wants real paths.

* **Mitigation:** the app already requests no broad storage permission and uses
  persistable tree URIs. A future step needs a documented strategy for exposing
  a stable path (e.g. an app-private mirroring step with explicit user consent
  and free-space checks) — with the cost stated up front.

## Project risks

### R9 — Scope drift into a general emulator (likelihood: medium, impact: medium)

* **Mitigation:** the game-specific definition and validator are the guard rail.
  Features that do not serve this title are out of scope by default.

### R10 — Documentation outrunning reality (likelihood: medium, impact: high)

* **Mitigation:** `COMPATIBILITY_MATRIX.md` states a state per row and refuses
  promotion without evidence. Every build claim quotes a run id.

### R11 — Legal exposure from game data (likelihood: low, impact: severe)

* **Mitigation:** no game files, no assets, no DRM circumvention, no links to
  pirate distributions. Fingerprints are hashes of files the user already owns
  and contain no game content.
