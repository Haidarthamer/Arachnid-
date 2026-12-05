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
        val decision = AcquisitionPolicy.decide(component(size = AcquisitionPolicy.MAX_ARTIFACT_BYTES + 1))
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
        assertEquals(2, catalog.schemaVersion)
        assertTrue(catalog.components.size >= 4)

        val problems = RuntimeValidator.validate(catalog).filterNot { it.contains("declares no files") }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))

        val dxvk = catalog.components.first { it.id == "dxvk-arm64" }
        val decision = AcquisitionPolicy.decide(dxvk)
        assertTrue(decision is DownloadDecision.Allowed, (decision as? DownloadDecision.Refused)?.reason ?: "")
        assertNotNull(dxvk.acquisition)
        assertEquals("Zlib", dxvk.license)
        assertTrue(dxvk.acquisition?.digestSource?.isNotBlank() == true)
        assertFalse(dxvk.acquisition?.digestVerifiedLocally ?: true)

        val blocked = catalog.components.filter { it.id != "dxvk-arm64" }
        blocked.forEach { entry ->
            assertTrue(
                AcquisitionPolicy.decide(entry) is DownloadDecision.Refused,
                "${entry.id} must not be downloadable",
            )
            assertTrue(entry.downloadUrl == null, "${entry.id} must not publish a URL")
        }
    }
}
