package com.arachnid.core

import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * Runtime component acquisition.
 *
 * Two rules drive this file, and both are enforced in code rather than in prose:
 *
 * 1. A component is only downloadable if a trusted channel published a SHA-256
 *    for the exact artifact. There is no "trust on first use" and no null digest
 *    that quietly becomes a pass.
 * 2. A finished download is **not** a verified component. `InstallPhase` keeps
 *    `DOWNLOADED` and `COMMITTED` apart, and `InstallTransaction.integrity`
 *    refuses to report `VERIFIED` until the artifact matched its digest *and*
 *    the extracted files passed a self-test.
 */

@Serializable
enum class AcquisitionStatus(val label: String) {
    AVAILABLE("Official artifact and digest published"),
    SOURCE_BUILD_REQUIRED("No official binary for this platform; must be built from source"),
    NO_RELEASE_ARTIFACT("The upstream release publishes no binary asset"),
    NO_OFFICIAL_ANDROID_BUILD("No official Android artifact exists"),
    UNAVAILABLE("Not obtainable"),
}

/** What kind of artifact a catalogue entry points at. */
@Serializable
enum class ArtifactKind {
    /** A release archive that can be installed after extraction and self-test. */
    RELEASE_BINARY,

    /** A git tag archive: buildable input, never installable as a runtime component. */
    SOURCE_ARCHIVE,

    /** Nothing is published for this component. */
    NONE,
}

@Serializable
data class AcquisitionProvenance(
    val project: String = "",
    val releaseTag: String = "",
    val releaseCommit: String = "",
    val releasedAt: String = "",
    val artifactName: String = "",
    val archiveFormat: String = "",
    val digestSource: String = "",
    val digestVerifiedLocally: Boolean = false,
    /** What the artifact is, which decides whether it can be installed at all. */
    val artifactKind: ArtifactKind = ArtifactKind.NONE,
    /** SHA-256 measured from bytes this project actually downloaded. Empty until measured. */
    val verifiedSha256: String = "",
    /** Size of the bytes that were hashed. */
    val verifiedBytes: Long = 0,
    /** When the measurement happened, ISO-8601. */
    val verifiedAt: String = "",
    /** What performed the measurement, with a run id when it was CI. */
    val verifiedBy: String = "",
    val verificationRun: String = "",
    /** Outcome of the audit for this artifact, e.g. MATCHED_PUBLISHED_DIGEST. */
    val auditStatus: String = "",
    /** Licence files found inside the archive itself, not just the release page. */
    val licenseFiles: List<String> = emptyList(),
    /** DLLs and licence files the audit saw inside the archive. */
    val archiveMembers: List<String> = emptyList(),
    val archiveEntryCount: Int = 0,
    val sourceUrl: String? = null,
    val acquisitionStatus: AcquisitionStatus = AcquisitionStatus.UNAVAILABLE,
    val androidArm64: String = "",
    val notes: String = "",
)

/** Result of deciding whether a component may be downloaded. */
sealed interface DownloadDecision {
    data class Allowed(
        val componentId: String,
        val url: String,
        val expectedSha256: String,
        val expectedBytes: Long,
        val artifactName: String,
    ) : DownloadDecision

    data class Refused(val componentId: String, val reason: String) : DownloadDecision
}

object AcquisitionPolicy {

    /** Hard ceiling for a single artifact; release archives are far below this. */
    const val MAX_ARTIFACT_BYTES = 512L * 1024 * 1024

