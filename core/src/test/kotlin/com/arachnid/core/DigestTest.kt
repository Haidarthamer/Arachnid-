package com.arachnid.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files

class DigestTest {

    @Test
    fun `matches known sha256 vectors`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Digest.sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Digest.sha256Hex("abc".toByteArray()),
        )
    }

    @Test
    fun `hashes files and verifies trees`() {
        val root = Files.createTempDirectory("arachnid-digest").toFile()
        val payload = root.resolve("bin").apply { mkdirs() }.resolve("runtime.bin")
        payload.writeBytes("arachnid".toByteArray())
        val hash = Digest.sha256Hex(payload)

        val report = Digest.verifyFiles(
            root,
            listOf(
                ComponentFile("bin/runtime.bin", 8, hash),
                ComponentFile("bin/missing.bin", 0, ""),
            ),
        )
        assertFalse(report.verified)
        assertEquals(1, report.issues.size)
        assertEquals("bin/missing.bin", report.issues.first().path)
        assertTrue(report.hashVerified.not())

        val good = Digest.verifyFiles(root, listOf(ComponentFile("bin/runtime.bin", 8, hash)))
        assertTrue(good.verified)
        assertTrue(good.hashVerified)

        root.deleteRecursively()
    }

    @Test
    fun `reports manifests without digests as unverifiable`() {
        val root = Files.createTempDirectory("arachnid-digest2").toFile()
        root.resolve("file.txt").writeBytes("x".toByteArray())
        val report = Digest.verifyFiles(root, listOf(ComponentFile("file.txt", 1, "")))
        assertTrue(report.verified)
        assertFalse(report.hashVerified)
        assertTrue(report.notes.any { it.contains("no SHA-256") })
        root.deleteRecursively()
    }

    @Test
    fun `rejects unsafe manifest paths`() {
        val root = Files.createTempDirectory("arachnid-digest3").toFile()
        val report = Digest.verifyFiles(root, listOf(ComponentFile("../escape", 0, "")))
        assertFalse(report.verified)
        assertTrue(report.issues.first().problem.contains("rejected"))
        root.deleteRecursively()
    }

    @Test
    fun `detects sha256 shape`() {
        assertTrue(Digest.isSha256("a".repeat(64)))
        assertFalse(Digest.isSha256("A".repeat(64)))
        assertFalse(Digest.isSha256("a".repeat(63)))
    }
}
