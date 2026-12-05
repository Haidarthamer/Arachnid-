package com.arachnid.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CompatibilityAndPlannerTest {

    private fun attempt(outcome: LaunchOutcome) = LaunchAttempt(
        id = "attempt",
        gameId = "the-amazing-spider-man-2012",
        timestampEpochMillis = 0,
        outcome = outcome,
        summary = "",
        steps = emptyList(),
    )

    @Test
    fun `seeded catalogue never claims untested games are playable`() {
        val seed = CompatibilityRules.seeds().first { it.gameId == "the-amazing-spider-man-2012" }
        assertEquals(CompatibilityStatus.NOT_TESTED, seed.status)
        assertTrue(seed.evidence.isEmpty())
        assertTrue(seed.knownIssues.isNotEmpty())
    }

    @Test
    fun `launch attempts cannot promote a game beyond launches`() {
        assertEquals(CompatibilityStatus.LAUNCHES, CompatibilityRules.statusFromAttempt(attempt(LaunchOutcome.EXECUTED)))
        assertEquals(CompatibilityStatus.INCOMPATIBLE, CompatibilityRules.statusFromAttempt(attempt(LaunchOutcome.BLOCKED)))
    }

    @Test
    fun `status transitions need matching evidence`() {
        assertFalse(
            CompatibilityRules.canTransition(
                CompatibilityStatus.NOT_TESTED,
                CompatibilityStatus.MAIN_MENU,
                listOf("process:started"),
            ),
        )
        assertTrue(
            CompatibilityRules.canTransition(
                CompatibilityStatus.NOT_TESTED,
                CompatibilityStatus.MAIN_MENU,
                listOf("frame:menu-rendered"),
            ),
        )
        assertFalse(CompatibilityRules.canTransition(CompatibilityStatus.NOT_TESTED, CompatibilityStatus.PLAYABLE, emptyList()))
        assertTrue(
            CompatibilityRules.canTransition(
                CompatibilityStatus.IN_GAME,
                CompatibilityStatus.PLAYABLE,
                listOf("verified:playthrough"),
            ),
        )
    }

    @Test
    fun `profile validation rejects impossible values`() {
        val invalid = GameProfile(resolutionScalePercent = 400, targetFps = 37, runtimeBackendId = "")
        val result = ProfileValidator.validate(invalid)
        assertFalse(result.valid)
        assertEquals(3, result.problems.size)

        assertTrue(ProfileValidator.validate(GameProfile()).valid)
    }

    @Test
    fun `environment names are validated`() {
        val profile = GameProfile(environment = mapOf("1BAD" to "x", "GOOD_NAME" to "y"))
        val result = ProfileValidator.validate(profile)
        assertFalse(result.valid)
        assertTrue(result.problems.any { it.contains("1BAD") })
    }

    @Test
    fun `presets produce valid profiles`() {
        PerformancePreset.entries.forEach { preset ->
            val profile = ProfileValidator.applyPreset(preset)
            assertTrue(ProfileValidator.validate(profile).valid, "preset $preset produced an invalid profile")
            assertEquals(preset, profile.preset)
        }
        assertTrue(ProfileValidator.applyPreset(PerformancePreset.QUALITY).resolutionScalePercent > 100)
    }

    private val validPe = PeInspection(
        valid = true,
        machine = "x86 (IA-32)",
        machineCode = 0x014C,
        format = "PE32",
        numberOfSections = 4,
        subsystemName = "Windows GUI",
    )

    private val vulkanOk = VulkanSnapshot(
        vulkanAvailable = true,
        deviceName = "Adreno (TM) 750",
        deviceApiVersion = "1.3.0",
        hasGraphicsQueue = true,
        hasSwapchain = true,
        extensionCount = 120,
    )

    private val execOk = ExecCapability(executableExists = true, executablePermission = true, spawned = true, executed = true, detail = "probe ok")

    @Test
    fun `planner blocks an x86 image when no translation backend is installed`() {
        val steps = LaunchPlanner.plan(
            LaunchPlanner.Requirements(
                peInspection = validPe,
                installedComponents = emptyList(),
                execCapability = execOk,
                vulkan = vulkanOk,
                profile = GameProfile(),
            ),
        )
        assertFalse(LaunchPlanner.isLaunchable(steps))
        assertTrue(steps.any { it.name == "CPU translation" && it.status == StepStatus.FAILED })
        assertTrue(steps.any { it.name == "Windows compatibility" && it.status == StepStatus.FAILED })
    }

    @Test
    fun `planner accepts an arm64 image with an arm64 compatibility layer`() {
        val armPe = validPe.copy(machine = "ARM64 (AArch64)", machineCode = 0xAA64, format = "PE32+")
        val steps = LaunchPlanner.plan(
            LaunchPlanner.Requirements(
                peInspection = armPe,
                installedComponents = listOf(
                    InstalledComponent("wine-arm64", "9.0", 0, IntegrityState.VERIFIED),
                ),
                execCapability = execOk,
                vulkan = vulkanOk,
                profile = GameProfile(),
            ),
        )
        assertTrue(LaunchPlanner.isLaunchable(steps), "expected launchable, got $steps")
        assertTrue(steps.any { it.name == "CPU translation" && it.status == StepStatus.SKIPPED })
    }

    @Test
    fun `planner refuses unverified components`() {
        val steps = LaunchPlanner.plan(
            LaunchPlanner.Requirements(
                peInspection = validPe,
                installedComponents = listOf(
                    InstalledComponent("box64-arm64", "0.3.2", 0, IntegrityState.UNVERIFIED),
                    InstalledComponent("wine-wow64-arm64", "9.0", 0, IntegrityState.VERIFIED),
                ),
                execCapability = execOk,
                vulkan = vulkanOk,
                profile = GameProfile(),
            ),
        )
        assertFalse(LaunchPlanner.isLaunchable(steps))
        assertTrue(steps.any { it.name == "CPU translation" && it.detail.contains("UNVERIFIED") })
    }

    @Test
    fun `planner fails when the executable cannot be inspected`() {
        val steps = LaunchPlanner.plan(
            LaunchPlanner.Requirements(
                peInspection = null,
                installedComponents = emptyList(),
                execCapability = null,
                vulkan = null,
                profile = GameProfile(),
            ),
        )
        assertEquals(1, steps.size)
        assertEquals(StepStatus.FAILED, steps.first().status)
    }

    @Test
    fun `vulkan capability gate matches the reported extensions`() {
        assertTrue(vulkanOk.supportsD3D9Translation)
        assertFalse(vulkanOk.copy(hasGraphicsQueue = false).supportsD3D9Translation)
        assertFalse(vulkanOk.copy(vulkanAvailable = false).supportsD3D9Translation)
        // A swapchain-capable queue is mandatory for presenting a D3D9 swap chain.
        assertFalse(vulkanOk.copy(hasSwapchain = false, hasMaintenance1 = true).supportsD3D9Translation)
        assertTrue(vulkanOk.copy(hasSwapchain = true, hasMaintenance1 = false).supportsD3D9Translation)
    }

    @Test
    fun `pe architecture mapping covers the four machine types`() {
        assertEquals(PeArchitecture.X86, validPe.architecture)
        assertEquals(PeArchitecture.X86_64, validPe.copy(machineCode = 0x8664).architecture)
        assertEquals(PeArchitecture.ARM64, validPe.copy(machineCode = 0xAA64).architecture)
        assertEquals(PeArchitecture.ARM32, validPe.copy(machineCode = 0x01C4).architecture)
        assertEquals(PeArchitecture.UNKNOWN, validPe.copy(machineCode = 0x1234).architecture)
    }
}