    /**
     * Hosts Arachnid will fetch from. GitHub serves release assets from
     * `objects.githubusercontent.com` / `release-assets.githubusercontent.com`
     * after a redirect, so those are included explicitly rather than relying on
     * a blanket redirect follow.
     */
    val ALLOWED_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "codeload.github.com",
    )

    private val SHA256 = Regex("^[0-9a-fA-F]{64}$")

    fun isSha256(value: String?): Boolean = value != null && SHA256.matches(value)

    fun hostOf(url: String): String = url
        .substringAfter("://", "")
        .substringBefore('/')
        .substringBefore(':')
        .lowercase()

    /**
     * Decides whether an artifact may be fetched. Every refusal names the reason,
     * because "the button is disabled" is not an explanation.
     */
    fun decide(component: RuntimeComponentManifest): DownloadDecision {
        val id = component.id
        val acquisition = component.acquisition
        if (acquisition != null && acquisition.artifactKind == ArtifactKind.SOURCE_ARCHIVE) {
            return DownloadDecision.Refused(
                id,
                "${component.displayName} is published as a source archive only" +
                    (if (acquisition.verifiedSha256.isNotBlank()) " (measured digest ${acquisition.verifiedSha256.take(12)}…)" else "") +
                    ". A source build has to be produced for Android, so there is nothing to install.",
            )
        }
        if (acquisition != null && acquisition.acquisitionStatus != AcquisitionStatus.AVAILABLE) {
            return DownloadDecision.Refused(
                id,
                "${component.displayName}: ${acquisition.acquisitionStatus.label}" +
                    if (acquisition.notes.isNotBlank()) " — ${acquisition.notes}" else "",
            )
        }
        val url = component.downloadUrl
            ?: return DownloadDecision.Refused(id, "The manifest publishes no download URL for ${component.displayName}.")
        val verified = acquisition?.verifiedSha256.orEmpty()
        if (!isSha256(verified)) {
            return DownloadDecision.Refused(
                id,
                "No digest has ever been measured for ${component.displayName} from a downloaded artifact, " +
                    "so the download could not be checked. A copy of a release page is not a measurement.",
            )
        }
        if (!url.startsWith("https://", ignoreCase = true)) {
            return DownloadDecision.Refused(id, "Refusing a non-HTTPS artifact URL: $url")
        }
        val host = hostOf(url)
        if (host !in ALLOWED_HOSTS) {
            return DownloadDecision.Refused(
                id,
                "Refusing to fetch from '$host': it is not one of the allow-listed release hosts " +
                    ALLOWED_HOSTS.joinToString(", ") + ".",
            )
        }
        val expected = component.archiveSha256
        if (!isSha256(expected)) {
            return DownloadDecision.Refused(
                id,
                "No SHA-256 is recorded for ${component.displayName}, so the download could not be verified. " +
                    "Arachnid does not install unverifiable components.",
            )
        }
        val expectedDigest = expected!!.lowercase()
        if (verified.lowercase() != expectedDigest) {
            return DownloadDecision.Refused(
                id,
                "The measured digest of ${component.displayName} ($verified) disagrees with the manifest " +
                    "($expectedDigest). One of them is wrong, so neither is trusted.",
            )
        }
        val measuredBytes = acquisition?.verifiedBytes ?: 0L
        if (measuredBytes > 0 && measuredBytes != component.archiveSizeBytes) {
            return DownloadDecision.Refused(
                id,
                "The measured size of ${component.displayName} ($measuredBytes bytes) disagrees with the " +
                    "manifest (${component.archiveSizeBytes} bytes).",
            )
        }
        val expectedBytes = component.archiveSizeBytes
        if (expectedBytes <= 0L) {
            return DownloadDecision.Refused(id, "The manifest records no artifact size for ${component.displayName}.")
        }
        if (expectedBytes > MAX_ARTIFACT_BYTES) {
            return DownloadDecision.Refused(
                id,
                "The recorded artifact size (${expectedBytes} bytes) exceeds the ${MAX_ARTIFACT_BYTES}-byte limit.",
            )
        }
        return DownloadDecision.Allowed(
            componentId = id,
            url = url,
            expectedSha256 = expectedDigest,
            expectedBytes = expectedBytes,
            artifactName = acquisition?.artifactName?.takeIf { it.isNotBlank() } ?: url.substringAfterLast('/'),
        )
    }

    /** Consistency problems between a component's declared provenance and its artifact. */
    fun provenanceProblems(component: RuntimeComponentManifest): List<String> {
        val problems = mutableListOf<String>()
        val acquisition = component.acquisition
        if (acquisition == null) {
            // Legacy entries that declare no artifact at all are valid: they exist
            // so the Runtime Manager can report the component as absent.
            return if (component.downloadUrl != null || component.archiveSha256 != null) {
                listOf("${component.id}: publishes a download URL or digest but records no provenance block.")
            } else {
                emptyList()
            }
        }
        if (acquisition.project.isBlank()) problems += "${component.id}: the upstream project is not recorded."
        if (acquisition.digestSource.isBlank()) problems += "${component.id}: the digest source is not recorded."
        if (acquisition.artifactKind != ArtifactKind.NONE && !isSha256(acquisition.verifiedSha256)) {
            problems += "${component.id}: the artifact digest was never measured from a download."
        }
        if (acquisition.acquisitionStatus == AcquisitionStatus.AVAILABLE &&
            acquisition.artifactKind != ArtifactKind.RELEASE_BINARY
        ) {
            problems += "${component.id}: marked AVAILABLE but its artifact is ${acquisition.artifactKind.name}."
        }
        if (acquisition.artifactKind == ArtifactKind.SOURCE_ARCHIVE &&
            (component.downloadUrl != null || component.archiveSha256 != null)
        ) {
            problems += "${component.id}: a source archive must not be presented as an installable download."
        }
        if (acquisition.acquisitionStatus == AcquisitionStatus.AVAILABLE) {
            if (!isSha256(component.archiveSha256)) {
                problems += "${component.id}: marked AVAILABLE but carries no SHA-256."
            }
            if (component.archiveSizeBytes <= 0) {
                problems += "${component.id}: marked AVAILABLE but carries no artifact size."
            }
            if (component.downloadUrl == null) {
                problems += "${component.id}: marked AVAILABLE but carries no download URL."
            }
            if (component.license.isBlank()) {
                problems += "${component.id}: marked AVAILABLE but names no licence."
            }
        } else if (component.downloadUrl != null || component.archiveSha256 != null) {
            problems += "${component.id}: marked ${acquisition.acquisitionStatus.name} but still publishes a URL or digest."
        }
        return problems
    }
}

