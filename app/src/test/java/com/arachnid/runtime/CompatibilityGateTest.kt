package com.arachnid.runtime

import com.arachnid.core.ArachnidJson
import com.arachnid.core.CompatibilityRules
import com.arachnid.core.CompatibilityStatus
import com.arachnid.core.LaunchAttempt
import com.arachnid.core.LaunchOutcome
import com.arachnid.core.LaunchStep
import com.arachnid.core.StepStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the rule that an APK build or a blocked launch attempt can never be
 * reported as playable compatibility.
 */
class CompatibilityGateTest {

    private fun attempt(outcome: LaunchOutcome, steps: List<LaunchStep> = emptyList()) = LaunchAttempt(
        id = "a",
        gameId = "the-amazing-spider-man-2012",
        timestampEpochMillis = 1,
        outcome = outcome,
        summary = "summary",
        steps = steps,
    )

    @Test
    fun blockedLaunchIsNeverPlayable() {
        val status = CompatibilityRules.statusFromAttempt(attempt(LaunchOutcome.BLOCKED))
        assertEquals(CompatibilityStatus.INCOMPATIBLE, status)
        assertFalse(
            CompatibilityRules.canTransition(
                status,
                CompatibilityStatus.PLAYABLE,
                listOf("process:started"),
            ),
        )
    }

    @Test
    fun executedLaunchOnlySupportsLaunchesLabel() {
        assertEquals(
            CompatibilityStatus.LAUNCHES,
            CompatibilityRules.statusFromAttempt(attempt(LaunchOutcome.EXECUTED)),
        )
    }

    @Test
    fun launchAttemptSerialisesRoundTrip() {
        val original = attempt(
            LaunchOutcome.BLOCKED,
            listOf(LaunchStep("CPU translation", StepStatus.FAILED, "no backend")),
        )
        val encoded = ArachnidJson.encodeToString(LaunchAttempt.serializer(), original)
        val decoded = ArachnidJson.decodeFromString(LaunchAttempt.serializer(), encoded)
        assertEquals(original, decoded)
        assertTrue(encoded.contains("CPU translation"))
    }
}
