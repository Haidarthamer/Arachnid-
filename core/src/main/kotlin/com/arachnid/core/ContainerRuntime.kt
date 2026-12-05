package com.arachnid.core

import kotlinx.serialization.Serializable

/**
 * How a Windows container is actually started on Android.
 *
 * This is not a design sketch: the command line and environment below are the
 * ones Winlator uses, and the reason Arachnid needs them is measurable. Winlator's
 * `box64` (checked at commit 30aafbd) is an AArch64 **glibc** executable whose
 * program interpreter is `<rootfs>/lib/ld-linux-aarch64.so.1`, with
 * `NEEDED libc.so.6`. Bionic cannot load it, and Android refuses to exec files
 * from app data, so the runtime can only work as:
 *
 *   <rootfs>/lib/ld-linux-aarch64.so.1 <rootfs>/usr/local/bin/box64 …
 *
 * with the guest's Windows tree mounted below the rootfs and the loader path
 * fixed up. Any plan that skips the rootfs is wrong on this platform.
 */
@Serializable
data class UpstreamComponent(
    val id: String,
    val project: String,
    val commit: String,
    val path: String,
    val archiveSha256: String,
    val binarySha256: String,
    val bytes: Long,
    val licence: String,
    val description: String,
)

/** Everything Arachnid reuses from upstream, pinned to a commit and two digests. */
object UpstreamPins {

    /** Winlator commit the component archives below were taken from. */
    const val WINLATOR_COMMIT = "30aafbdb9eea47b92669201621e03cd2cf04540d"

    val components: List<UpstreamComponent> = listOf(
        UpstreamComponent(
            id = "box64",
            project = "brunodev85/winlator",
            commit = WINLATOR_COMMIT,
            path = "installable_components/box64/box64-0.4.5.tzst",
            archiveSha256 = "ba9e8acb06b9d8a33b8c8fadda6b2790b313ee38659232b59c0752ae00209911",
            binarySha256 = "52379a73cfa280ea37656522b67370f64ccd7f26c9c0bacc33e97bad4f636817",
            bytes = 31_001_864,
            licence = "MIT",
            description = "AArch64 glibc box64 0.4.5 with dynarec; program interpreter is the container's ld-linux-aarch64.so.1",
        ),
    )
}

/** A command and the environment it must run in. */
@Serializable
data class RuntimeCommand(
    val argv: List<String>,
    val environment: Map<String, String>,
    val notes: List<String> = emptyList(),
) {
    fun commandLine(): String = argv.joinToString(" ") { if (' ' in it) "\"$it\"" else it }
}

object ContainerRuntime {

    /** Environment Winlator sets for box64; the values are load-bearing. */
    fun box64Environment(containerDir: String, graphicsDriver: String): Map<String, String> = mapOf(
        "BOX64_NOBANNER" to "1",
        "BOX64_DYNAREC" to "1",
        "BOX64_DYNAREC_BIGBLOCK" to "3",
        "BOX64_DYNAREC_SAFEFLAGS" to "2",
        "BOX64_DYNAREC_FASTNAN" to "1",
        "BOX64_DYNAREC_FASTROUND" to "1",
        "BOX64_DYNAREC_STRONGMEM" to "0",
        "BOX64_DYNAREC_X87DOUBLE" to "1",
        "LD_LIBRARY_PATH" to "$containerDir/lib:$containerDir/usr/lib",
        // DXVK looks here for the Vulkan driver the container provides.
        "VK_ICD_FILENAMES" to "$containerDir/vulkan/$graphicsDriver.json",
    )

    /**
     * Builds the argv for running [windowsExe] through box64 + wine.
     *
     * [rootfs] is the extracted glibc userland, [winePrefix] holds `drive_c`, and
     * [wineBinary] is the wine loader inside the rootfs. The loader is invoked
     * first because box64 itself is glibc and must be started by that loader.
     */
    fun buildWineLaunch(
        rootfs: String,
        winePrefix: String,
        wineBinary: String,
        windowsExe: String,
        graphicsDriver: String = "turnip",
        extraArgs: List<String> = emptyList(),
    ): RuntimeCommand {
        val loader = "$rootfs/lib/ld-linux-aarch64.so.1"
        val box64 = "$rootfs/usr/local/bin/box64"
        val argv = buildList {
            add(loader)
            add("--library-path")
            add("$rootfs/lib:$rootfs/usr/lib")
            add(box64)
            add(wineBinary)
            add(windowsExe)
            addAll(extraArgs)
        }
        val environment = box64Environment(rootfs, graphicsDriver) + mapOf(
            "WINEPREFIX" to winePrefix,
            "WINEDEBUG" to "-all",
            "HOME" to rootfs,
        )
        return RuntimeCommand(
            argv = argv,
            environment = environment,
            notes = listOf(
                "The glibc loader is invoked explicitly: box64 is a glibc binary and bionic cannot load it.",
                "Wine is started by box64, so a 32-bit PE reaches wine's wow64 path.",
            ),
        )
    }

    /** Where the pieces live inside the app's private storage. */
    fun layout(appFilesDir: String): Map<String, String> = mapOf(
        "rootfs" to "$appFilesDir/container/rootfs",
        "winePrefix" to "$appFilesDir/container/prefix",
        "driveC" to "$appFilesDir/container/prefix/drive_c",
        "downloads" to "$appFilesDir/container/downloads",
        "components" to "$appFilesDir/container/components",
    )

    /**
     * Problems that stop a container from starting, as plain strings. Empty means
     * the layout is complete enough to attempt a launch — not that it will work.
     */
    fun preflight(layout: Map<String, String>, haveWine: Boolean, haveBox64: Boolean): List<String> =
        buildList {
            if (!haveBox64) add("box64 is not installed in the container.")
            if (!haveWine) add("wine is not present in the rootfs.")
            if (!layout.containsKey("rootfs")) add("The container layout has no rootfs entry.")
        }
}

/** Persisted state of the container the app manages. */
@Serializable
data class ContainerState(
    val rootfsInstalled: Boolean = false,
    val rootfsDigest: String = "",
    val rootfsBytes: Long = 0,
    val rootfsFileCount: Int = 0,
    val installedAtEpochMillis: Long = 0,
    val initialized: Boolean = false,
    val initializedAtEpochMillis: Long = 0,
    val winePresent: Boolean = false,
    val box64Present: Boolean = false,
    val lastPreflight: List<String> = emptyList(),
    val detail: String = "",
)
