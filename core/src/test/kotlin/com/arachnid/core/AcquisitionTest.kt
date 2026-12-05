package com.arachnid.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Acquisition is where "no invented hashes" and "a download is not a
 * verification" have to be true in code, so these tests attack both.
 */
class AcquisitionTest {

    private val digestA = "a".repeat(64)

    private fun component(
        id: String = "dxvk-arm64",
        kind: RuntimeComponentKind = RuntimeComponentKind.GRAPHICS_TRANSLATION,
        downloadUrl: String? = "https://github.com/doitsujin/dxvk/releases/download/v3.2/dxvk-3.2.tar.gz",
        archiveSha: String? = digestA,
        size: Long = 18_662_088,
        license: String = "Zlib",
        acquisition: AcquisitionProvenance? = AcquisitionProvenance(
            project = "doitsujin/dxvk",
            releaseTag = "v3.2",
            artifactName = "dxvk-3.2.tar.gz",
            archiveFormat = "tar.gz",
            digestSource = "GitHub release API asset digest (sha256)",
            digestVerifiedLocally = true,
            artifactKind = ArtifactKind.RELEASE_BINARY,
            verifiedSha256 = digestA,
            verifiedBytes = 18_662_088,
            verifiedAt = "2026-12-05T11:41:55Z",
            verifiedBy = "scripts/audit_components.py (test)",
            auditStatus = "MATCHED_PUBLISHED_DIGEST",
            acquisitionStatus = AcquisitionStatus.AVAILABLE,
        ),
    ) = RuntimeComponentManifest(
        id = id,
        displayName = "DXVK",
        kind = kind,
        version = "3.2",
        license = license,
        downloadUrl = downloadUrl,
        archiveSha256 = archiveSha,
        archiveSizeBytes = size,
        acquisition = acquisition,
    )

    @Test
    fun `allows a fully described official artifact`() {
        val decision = AcquisitionPolicy.decide(component())
        assertTrue(decision is DownloadDecision.Allowed)
        val allowed = decision as DownloadDecision.Allowed
        assertEquals("dxvk-3.2.tar.gz", allowed.artifactName)
        assertEquals(digestA, allowed.expectedSha256)
        assertEquals(18_662_088L, allowed.expectedBytes)
    }

    @Test
    fun `refuses a component with no digest`() {
        val decision = AcquisitionPolicy.decide(component(archiveSha = null))
        assertTrue(decision is DownloadDecision.Refused)
        assertTrue((decision as DownloadDecision.Refused).reason.contains("No SHA-256"))
    }

    @Test
    fun `refuses a malformed digest`() {
        val decision = AcquisitionPolicy.decide(component(archiveSha = "not-a-digest"))
        assertTrue(decision is DownloadDecision.Refused)
        assertTrue((decision as DownloadDecision.Refused).reason.contains("could not be verified"))
    }

    @Test
    fun `refuses plain http`() {
        val decision = AcquisitionPolicy.decide(
            component(downloadUrl = "http://github.com/doitsujin/dxvk/releases/download/v3.2/dxvk-3.2.tar.gz"),
        )
        assertTrue(decision is DownloadDecision.Refused)
        assertTrue((decision as DownloadDecision.Refused).reason.contains("non-HTTPS"))
    }

    @Test
    fun `refuses a host outside the allow list`() {
        val decision = AcquisitionPolicy.decide(
            component(downloadUrl = "https://example.com/dxvk-3.2.tar.gz"),
        )
        assertTrue(decision is DownloadDecision.Refused)
        val reason = (decision as DownloadDecision.Refused).reason
        assertTrue(reason.contains("example.com"))
        assertTrue(reason.contains("allow-listed"))
    }

