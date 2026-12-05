# Upstream integration (Winlator)

Studied at commit `30aafbdb9eea47b92669201621e03cd2cf04540d` (2026-11-02).

## What Winlator actually ships

`installable_components/` contains **prebuilt, versioned component archives**, not
build scripts:

| Component | Archives | Licence |
| --- | --- | --- |
| box64 | 0.3.5, 0.3.7, **0.4.5** | MIT |
| dxvk | 0.96 … 2.6.1 | Zlib |
| turnip | 24.1.0, 25.0.0, 26.0.3 | MIT |
| vkd3d | 2.12 … 3.0b | LGPL-2.1 |
| wined3d | 7.8 … 10.0 | LGPL-2.1 |

Measured here, from the pinned commit:

| Fact | Value |
| --- | --- |
| `box64-0.4.5.tzst` | 4,589,488 B, SHA-256 `ba9e8acb06b9d8a33b8c8fadda6b2790b313ee38659232b59c0752ae00209911` |
| inner binary | 31,001,864 B, SHA-256 `52379a73cfa280ea37656522b67370f64ccd7f26c9c0bacc33e97bad4f636817` |
| type | ELF64 AArch64 **EXEC**, `NEEDED libc.so.6, libm.so.6, libresolv.so.2` |
| interpreter | `/data/data/com.winlator/files/rootfs/lib/ld-linux-aarch64.so.1` |
| `PT_LOAD` alignment | `0x10000` (64 KB) — 16 KB-page compatible |

## The consequence that decides the architecture

That binary is **glibc**, not bionic. It cannot be loaded by an Android app
process, and Android refuses to `execve` files under app data. Winlator therefore
runs it as:

```
<rootfs>/lib/ld-linux-aarch64.so.1  <rootfs>/usr/local/bin/box64  wine  Game.exe
```

with a glibc rootfs extracted into app storage. Any plan that avoids a rootfs is
wrong on this platform — including this project's earlier `nativeLibraryDir`
idea, which only works for **bionic** binaries.

## What Arachnid now implements

`core/.../ContainerRuntime.kt`:

* `UpstreamPins` — the winlator commit, archive path, archive digest, binary
  digest and licence for every reused component.
* `ContainerRuntime.layout()` — rootfs / prefix / drive_c / components paths.
* `ContainerRuntime.buildWineLaunch()` — the exact argv above, with the glibc
  loader and `--library-path`.
* `ContainerRuntime.box64Environment()` — the dynarec and `VK_ICD_FILENAMES`
  settings Winlator uses.
* `ContainerRuntime.preflight()` — names what is missing before a launch is
  attempted.

Four JVM tests pin the argv order, the environment, the digests and the
preflight messages.

## What is still missing, and is not claimed

1. **The rootfs itself.** Winlator's userland is not in the repository; it is a
   separate download. Arachnid does not redistribute it and has not fetched it.
2. **Wine.** No bionic or container-ready Wine is present in this build.
3. **DXVK/Turnip deployment** into the container, which needs (1).
4. **Device execution.** Nothing here has run on Android hardware.

Until (1)–(3) exist, no PE can execute, and The Amazing Spider-Man stays
`NOT_TESTED`.
