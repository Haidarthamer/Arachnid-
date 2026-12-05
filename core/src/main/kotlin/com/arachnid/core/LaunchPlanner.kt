package com.arachnid.core

/**
 * Plans a launch attempt from *observed* state. The planner never guesses: every
 * blocking step carries the reason it failed, and the caller records the plan as
 * the launch evidence.
 */
object LaunchPlanner {

    data class Requirements(
        val peInspection: PeInspection?,
        val installedComponents: List<InstalledComponent>,
        val execCapability: ExecCapability?,
        val vulkan: VulkanSnapshot?,
        val profile: GameProfile,
    )

    fun plan(requirements: Requirements): List<LaunchStep> = plan(requirements, null, false)

    /**
     * Plans a launch with the game-specific gates in front.
     *
     * The installation report and the DRM requirement are evaluated before any
     * component check, because they are the reasons a user can act on: a missing
     * `Game.exe` is not a Wine problem, and no amount of runtime verification
     * makes a Steam-protected title start without Steam.
     */
    fun plan(
        requirements: Requirements,
        installation: InstallationReport?,
        steamRequired: Boolean,
    ): List<LaunchStep> {
        val steps = mutableListOf<LaunchStep>()

        if (installation != null) {
            val missing = installation.requiredMissing
            if (installation.stage.rank < InstallStage.INSTALLATION_VALIDATED.rank) {
                val detail = buildString {
                    append("The game folder is at stage '${installation.stage.label}', not '")
                    append(InstallStage.INSTALLATION_VALIDATED.label)
                    append("'. ")
                    if (missing.isNotEmpty()) {
                        append(missing.take(5).joinToString(", ") { it.path })
                        if (missing.size > 5) append(" and ${missing.size - 5} more")
                        append(" are missing. ")
                    }
                    installation.blocking.firstOrNull()?.let { append(it) }
                }
                steps += LaunchStep("Game installation", StepStatus.FAILED, detail.trim())
            } else {
                steps += LaunchStep(
                    "Game installation",
                    StepStatus.PASSED,
                    "${installation.foundFiles.size} expected file(s) present; executable " +
                        "${installation.mainExecutable.ifBlank { "unknown" }} inspected as ${installation.architectureFinding}",
                )
            }
        }

        if (steamRequired) {
            steps += LaunchStep(
                "Steam authentication",
                StepStatus.FAILED,
                "This title is protected by Steam DRM. Arachnid does not bypass DRM, and it cannot verify a Steam " +
                    "session, so the launch is refused rather than attempted and failed.",
            )
        }

        val inspection = requirements.peInspection
        if (inspection == null) {
            steps += LaunchStep("Inspect executable", StepStatus.FAILED, "No inspection result is available for this entry.")
            return steps
        }
        if (!inspection.valid) {
            steps += LaunchStep(
                "Inspect executable",
                StepStatus.FAILED,
                "PE inspection failed (${inspection.errorCode}): ${inspection.errorDetail}",
            )
            return steps
        }
        steps += LaunchStep(
            "Inspect executable",
            StepStatus.PASSED,
            "${inspection.architecture.label} ${inspection.format} image, ${inspection.numberOfSections} sections.",
        )

        val needsTranslation = inspection.architecture == PeArchitecture.X86 || inspection.architecture == PeArchitecture.X86_64
        val translationComponent = requirements.installedComponents.firstOrNull { it.id.startsWith("box64") }
            ?: requirements.installedComponents.firstOrNull { it.id.startsWith("fex") }
        val wineComponent = requirements.installedComponents.firstOrNull { it.id.startsWith("wine") }

        if (needsTranslation) {
            if (translationComponent == null) {
                steps += LaunchStep(
                    "CPU translation",
                    StepStatus.FAILED,
                    "This is an ${inspection.architecture.label} Windows image and no x86 translation backend is installed.",
                )
            } else if (translationComponent.integrity != IntegrityState.VERIFIED) {
                steps += LaunchStep(
                    "CPU translation",
                    StepStatus.FAILED,
                    "Translation backend '${translationComponent.id}' is installed but its integrity state is " +
                        "${translationComponent.integrity}; reinstall or verify it first.",
                )
            } else {
                steps += LaunchStep("CPU translation", StepStatus.PASSED, "Backend '${translationComponent.id}' is verified.")
            }
        } else {
            steps += LaunchStep("CPU translation", StepStatus.SKIPPED, "The image is already ${inspection.architecture.label}.")
        }

        if (wineComponent == null) {
            steps += LaunchStep(
                "Windows compatibility",
                StepStatus.FAILED,
                "No Wine/WoW64 component is installed, so Windows APIs used by this image are unavailable.",
            )
        } else if (wineComponent.integrity != IntegrityState.VERIFIED) {
            steps += LaunchStep(
                "Windows compatibility",
                StepStatus.FAILED,
                "Wine component '${wineComponent.id}' is ${wineComponent.integrity}, not verified.",
            )
        } else {
            steps += LaunchStep("Windows compatibility", StepStatus.PASSED, "Wine component '${wineComponent.id}' is verified.")
        }

        val vulkan = requirements.vulkan
        if (vulkan == null || !vulkan.vulkanAvailable) {
            steps += LaunchStep(
                "Vulkan",
                StepStatus.FAILED,
                "Vulkan is unavailable: ${vulkan?.errorDetail ?: "no probe has been run"}.",
            )
        } else if (!vulkan.supportsD3D9Translation) {
            steps += LaunchStep(
                "Vulkan",
                StepStatus.FAILED,
                "Vulkan is present but the device does not advertise the queue/swapchain features a D3D9 translation layer needs.",
            )
        } else {
            steps += LaunchStep(
                "Vulkan",
                StepStatus.PASSED,
                "${vulkan.deviceName} (${vulkan.deviceApiVersion}) with ${vulkan.extensionCount} device extensions.",
            )
        }

        val exec = requirements.execCapability
        if (exec == null) {
            steps += LaunchStep("Process execution", StepStatus.FAILED, "Execution capability has not been probed.")
        } else if (!exec.executed) {
            steps += LaunchStep("Process execution", StepStatus.FAILED, exec.detail)
        } else {
            steps += LaunchStep("Process execution", StepStatus.PASSED, exec.detail)
        }
        return steps
    }

    fun isLaunchable(steps: List<LaunchStep>): Boolean = steps.isNotEmpty() && steps.none { it.status == StepStatus.FAILED }
}