    @Test
    fun `refuses an artifact that is too large`() {
        val oversize = AcquisitionPolicy.MAX_ARTIFACT_BYTES + 1
        val decision = AcquisitionPolicy.decide(
            component(
                size = oversize,
                archiveSha = digestA,
                acquisition = AcquisitionProvenance(
                    project = "doitsujin/dxvk",
                    digestSource = "measured",
                    artifactKind = ArtifactKind.RELEASE_BINARY,
                    verifiedSha256 = digestA,
                    verifiedBytes = oversize,
                    acquisitionStatus = AcquisitionStatus.AVAILABLE,
                ),
            ),
        )
        assertTrue(decision is DownloadDecision.Refused)
        assertTrue((decision as DownloadDecision.Refused).reason.contains("exceeds"))
    }

    @Test
    fun `refuses a component whose upstream publishes no artifact`() {
        val decision = AcquisitionPolicy.decide(
            component(
                id = "wine-wow64-arm64",
                kind = RuntimeComponentKind.WINDOWS_COMPATIBILITY,
                downloadUrl = null,
                archiveSha = null,
                size = 0,
                acquisition = AcquisitionProvenance(
                    project = "winehq/wine",
                    digestSource = "none",
                    acquisitionStatus = AcquisitionStatus.NO_OFFICIAL_ANDROID_BUILD,
                    notes = "No official ARM64 Android artifact",
                ),
            ),
        )
        assertTrue(decision is DownloadDecision.Refused)
        val reason = (decision as DownloadDecision.Refused).reason
        assertTrue(reason.contains("No official Android artifact"))
        assertTrue(reason.contains("No official ARM64 Android artifact"))
    }

    @Test
    fun `refuses an artifact whose digest was never measured`() {
        val unmeasured = component(
            acquisition = AcquisitionProvenance(
                project = "doitsujin/dxvk",
                digestSource = "release page",
                artifactKind = ArtifactKind.RELEASE_BINARY,
                verifiedSha256 = "",
                verifiedBytes = 0,
                acquisitionStatus = AcquisitionStatus.AVAILABLE,
            ),
        )
        val decision = AcquisitionPolicy.decide(unmeasured)
        assertTrue(decision is DownloadDecision.Refused)
        assertTrue((decision as DownloadDecision.Refused).reason.contains("No digest has ever been measured"))
    }

    @Test
    fun `refuses when the measured digest disagrees with the manifest`() {
        val tampered = component(
            acquisition = AcquisitionProvenance(
                project = "doitsujin/dxvk",
                digestSource = "audit",
                artifactKind = ArtifactKind.RELEASE_BINARY,
                verifiedSha256 = "c".repeat(64),
                verifiedBytes = 18_662_088,
                acquisitionStatus = AcquisitionStatus.AVAILABLE,
            ),
        )
        val decision = AcquisitionPolicy.decide(tampered)
        assertTrue(decision is DownloadDecision.Refused)
        assertTrue((decision as DownloadDecision.Refused).reason.contains("disagrees"))
    }

    @Test
    fun `a source archive is never installed as a runtime component`() {
        val sourceOnly = component(
            downloadUrl = null,
            archiveSha = null,
            size = 0,
            kind = RuntimeComponentKind.CPU_TRANSLATION,
            acquisition = AcquisitionProvenance(
                project = "ptitSeb/box64",
                releaseTag = "v0.4.4",
                digestSource = "measured by scripts/audit_components.py",
                artifactKind = ArtifactKind.SOURCE_ARCHIVE,
                verifiedSha256 = "d".repeat(64),
                verifiedBytes = 19_670_099,
                verifiedBy = "scripts/audit_components.py",
                acquisitionStatus = AcquisitionStatus.SOURCE_BUILD_REQUIRED,
            ),
        )
        val decision = AcquisitionPolicy.decide(sourceOnly)
        assertTrue(decision is DownloadDecision.Refused)
        val reason = (decision as DownloadDecision.Refused).reason
        assertTrue(reason.contains("source archive only"))
        assertTrue(reason.contains("has to be produced for Android"))
    }

