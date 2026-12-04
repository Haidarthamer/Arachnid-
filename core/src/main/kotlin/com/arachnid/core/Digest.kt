package com.arachnid.core

import java.io.File
import java.security.MessageDigest

/** SHA-256 helpers shared by import, installation, and integrity checks. */
object Digest {

    private val hexDigits = "0123456789abcdef".toCharArray()

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val value = digest[i].toInt() and 0xFF
            out[i * 2] = hexDigits[value ushr 4]
            out[i * 2 + 1] = hexDigits[value and 0x0F]
        }
        return String(out)
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return toHex(digest.digest())
    }

    fun toHex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            out.append(hexDigits[value ushr 4]).append(hexDigits[value and 0x0F])
        }
        return out.toString()
    }

    fun isSha256(value: String): Boolean = value.length == 64 && value.all { it in "0123456789abcdef" }

    /**
     * Verifies a list of expected files against a directory. A file with an empty
     * digest can only be checked for existence and size, and is reported as such
     * rather than being counted as authenticated.
     */
    fun verifyFiles(root: File, expected: List<ComponentFile>, hashLimitBytes: Long = 512L * 1024 * 1024): IntegrityReport {
        if (!root.isDirectory) {
            return IntegrityReport(verified = false, notes = listOf("Component directory does not exist: ${root.path}"))
        }
        val issues = mutableListOf<IntegrityIssue>()
        val notes = mutableListOf<String>()
        var checked = 0
        var totalBytes = 0L
        var sawDigest = false

        for (file in expected) {
            when (val sanitized = PathPolicy.sanitize(file.path)) {
                is PathPolicy.Result.Rejected -> {
                    issues += IntegrityIssue(file.path, "manifest path rejected: ${sanitized.reason}")
                    continue
                }

                is PathPolicy.Result.Accepted -> {
                    val target = File(root, sanitized.normalized)
                    if (!target.isFile) {
                        issues += IntegrityIssue(sanitized.normalized, "missing")
                        continue
                    }
                    if (file.sizeBytes > 0 && target.length() != file.sizeBytes) {
                        issues += IntegrityIssue(
                            sanitized.normalized,
                            "size mismatch: manifest ${file.sizeBytes}, on disk ${target.length()}",
                        )
                        continue
                    }
                    if (!isSha256(file.sha256)) {
                        notes += "No digest recorded for ${sanitized.normalized}; the file cannot be integrity-verified."
                        checked++
                        totalBytes += target.length()
                        continue
                    }
                    sawDigest = true
                    if (target.length() > hashLimitBytes) {
                        notes += "${sanitized.normalized} exceeds the hashing limit; verification skipped."
                        continue
                    }
                    val actual = sha256Hex(target)
                    if (actual != file.sha256) {
                        issues += IntegrityIssue(sanitized.normalized, "SHA-256 mismatch: manifest ${file.sha256}, on disk $actual")
                        continue
                    }
                    checked++
                    totalBytes += target.length()
                }
            }
        }
        if (!sawDigest) {
            notes += "The manifest carries no SHA-256 digests; only existence and size were checked."
        }
        return IntegrityReport(
            verified = issues.isEmpty(),
            hashVerified = sawDigest && issues.isEmpty(),
            checkedFiles = checked,
            totalExpected = expected.size,
            totalBytes = totalBytes,
            issues = issues,
            notes = notes,
        )
    }
}
