# Game compatibility

## Status vocabulary

| Label | Meaning | Evidence required to be assigned |
| --- | --- | --- |
| `NOT_TESTED` | Default for every new entry | none |
| `INCOMPATIBLE` | A launch attempt failed in a blocking way | a recorded attempt |
| `LAUNCHES` | Process creation succeeded | `process:` evidence |
| `MAIN_MENU` | A game frame reached the menu | `frame:` evidence |
| `IN_GAME` | Gameplay started | `gameplay:` evidence |
| `PLAYABLE_WITH_ISSUES` | Progress with documented defects | `verified:` evidence |
| `PLAYABLE` | Verified with acceptable stability | `verified:` evidence |

`CompatibilityRules.statusFromAttempt` caps what an attempt can prove
(`LAUNCHES`), and `canTransition` refuses promotions that lack matching evidence.
An APK build, a library entry, or a settings screen can never express
compatibility.

## The Amazing Spider-Man (2012)

* Platform targeted: **Windows PC edition** (not the console builds, which share
  neither architecture nor graphics API).
* Recorded status: **NOT_TESTED**. The title has not been launched.
* Known requirements captured in the seed catalogue
  (`CompatibilityRules.seeds()`):
  * a 32-bit x86 PE image, so x86 translation **and** a Windows API layer are
    both required;
  * Direct3D 9 translation (a DXVK-class layer) plus a Vulkan device with a
    swapchain-capable queue;
  * neither a translator nor Wine is bundled, so the launch planner blocks with
    "no x86 translation backend is installed".
* What *is* verifiable today: import the executable and read its real PE headers.
  The library shows architecture, format, subsystem, sections, imported DLLs,
  checksum status and any structural warnings. That evidence is real; the game
  running is not.

### Import → inspect workflow (works today)

1. Copy a legally obtained installation to the device.
2. **Library → Import executable** → pick the game's `.exe` (or **Scan a folder**
   to inspect a whole install).
3. Open the entry: the inspector reports `x86 (IA-32)`, `PE32`, the subsystem,
   section table, and the imported DLLs (`d3d9.dll`, `xaudio2_7.dll`, …). Those
   imports are how the graphics and audio requirements become evidence instead of
   assumption.
4. **Attempt launch** → the planner reports each blocking step.

### What would move this forward

In order: (a) an in-process or APK-packaged x86 translator with a bionic build,
(b) a bionic Wine with WoW64, (c) an ARM64 DXVK build placed into the prefix,
(d) measured runs on the target device, (e) evidence-tagged status updates.

## Recording future results

A compatibility record is a JSON structure (`CompatibilityRecord`). To promote a
title, append evidence of the right class, e.g.:

```json
{
  "gameId": "the-amazing-spider-man-2012",
  "status": "MAIN_MENU",
  "evidence": ["process:started", "frame:menu-rendered-720p"],
  "lastTestedRuntimeVersion": "wine-9.x+aarchnid-1",
  "lastTestedDevice": "POCO F7 Pro / SM8650 / Adreno 750",
  "lastTestedEpochMillis": 0
}
```

No such record is committed today, because no such result exists.