    @Test
    fun `provenance problems are reported, not silently accepted`() {
        val noDigest = component(archiveSha = null)
        assertTrue(AcquisitionPolicy.provenanceProblems(noDigest).any { it.contains("no SHA-256") })

        val hiddenArtifact = component(
            downloadUrl = "https://github.com/x/y/releases/download/v1/a.tar.gz",
            acquisition = AcquisitionProvenance(acquisitionStatus = AcquisitionStatus.NO_RELEASE_ARTIFACT),
        )
        assertTrue(AcquisitionPolicy.provenanceProblems(hiddenArtifact).any { it.contains("still publishes") })

        val legacy = component(downloadUrl = null, archiveSha = null, size = 0, acquisition = null)
        assertTrue(AcquisitionPolicy.provenanceProblems(legacy).isEmpty())
    }

    @Test
    fun `streaming digest stops accepting bytes past its limit`() {
        val digest = StreamingDigest(limitBytes = 8)
        digest.update(ByteArray(8), 8)
        assertFalse(digest.exceededLimit)
        digest.update(ByteArray(4), 4)
        assertTrue(digest.exceededLimit)
        assertEquals(12, digest.bytesRead)
        assertEquals(64, digest.hex().length)
    }

    @Test
    fun `a finished download is not a verified component`() {
        val allowed = AcquisitionPolicy.decide(component()) as DownloadDecision.Allowed
        val planned = InstallTransaction.begin("dxvk-arm64", "3.2", allowed, previousVersion = null)
        val downloaded = InstallTransaction.afterDownload(planned, digestA.uppercase(), 18_662_088)
        assertEquals(InstallPhase.DOWNLOADED, downloaded.phase)
        assertEquals(IntegrityState.UNVERIFIED, InstallTransaction.integrity(downloaded))
        assertFalse(InstallTransaction.usable(downloaded))
    }

    @Test
    fun `a digest mismatch rejects the artifact and installs nothing`() {
        val allowed = AcquisitionPolicy.decide(component()) as DownloadDecision.Allowed
        val planned = InstallTransaction.begin("dxvk-arm64", "3.2", allowed, previousVersion = "3.1")
        val rejected = InstallTransaction.afterDownload(planned, "b".repeat(64), 18_662_088)
        assertEquals(InstallPhase.DIGEST_REJECTED, rejected.phase)
        assertEquals(IntegrityState.FAILED, InstallTransaction.integrity(rejected))
        assertTrue(rejected.detail.contains("Nothing was installed"))
    }

    @Test
    fun `a size mismatch rejects the artifact`() {
        val allowed = AcquisitionPolicy.decide(component()) as DownloadDecision.Allowed
        val planned = InstallTransaction.begin("dxvk-arm64", "3.2", allowed, previousVersion = null)
        val rejected = InstallTransaction.afterDownload(planned, digestA, 42)
        assertEquals(InstallPhase.DIGEST_REJECTED, rejected.phase)
        assertTrue(rejected.detail.contains("Size mismatch"))
    }

    @Test
    fun `a failed self test rolls back to the previous version`() {
        val allowed = AcquisitionPolicy.decide(component()) as DownloadDecision.Allowed
        val planned = InstallTransaction.begin("dxvk-arm64", "3.2", allowed, previousVersion = "3.1")
        val downloaded = InstallTransaction.afterDownload(planned, digestA, 18_662_088)
        val extracted = InstallTransaction.extracted(downloaded, "extracted 12 files")
        val failed = InstallTransaction.selfTested(extracted, passed = false, detail = "d3d9.dll is x86-64")
        assertEquals(InstallPhase.SELF_TEST_FAILED, failed.phase)
        assertEquals(IntegrityState.FAILED, InstallTransaction.integrity(failed))

        val rolledBack = InstallTransaction.rolledBack(failed, "Self-test failed.")
        assertEquals(InstallPhase.ROLLED_BACK, rolledBack.phase)
        assertTrue(rolledBack.detail.contains("3.1"))
        assertEquals(IntegrityState.FAILED, InstallTransaction.integrity(rolledBack))
    }

