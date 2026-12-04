# Third-party licences and attribution

Arachnid's own source code is MIT licensed. Nothing in this repository is copied
from a GPL, LGPL, or otherwise restricted project. Reference projects were
studied for architecture only; their source was not imported.

## Compiled into the Android application

| Component | Version | Licence | Use |
| --- | --- | --- | --- |
| AndroidX Core KTX | 1.15.0 | Apache-2.0 | Android platform helpers |
| AndroidX Activity Compose | 1.9.3 | Apache-2.0 | Compose activity host, activity result contracts |
| AndroidX Lifecycle | 2.8.7 | Apache-2.0 | Lifecycle-aware state collection |
| AndroidX DocumentFile | 1.0.1 | Apache-2.0 | Storage Access Framework tree access |
| Jetpack Compose (BOM 2024.11.00) | 1.7.x | Apache-2.0 | UI toolkit |
| Compose Material 3 | 1.3.x | Apache-2.0 | Design system |
| Kotlin standard library | 2.0.21 | Apache-2.0 | Language runtime |
| kotlinx.coroutines | 1.9.0 | Apache-2.0 | Concurrency |
| kotlinx.serialization | 1.7.3 | Apache-2.0 | JSON persistence |
| Android NDK libc++ (`libc++_shared.so`) | NDK 27.2.12479018 | Apache-2.0 with LLVM exception | C++ runtime |

## Test-only dependencies

| Component | Version | Licence |
| --- | --- | --- |
| JUnit Jupiter | 5.11.3 | Eclipse Public License 2.0 |
| JUnit 4 | 4.13.2 | Eclipse Public License 1.0 |

## Reference projects — studied, not included

These projects were read to understand architecture, licensing, and integration
constraints. No source code, binary, or asset from them is redistributed here.

| Project | Licence | Relationship to Arachnid |
| --- | --- | --- |
| [Winlator](https://github.com/brunodev85/Winlator) | LGPL-2.1 | Prior art for running Wine on Android. Its in-process loading approach informed the W^X constraints documented in `docs/CPU_TRANSLATION.md`. No code reused. |
| [Box64](https://github.com/ptitSeb/box64) | MIT | Candidate CPU translation backend. Not bundled; MIT permits bundling with attribution if a verified build is added later. |
| [FEX-Emu](https://github.com/FEX-Emu/FEX) | MIT | Alternative translation backend; requires JIT memory permissions Android does not grant by default. |
| [DXVK](https://github.com/doitsujin/dxvk) | Zlib | Candidate D3D9/10/11 to Vulkan layer. Not bundled; no verified ARM64 build is recorded. |
| [Wine](https://gitlab.winehq.org/wine/wine) | LGPL-2.1-or-later | Required Windows API layer. Not bundled and not linked; linking would trigger LGPL obligations that this project has not undertaken. |
| [Mesa](https://gitlab.freedesktop.org/mesa/mesa) | MIT | Turnip/PanVK drivers. Not bundled; replacing a system driver is not supported on production devices. |
| [Xenia](https://github.com/xenia-project/xenia) | BSD-3-Clause (project-specific notices) | Xbox 360 research only; separate emulation architecture, nothing integrated. |
| [Cemu](https://github.com/cemu-project/Cemu) | MPL-2.0 | Wii U research only; not integrated. |
| [RPCS3](https://github.com/RPCS3/rpcs3) | GPL-2.0 | PS3 research only; GPL-2.0 makes in-process integration incompatible with a permissive app licence, so it cannot be embedded. |

## Assets

The application icon is a vector path authored for this project
(`app/src/main/res/drawable/ic_launcher.xml`). No third-party artwork, fonts, or
game assets are included. The repository contains no copyrighted game files.
