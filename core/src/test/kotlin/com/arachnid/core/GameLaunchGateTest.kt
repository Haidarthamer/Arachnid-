package com.arachnid.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The launch planner must explain a refusal in the terms the user can act on.
 * These tests pin the game-specific gates in front of the generic component
 * checks, and check that nothing about them can be satisfied by accident.
 */
class GameLaunchGateTest {

    private val definition = GameDefinition(
        gameId = "the-amazing-spider-man-2012",
        title = "The Amazing Spider-Man",
        mainExecutable = "Game.exe",
        launcherExecutable = "ASMLauncher.exe",
        requiredFiles = listOf(
            GameFileRequirement("Game.exe", GameFileRole.EXECUTABLE, true, 1024, "docs", true),
            GameFileRequirement("GameLogic.dll", GameFileRole.ENGINE_LIBRARY, true, 1024, "docs", true),
        ),
        runtimeComponents = listOf("wine-wow64-arm64", "box64-arm64", "dxvk-arm64"),
        drm = DrmKind.STEAM,
    )

    private fun inspection() = PeInspection(
        valid = true,
        machineCode = 0x014C,
        format = "PE32",
        numberOfSections = 5,
        subsystemName = "Windows GUI",
        importedLibraries = listOf(PeImport("d3d9.dll", 40)),
    )

    private fun requirements() = LaunchPlanner.Requirements(
        peInspection = inspection(),
        installedComponents = emptyList(),
        execCapability = ExecCapability(executed = false, detail = "execve from app storage is denied"),
        vulkan = VulkanSnapshot(vulkanAvailable = false, errorDetail = "no driver"),
        profile = GameProfile(),
    )

    private fun report(vararg paths: String): InstallationReport = GameInstallValidator.validate(
        definition,
        InstallInventory(paths.map { InventoryFile(it, 4096) }),
        ExecutableFacts(relativePath = "Game.exe", architecture = PeArchitecture.X86, imports = listOf("d3d9.dll")),
        emptyList(),
    )

    @Test
    fun `the legacy single argument plan keeps its step names`() {
        val steps = LaunchPlanner.plan(requirements())
        assertEquals(
            listOf("Inspect executable", "CPU translation", "Windows compatibility", "Vulkan", "Process execution"),
            steps.map { it.name },
        )
        assertFalse(LaunchPlanner.isLaunchable(steps))
    }

    @Test
    fun `a missing executable is reported as an installation problem first`() {
        val steps = LaunchPlanner.plan(requirements(), report("ASMLauncher.exe"), steamRequired = false)
        assertEquals("Game installation", steps.first().name)
        assertEquals(StepStatus.FAILED, steps.first().status)
        assertTrue(steps.first().detail.contains("Game.exe"))
        assertFalse(LaunchPlanner.isLaunchable(steps))
    }

    @Test
    fun `a validated installation passes its gate and still blocks on components`() {
        val steps = LaunchPlanner.plan(requirements(), report("Game.exe", "GameLogic.dll"), steamRequired = false)
        assertEquals(StepStatus.PASSED, steps.first().status)
        assertEquals("Game installation", steps.first().name)
        assertTrue(steps.any { it.name == "CPU translation" && it.status == StepStatus.FAILED })
        assertFalse(LaunchPlanner.isLaunchable(steps))
    }

    @Test
    fun `steam drm is refused explicitly instead of being attempted`() {
        val steps = LaunchPlanner.plan(requirements(), report("Game.exe", "GameLogic.dll"), steamRequired = true)
        val steam = steps.first { it.name == "Steam authentication" }
        assertEquals(StepStatus.FAILED, steam.status)
        assertTrue(steam.detail.contains("does not bypass DRM"))
        assertFalse(LaunchPlanner.isLaunchable(steps))
    }

    @Test
    fun `an incomplete installation never passes the gate even with a valid executable`() {
        val steps = LaunchPlanner.plan(requirements(), report("Game.exe"), steamRequired = false)
        val gate = steps.first()
        assertEquals(StepStatus.FAILED, gate.status)
        assertTrue(gate.detail.contains("GameLogic.dll"))
        assertTrue(gate.detail.contains(InstallStage.INSTALLATION_VALIDATED.label))
    }
}
