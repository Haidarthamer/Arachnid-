# Runtime guide

The Runtime Manager describes **components** rather than "features". A component
is installable only when its manifest entry carries a SHA-256 digest that the
supplied package matches.

## Component anatomy

```json
{
  "id": "box64-arm64",
  "displayName": "Box64 (x86-64 to ARM64 translation)",
  "kind": "CPU_TRANSLATION",
  "version": "0.0.0-unbundled",
  "architecture": "arm64-v8a",
  "license": "MIT",
  "homepage": "https://github.com/ptitSeb/box64",
  "downloadUrl": null,
  "archiveSha256": null,
  "requiresComponents": [],
  "files": [],
  "description": "…",
  "limitations": ["…"]
}
```

`kind` is one of `WINDOWS_COMPATIBILITY`, `CPU_TRANSLATION`,
`GRAPHICS_TRANSLATION`, `VULKAN_DRIVER`, `SUPPORT_LIBRARY`.
`files` lists the files that must exist after installation, each with a size and
(digitally) a SHA-256.

## What the manager does with it

1. **Validate.** `RuntimeValidator.validate` rejects duplicate ids, unknown
   dependencies, unsafe paths, malformed digests, and any entry with a
   `downloadUrl` but no digest.
2. **Plan.** `RuntimeValidator.plan` compares the manifest version with the
   installed version and yields `INSTALL`, `UPDATE`, `KEEP`, or `BLOCKED` with a
   reason.
3. **Install (only if permitted).** The user picks a package file. The app:
   * streams it into `files/packages/<id>/package.bin`, hashing as it writes;
   * refuses packages above 4 GiB;
   * compares the digest with `archiveSha256`. Mismatch → deleted, error shown.
     No digest in the manifest → quarantined and *not* installed, with the
     computed digest reported;
   * extracts with `safe_extract` (traversal, symlink, bomb, overwrite guards);
   * verifies every declared file afterwards and records `VERIFIED`,
     `UNVERIFIED` (files present but no digest recorded), or `FAILED`.
4. **Remove.** Deletes the component directory and records `ABSENT`.

Nothing is ever marked verified because a download "looked fine".

## Why every bundled component is `0.0.0-unbundled`

No verified ARM64 Android build of Wine, Box64, DXVK, or Turnip is recorded in
this repository, and inventing a URL or a checksum is prohibited. Listing them
with `downloadUrl: null` is the honest representation: the Runtime Manager can
show the licence, dependencies, and limitations, and it will refuse to fetch
anything.

## Paths

| Path | Contents |
| --- | --- |
| `files/runtime/<component-id>/` | Installed component tree |
| `files/packages/<component-id>/` | Staging area (package removed or quarantined after install) |
| `files/state/installed.json` | Installation records with integrity state |
| `files/state/settings.json` | Application settings |
| `files/state/games.json` | Library entries |
| `files/state/profiles.json` | Per-game profiles |
| `files/state/launch-attempts.json` | Last 20 launch attempts with step results |
| `files/logs/arachnid.log` | Rotating log (2 MiB, one generation kept) |

## Adding a real component later

1. Produce a bionic/arm64 build, package it as a `.zip` or `.tar` tree.
2. Compute the SHA-256 of that package and of every file inside it.
3. Fill in `runtime/manifests/runtime-catalog.json`: real `version`,
   `downloadUrl` (an official release URL), `archiveSha256`, `files[]`, and an
   accurate `limitations` list.
4. Add the corresponding capability to the launch planner (the planner currently
   understands Wine and translation components by id prefix).

Until step 3 carries real digests, the manager correctly reports
"no verified download source".
