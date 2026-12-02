# PROJECT ARACHNID

This repository is the cloud build entry point for the Android diagnostic prototype.

## One-time setup

Upload the file `PROJECT_ARACHNID_FIXED.zip` to the repository root. Keep its filename unchanged.

## Build

Open **Actions** → **Build PROJECT ARACHNID Android APK** → **Run workflow**.

The workflow extracts the Android Studio project, installs Java 17, Android SDK/NDK and Gradle, then runs `assembleDebug`.

When complete, open the successful workflow run and download the artifact named **PROJECT-ARACHNID-debug-apk**.

A successful CI build proves the project compiled on GitHub's runner. It does not yet prove runtime behavior on a physical Android device.
