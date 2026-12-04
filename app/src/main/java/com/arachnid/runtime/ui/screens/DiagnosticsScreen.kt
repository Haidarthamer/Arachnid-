package com.arachnid.runtime.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.ui.components.KeyValueRow
import com.arachnid.runtime.ui.components.SectionCard
import com.arachnid.runtime.ui.components.StatusChip
import com.arachnid.runtime.ui.components.Tone
import com.arachnid.runtime.ui.theme.ArachnidTextMuted
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DiagnosticsScreen(controller: ArachnidController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val device by controller.device.collectAsStateWithLifecycle()
    val vulkan by controller.vulkan.collectAsStateWithLifecycle()
    val exec by controller.execCapability.collectAsStateWithLifecycle()
    val refreshedAt by controller.diagnosticsRefreshedAt.collectAsStateWithLifecycle()
    val busy by controller.busyMessage.collectAsStateWithLifecycle()
    val attempts by controller.attempts.collectAsStateWithLifecycle()
    val logEntries = controller.logs.snapshot()
    val logText = logEntries.joinToString("\n") { it.format() }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(controller.logs.exportText().toByteArray())
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Diagnostics", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Every value is read from the device at the time shown. Nothing here is a placeholder.",
            style = MaterialTheme.typography.bodyMedium,
            color = ArachnidTextMuted,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { scope.launch { controller.refreshDiagnostics() } },
                enabled = busy == null,
            ) { Text(if (busy != null) busy ?: "" else "Refresh") }
            OutlinedButton(onClick = { exportLauncher.launch("arachnid-diagnostics.txt") }) { Text("Export logs") }
        }
        KeyValueRow(
            "Last refresh",
            refreshedAt?.let { SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it)) } ?: "never",
        )

        SectionCard(title = "Native library") {
            StatusChip(
                if (controller.nativeLoaded) "LOADED" else "LOAD FAILED",
                if (controller.nativeLoaded) Tone.SUCCESS else Tone.ERROR,
            )
            KeyValueRow("Version", controller.nativeVersion)
            if (!controller.nativeLoaded) {
                KeyValueRow("Failure", controller.nativeLoadFailure ?: "unknown", tone = Tone.ERROR)
            }
        }

        SectionCard(title = "Kernel and system") {
            KeyValueRow("Kernel", device?.kernelRelease ?: "—")
            KeyValueRow("Machine", device?.kernelMachine ?: "—")
            KeyValueRow("Android", device?.let { "${it.androidRelease} (API ${it.androidApiLevel})" } ?: "—")
            KeyValueRow("Security patch", device?.securityPatch ?: "—")
            KeyValueRow("Manufacturer", device?.deviceManufacturer ?: "—")
            KeyValueRow("Model", device?.deviceModel ?: "—")
            KeyValueRow("SoC", device?.deviceSoc ?: "—")
            KeyValueRow("Native ABI", device?.nativeAbi ?: "—", mono = true)
            KeyValueRow("Page size", device?.let { "${it.pageSizeBytes} bytes" } ?: "—")
        }

        SectionCard(title = "CPU") {
            KeyValueRow("Model", device?.cpu?.modelName ?: "—")
            KeyValueRow("Implementer", device?.cpu?.implementer ?: "—", mono = true)
            KeyValueRow("Part", device?.cpu?.partNumber ?: "—", mono = true)
            KeyValueRow("Processors", device?.let { "${it.onlineProcessors} online / ${it.configuredProcessors} configured" } ?: "—")
            KeyValueRow("Features", device?.cpu?.features?.take(24)?.joinToString(" ") ?: "—", mono = true)
        }

        SectionCard(title = "Memory") {
            KeyValueRow("Total", device?.let { formatBytes(it.totalMemoryBytes) } ?: "—")
            KeyValueRow("Available", device?.let { formatBytes(it.availableMemoryBytes) } ?: "—")
            KeyValueRow("Swap total", device?.let { formatBytes(it.memory.swapTotalKb * 1024) } ?: "—")
        }

        SectionCard(title = "Thermal") {
            val zones = device?.thermalZones ?: emptyList()
            if (zones.isEmpty()) {
                Text("No readable thermal zones on this device.", style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            } else {
                zones.sortedByDescending { it.celsius }.take(8).forEach { zone ->
                    KeyValueRow(zone.type, "%.1f °C".format(zone.celsius),
                        tone = if (zone.celsius > 70) Tone.WARNING else Tone.NEUTRAL)
                }
            }
        }

        SectionCard(title = "Vulkan") {
            if (vulkan == null) {
                Text("Probe pending.", style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            } else {
                val info = vulkan!!
                StatusChip(
                    if (info.vulkanAvailable) "AVAILABLE" else "UNAVAILABLE",
                    if (info.vulkanAvailable) Tone.SUCCESS else Tone.ERROR,
                )
                if (!info.vulkanAvailable) KeyValueRow("Reason", info.errorDetail)
                KeyValueRow("Device", info.deviceName)
                KeyValueRow("Vendor", info.vendorName)
                KeyValueRow("Device API", info.deviceApiVersion)
                KeyValueRow("Instance API", info.instanceApiVersion)
                KeyValueRow("Loader", info.loaderVersion)
                KeyValueRow("Driver", info.driverVersion)
                KeyValueRow("Driver info", info.driverInfo)
                KeyValueRow("Conformance", info.conformanceVersion)
                KeyValueRow("Extensions", info.extensionCount.toString())
                KeyValueRow("Swapchain", yesNo(info.hasSwapchain))
                KeyValueRow("Maintenance1", yesNo(info.hasMaintenance1))
                KeyValueRow("Memory budget", yesNo(info.hasMemoryBudget))
                KeyValueRow("Timeline semaphore", yesNo(info.hasTimelineSemaphore))
                KeyValueRow("Transform feedback", yesNo(info.hasTransformFeedback))
                KeyValueRow("Geometry shaders", yesNo(info.hasGeometryShader))
                KeyValueRow("Max 2D image", "${info.maxImageDimension2D}px")
                KeyValueRow("Device local memory", formatBytes(info.deviceLocalMemoryBytes))
            }
        }

        SectionCard(
            title = "Process execution",
            subtitle = "Android blocks execve() for files in app-writable storage; this probe records what actually happens.",
        ) {
            if (exec == null) {
                Text("Probe pending.", style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            } else {
                val capability = exec!!
                StatusChip(
                    if (capability.executed) "EXEC WORKS" else "EXEC BLOCKED",
                    if (capability.executed) Tone.SUCCESS else Tone.WARNING,
                )
                KeyValueRow("Probe file created", yesNo(capability.executableExists))
                KeyValueRow("Executable bit", yesNo(capability.executablePermission))
                KeyValueRow("Spawned", yesNo(capability.spawned))
                KeyValueRow("Ran to completion", yesNo(capability.executed))
                Text(capability.detail, style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            }
        }

        SectionCard(title = "Launch history") {
            if (attempts.isEmpty()) {
                Text("No launch attempts recorded.", style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            } else {
                attempts.take(5).forEach { attempt ->
                    KeyValueRow(
                        SimpleDateFormat("dd MMM HH:mm", Locale.US).format(Date(attempt.timestampEpochMillis)),
                        "${attempt.outcome.name}: ${attempt.summary}",
                        tone = if (attempt.outcome.name == "BLOCKED") Tone.WARNING else Tone.INFO,
                    )
                }
            }
        }

        SectionCard(title = "Log tail", subtitle = "${logEntries.size} entries in memory") {
            Text(
                logText.takeLast(4000),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = ArachnidTextMuted,
                modifier = Modifier.heightIn(max = 360.dp),
            )
        }
    }
}

private fun yesNo(value: Boolean): String = if (value) "yes" else "no"