/** Incremental SHA-256 over a byte stream, with a hard size ceiling. */
class StreamingDigest(private val limitBytes: Long) {

    private val digest = MessageDigest.getInstance("SHA-256")
    var bytesRead: Long = 0L
        private set
    var exceededLimit: Boolean = false
        private set

    fun update(buffer: ByteArray, length: Int) {
        if (length <= 0) return
        bytesRead += length
        if (bytesRead > limitBytes) {
            exceededLimit = true
            return
        }
        digest.update(buffer, 0, length)
    }

    fun hex(): String = Digest.toHex(digest.digest())
}

@Serializable
enum class InstallPhase(val label: String) {
    PLANNED("Planned"),
    DOWNLOADING("Downloading"),
    DOWNLOADED("Downloaded, not yet verified"),
    DIGEST_REJECTED("Rejected: digest mismatch"),
    EXTRACTED("Extracted"),
    SELF_TEST_FAILED("Rejected: self-test failed"),
    COMMITTED("Installed"),
    ROLLED_BACK("Rolled back"),
}

@Serializable
data class InstallRecord(
    val componentId: String,
    val version: String,
    val phase: InstallPhase,
    val expectedSha256: String = "",
    val observedSha256: String = "",
    val expectedBytes: Long = 0,
    val observedBytes: Long = 0,
    val selfTestPassed: Boolean = false,
    val previousVersion: String? = null,
    val detail: String = "",
)

object InstallTransaction {

    fun begin(componentId: String, version: String, decision: DownloadDecision.Allowed, previousVersion: String?): InstallRecord =
        InstallRecord(
            componentId = componentId,
            version = version,
            phase = InstallPhase.PLANNED,
            expectedSha256 = decision.expectedSha256,
            expectedBytes = decision.expectedBytes,
            previousVersion = previousVersion,
        )

    fun downloading(record: InstallRecord, bytesSoFar: Long): InstallRecord =
        record.copy(phase = InstallPhase.DOWNLOADING, observedBytes = bytesSoFar)

