package com.arachnid.runtime.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.ui.components.KeyValueRow
import com.arachnid.runtime.ui.components.SectionCard
import com.arachnid.runtime.ui.components.Tone
import com.arachnid.runtime.ui.theme.ArachnidTextMuted

/**
 * Container setup: import a user-supplied rootfs, initialise the layout, and see
 * exactly what is present. Nothing here claims a runtime works; the preflight
 * list is computed from files that exist on disk.
 */
@Composable
fun ContainerScreen(controller: ArachnidController) {
    val container by controller.container.collectAsStateWithLifecycle()
    val busy by controller.busyMessage.collectAsStateWithLifecycle()
    val status by controller.statusMessage.collectAsStateWithLifecycle()
    val layout = controller.containerLayout()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) controller.importRootfs(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Container", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Arachnid does not redistribute a Linux userland. Import a rootfs archive you built or obtained " +
                "yourself (tar.gz, containing usr/local/bin/box64 and a wine loader); Arachnid verifies and " +
                "extracts it, then reports what is actually there.",
            style = MaterialTheme.typography.bodyMedium,
            color = ArachnidTextMuted,
        )

        SectionCard(title = "Root filesystem") {
            KeyValueRow(
                "Status",
                if (container.rootfsInstalled) "Imported" else "Not imported",
                tone = if (container.rootfsInstalled) Tone.SUCCESS else Tone.WARNING,
            )
            if (container.rootfsInstalled) {
                KeyValueRow("Files", container.rootfsFileCount.toString())
                KeyValueRow("Archive digest", container.rootfsDigest.take(16) + "…")
                KeyValueRow("Archive bytes", formatBytes(container.rootfsBytes))
            }
            OutlinedButton(
                onClick = { picker.launch(arrayOf("application/gzip", "application/x-tar", "*/*")) },
                enabled = busy == null,
            ) {
                Text(if (container.rootfsInstalled) "Replace rootfs archive…" else "Import rootfs archive…")
            }
        }

        SectionCard(title = "Runtime components") {
            KeyValueRow(
                "box64",
                if (container.box64Present) "present in rootfs" else "missing",
                tone = if (container.box64Present) Tone.SUCCESS else Tone.ERROR,
            )
            KeyValueRow(
                "wine",
                if (container.winePresent) "present in rootfs" else "missing",
                tone = if (container.winePresent) Tone.SUCCESS else Tone.ERROR,
            )
            OutlinedButton(onClick = { controller.initializeContainer() }, enabled = busy == null) {
                Text(if (container.initialized) "Re-check container" else "Initialise container")
            }
        }

        SectionCard(title = "Launch preflight") {
            if (container.lastPreflight.isEmpty()) {
                KeyValueRow(
                    "Result",
                    if (container.initialized) "No missing components recorded" else "Not evaluated yet",
                    tone = if (container.initialized) Tone.SUCCESS else Tone.WARNING,
                )
            } else {
                container.lastPreflight.forEach { problem -> KeyValueRow("Blocked", problem, tone = Tone.ERROR) }
            }
            Text(
                "A clear preflight means the files exist. It does not mean a Windows program runs: that requires " +
                    "the PE to execute, which this build does not claim.",
                style = MaterialTheme.typography.labelSmall,
                color = ArachnidTextMuted,
            )
        }

        SectionCard(title = "Paths") {
            layout.forEach { (name, path) -> KeyValueRow(name, path) }
        }

        if (status.isNotBlank()) {
            SectionCard(title = "Last action") {
                Text(status, style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            }
        }
    }
}
