package com.arachnid.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ContainerRuntimeTest {

    private val layout = ContainerRuntime.layout("/data/user/0/com.arachnid.runtime/files")

    @Test
    fun `the glibc loader starts box64, not the app process`() {
        val command = ContainerRuntime.buildWineLaunch(
            rootfs = layout.getValue("rootfs"),
            winePrefix = layout.getValue("winePrefix"),
            wineBinary = "/usr/bin/wine",
            windowsExe = "C:\\game\\Game.exe",
        )
        assertEquals(
            "/data/user/0/com.arachnid.runtime/files/container/rootfs/lib/ld-linux-aarch64.so.1",
            command.argv[0],
        )
        assertTrue(command.argv.contains("--library-path"))
        assertTrue(command.argv.any { it.endsWith("/usr/local/bin/box64") })
        assertTrue(command.argv.contains("/usr/bin/wine"))
        assertEquals("C:\\game\\Game.exe", command.argv.last())
        assertTrue(command.commandLine().contains("ld-linux-aarch64.so.1"))
    }

    @Test
    fun `box64 environment keeps the dynarec settings a 32-bit game needs`() {
        val env = ContainerRuntime.box64Environment("/rootfs", "turnip")
        assertEquals("1", env["BOX64_DYNAREC"])
        assertEquals("3", env["BOX64_DYNAREC_BIGBLOCK"])
        assertEquals("1", env["BOX64_DYNAREC_X87DOUBLE"])
        assertEquals("/rootfs/vulkan/turnip.json", env["VK_ICD_FILENAMES"])
        assertTrue(env.getValue("LD_LIBRARY_PATH").split(":").any { it.endsWith("/rootfs/lib") })
    }

    @Test
    fun `pinned upstream components carry two digests and a licence`() {
        val box64 = UpstreamPins.components.first { it.id == "box64" }
        assertEquals("MIT", box64.licence)
        assertTrue(AcquisitionPolicy.isSha256(box64.archiveSha256))
        assertTrue(AcquisitionPolicy.isSha256(box64.binarySha256))
        assertEquals(40, box64.commit.length)
        assertTrue(box64.description.contains("glibc"))
    }

    @Test
    fun `preflight names what is missing before a launch is attempted`() {
        assertEquals(
            listOf("box64 is not installed in the container.", "wine is not present in the rootfs."),
            ContainerRuntime.preflight(layout, haveWine = false, haveBox64 = false),
        )
        assertTrue(ContainerRuntime.preflight(layout, haveWine = true, haveBox64 = true).isEmpty())
    }
}