    /**
     * Accepts the bytes only if the digest and the size both match. A completed
     * transfer lands in [InstallPhase.DOWNLOADED], never in `COMMITTED`.
     */
    fun afterDownload(record: InstallRecord, observedSha256: String, observedBytes: Long): InstallRecord {
        val sha = observedSha256.lowercase()
        if (sha != record.expectedSha256.lowercase()) {
            return record.copy(
                phase = InstallPhase.DIGEST_REJECTED,
                observedSha256 = sha,
                observedBytes = observedBytes,
                detail = "SHA-256 mismatch: the artifact is not the one the manifest describes. Nothing was installed.",
            )
        }
        if (record.expectedBytes > 0 && observedBytes != record.expectedBytes) {
            return record.copy(
                phase = InstallPhase.DIGEST_REJECTED,
                observedSha256 = sha,
                observedBytes = observedBytes,
                detail = "Size mismatch: expected ${record.expectedBytes} bytes, received $observedBytes.",
            )
        }
        return record.copy(
            phase = InstallPhase.DOWNLOADED,
            observedSha256 = sha,
            observedBytes = observedBytes,
            detail = "Digest matched. The component still has to pass its self-test before it is verified.",
        )
    }

    fun extracted(record: InstallRecord, detail: String): InstallRecord =
        record.copy(phase = InstallPhase.EXTRACTED, detail = detail)

    /** A component whose self-test fails is rolled back, not marked usable. */
    fun selfTested(record: InstallRecord, passed: Boolean, detail: String): InstallRecord =
        if (passed) {
            record.copy(phase = InstallPhase.COMMITTED, selfTestPassed = true, detail = detail)
        } else {
            record.copy(phase = InstallPhase.SELF_TEST_FAILED, selfTestPassed = false, detail = detail)
        }

    fun rolledBack(record: InstallRecord, reason: String): InstallRecord = record.copy(
        phase = InstallPhase.ROLLED_BACK,
        detail = buildString {
            append(reason)
            append(' ')
            append(
                if (record.previousVersion != null) {
                    "The previously installed version (${record.previousVersion}) was kept."
                } else {
                    "No previous version existed, so the component is now absent."
                },
            )
        },
    )

    /**
     * The only place an integrity state is produced for an installed component.
     * [IntegrityState.VERIFIED] requires a committed transaction whose digest and
     * size matched and whose self-test passed.
     */
    fun integrity(record: InstallRecord): IntegrityState = when (record.phase) {
        InstallPhase.COMMITTED ->
            if (record.selfTestPassed && record.observedSha256.equals(record.expectedSha256, ignoreCase = true)) {
                IntegrityState.VERIFIED
            } else {
                IntegrityState.UNVERIFIED
            }

        InstallPhase.DOWNLOADED, InstallPhase.EXTRACTED, InstallPhase.DOWNLOADING, InstallPhase.PLANNED ->
            IntegrityState.UNVERIFIED

        InstallPhase.DIGEST_REJECTED, InstallPhase.SELF_TEST_FAILED, InstallPhase.ROLLED_BACK ->
            IntegrityState.FAILED
    }

    /** Whether a component may be used to launch a game. */
    fun usable(record: InstallRecord): Boolean = integrity(record) == IntegrityState.VERIFIED
}

@Serializable
enum class SelfTestKind(val label: String) {
    PE_X86_DLL("32-bit Windows PE library"),
    ELF_AARCH64("ARM64 ELF shared object or executable"),
    VERSION_OUTPUT("Printed version string"),
}

@Serializable
data class SelfTestPlan(
    val kind: SelfTestKind,
    val relativePath: String,
    val expectation: String = "",
    val required: Boolean = true,
)

/** Facts gathered from the installed files, never guessed. */
@Serializable
data class SelfTestFacts(
    val relativePath: String = "",
    val peMachineCode: Int? = null,
    val peIsDll: Boolean? = null,
    val elfMachine: Int? = null,
    val elfIs64Bit: Boolean? = null,
    val outputText: String = "",
    val inspectorError: String = "",
)

@Serializable
data class SelfTestResult(
    val plan: SelfTestPlan,
    val passed: Boolean,
    val detail: String,
)

object ComponentSelfTests {

    /** PE machine value for i386. */
    const val IMAGE_FILE_MACHINE_I386 = 0x014C

    /** ELF e_machine value for AArch64. */
    const val EM_AARCH64 = 183

