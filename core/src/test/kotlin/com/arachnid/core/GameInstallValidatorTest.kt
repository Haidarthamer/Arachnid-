package com.arachnid.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The validator is the gate that decides whether a folder is a usable
 * installation, so these tests pin down both directions: it must accept a
 * complete installation and it must refuse to advance on partial evidence.
 */
class GameInstallValidatorTest {

    private val definition = GameDefinition(
        gameId = "the-amazing-spider-man-2012",
        title = "The Amazing Spider-Man",
        mainExecutable = "Game.exe",
        launcherExecutable = "ASMLauncher.exe",
        requiredLibraries = listOf("GameLogic.dll", "VideoDetection.dll"),
        requiredImports = listOf("d3d9.dll"),
        requiredFiles = listOf(
            GameFileRequirement("Game.exe", GameFileRole.EXECUTABLE, true, 1024, "docs", true),
            GameFileRequirement("GameLogic.dll", GameFileRole.ENGINE_LIBRARY, true, 1024, "docs", true),
            GameFileRequirement("VideoDetection.dll", GameFileRole.GRAPHICS_LIBRARY, true, 1024, "docs", true),
        ),
        optionalFiles = listOf(
            GameFileRequirement("Video/LogosIntros/*.usm", GameFileRole.VIDEO, false, 0, "docs", false),
        ),
        runtimeComponents = listOf("wine-wow64-arm64", "box64-arm64", "dxvk-arm64"),
        drm = DrmKind.STEAM,
    )

    private fun inventory(vararg paths: String) = InstallInventory(
        paths.map { InventoryFile(it, 4096) },
    )

    private fun facts(
        architecture: PeArchitecture = PeArchitecture.X86,
        imports: List<String> = listOf("d3d9.dll", "kernel32.dll"),
        sha256: String = "",
    ) = ExecutableFacts(
        relativePath = "Game.exe",
        architecture = architecture,
        imports = imports,
        subsystemName = "Windows GUI",
        sha256 = sha256,
    )

    private fun readyRuntime() = listOf(
        RuntimeReadiness("wine-wow64-arm64", true),
        RuntimeReadiness("box64-arm64", true),
        RuntimeReadiness("dxvk-arm64", true),
    )

    @Test
    fun `normalises windows and posix separators`() {
        assertEquals("the amazing spider-man/game.exe", GameInstallValidator.normalize("The Amazing Spider-Man\\Game.exe"))
        assertEquals("game.exe", GameInstallValidator.normalize("./game.exe"))
        assertEquals("a/b", GameInstallValidator.normalize("a//b/"))
    }

    @Test
    fun `matches trailing wildcards and bare file names`() {
        assertTrue(GameInstallValidator.matches("Video/LogosIntros/*.usm", "The Amazing Spider-Man/Video/LogosIntros/Intro.usm"))
        assertFalse(GameInstallValidator.matches("Video/LogosIntros/*.usm", "Video/LogosIntros/Intro.bik"))
        assertTrue(GameInstallValidator.matches("Game.exe", "The Amazing Spider-Man/Game.exe"))
        assertFalse(GameInstallValidator.matches("Game.exe", "NotGame.exe"))
    }

    @Test
    fun `empty folder reports no files and names the missing executable`() {
        val report = GameInstallValidator.validate(definition, InstallInventory())
        assertEquals(InstallStage.NO_FILES, report.stage)
        assertTrue(report.blocking.any { it.contains("Game.exe") })
        assertFalse(report.canAttemptLaunch)
    }

