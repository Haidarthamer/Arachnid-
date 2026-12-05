package com.arachnid.runtime.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arachnid.core.InstallAction
import com.arachnid.core.IntegrityState
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.ui.components.KeyValueRow
import com.arachnid.core.ArtifactKind
import com.arachnid.core.ComponentReadiness
import com.arachnid.core.DownloadDecision
import com.arachnid.core.InstallPhase
import com.arachnid.runtime.ui.components.SectionCard
import com.arachnid.runtime.ui.components.StatusChip
import com.arachnid.runtime.ui.components.Tone
import com.arachnid.runtime.ui.theme.ArachnidOutline
import com.arachnid.runtime.ui.theme.ArachnidSurface
import com.arachnid.runtime.ui.theme.ArachnidTextMuted

@Composable
fun RuntimeScreen(controller: ArachnidController) {
    val catalog by controller.catalog.collectAsStateWithLifecycle()
    val installed by controller.installed.collectAsStateWithLifecycle()
    val problems by controller.catalogProblems.collectAsStateWithLifecycle()
    val busy by controller.busyMessage.collectAsStateWithLifecycle()
    val acquisitions by controller.acquisitions.collectAsStateWithLifecycle()
    val status by controller.statusMessage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingComponent by remember { mutableStateOf<String?>(null) }

    val packagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val componentId = pendingComponent
        pendingComponent = null
        if (uri != null && componentId != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            controller.installPackage(uri, componentId)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Runtime manager", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Components are described by the bundled manifest. Arachnid installs a component only when the manifest " +
                "records a SHA-256 digest that the package matches, and it verifies every file afterwards.",
            style = MaterialTheme.typography.bodyMedium,
            color = ArachnidTextMuted,
        )

        val readiness = controller.stackReadiness()
        SectionCard(
            title = "Runtime stack",
            subtitle = if (readiness.ready) {
                "Every component the chosen approach needs is installed and verified."
            } else {
                "The stack cannot start a game yet: ${readiness.blockers.size} component(s) are not verified."
            },
        ) {
            readiness.components.forEach { report ->
                KeyValueRow(
                    report.displayName,
                    report.readiness.label,
                    tone = when (report.readiness) {
                        ComponentReadiness.VERIFIED -> Tone.SUCCESS
                        ComponentReadiness.ACQUIRABLE, ComponentReadiness.INSTALLED_UNVERIFIED -> Tone.WARNING
                        else -> Tone.ERROR
                    },
                )
                Text(
                    report.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = ArachnidTextMuted,
                )
            }
            Text(
                "A downloaded component is not a working stack. Readiness is computed per component from the " +
                    "installed digest and self-test, and it stays false until every required piece is verified.",
                style = MaterialTheme.typography.labelSmall,
                color = ArachnidTextMuted,
            )
        }

        if (problems.isNotEmpty()) {
            SectionCard(title = "Manifest problems", subtitle = "These block parts of the runtime manager.") {
                problems.forEach { KeyValueRow("Problem", it, tone = Tone.ERROR) }
            }
        }

        if (status.isNotBlank()) {
            SectionCard(title = "Last action") {
                Text(status, style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            }
        }

        catalog.components.forEach { component ->
            val installedState = installed.firstOrNull { it.id == component.id }
            val plan = controller.planFor(component)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ArachnidSurface, RoundedCornerShape(18.dp))
                    .border(1.dp, ArachnidOutline, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(component.displayName, style = MaterialTheme.typography.titleMedium)
                    StatusChip(
                        text = installedState?.integrity?.name ?: IntegrityState.ABSENT.name,
                        tone = when (installedState?.integrity) {
                            IntegrityState.VERIFIED -> Tone.SUCCESS
                            IntegrityState.UNVERIFIED -> Tone.WARNING
                            IntegrityState.FAILED -> Tone.ERROR
                            else -> Tone.NEUTRAL
                        },
                    )
                }
                KeyValueRow("Kind", component.kind.name.lowercase().replace('_', ' '))
                KeyValueRow("Manifest version", component.version)
                KeyValueRow("Installed version", installedState?.version ?: "not installed")
                KeyValueRow("Architecture", component.architecture)
                KeyValueRow("License", component.license)
                KeyValueRow("Action", plan.action.name.lowercase())
                if (plan.blockingReason.isNotBlank()) {
                    KeyValueRow("Reason", plan.blockingReason, tone = Tone.WARNING)
                }
                val acquisition = component.acquisition
                if (acquisition != null) {
                    KeyValueRow("Upstream", "${acquisition.project} ${acquisition.releaseTag}".trim())
                    KeyValueRow("Artifact", acquisition.artifactName.ifBlank { "none published" })
                    KeyValueRow("Digest source", acquisition.digestSource)
                    KeyValueRow(
                        "Artifact kind",
                        when (acquisition.artifactKind) {
                            ArtifactKind.RELEASE_BINARY -> "Release binary"
                            ArtifactKind.SOURCE_ARCHIVE -> "Source archive (not installable)"
                            ArtifactKind.NONE -> "Nothing published"
                        },
                        tone = if (acquisition.artifactKind == ArtifactKind.RELEASE_BINARY) Tone.SUCCESS else Tone.WARNING,
                    )
                    if (acquisition.verifiedSha256.isNotBlank()) {
                        KeyValueRow("Measured digest", acquisition.verifiedSha256.take(16) + "…")
                        KeyValueRow("Measured size", formatBytes(acquisition.verifiedBytes))
                        KeyValueRow(
                            "Measured by",
                            acquisition.verifiedBy.ifBlank { "not recorded" } +
                                if (acquisition.verificationRun.isNotBlank()) " (run ${acquisition.verificationRun})" else "",
                        )
                        KeyValueRow("Audit result", acquisition.auditStatus.ifBlank { "not recorded" })
                    } else {
                        KeyValueRow("Measured digest", "never downloaded, so never measured", tone = Tone.WARNING)
                    }
                    if (acquisition.licenseFiles.isNotEmpty()) {
                        KeyValueRow("Licence file", acquisition.licenseFiles.first())
                    }
                    KeyValueRow("Android ARM64", acquisition.androidArm64.ifBlank { "not stated" })
                    KeyValueRow("Obtainable", acquisition.acquisitionStatus.label)
                }
                val decision = controller.decisionFor(component)
                val record = acquisitions[component.id]
                if (record != null) {
                    KeyValueRow(
                        "Acquisition",
                        record.phase.label,
                        tone = when (record.phase) {
                            InstallPhase.COMMITTED -> Tone.SUCCESS
                            InstallPhase.DIGEST_REJECTED, InstallPhase.SELF_TEST_FAILED, InstallPhase.ROLLED_BACK -> Tone.ERROR
                            else -> Tone.WARNING
                        },
                    )
                    if (record.detail.isNotBlank()) {
                        KeyValueRow("Acquisition detail", record.detail.take(240))
                    }
                    if (record.observedBytes > 0) {
                        KeyValueRow("Downloaded", formatBytes(record.observedBytes))
                    }
                }
                when (decision) {
                    is DownloadDecision.Allowed -> {
                        OutlinedButton(
                            onClick = { controller.acquireComponent(component.id) },
                            enabled = busy == null,
                        ) {
                            Text("Download and verify")
                        }
                        Text(
                            "This fetches ${decision.artifactName} from ${com.arachnid.core.AcquisitionPolicy.hostOf(decision.url)}, " +
                                "checks its SHA-256 against the manifest, extracts it, and only marks it verified if " +
                                "the extracted files pass the self-test.",
                            style = MaterialTheme.typography.labelSmall,
                            color = ArachnidTextMuted,
                        )
                    }

                    is DownloadDecision.Refused -> Text(
                        decision.reason,
                        style = MaterialTheme.typography.labelSmall,
                        color = ArachnidTextMuted,
                    )
                }
                if (installedState != null) {
                    KeyValueRow("Integrity detail", installedState.detail)
                    KeyValueRow("Installed size", formatBytes(installedState.sizeBytes))
                }
                Text(component.description, style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
                if (component.limitations.isNotEmpty()) {
                    component.limitations.forEach { KeyValueRow("Limit", it, tone = Tone.WARNING) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { pendingComponent = component.id; packagePicker.launch(arrayOf("*/*")) },
                        enabled = busy == null,
                    ) { Text("Install package…") }
                    if (installedState != null) {
                        OutlinedButton(onClick = { controller.verifyComponent(component.id) }, enabled = busy == null) {
                            Text("Verify")
                        }
                        OutlinedButton(onClick = { controller.removeComponent(component.id) }, enabled = busy == null) {
                            Text("Remove")
                        }
                    }
                }
                if (plan.action == InstallAction.BLOCKED || component.downloadUrl == null) {
                    Text(
                        "No downloadable artifact is recorded, so there is nothing to fetch. Supply a package file " +
                            "you obtained yourself; Arachnid computes its digest and only installs it when the " +
                            "manifest value matches.",
                        style = MaterialTheme.typography.labelSmall,
                        color = ArachnidTextMuted,
                    )
                }
            }
        }

        SectionCard(
            title = "Installation plan",
            subtitle = "Computed from the manifest and what is on disk right now.",
        ) {
            controller.planSummary().forEach { (id, action) -> KeyValueRow(id, action.name.lowercase()) }
        }
    }
}