    @Test
    fun `only a committed transaction whose self test passed is verified`() {
        val allowed = AcquisitionPolicy.decide(component()) as DownloadDecision.Allowed
        val committed = InstallTransaction.selfTested(
            InstallTransaction.extracted(
                InstallTransaction.afterDownload(
                    InstallTransaction.begin("dxvk-arm64", "3.2", allowed, previousVersion = null),
                    digestA,
                    18_662_088,
                ),
                "extracted",
            ),
            passed = true,
            detail = "d3d9.dll is an i386 PE DLL",
        )
        assertEquals(InstallPhase.COMMITTED, committed.phase)
        assertEquals(IntegrityState.VERIFIED, InstallTransaction.integrity(committed))
        assertTrue(InstallTransaction.usable(committed))
    }

    @Test
    fun `dxvk self test requires a 32 bit dll`() {
        val plan = ComponentSelfTests.planFor(component()).single()
        assertEquals(SelfTestKind.PE_X86_DLL, plan.kind)
        assertEquals("x32/d3d9.dll", plan.relativePath)

        val good = ComponentSelfTests.evaluate(
            plan,
            SelfTestFacts(relativePath = plan.relativePath, peMachineCode = 0x014C, peIsDll = true),
        )
        assertTrue(good.passed)

        val wrongArch = ComponentSelfTests.evaluate(
            plan,
            SelfTestFacts(relativePath = plan.relativePath, peMachineCode = 0x8664, peIsDll = true),
        )
        assertFalse(wrongArch.passed)
        assertTrue(wrongArch.detail.contains("i386"))

        val notADll = ComponentSelfTests.evaluate(
            plan,
            SelfTestFacts(relativePath = plan.relativePath, peMachineCode = 0x014C, peIsDll = false),
        )
        assertFalse(notADll.passed)
    }

    @Test
    fun `elf self test requires aarch64`() {
        val plan = SelfTestPlan(SelfTestKind.ELF_AARCH64, "libvulkan_freedreno.so")
        assertTrue(
            ComponentSelfTests.evaluate(
                plan,
                SelfTestFacts(relativePath = plan.relativePath, elfMachine = 183, elfIs64Bit = true),
            ).passed,
        )
        assertFalse(
            ComponentSelfTests.evaluate(
                plan,
                SelfTestFacts(relativePath = plan.relativePath, elfMachine = 40, elfIs64Bit = false),
            ).passed,
        )
        assertFalse(
            ComponentSelfTests.evaluate(plan, SelfTestFacts(relativePath = plan.relativePath, inspectorError = "not ELF")).passed,
        )
    }

