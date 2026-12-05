package com.arachnid.runtime.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arachnid.core.CompatibilityStatus
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.data.ScannedExecutable
import com.arachnid.runtime.ui.components.EmptyState
import com.arachnid.runtime.ui.components.KeyValueRow
import com.arachnid.runtime.ui.components.SectionCard
import com.arachnid.runtime.ui.components.StatusChip
import com.arachnid.runtime.ui.components.Tone
import com.arachnid.runtime.ui.theme.ArachnidOutline
import com.arachnid.runtime.ui.theme.ArachnidSurface
import com.arachnid.runtime.ui.theme.ArachnidTextMuted

@Composable
fun LibraryScreen(
    controller: ArachnidController,
    onOpenGame: (String) -> Unit,
    onValidateInstallation: () -> Unit = {},
) {
    val context = LocalContext.current
    val games by controller.games.collectAsStateWithLifecycle()
    val status by controller.statusMessage.collectAsStateWithLifecycle()
    var candidates by remember { mutableStateOf<List<ScannedExecutable>>(emptyList()) }
    var scanTreeUri by remember { mutableStateOf<String>("") }

    val singleFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            controller.importExecutable(uri) { }
        }
    }

    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            scanTreeUri = uri.toString()
            controller.scanDirectory(uri) { scanned, _ -> candidates = scanned }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Game library", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Import a Windows game you already own. Arachnid reads the executable, records its real PE metadata " +
                "and never modifies the original files.",
            style = MaterialTheme.typography.bodyMedium,
            color = ArachnidTextMuted,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { singleFilePicker.launch(arrayOf("*/*")) }) { Text("Import executable") }
            OutlinedButton(onClick = { treePicker.launch(null) }) { Text("Scan a folder") }
        }

        SectionCard(
            title = "Installation validation",
            subtitle = "The Amazing Spider-Man (2012) — required files, architecture, runtime",
        ) {
            Text(
                "Point Arachnid at the folder you installed the game into. It inventories the files, checks the " +
                    "ones the title requires, inspects the executable and reports exactly which stage the " +
                    "installation has reached.",
                style = MaterialTheme.typography.bodySmall,
                color = ArachnidTextMuted,
            )
            OutlinedButton(
                onClick = onValidateInstallation,
                modifier = Modifier.padding(top = 10.dp),
            ) {
                Text("Validate game folder")
            }
        }

        if (status.isNotBlank()) {
            SectionCard(title = "Last import") {
                Text(status, style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            }
        }

        if (games.isEmpty()) {
            EmptyState(
                title = "No games imported",
                body = "Use “Import executable” to select a Windows .exe, or “Scan a folder” to inspect a full game " +
                    "installation. Only executables are read; data files stay untouched.",
            )
        } else {
            games.forEach { game ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clipCard()
                        .clickable { onOpenGame(game.id) }
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(game.title, style = MaterialTheme.typography.titleMedium)
                        StatusChip(game.compatibility.label, toneFor(game.compatibility))
                    }
                    KeyValueRow("Executable", game.executableName)
                    KeyValueRow("Architecture", "${game.architecture} · ${game.peFormat}")
                    KeyValueRow("Size", formatBytes(game.fileSizeBytes))
                    KeyValueRow("Last launch", game.lastLaunchSummary.ifBlank { "never launched" })
                }
            }
        }
    }

    if (candidates.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { candidates = emptyList() },
            title = { Text("Executables found") },
            text = {
                Column {
                    Text(
                        "Add an entry to the library. Each file is inspected, not executed.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ArachnidTextMuted,
                    )
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(candidates) { candidate ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(candidate.displayName, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${candidate.inspection?.architecture?.label ?: "?"} · " +
                                            formatBytes(candidate.sizeBytes),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ArachnidTextMuted,
                                    )
                                }
                                TextButton(onClick = {
                                    controller.addScannedExecutable(candidate, scanTreeUri)
                                    candidates = candidates - candidate
                                }) { Text("Add") }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { candidates = emptyList() }) { Text("Done") }
            },
        )
    }
}

private fun Modifier.clipCard(): Modifier = this
    .background(ArachnidSurface, RoundedCornerShape(18.dp))
    .border(1.dp, ArachnidOutline, RoundedCornerShape(18.dp))

internal fun toneFor(status: CompatibilityStatus): Tone = when (status) {
    CompatibilityStatus.PLAYABLE -> Tone.SUCCESS
    CompatibilityStatus.PLAYABLE_WITH_ISSUES, CompatibilityStatus.IN_GAME, CompatibilityStatus.MAIN_MENU -> Tone.INFO
    CompatibilityStatus.LAUNCHES -> Tone.ACCENT
    CompatibilityStatus.INCOMPATIBLE -> Tone.ERROR
    CompatibilityStatus.NOT_TESTED -> Tone.NEUTRAL
}
