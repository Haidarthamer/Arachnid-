# Installation

## Requirements

* Android 10 (API 29) or newer, `arm64-v8a`.
* Tested target hardware for development: POCO F7 Pro (Snapdragon 8 Gen 3,
  Adreno 750, 12 GB RAM, Android 16). No on-device test results are claimed in
  this release; see `docs/TESTING.md`.
* Roughly 60 MB of free space for the app; no runtime components are installed
  by this build.

## Installing the APK

1. Download `app-debug.apk` from
   [release `v0.1.0`](https://github.com/Haidarthamer/Arachnid-/releases/tag/v0.1.0),
   or the `arachnid-debug-apk` artifact from the latest successful workflow run.
   The released file is 58,629,685 bytes with SHA-256
   `34f3fd88655d2005825999ccaa22f55b0617d9adfc0cc670519731376a920c2d`; check it
   with `sha256sum app-debug.apk` before installing.
2. Allow installation from the browser/file manager you used (Android asks once).
3. Install. The package id is `com.arachnid.runtime` for release builds and
   `com.arachnid.runtime.debug` for debug builds, so both can coexist.
4. No storage permission is requested. Everything goes through the system file
   picker.

The APK is debug-signed. Android will warn about an unknown developer; that is
expected for an artifact that is not distributed through Play.

## First run

1. **Home** shows the device probe. If the native library failed to load, a red
   chip appears and the reason is listed — nothing else in the app will work in
   that state.
2. **Diagnostics → Refresh** re-runs the device, Vulkan, and execution probes.
   Check the "Process execution" card: on modern Android it reports
   `EXEC BLOCKED` with the reason.
3. **Library → Import executable** to add a Windows `.exe` you own. The file is
   read, not executed; the inspector reports architecture, sections, imports,
   checksum status and warnings.
4. **Runtime** lists the components the platform would need. All of them show
   `ABSENT` and a blocking reason, because this build bundles none of them.

## Upgrading library data

Library entries, profiles, settings, and launch history are plain JSON in the
app's private storage. Unknown fields are ignored on read, so a newer build can
open data written by an older one. If a file is ever unreadable it is preserved
as `<name>.corrupt` and defaults are used.

## Uninstalling

Removing the app removes its private storage (library entries, logs, runtime
components). Game files you imported are untouched: Arachnid never copies or
deletes them.

## Troubleshooting

| Symptom | Meaning |
| --- | --- |
| "Native library not loaded" | The packaged `libarachnid_native.so` did not load; check the ABI of your device (arm64 only) and the Diagnostics failure text. |
| "The selected file cannot be opened" | The SAF grant expired; re-import the file. |
| "could not be imported: not a PE image" | The file is not a Windows PE (or is an installer stub with an unsupported layout); the inspector's error code is shown. |
| Launch always "blocked" | Expected in this build: no Wine, no translation backend, no launcher. |
