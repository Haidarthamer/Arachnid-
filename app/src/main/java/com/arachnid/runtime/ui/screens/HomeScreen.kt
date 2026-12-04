package com.arachnid.runtime.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import com.arachnid.runtime.ui.components.MetricTile
import com.arachnid.runtime.ui.components.SectionCard
import com.arachnid.runtime.ui.components.StatusChip
import com.arachnid.runtime.ui.components.Tone
import com.arachnid.runtime.ui.theme.ArachnidCyan
import com.arachnid.runtime.ui.theme.ArachnidTextMuted
import com.arachnid.runtime.ui.theme.ArachnidViolet
import kotlin.math.roundToLong

@Composable
fun HomeScreen(
    controller: ArachnidController,
    onOpenLibrary: () -> Unit,
    onOpenGame: (String) -> Unit,
    onOpenRuntime: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val games by controller.games.collectAsStateWithLifecycle()
    val device by controller.device.collectAsStateWithLifecycle()
    val vulkan by controller.vulkan.collectAsStateWithLifecycle()
    val installed by controller.installed.collectAsStateWithLifecycle()
    val settings by controller.settings.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("PROJECT ARACHNID", style = MaterialTheme.typography.labelSmall, color = ArachnidViolet)
            Text("Windows game runtime", style = MaterialTheme.typography.headlineMedium)
            Text(
                "ARM64 Android host for Windows PC titles. Everything shown below is read from this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = ArachnidTextMuted,
            )
        }

        val health = controller.runtimeHealth()
        SectionCard(
            title = health.headline,
            subtitle = if (health.ready) "All probed requirements reported ready." else "Blocking items are listed below.",
        ) {
            StatusChip(
                text = if (health.ready) "READY" else "NOT READY",
                tone = if (health.ready) Tone.SUCCESS else Tone.WARNING,
            )
            health.details.forEach { detail ->
                KeyValueRow("Blocker", detail, tone = Tone.WARNING)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenRuntime) { Text("Runtime manager") }
                OutlinedButton(onClick = onOpenDiagnostics) { Text("Diagnostics") }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            MetricTile(
                label = "Games",
                value = games.size.toString(),
                caption = "imported entries",
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = "Components",
                value = installed.count { it.integrity.name == "VERIFIED" }.toString(),
                caption = "verified",
                modifier = Modifier.weight(1f),
            )
        }

        SectionCard(title = "Device") {
            KeyValueRow("SoC", device?.deviceSoc?.ifBlank { device?.cpu?.modelName ?: "—" } ?: "probing…")
            KeyValueRow("CPU cores", device?.let { "${it.onlineProcessors} online / ${it.configuredProcessors} configured" } ?: "—")
            KeyValueRow("Architecture", device?.nativeAbi ?: "—", mono = true)
            KeyValueRow("Pointer width", device?.let { "${it.pointerWidth}-bit" } ?: "—")
            KeyValueRow("Page size", device?.let { "${it.pageSizeBytes} bytes" } ?: "—")
            KeyValueRow(
                "Memory available",
                device?.let { formatBytes(it.availableMemoryBytes) + " of " + formatBytes(it.totalMemoryBytes) } ?: "—",
            )
            KeyValueRow("Android", device?.let { "${it.androidRelease} (API ${it.androidApiLevel})" } ?: "—")
        }

        SectionCard(title = "Graphics") {
            if (vulkan == null) {
                Text("Vulkan probe has not completed.", style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            } else if (!vulkan!!.vulkanAvailable) {
                StatusChip("VULKAN UNAVAILABLE", Tone.ERROR)
                Text(vulkan!!.errorDetail, style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            } else {
                val info = vulkan!!
                StatusChip("VULKAN ${info.deviceApiVersion}", Tone.SUCCESS)
                KeyValueRow("GPU", info.deviceName)
                KeyValueRow("Vendor", info.vendorName)
                KeyValueRow("Driver", info.driverVersion)
                KeyValueRow("Extensions", info.extensionCount.toString())
                KeyValueRow("D3D9 path", if (info.supportsD3D9Translation) "queue + swapchain present" else "requirements missing",
                    tone = if (info.supportsD3D9Translation) Tone.SUCCESS else Tone.ERROR)
            }
        }

        SectionCard(
            title = "Active profile",
            subtitle = "Defaults applied to newly imported games.",
        ) {
            KeyValueRow("Preset", settings.performancePreset.label)
            KeyValueRow("Resolution scale", "${settings.resolutionScalePercent}%")
            KeyValueRow("Frame target", if (settings.targetFps == 0) "unlimited" else "${settings.targetFps} FPS")
            KeyValueRow("VSync", if (settings.vsync) "on" else "off")
            KeyValueRow("Frame pacing", settings.framePacing.name.lowercase())
        }

        SectionCard(title = "Recently launched") {
            val recent = games.filter { it.lastLaunchEpochMillis != null }.sortedByDescending { it.lastLaunchEpochMillis }
            if (recent.isEmpty()) {
                Text("No launch attempts recorded yet.", style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            } else {
                recent.take(3).forEach { game ->
                    LoggingRow(game.title, game.lastLaunchSummary.ifBlank { "no summary" })
                    Row {
                        OutlinedButton(onClick = { onOpenGame(game.id) }) { Text("Open ${game.title}") }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onOpenLibrary) { Text("Import a game") }
            OutlinedButton(onClick = onOpenAbout) { Text("About") }
        }
    }
}

@Composable
private fun LoggingRow(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = ArachnidCyan)
    }
}

internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    val rounded = (value * 10).roundToLong() / 10.0
    return "$rounded ${units[index]}"
}