    @Test
    fun `the shipped catalogue is internally consistent`() {
        val file = File("../runtime/manifests/runtime-catalog.json")
        assumeTrue(file.isFile, "The bundled catalogue is not reachable from this working directory.")
        val catalog = ArachnidJson.decodeFromString(RuntimeCatalog.serializer(), file.readText())
        assertEquals(3, catalog.schemaVersion)
        assertTrue(catalog.components.size >= 4)

        val problems = RuntimeValidator.validate(catalog).filterNot { it.contains("declares no files") }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))

        // Every digest in the catalogue must have been measured by an audit run.
        catalog.components.forEach { entry ->
            val acquisition = entry.acquisition ?: return@forEach
            if (acquisition.artifactKind != ArtifactKind.NONE) {
                assertTrue(
                    AcquisitionPolicy.isSha256(acquisition.verifiedSha256),
                    "${entry.id} carries no measured digest",
                )
                assertEquals(64, acquisition.verifiedSha256.length)
                assertTrue(acquisition.verifiedAt.isNotBlank(), "${entry.id} does not say when it was measured")
                assertTrue(acquisition.verifiedBy.isNotBlank(), "${entry.id} does not say who measured it")
            }
        }

        val dxvk = catalog.components.first { it.id == "dxvk-arm64" }
        val decision = AcquisitionPolicy.decide(dxvk)
        assertTrue(decision is DownloadDecision.Allowed, (decision as? DownloadDecision.Refused)?.reason ?: "")
        assertNotNull(dxvk.acquisition)
        assertEquals("Zlib", dxvk.license)
        assertTrue(dxvk.acquisition?.digestSource?.isNotBlank() == true)
        assertTrue(dxvk.acquisition?.digestVerifiedLocally == true, "the digest must come from a real download")

        assertEquals(ArtifactKind.RELEASE_BINARY, dxvk.acquisition?.artifactKind)
        // The self-test path must be a file the audit actually saw inside the archive.
        val plan = ComponentSelfTests.planFor(dxvk).single()
        assertTrue(
            dxvk.acquisition?.archiveMembers?.any { it.endsWith(plan.relativePath) } == true,
            "the self-test looks for ${plan.relativePath}, which the audit did not see in the archive",
        )
        assertEquals("MATCHED_PUBLISHED_DIGEST", dxvk.acquisition?.auditStatus)

        val blocked = catalog.components.filter { it.id != "dxvk-arm64" }
        blocked.forEach { entry ->
            assertTrue(
                AcquisitionPolicy.decide(entry) is DownloadDecision.Refused,
                "${entry.id} must not be downloadable",
            )
            assertTrue(entry.downloadUrl == null, "${entry.id} must not publish a URL")
        }
    }

    @Test
    fun `the audit record and the catalogue agree on every artifact`() {
        val auditFile = File("../runtime/manifests/component-audit.json")
        val catalogFile = File("../runtime/manifests/runtime-catalog.json")
        assumeTrue(auditFile.isFile && catalogFile.isFile, "The manifests are not reachable from this working directory.")

        val audit = ArachnidJson.decodeFromString(ComponentAuditRecord.serializer(), auditFile.readText())
        val catalog = ArachnidJson.decodeFromString(RuntimeCatalog.serializer(), catalogFile.readText())
        assertTrue(audit.artifacts.isNotEmpty())

        val catalogById = catalog.components.associateBy { it.id }
        var checked = 0
        for (artifact in audit.artifacts) {
            if (artifact.sha256.isBlank()) continue
            val component = catalogById[artifact.componentId]
            assertNotNull(component, "audit records ${artifact.componentId}, which the catalogue does not list")
            val acquisition = component!!.acquisition
            assertNotNull(acquisition, "${artifact.componentId} has no provenance")
            assertEquals(
                artifact.sha256,
                acquisition!!.verifiedSha256,
                "${artifact.componentId}: the catalogue digest is not the one the audit measured",
            )
            assertEquals(artifact.bytes, acquisition.verifiedBytes)
            if (artifact.expectedSha256.isNotBlank()) {
                assertEquals(
                    artifact.expectedSha256.lowercase(),
                    artifact.sha256.lowercase(),
                    "${artifact.componentId}: the published digest and the downloaded bytes disagree",
                )
            }
            checked++
        }
        assertTrue(checked >= 4, "expected at least four measured artifacts, checked $checked")
    }

    @Test
    fun `the stack is not ready while any component is unverified`() {
        val catalog = ArachnidJson.decodeFromString(RuntimeCatalog.serializer(), File("../runtime/manifests/runtime-catalog.json").readText())
        val empty = RuntimeStackPreflight.assess(catalog, installed = emptyList())
        assertFalse(empty.ready)
        assertEquals(3, empty.components.size)
        assertTrue(empty.blockers.any { it.contains("Wine") })
        assertTrue(empty.components.all { it.readiness != ComponentReadiness.VERIFIED })
        assertTrue(empty.components.any { it.readiness == ComponentReadiness.ACQUIRABLE })

        val allVerified = empty.components.map { report ->
            InstalledComponent(
                id = report.componentId,
                version = "test",
                installedAtEpochMillis = 0L,
                integrity = IntegrityState.VERIFIED,
                detail = "test",
            )
        }
        val ready = RuntimeStackPreflight.assess(catalog, allVerified)
        assertTrue(ready.ready)
        assertTrue(ready.blockers.isEmpty())
    }
}
