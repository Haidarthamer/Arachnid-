package com.arachnid.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RuntimeCatalogTest {

    private val digestA = "0".repeat(63) + "1"
    private val digestB = "a".repeat(64)

    private fun component(
        id: String = "box64-arm64",
        version: String = "0.3.2",
        downloadUrl: String? = null,
        archiveSha: String? = null,
        files: List<ComponentFile> = listOf(ComponentFile("bin/box64", 1024, digestA)),
        requires: List<String> = emptyList(),
    ) = RuntimeComponentManifest(
        id = id,
        displayName = "Box64",
        kind = RuntimeComponentKind.CPU_TRANSLATION,
        version = version,
        license = "MIT",
        downloadUrl = downloadUrl,
        archiveSha256 = archiveSha,
        files = files,
        requiresComponents = requires,
    )

    @Test
    fun `validates a well formed catalogue`() {
        val catalog = RuntimeCatalog(components = listOf(component()))
        assertTrue(RuntimeValidator.validate(catalog).isEmpty())
    }

    @Test
    fun `flags duplicate ids and unsupported schema`() {
        val catalog = RuntimeCatalog(schemaVersion = 7, components = listOf(component(), component()))
        val problems = RuntimeValidator.validate(catalog)
        assertTrue(problems.any { it.contains("schema version") })
        assertTrue(problems.any { it.contains("Duplicate") })
    }

    @Test
    fun `flags download urls without digests`() {
        val catalog = RuntimeCatalog(components = listOf(component(downloadUrl = "https://example.invalid/x.tar.gz")))
        val problems = RuntimeValidator.validate(catalog)
        assertTrue(problems.any { it.contains("must not be downloaded") })
    }

    @Test
    fun `flags malformed digests and unsafe paths`() {
        val catalog = RuntimeCatalog(
            components = listOf(
                component(files = listOf(ComponentFile("../escape", 0, "nothex"), ComponentFile("ok", 1, digestB))),
            ),
        )
        val problems = RuntimeValidator.validate(catalog)
        assertTrue(problems.any { it.contains("path") || it.contains("Traversal") })
        assertTrue(problems.any { it.contains("malformed SHA-256") })
    }

    @Test
    fun `flags unknown dependencies`() {
        val catalog = RuntimeCatalog(components = listOf(component(requires = listOf("wine-wow64-arm64"))))
        assertTrue(RuntimeValidator.validate(catalog).any { it.contains("unknown component") })
    }

    @Test
    fun `compares versions numerically`() {
        assertEquals(0, RuntimeValidator.compareVersions("1.2.3", "1.2.3"))
        assertEquals(-1, RuntimeValidator.compareVersions("1.2.3", "1.10.0"))
        assertEquals(1, RuntimeValidator.compareVersions("2.0", "1.9.9"))
        assertEquals(0, RuntimeValidator.compareVersions("v1.2", "1.2.0"))
        assertNull(RuntimeValidator.compareVersions("nightly", "1.0"))
    }

    @Test
    fun `blocks installation when no verified source exists`() {
        val plan = RuntimeValidator.plan(component(), installed = null)
        assertEquals(InstallAction.BLOCKED, plan.action)
        assertTrue(plan.blockingReason.contains("No verified download source"))
    }

    @Test
    fun `offers installation when a verified source exists`() {
        val plan = RuntimeValidator.plan(
            component(downloadUrl = "https://github.com/example/releases/download/v1/p.tar.gz", archiveSha = digestB),
            installed = null,
        )
        assertEquals(InstallAction.INSTALL, plan.action)
        assertEquals("", plan.blockingReason)
    }

    @Test
    fun `keeps an installed copy when no newer verifiable version exists`() {
        val installed = InstalledComponent("box64-arm64", "0.3.2", 0, IntegrityState.UNVERIFIED)
        val plan = RuntimeValidator.plan(component(version = "0.4.0"), installed)
        assertEquals(InstallAction.KEEP, plan.action)
        assertTrue(plan.blockingReason.contains("no verified download source"))
    }

    @Test
    fun `plans an update when a newer verified version exists`() {
        val installed = InstalledComponent("box64-arm64", "0.3.1", 0, IntegrityState.VERIFIED)
        val plan = RuntimeValidator.plan(
            component(version = "0.4.0", downloadUrl = "https://example.com/p.tar.gz", archiveSha = digestB),
            installed,
        )
        assertEquals(InstallAction.UPDATE, plan.action)
    }

    @Test
    fun `plans disk space with a safety margin`() {
        val manifest = component().copy(archiveSizeBytes = 1_000_000)
        assertEquals(1_100_000L, InstallPlanner.requiredBytes(manifest))
        assertTrue(InstallPlanner.hasSpaceFor(1_100_000, 2_000_000))
        assertFalse(InstallPlanner.hasSpaceFor(1_100_000, 500_000))
        assertEquals(0L, InstallPlanner.requiredBytes(component(files = emptyList())))
    }

    @Test
    fun `parses the bundled catalogue from json`() {
        val json = """
            {
              "schemaVersion": 1,
              "components": [
                {
                  "id": "wine-wow64-arm64",
                  "displayName": "Wine (WoW64, ARM64)",
                  "kind": "WINDOWS_COMPATIBILITY",
                  "version": "0.0.0-unavailable",
                  "license": "LGPL-2.1-or-later",
                  "sourceUrl": null,
                  "downloadUrl": null,
                  "archiveSha256": null,
                  "files": [],
                  "description": "Not bundled."
                }
              ]
            }
        """.trimIndent()
        val catalog = ArachnidJson.decodeFromString(RuntimeCatalog.serializer(), json)
        assertEquals(1, catalog.components.size)
        val entry = catalog.components.first()
        assertFalse(entry.hasVerifiableDownload)
        assertNotNull(entry.displayName)
        assertTrue(RuntimeValidator.validate(catalog).any { it.contains("declares no files") })
    }
}