    /**
     * Per-kind checks. DXVK is expected to be 32-bit Windows DLLs because the
     * game is a 32-bit Windows program; a translation layer or driver is
     * expected to be an ARM64 ELF object.
     */
    fun planFor(component: RuntimeComponentManifest): List<SelfTestPlan> = when (component.kind) {
        RuntimeComponentKind.GRAPHICS_TRANSLATION -> listOf(
            SelfTestPlan(SelfTestKind.PE_X86_DLL, "x32/d3d9.dll", "i386 DLL"),
        )

        RuntimeComponentKind.CPU_TRANSLATION -> listOf(
            SelfTestPlan(SelfTestKind.ELF_AARCH64, "box64", "AArch64 executable"),
        )

        RuntimeComponentKind.WINDOWS_COMPATIBILITY -> listOf(
            SelfTestPlan(SelfTestKind.ELF_AARCH64, "lib/wine/aarch64-unix/wine", "AArch64 executable", required = false),
        )

        RuntimeComponentKind.VULKAN_DRIVER -> listOf(
            SelfTestPlan(SelfTestKind.ELF_AARCH64, "libvulkan_freedreno.so", "AArch64 shared object", required = false),
        )

        RuntimeComponentKind.SUPPORT_LIBRARY -> listOf(
            SelfTestPlan(SelfTestKind.ELF_AARCH64, component.files.firstOrNull()?.path.orEmpty(), "AArch64 object"),
        )
    }

    fun evaluate(plan: SelfTestPlan, facts: SelfTestFacts): SelfTestResult {
        if (facts.inspectorError.isNotBlank()) {
            return SelfTestResult(plan, false, "The inspector could not read ${plan.relativePath}: ${facts.inspectorError}")
        }
        return when (plan.kind) {
            SelfTestKind.PE_X86_DLL -> {
                val machine = facts.peMachineCode
                when {
                    machine == null -> SelfTestResult(plan, false, "${plan.relativePath} is not a readable PE image.")
                    machine != IMAGE_FILE_MACHINE_I386 -> SelfTestResult(
                        plan,
                        false,
                        "${plan.relativePath} reports machine 0x${machine.toString(16)}, not i386 (0x14c). " +
                            "A 64-bit D3D9 DLL cannot be loaded by a 32-bit game.",
                    )

                    facts.peIsDll != true -> SelfTestResult(plan, false, "${plan.relativePath} is an executable, not a DLL.")
                    else -> SelfTestResult(plan, true, "${plan.relativePath} is an i386 PE DLL.")
                }
            }

            SelfTestKind.ELF_AARCH64 -> {
                val machine = facts.elfMachine
                when {
                    machine == null -> SelfTestResult(
                        plan,
                        false,
                        "${plan.relativePath} is not a readable ELF object, so its architecture is unproven.",
                    )

                    machine != EM_AARCH64 -> SelfTestResult(
                        plan,
                        false,
                        "${plan.relativePath} reports e_machine=$machine, not AArch64 ($EM_AARCH64).",
                    )

                    facts.elfIs64Bit == false -> SelfTestResult(plan, false, "${plan.relativePath} is a 32-bit ELF object.")
                    else -> SelfTestResult(plan, true, "${plan.relativePath} is an AArch64 ELF object.")
                }
            }

            SelfTestKind.VERSION_OUTPUT -> {
                val expected = plan.expectation
                if (facts.outputText.contains(expected, ignoreCase = true)) {
                    SelfTestResult(plan, true, "The component reported: ${facts.outputText.trim()}")
                } else {
                    SelfTestResult(
                        plan,
                        false,
                        "The component output '${facts.outputText.trim().take(120)}', which does not contain '$expected'.",
                    )
                }
            }
        }
    }

    fun allPassed(results: List<SelfTestResult>): Boolean = results.isNotEmpty() && results.all { it.passed }
}

/** ELF header facts, as reported by the native inspector. */
@Serializable
data class ElfInspection(
    val ok: Boolean = false,
    val errorCode: String = "",
    val errorDetail: String = "",
    val elfClass: String = "",
    val is64Bit: Boolean = false,
    val machine: Int = 0,
    val machineName: String = "",
    val type: String = "",
    val entryPoint: Long = 0,
    val isAarch64: Boolean = false,
    val programHeaderCount: Int = 0,
    val minimumLoadAlignment: Long = 0,
    val meets16kPageRequirement: Boolean = false,
)

