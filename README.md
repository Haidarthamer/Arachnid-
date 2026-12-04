# PROJECT ARACHNID

Android ARM64 runtime foundation for the long-term goal of running selected Windows PC games on Android.

## Current status

Phase 1 is a diagnostic/runtime harness, not a Windows compatibility runtime and not a playable port of *The Amazing Spider-Man (2012)*. It currently contains native process diagnostics, GPU capability probing, PE inspection, safe runtime archive extraction, and a diagnostic Android UI.

The project targets ARM64 Android. Adreno and Mali must use separate GPU backend paths: Turnip is Adreno-only and must never be selected on Mali.

## Build APK with GitHub Actions

1. Replace the repository-root file `PROJECT_ARACHNID_FIXED.zip` with the latest Phase 1 export from Gemini (the archive must contain the top-level `arachnid/` directory and `tests/host/test_process.c`).
2. Open **Actions**.
3. Select **Build PROJECT ARACHNID Android APK**.
4. Select **Run workflow** on the branch containing the project archive.
5. Download the **PROJECT-ARACHNID-debug-apk** artifact from the completed run.

The workflow locates the Android project by searching the extracted archive for `settings.gradle.kts` and `app/build.gradle.kts`. It installs JDK 17, Android SDK 35, NDK `29.0.14206865`, CMake `3.22.1`, and Gradle `8.9`; runs host C tests and Gradle unit tests; builds the debug APK; and checks every packaged native library's PT_LOAD alignment for 16 KB pages.

## Verification limits

A successful CI build proves compilation and the checks executed by that workflow. It does **not** prove successful execution on Android 16, Adreno or Mali compatibility, Windows API compatibility, or game performance. Those require installation and testing on real devices.

## Licensing

The project is maintained as a clean-room MIT-licensed implementation. Third-party components and their licenses must be documented in `THIRD-PARTY-LICENSES.md`.
