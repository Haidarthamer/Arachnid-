package com.arachnid.runtime.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arachnid.core.FramePacing
import com.arachnid.core.GameProfile
import com.arachnid.core.LaunchAttempt
import com.arachnid.core.PerformancePreset
import com.arachnid.core.ProfileValidator
import com.arachnid.core.StepStatus
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.ui.components.KeyValueRow
import com.arachnid.runtime.ui.components.SectionCard
import com.arachnid.runtime.ui.components.StatusChip
import com.arachnid.runtime.ui.components.Tone
import com.arachnid.runtime.ui.theme.ArachnidTextMuted
import kotlin.math.roundToInt

@Composable
fun GameDetailsScreen(
    controller: ArachnidController,
    gameId: String,
    onBack: () -> Unit,
) {
    val games by controller.games.collectAsStateWithLifecycle()
    val profiles by controller.profiles.collectAsStateWithLifecycle()
    val busy by controller.busyMessage.collectAsStateWithLifecycle()
    val game = games.firstOrNull { it.id == gameId }
    var profile by remember(gameId) { mutableStateOf(profiles[gameId] ?: GameProfile(gameId = gameId)) }
    var attempt by remember(gameId) { mutableStateOf<LaunchAttempt?>(controller.lastAttemptFor(gameId)) }
    var showAttempt by remember { mutableStateOf(false) }

    if (game == null) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("This entry is no longer in the library.", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = onBack) { Text("Back") }
        }
        return
    }

    val validation = ProfileValidator.validate(profile)
    val inspection = game.inspection

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(game.title, style = MaterialTheme.typography.headlineMedium)
            StatusChip(game.compatibility.label, toneFor(game.compatibility))
        }

        SectionCard(title = "Executable") {
            KeyValueRow("File", game.executableName)
            KeyValueRow("Architecture", "${game.architecture} (${game.peFormat})")
            KeyValueRow("Subsystem", game.subsystemName)
            KeyValueRow("Sections", inspection?.numberOfSections?.toString() ?: "—")
            KeyValueRow("Image base", inspection?.imageBaseHex ?: "—", mono = true)
            KeyValueRow("Build stamp", inspection?.buildTimestampUtc ?: "not recorded")
            KeyValueRow("Size", formatBytes(game.fileSizeBytes))
            KeyValueRow("SHA-256", game.sha256.ifBlank { "not computed (file too large or unreadable)" }, mono = true)
            KeyValueRow(
                "Checksum",
                when {
                    inspection == null -> "—"
                    !inspection.checksumPresent -> "not stored in the image"
                    inspection.checksumMatches -> "matches computed value"
                    else -> "does not match computed value"
                },
                tone = if (inspection?.checksumPresent == true && inspection.checksumMatches.not()) Tone.WARNING else Tone.NEUTRAL,
            )
            if (inspection != null && inspection.warnings.isNotEmpty()) {
                inspection.warnings.forEach { warning -> KeyValueRow("Warning", warning, tone = Tone.WARNING) }
            }
        }

        SectionCard(
            title = "Imported libraries",
            subtitle = "Read from the PE import directory. Delay-loaded imports are marked.",
        ) {
            if (game.importedLibraries.isEmpty()) {
                Text("No import table entries were readable.", style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            } else {
                inspection?.importedLibraries?.forEach { library ->
                    KeyValueRow(
                        library.module,
                        "${library.functionCount} function(s)" + if (library.delayLoaded) " · delay-loaded" else "",
                        mono = true,
                    )
                } ?: game.importedLibraries.forEach { KeyValueRow(it, "imported", mono = true) }
            }
        }

        SectionCard(title = "Runtime configuration") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PerformancePreset.entries.forEach { preset ->
                    OutlinedButton(onClick = {
                        profile = ProfileValidator.applyPreset(preset).copy(gameId = gameId,
                            launchArguments = profile.launchArguments,
                            environment = profile.environment)
                        controller.saveProfile(profile)
                    }) {
                        Text(preset.label)
                    }
                }
            }
            KeyValueRow("Preset", profile.preset.label)
            Text(
                "Resolution scale: ${profile.resolutionScalePercent}%",
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = profile.resolutionScalePercent.toFloat(),
                onValueChange = { profile = profile.copy(resolutionScalePercent = it.roundToInt()) },
                onValueChangeFinished = { controller.saveProfile(profile) },
                valueRange = ProfileValidator.MIN_RESOLUTION_SCALE.toFloat()..ProfileValidator.MAX_RESOLUTION_SCALE.toFloat(),
                steps = 14,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProfileValidator.ALLOWED_FRAME_TARGETS.forEach { target ->
                    OutlinedButton(onClick = {
                        profile = profile.copy(targetFps = target)
                        controller.saveProfile(profile)
                    }) {
                        Text(if (target == 0) "∞" else target.toString())
                    }
                }
            }
            KeyValueRow("Frame target", if (profile.targetFps == 0) "unlimited" else "${profile.targetFps} FPS")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("VSync", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = profile.vsync, onCheckedChange = {
                    profile = profile.copy(vsync = it)
                    controller.saveProfile(profile)
                })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Strict frame pacing", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = profile.framePacing == FramePacing.STRICT, onCheckedChange = {
                    profile = profile.copy(framePacing = if (it) FramePacing.STRICT else FramePacing.BALANCED)
                    controller.saveProfile(profile)
                })
            }
            OutlinedTextField(
                value = profile.launchArguments.joinToString(" "),
                onValueChange = {
                    profile = profile.copy(launchArguments = it.split(' ').filter(String::isNotBlank))
                    controller.saveProfile(profile)
                },
                label = { Text("Launch arguments") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            if (!validation.valid) {
                validation.problems.forEach { KeyValueRow("Invalid", it, tone = Tone.ERROR) }
            }
            Text(
                "These values are stored per game. They are applied when a runtime backend is installed; until then the " +
                    "launch planner reports that no backend exists rather than pretending the settings are in use.",
                style = MaterialTheme.typography.bodyMedium,
                color = ArachnidTextMuted,
            )
        }

        Button(
            onClick = {
                controller.launch(gameId) { result ->
                    attempt = result
                    showAttempt = true
                }
            },
            enabled = busy == null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (busy != null) busy ?: "Working" else "Attempt launch")
        }

        if (attempt != null) {
            SectionCard(title = "Last launch attempt", subtitle = attempt!!.summary) {
                attempt!!.steps.forEach { step ->
                    KeyValueRow(
                        step.name,
                        step.detail,
                        tone = when (step.status) {
                            StepStatus.PASSED -> Tone.SUCCESS
                            StepStatus.FAILED -> Tone.ERROR
                            StepStatus.SKIPPED -> Tone.NEUTRAL
                        },
                    )
                }
            }
        }

        SectionCard(title = "Compatibility") {
            KeyValueRow("Status", game.compatibility.label)
            Text(
                game.compatibility.description,
                style = MaterialTheme.typography.bodyMedium,
                color = ArachnidTextMuted,
            )
            if (game.notes.isNotBlank()) KeyValueRow("Notes", game.notes)
        }

        OutlinedButton(onClick = {
            controller.removeGame(gameId)
            onBack()
        }) { Text("Remove from library") }
    }

    if (showAttempt && attempt != null) {
        AlertDialog(
            onDismissRequest = { showAttempt = false },
            title = { Text(attempt!!.summary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    attempt!!.steps.forEach { step ->
                        Text(
                            "${step.status.name}: ${step.name}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (step.status == StepStatus.FAILED) Tone.ERROR.let { MaterialTheme.colorScheme.error }
                            else ArachnidTextMuted,
                        )
                        Text(step.detail, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAttempt = false }) { Text("Close") } },
        )
    }
}