/** Whether one component of the chosen stack is usable right now. */
@Serializable
enum class ComponentReadiness(val label: String) {
    VERIFIED("Installed and verified"),
    INSTALLED_UNVERIFIED("Installed, not verified"),
    ACQUIRABLE("Available to download"),
    SOURCE_ONLY("Source only; must be built"),
    NOT_ACQUIRABLE("Not obtainable"),
    ABSENT("Not installed"),
}

@Serializable
data class ComponentReadinessReport(
    val componentId: String,
    val displayName: String,
    val readiness: ComponentReadiness,
    val detail: String,
)

/**
 * Per-component readiness for the stack the chosen approach needs.
 *
 * This exists so "dependencies available" is computed from evidence per
 * component rather than declared. It cannot say yes unless every required
 * component is installed *and* verified, which today is impossible.
 */
@Serializable
data class StackReadiness(
    val components: List<ComponentReadinessReport> = emptyList(),
    val ready: Boolean = false,
    val blockers: List<String> = emptyList(),
)

object RuntimeStackPreflight {

    /** The stack Approach B + C needs, in dependency order. */
    val APPROACH_B_C_STACK = listOf("wine-wow64-arm64", "box64-arm64", "dxvk-arm64")

    fun assess(
        catalog: RuntimeCatalog,
        installed: List<InstalledComponent>,
        stack: List<String> = APPROACH_B_C_STACK,
    ): StackReadiness {
        val byId = catalog.components.associateBy { it.id }
        val reports = stack.mapNotNull { id ->
            val component = byId[id] ?: return@mapNotNull null
            val install = installed.firstOrNull { it.id == id }
            val provenance = component.acquisition
            val decision = AcquisitionPolicy.decide(component)
            val (readiness, detail) = when {
                install != null && install.integrity == IntegrityState.VERIFIED ->
                    ComponentReadiness.VERIFIED to "Version ${install.version}, digest and self-test recorded."

                install != null -> ComponentReadiness.INSTALLED_UNVERIFIED to
                    "${install.detail.ifBlank { "The installed files were never verified." }}"

                decision is DownloadDecision.Allowed -> ComponentReadiness.ACQUIRABLE to
                    "Can be downloaded and verified from ${AcquisitionPolicy.hostOf(decision.url)}."

                provenance?.artifactKind == ArtifactKind.SOURCE_ARCHIVE -> ComponentReadiness.SOURCE_ONLY to
                    "Only a source archive exists (${provenance.verifiedBytes} bytes measured); it has to be " +
                        "built for Android before it can be installed."

                else -> ComponentReadiness.NOT_ACQUIRABLE to (
                    (decision as? DownloadDecision.Refused)?.reason?.take(200)
                        ?: "Nothing is published for this component."
                    )
            }
            ComponentReadinessReport(id, component.displayName, readiness, detail)
        }
        val blockers = reports
            .filter { it.readiness != ComponentReadiness.VERIFIED }
            .map { "${it.displayName}: ${it.readiness.label}" }
        return StackReadiness(
            components = reports,
            ready = reports.isNotEmpty() && reports.all { it.readiness == ComponentReadiness.VERIFIED },
            blockers = blockers,
        )
    }
}

/** One artifact as recorded by scripts/audit_components.py. */
@Serializable
data class AuditArtifact(
    val componentId: String,
    val kind: String = "",
    val project: String = "",
    val releaseTag: String = "",
    val releaseCommit: String = "",
    val url: String = "",
    val license: String = "",
    val status: String = "",
    val bytes: Long = 0,
    val sha256: String = "",
    val expectedSha256: String = "",
    val licenceFiles: List<String> = emptyList(),
    val licenceHeader: String = "",
    val notableMembers: List<String> = emptyList(),
    val entryCount: Int = 0,
    val detail: String = "",
)

/** The whole audit record: digests measured from downloaded bytes, with a timestamp. */
@Serializable
data class ComponentAuditRecord(
    val schemaVersion: Int = 1,
    val generatedAt: String = "",
    val generatedBy: String = "",
    val note: String = "",
    val artifacts: List<AuditArtifact> = emptyList(),
)
