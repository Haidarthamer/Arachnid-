package com.arachnid.runtime.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arachnid.core.InstallStage
import com.arachnid.core.InstallationReport
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.ui.components.KeyValueRow
import com.arachnid.runtime.ui.components.SectionCard
import com.arachnid.runtime.ui.components.StatusChip
import com.arachnid.runtime.ui.components.Tone
import com.arachnid.runtime.ui.theme.ArachnidTextMuted

/**
 * Installation validation for the supported title.
 *
 * Every value shown here is produced by [com.arachnid.core.GameInstallValidator]
 * from the user's files or by the native PE inspector. Nothing on this screen is
 * a placeholder: when the runtime has not executed the game, the stage ladder
 * says so in the strongest terms the evidence allows.
 */
@Composable
fun ValidationScreen(controller: ArachnidController) {
    val context = LocalContext.current
    val definition by controller.gameDefinition.collectAsStateWithLifecycle()
    val definitionProblems by controller.definitionProblems.collectAsStateWithLifecycle()
    val report by controller.installation.collectAsStateWithLifecycle()
    val validating by controller.validating.collectAsStateWithLifecycle()
    val notes by controller.validationNotes.collectAsStateWithLifecycle()
    val status by controller.statusMessage.collectAsStateWithLifecycle()

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            controller.validateInstallation(uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val game = definition
        if (game == null) {
            SectionCard(title = "Game definition", subtitle = "Required before any folder can be validated") {
                if (definitionProblems.isEmpty()) {
                    Text("Loading the bundled game definition…", color = ArachnidTextMuted)
                } else {
                    definitionProblems.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
            return@Column
        }

        SectionCard(
            title = game.title,
            subtitle = "${game.developer} · ${game.publisher} · ${game.engine}",
        ) {
            KeyValueRow("Main executable", game.mainExecutable, mono = true)
            KeyValueRow("Launcher", game.launcherExecutable.ifBlank { "none recorded" }, mono = true)
            KeyValueRow("Expected architecture", game.expectedArchitecture.label)
            KeyValueRow("DRM", game.drm.label)
            KeyValueRow("Runtime components", game.runtimeComponents.joinToString(", ").ifBlank { "none recorded" }, mono = true)
            if (game.sources.isNotEmpty()) {
                Text(
                    "Facts in this definition cite: ${game.sources.size} source(s), listed in " +
                        "runtime/games/${game.gameId}.json",
                    color = ArachnidTextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        SectionCard(title = "Select the game folder", subtitle = "The folder that contains ${game.mainExecutable}") {
            Text(
                "Arachnid only reads the files you choose. Nothing is uploaded, copied or modified, and no game " +
                    "files are downloaded.",
                color = ArachnidTextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { folderPicker.launch(null) }, enabled = !validating) {
                    Text(if (report == null) "Choose game folder" else "Re-scan folder")
                }
                OutlinedButton(onClick = { controller.forgetInstallation() }, enabled = !validating && report != null) {
                    Text("Clear")
                }
            }
            if (validating) {
                Row(
                    modifier = Modifier.padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
                    Text("Scanning…", color = ArachnidTextMuted)
                }
            }
            if (status.isNotBlank()) {
                Text(status, color = ArachnidTextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }

        val current = report
        if (current == null) {
            SectionCard(title = "Status", subtitle = "Not scanned yet") {
                Text(
                    "No folder has been validated in this session. The compatibility status of this title is " +
                        "NOT_TESTED: it has never been executed by Arachnid.",
                    color = ArachnidTextMuted,
                )
            }
            return@Column
        }

        StageLadder(current)

        SectionCard(title = "Installation", subtitle = "${current.scannedFiles} files · ${formatInstallSize(current.totalBytes)}") {
            KeyValueRow("Main executable", current.mainExecutable.ifBlank { "not found" }, mono = true)
            KeyValueRow("Architecture", current.architectureFinding)
            KeyValueRow("Version", current.version.label, tone = if (current.version.identified) Tone.SUCCESS else Tone.NEUTRAL)
            Text(current.version.reason, color = ArachnidTextMuted, style = MaterialTheme.typography.bodySmall)
        }

        if (current.requiredMissing.isNotEmpty() || current.missingFiles.any { !it.required }) {
            SectionCard(title = "Missing files", subtitle = "${current.requiredMissing.size} required") {
                current.missingFiles.forEach { missing ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(missing.path, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${missing.role.label} · ${if (missing.required) "required" else "optional"} · ${missing.reason}",
                                color = ArachnidTextMuted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (missing.evidence.isNotBlank()) {
                                Text(
                                    if (missing.confirmed) "Source: ${missing.evidence}" else "Unconfirmed: ${missing.evidence}",
                                    color = ArachnidTextMuted,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        StatusChip(
                            text = if (missing.required) "MISSING" else "OPTIONAL",
                            tone = if (missing.required) Tone.ERROR else Tone.NEUTRAL,
                        )
                    }
                }
            }
        }

        if (current.foundFiles.isNotEmpty()) {
            SectionCard(title = "Detected files", subtitle = "${current.foundFiles.size} matched") {
                current.foundFiles.take(24).forEach { found ->
                    KeyValueRow(found.path, "${found.role.label} · ${formatInstallSize(found.sizeBytes)}", mono = true)
                }
                if (current.foundFiles.size > 24) {
                    Text(
                        "${current.foundFiles.size - 24} more matched files are not listed here.",
                        color = ArachnidTextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        SectionCard(title = "Runtime components", subtitle = "Required before a launch can be attempted") {
            if (current.runtime.isEmpty()) {
                Text("The definition lists no runtime components.", color = ArachnidTextMuted)
            } else {
                current.runtime.forEach { component ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(component.componentId, style = MaterialTheme.typography.bodyMedium)
                            Text(component.detail, color = ArachnidTextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        StatusChip(
                            text = if (component.verified) "VERIFIED" else "ABSENT",
                            tone = if (component.verified) Tone.SUCCESS else Tone.ERROR,
                        )
                    }
                }
            }
        }

        if (current.importFindings.isNotEmpty()) {
            SectionCard(title = "Graphics dependencies", subtitle = "Read from the executable's import table") {
                current.importFindings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }

        if (current.blocking.isNotEmpty()) {
            SectionCard(title = "Blocking", subtitle = "What prevents further progress") {
                current.blocking.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        }

        if (current.warnings.isNotEmpty()) {
            SectionCard(title = "Warnings", subtitle = "Known limitations of this installation or runtime") {
                current.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        }

        if (current.unsupportedFiles.isNotEmpty()) {
            SectionCard(title = "Unsupported content", subtitle = "${current.unsupportedFiles.size} item(s)") {
                current.unsupportedFiles.take(16).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        }

        if (current.unrecognisedExtensions.isNotEmpty()) {
            SectionCard(title = "Unrecognised file types", subtitle = "Preserved untouched") {
                current.unrecognisedExtensions.forEach { Text("${it.extension} × ${it.count}") }
            }
        }

        if (current.evidence.isNotEmpty() || notes.isNotEmpty()) {
            SectionCard(title = "Evidence", subtitle = "Why the app reached this conclusion") {
                current.evidence.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                notes.forEach { Text("• $it", color = ArachnidTextMuted, style = MaterialTheme.typography.bodySmall) }
            }
        }

        SectionCard(title = "What this does not prove", subtitle = "Read before drawing conclusions") {
            Text(
                "A validated installation is not a running game. Arachnid reports the title as working only after it " +
                    "has executed it and captured frames; that has never happened. The stage ladder above stops at " +
                    "the strongest step the evidence supports.",
                style = MaterialTheme.typography.bodySmall,
                color = ArachnidTextMuted,
            )
        }
    }
}

@Composable
private fun StageLadder(report: InstallationReport) {
    SectionCard(title = "Validation stage", subtitle = report.stage.description) {
        InstallStage.entries.forEach { stage ->
            val reached = report.stage.rank >= stage.rank
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "${stage.rank}. ${stage.label}",
                    color = if (reached) MaterialTheme.colorScheme.onSurface else ArachnidTextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                StatusChip(
                    text = if (stage == report.stage) "CURRENT" else if (reached) "REACHED" else "NOT REACHED",
                    tone = when {
                        stage == report.stage -> Tone.ACCENT
                        reached -> Tone.SUCCESS
                        else -> Tone.NEUTRAL
                    },
                )
            }
        }
    }
}

private fun formatInstallSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    val rounded = if (value >= 100 || index == 0) "${value.toInt()}" else String.format("%.1f", value)
    return "$rounded ${units[index]}"
}
