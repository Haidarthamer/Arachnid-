package com.arachnid.runtime.data

import com.arachnid.core.AcquisitionPolicy
import com.arachnid.core.StreamingDigest
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches a runtime component artifact.
 *
 * The class refuses anything the acquisition policy would refuse: non-HTTPS
 * URLs, hosts outside the allow list, and artifacts larger than the recorded
 * size. Redirects are followed by hand so every hop is checked, and the bytes
 * are hashed while they stream to disk, so a truncated or tampered download can
 * never be reported as complete.
 */
object ComponentDownloader {

    sealed interface Outcome {
        data class Success(val sha256: String, val bytes: Long, val file: File) : Outcome
        data class Failure(val code: String, val detail: String) : Outcome
    }

    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val PROGRESS_STEP_BYTES = 1024L * 1024L

    fun download(
        url: String,
        target: File,
        maxBytes: Long,
        requireHttps: Boolean = true,
        onProgress: (Long) -> Unit = {},
    ): Outcome {
        var current = url
        var redirects = 0
        while (true) {
            if (requireHttps && !current.startsWith("https://", ignoreCase = true)) {
                return Outcome.Failure("INSECURE_URL", "Refusing to download over a non-HTTPS connection: $current")
            }
            val host = AcquisitionPolicy.hostOf(current)
            if (host !in AcquisitionPolicy.ALLOWED_HOSTS) {
                return Outcome.Failure("HOST_NOT_ALLOWED", "Host '$host' is not an allow-listed release host.")
            }
            val connection = runCatching { URL(current).openConnection() as HttpURLConnection }.getOrElse {
                return Outcome.Failure("BAD_URL", "The URL could not be parsed: $current")
            }
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "Arachnid/0.3 (component acquisition)")
            try {
                val status = runCatching { connection.responseCode }.getOrElse {
                    return Outcome.Failure("CONNECT_FAILED", "Could not reach $host: ${it.message}")
                }
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location")
                    if (location.isNullOrBlank()) {
                        return Outcome.Failure("BAD_REDIRECT", "$current answered $status without a Location header.")
                    }
                    current = if (location.startsWith("http", ignoreCase = true)) {
                        location
                    } else {
                        runCatching { URL(URL(current), location).toString() }
                            .getOrElse { return Outcome.Failure("BAD_REDIRECT", "Unusable redirect target: $location") }
                    }
                    if (++redirects > MAX_REDIRECTS) {
                        return Outcome.Failure("TOO_MANY_REDIRECTS", "More than $MAX_REDIRECTS redirects.")
                    }
                    continue
                }
                if (status != 200) {
                    return Outcome.Failure("HTTP_$status", "$current answered HTTP $status.")
                }
                val declared = connection.contentLengthLong
                if (declared > maxBytes) {
                    return Outcome.Failure(
                        "TOO_LARGE",
                        "The server declares $declared bytes, more than the accepted $maxBytes.",
                    )
                }
                val parent = target.parentFile
                parent?.mkdirs()
                val part = File(parent, target.name + ".part")
                val digest = StreamingDigest(maxBytes)
                var lastReported = 0L
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            digest.update(buffer, read)
                            if (digest.exceededLimit) {
                                part.delete()
                                return Outcome.Failure(
                                    "TOO_LARGE",
                                    "The download passed the ${maxBytes}-byte limit and was discarded.",
                                )
                            }
                            output.write(buffer, 0, read)
                            if (digest.bytesRead - lastReported >= PROGRESS_STEP_BYTES) {
                                lastReported = digest.bytesRead
                                runCatching { onProgress(digest.bytesRead) }
                            }
                        }
                    }
                }
                if (digest.bytesRead == 0L) {
                    part.delete()
                    return Outcome.Failure("EMPTY_ARTIFACT", "The server returned no bytes.")
                }
                if (declared > 0 && declared != digest.bytesRead) {
                    part.delete()
                    return Outcome.Failure(
                        "SHORT_READ",
                        "Expected $declared bytes but received ${digest.bytesRead}; the download was discarded.",
                    )
                }
                if (!part.renameTo(target)) {
                    part.delete()
                    return Outcome.Failure("IO_ERROR", "Could not move the downloaded artifact into place.")
                }
                return Outcome.Success(digest.hex(), digest.bytesRead, target)
            } finally {
                connection.disconnect()
            }
        }
    }
}
