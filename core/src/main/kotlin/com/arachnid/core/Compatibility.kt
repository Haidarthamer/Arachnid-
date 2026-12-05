package com.arachnid.core

import kotlinx.serialization.Serializable

/**
 * Compatibility labels are evidence-based. A game is only ever labelled with a
 * status that a recorded launch attempt supports; see [CompatibilityRules].
 */
@Serializable
enum class CompatibilityStatus(val label: String, val description: String, val rank: Int) {
    NOT_TESTED("Not tested", "The runtime has not attempted this title.", 0),
    INCOMPATIBLE("Incompatible", "A launch attempt failed in a way that blocks progress with the current runtime.", 1),
    LAUNCHES("Launches", "Process creation succeeded; no further rendering evidence was collected.", 2),
    MAIN_MENU("Main menu works", "Rendering reached a running game frame; menu interaction was observed.", 3),
    IN_GAME("In game", "Gameplay started but stability or performance is not yet established.", 4),
    PLAYABLE_WITH_ISSUES("Playable with issues", "Gameplay progresses with documented defects.", 5),
    PLAYABLE("Playable", "Gameplay verified with acceptable stability on the target device.", 6),
}

@Serializable
data class CompatibilityRecord(
    val gameId: String,
    val title: String,
    val status: CompatibilityStatus = CompatibilityStatus.NOT_TESTED,
    val evidence: List<String> = emptyList(),
    val lastTestedRuntimeVersion: String = "",
    val lastTestedDevice: String = "",
    val lastTestedEpochMillis: Long? = null,
    val knownIssues: List<String> = emptyList(),
    val recommendedPreset: PerformancePreset = PerformancePreset.BALANCED,
    val requiredComponents: List<String> = emptyList(),
)

object CompatibilityRules {

    /**
     * Maximum status a launch attempt can justify.
     *
     * A launch attempt can only prove that a process was created and produced
     * output. It cannot prove that rendering reached a frame or that input was
     * accepted, so it never raises a status above [CompatibilityStatus.LAUNCHES].
     */
    fun statusFromAttempt(attempt: LaunchAttempt): CompatibilityStatus = when (attempt.outcome) {
        LaunchOutcome.EXECUTED -> CompatibilityStatus.LAUNCHES
        LaunchOutcome.BLOCKED, LaunchOutcome.FAILED -> CompatibilityStatus.INCOMPATIBLE
    }


    /**
     * Whether a recorded transition is allowed. Statuses that describe rendering
     * or gameplay require explicit verification evidence, which a launch attempt
     * alone does not provide.
     */
    fun canTransition(from: CompatibilityStatus, to: CompatibilityStatus, evidence: List<String>): Boolean {
        if (to.rank <= from.rank) return true
        return when (to) {
            CompatibilityStatus.NOT_TESTED -> true
            CompatibilityStatus.INCOMPATIBLE -> evidence.isNotEmpty()
            CompatibilityStatus.LAUNCHES -> evidence.any { it.startsWith("process:") }
            CompatibilityStatus.MAIN_MENU -> evidence.any { it.startsWith("frame:") }
            CompatibilityStatus.IN_GAME -> evidence.any { it.startsWith("gameplay:") }
            CompatibilityStatus.PLAYABLE_WITH_ISSUES,
            CompatibilityStatus.PLAYABLE,
            -> evidence.any { it.startsWith("verified:") }
        }
    }

    /**
     * Seed catalogue. Entries exist to record *requirements*, not to claim
     * results: The Amazing Spider-Man (2012) is explicitly NOT_TESTED until a
     * launch attempt on a device is recorded.
     */
    fun seeds(): List<CompatibilityRecord> = listOf(
        CompatibilityRecord(
            gameId = "the-amazing-spider-man-2012",
            title = "The Amazing Spider-Man (2012)",
            status = CompatibilityStatus.NOT_TESTED,
            evidence = emptyList(),
            knownIssues = listOf(
                "The Windows PC build is a 32-bit x86 image; running it requires a working x86 translation backend plus Wine.",
                "No translation backend or Wine package is bundled in this repository, so the title cannot be started yet.",
                "Direct3D 9 translation requires a DXVK build for ARM64 Wine plus a Vulkan device with a swapchain-capable queue.",
            ),
            requiredComponents = listOf("wine-wow64-arm64", "box64-arm64"),
        ),
    )
}
