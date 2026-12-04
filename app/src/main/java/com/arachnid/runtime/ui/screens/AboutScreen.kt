package com.arachnid.runtime.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.arachnid.runtime.BuildConfig
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.ui.components.KeyValueRow
import com.arachnid.runtime.ui.components.SectionCard
import com.arachnid.runtime.ui.components.StatusChip
import com.arachnid.runtime.ui.components.Tone
import com.arachnid.runtime.ui.theme.ArachnidTextMuted

@Composable
fun AboutScreen(controller: ArachnidController) {
    val context = LocalContext.current
    val limitations = remember {
        runCatching {
            context.assets.open("KNOWN_LIMITATIONS.md").bufferedReader().use { it.readText() }
        }.getOrDefault("KNOWN_LIMITATIONS.md is missing from this build.")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("About Arachnid", style = MaterialTheme.typography.headlineMedium)

        SectionCard(title = "Build") {
            KeyValueRow("Application", "Project Arachnid")
            KeyValueRow("Package", BuildConfig.APPLICATION_ID)
            KeyValueRow("Version", BuildConfig.VERSION_NAME)
            KeyValueRow("Build number", BuildConfig.VERSION_CODE.toString())
            KeyValueRow("Build label", BuildConfig.ARACHNID_BUILD)
            KeyValueRow("Native core", controller.nativeVersion)
            KeyValueRow("Architecture", System.getProperty("os.arch") ?: "unknown", mono = true)
            StatusChip(
                if (controller.nativeLoaded) "NATIVE CORE LOADED" else "NATIVE CORE MISSING",
                if (controller.nativeLoaded) Tone.SUCCESS else Tone.ERROR,
            )
        }

        SectionCard(
            title = "What this build does",
            subtitle = "Stated plainly, because a built APK is not a working game runtime.",
        ) {
            KeyValueRow("Device and GPU probing", "implemented")
            KeyValueRow("Vulkan capability reporting", "implemented")
            KeyValueRow("Windows PE inspection", "implemented")
            KeyValueRow("Safe archive extraction", "implemented")
            KeyValueRow("Runtime manifest + integrity", "implemented")
            KeyValueRow("Native process execution", "implemented and probed")
            KeyValueRow("Wine / WoW64 integration", "not bundled")
            KeyValueRow("x86 CPU translation", "not bundled")
            KeyValueRow("DXVK / D3D9 translation", "not bundled")
            KeyValueRow("Game launch", "blocked until the components above exist")
        }

        SectionCard(title = "Known limitations") {
            Text(
                limitations,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = ArachnidTextMuted,
                modifier = Modifier.heightIn(max = 320.dp),
            )
        }

        SectionCard(
            title = "Third-party licences",
            subtitle = "The complete inventory, including attribution text, is in THIRD-PARTY-LICENSES.md.",
        ) {
            BundledLicenses.entries.forEach { entry ->
                KeyValueRow(entry.name, entry.licence)
            }
            Text(
                "No Wine, Box64, FEX, DXVK, Mesa, or console-emulator source code is included in this repository.",
                style = MaterialTheme.typography.bodyMedium,
                color = ArachnidTextMuted,
            )
        }
    }
}


/** Dependencies that are actually compiled into this build. */
object BundledLicenses {
    data class Entry(val name: String, val licence: String)

    val entries: List<Entry> = listOf(
        Entry("Project Arachnid (this repository)", "MIT"),
        Entry("AndroidX Core, Activity, Lifecycle, Compose", "Apache-2.0"),
        Entry("Jetpack Compose Material 3", "Apache-2.0"),
        Entry("Kotlin standard library and kotlinx.coroutines", "Apache-2.0"),
        Entry("kotlinx.serialization", "Apache-2.0"),
        Entry("AndroidX DocumentFile", "Apache-2.0"),
        Entry("JUnit 5 (test only)", "Eclipse Public License 2.0"),
        Entry("JUnit 4 (test only)", "Eclipse Public License 1.0"),
    )
}
