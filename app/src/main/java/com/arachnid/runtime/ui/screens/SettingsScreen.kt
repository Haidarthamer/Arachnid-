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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arachnid.core.FramePacing
import com.arachnid.core.LoggingLevel
import com.arachnid.core.PerformancePreset
import com.arachnid.core.ProfileValidator
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.ui.components.KeyValueRow
import com.arachnid.runtime.ui.components.SectionCard
import com.arachnid.runtime.ui.components.StatusChip
import com.arachnid.runtime.ui.components.Tone
import com.arachnid.runtime.ui.theme.ArachnidTextMuted
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(controller: ArachnidController, onOpenAbout: () -> Unit) {
    val settings by controller.settings.collectAsStateWithLifecycle()
    val installed by controller.installed.collectAsStateWithLifecycle()
    val hasGraphicsBackend = installed.any { it.id.startsWith("dxvk") && it.integrity.name == "VERIFIED" }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Only settings that change runtime behaviour are listed. Where a setting needs a component that is not " +
                "installed, the row says so instead of pretending to work.",
            style = MaterialTheme.typography.bodyMedium,
            color = ArachnidTextMuted,
        )

        SectionCard(title = "Performance preset") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PerformancePreset.entries.forEach { preset ->
                    OutlinedButton(onClick = {
                        val profile = ProfileValidator.applyPreset(preset)
                        controller.updateSettings {
                            it.copy(
                                performancePreset = preset,
                                resolutionScalePercent = profile.resolutionScalePercent,
                                targetFps = profile.targetFps,
                                framePacing = profile.framePacing,
                                vsync = profile.vsync,
                            )
                        }
                    }) { Text(preset.label) }
                }
            }
            Text(
                settings.performancePreset.description,
                style = MaterialTheme.typography.bodyMedium,
                color = ArachnidTextMuted,
            )
        }

        SectionCard(title = "Rendering") {
            KeyValueRow("Graphics backend", "Vulkan (system driver)")
            StatusChip(
                if (hasGraphicsBackend) "DXVK VERIFIED" else "DXVK NOT INSTALLED",
                if (hasGraphicsBackend) Tone.SUCCESS else Tone.WARNING,
            )
            Text(
                "Resolution scale: ${settings.resolutionScalePercent}%",
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = settings.resolutionScalePercent.toFloat(),
                onValueChange = { value ->
                    controller.updateSettings { it.copy(resolutionScalePercent = value.roundToInt()) }
                },
                valueRange = ProfileValidator.MIN_RESOLUTION_SCALE.toFloat()..ProfileValidator.MAX_RESOLUTION_SCALE.toFloat(),
                steps = 14,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("VSync", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = settings.vsync, onCheckedChange = { value ->
                    controller.updateSettings { it.copy(vsync = value) }
                })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Strict frame pacing", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = settings.framePacing == FramePacing.STRICT,
                    onCheckedChange = { value ->
                        controller.updateSettings {
                            it.copy(framePacing = if (value) FramePacing.STRICT else FramePacing.BALANCED)
                        }
                    },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Shader cache", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = settings.shaderCacheEnabled, onCheckedChange = { value ->
                    controller.updateSettings { it.copy(shaderCacheEnabled = value) }
                })
            }
            Text(
                "The shader cache is kept under app storage and passed to the runtime when it exists. Without a " +
                    "graphics translation component it has no effect.",
                style = MaterialTheme.typography.labelSmall,
                color = ArachnidTextMuted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProfileValidator.ALLOWED_FRAME_TARGETS.forEach { target ->
                    OutlinedButton(onClick = { controller.updateSettings { it.copy(targetFps = target) } }) {
                        Text(if (target == 0) "∞" else target.toString())
                    }
                }
            }
            KeyValueRow("Frame target", if (settings.targetFps == 0) "unlimited" else "${settings.targetFps} FPS")
        }

        SectionCard(title = "Audio and input") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Game audio", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = settings.audioEnabled, onCheckedChange = { value ->
                    controller.updateSettings { it.copy(audioEnabled = value) }
                })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Touch control overlay", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = settings.touchControlsEnabled, onCheckedChange = { value ->
                    controller.updateSettings { it.copy(touchControlsEnabled = value) }
                })
            }
            Text(
                "Audio and touch overlay are consumed by the runtime launcher. They are stored now and take effect " +
                    "when a runtime backend is installed; no audio or input path exists without one.",
                style = MaterialTheme.typography.labelSmall,
                color = ArachnidTextMuted,
            )
        }

        SectionCard(title = "Logging") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LoggingLevel.entries.forEach { level ->
                    OutlinedButton(onClick = {
                        controller.updateSettings { it.copy(loggingLevel = level) }
                        controller.logLevel(level)
                    }) { Text(level.name.lowercase()) }
                }
            }
            KeyValueRow("Current level", settings.loggingLevel.name.lowercase())
        }

        SectionCard(title = "Storage") {
            val device = controller.device.collectAsStateWithLifecycle().value
            KeyValueRow("Internal free", device?.let { formatBytes(it.storage.internalFreeBytes) } ?: "—")
            KeyValueRow("External free", device?.let { formatBytes(it.storage.externalFreeBytes) } ?: "—")
            Text(
                "Runtime components are stored in app-private storage. Game files stay where they are; Arachnid holds " +
                    "a reference to the document you selected.",
                style = MaterialTheme.typography.labelSmall,
                color = ArachnidTextMuted,
            )
        }

        Button(onClick = onOpenAbout, modifier = Modifier.fillMaxWidth()) { Text("About Arachnid") }
    }
}