    @Test
    fun `complete installation with verified runtime is runtime ready`() {
        val report = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll", "ASMLauncher.exe", "Video/LogosIntros/Intro.usm"),
            facts(),
            readyRuntime(),
        )
        assertEquals(InstallStage.RUNTIME_READY, report.stage)
        assertTrue(report.requiredMissing.isEmpty())
        assertTrue(report.evidence.any { it.startsWith("pe:") })
        assertTrue(report.evidence.any { it.startsWith("runtime:") })
        assertTrue(report.canAttemptLaunch)
    }

    @Test
    fun `missing runtime components keep the installation at validated`() {
        val report = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll"),
            facts(),
            listOf(RuntimeReadiness("wine-wow64-arm64", false, "ABSENT"), RuntimeReadiness("box64-arm64", false)),
        )
        assertEquals(InstallStage.INSTALLATION_VALIDATED, report.stage)
        assertFalse(report.canAttemptLaunch)
        assertTrue(report.blocking.any { it.contains("box64-arm64") })
        assertTrue(report.blocking.any { it.contains("dxvk-arm64") })
    }

    @Test
    fun `a missing library keeps the folder at files detected`() {
        val report = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "VideoDetection.dll"),
            facts(),
            readyRuntime(),
        )
        assertEquals(InstallStage.FILES_DETECTED, report.stage)
        assertTrue(report.requiredMissing.any { it.path == "GameLogic.dll" })
        assertFalse(report.canAttemptLaunch)
    }

    @Test
    fun `a launcher without the game executable is not an installation`() {
        val report = GameInstallValidator.validate(definition, inventory("ASMLauncher.exe"), null)
        assertEquals(InstallStage.NO_FILES, report.stage)
        assertTrue(report.blocking.any { it.contains("Select the folder that contains the installed game") })
    }

    @Test
    fun `a 64 bit executable is refused as a different build`() {
        val report = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll"),
            facts(architecture = PeArchitecture.X86_64),
            readyRuntime(),
        )
        assertEquals(InstallStage.FILES_DETECTED, report.stage)
        assertTrue(report.blocking.any { it.contains("X86-64") || it.contains("64") })
        assertTrue(report.architectureFinding.contains("expects"))
    }

    @Test
    fun `an executable without the d3d9 import is warned about but not rejected`() {
        val report = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll"),
            facts(imports = listOf("kernel32.dll")),
            readyRuntime(),
        )
        assertEquals(InstallStage.RUNTIME_READY, report.stage)
        assertTrue(report.warnings.any { it.contains("d3d9.dll") })
        assertTrue(report.importFindings.any { it.contains("Does not import") })
    }

    @Test
    fun `steam drm is surfaced as a warning that names the real requirement`() {
        val report = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll"),
            facts(),
            readyRuntime(),
        )
        val warning = report.warnings.first { it.contains("Steam") }
        assertTrue(warning.contains("does not bypass DRM"))
        assertTrue(warning.contains("signed in"))
    }

    @Test
    fun `version stays unknown when no fingerprint matches`() {
        val report = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll"),
            facts(sha256 = "a".repeat(64)),
            readyRuntime(),
        )
        assertFalse(report.version.identified)
        assertEquals("Unknown", report.version.label)
        assertTrue(report.version.reason.contains("fingerprint"))
    }

    @Test
    fun `a matching fingerprint identifies the version`() {
        val withPrint = definition.copy(fingerprints = listOf(GameFingerprint("Retail 1.0", "b".repeat(64))))
        val report = GameInstallValidator.validate(
            withPrint,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll"),
            facts(sha256 = "B".repeat(64)),
            readyRuntime(),
        )
        assertTrue(report.version.identified)
        assertEquals("Retail 1.0", report.version.label)
    }

    @Test
    fun `archives and stray executables are reported instead of ignored`() {
        val report = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll", "setup.exe", "game.zip", "texture.xyz"),
            facts(),
            readyRuntime(),
        )
        assertTrue(report.unsupportedFiles.any { it.contains("setup.exe") })
        assertTrue(report.unsupportedFiles.any { it.contains("game.zip") })
        assertTrue(report.unrecognisedExtensions.any { it.extension == "xyz" })
        assertEquals(InstallStage.RUNTIME_READY, report.stage)
    }

    @Test
    fun `a successful process launch is not a boot`() {
        val base = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll"),
            facts(),
            readyRuntime(),
        )
        val attempted = GameInstallValidator.withAttempt(base, LaunchOutcome.EXECUTED, listOf("process: pid 4242"))
        assertEquals(InstallStage.LAUNCH_ATTEMPTED, attempted.stage)
        assertTrue(attempted.warnings.any { it.contains("not the same as a running game") })

        val blocked = GameInstallValidator.withAttempt(base, LaunchOutcome.FAILED, listOf("process: exec denied"))
        assertEquals(base.stage, blocked.stage)
        assertTrue(blocked.blocking.any { it.contains("did not start the process") })
    }

    @Test
    fun `booting requires captured frame evidence`() {
        val base = GameInstallValidator.validate(
            definition,
            inventory("Game.exe", "GameLogic.dll", "VideoDetection.dll"),
            facts(),
            readyRuntime(),
        )
        val booted = GameInstallValidator.withAttempt(
            base,
            LaunchOutcome.EXECUTED,
            listOf("process: pid 4242", "frame: 1 frame presented"),
        )
        assertEquals(InstallStage.BOOTED, booted.stage)
    }
}
