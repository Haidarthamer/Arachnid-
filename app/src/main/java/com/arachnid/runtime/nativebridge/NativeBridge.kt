package com.arachnid.runtime.nativebridge

import com.arachnid.core.ArachnidJson
import com.arachnid.core.ElfInspection
import com.arachnid.core.ExecCapability
import com.arachnid.core.ExtractReport
import com.arachnid.core.IntegrityReport
import com.arachnid.core.PeInspection
import com.arachnid.core.PeLoadReport
import com.arachnid.core.ProcessOutcome
import com.arachnid.core.ProcessRequest
import com.arachnid.core.DeviceSnapshot
import com.arachnid.core.VulkanSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Thin, defensive wrapper around the native library.
 *
 * Every native call returns JSON; a native failure returns either an error
 * document or a thrown exception. Both are converted into a [NativeResult] so
 * the UI can never crash on a native problem.
 */
object NativeBridge {

    private const val LIBRARY = "arachnid_native"

    val loadFailure: String? = try {
        System.loadLibrary(LIBRARY)
        null
    } catch (throwable: Throwable) {
        "${throwable.javaClass.simpleName}: ${throwable.message ?: "no detail"}"
    }

    val isLoaded: Boolean get() = loadFailure == null

    private external fun nativeVersion(): String
    private external fun nativeInspectPeFile(path: String): String
    private external fun nativeInspectPeFd(fd: Int, declaredSize: Long): String
    private external fun nativeDeviceSnapshot(internalDir: String, externalDir: String): String
    private external fun nativeVulkanProbe(): String
    private external fun nativeRunProcess(requestJson: String): String
    private external fun nativeProbeExecCapability(directory: String, appWritable: Boolean): String
    private external fun nativeExtractArchive(archivePath: String, destination: String, overwrite: Boolean): String
    private external fun nativeExtractTarGz(archivePath: String, destination: String, overwrite: Boolean): String
    private external fun nativeInspectElfFile(path: String): String
    private external fun nativeLoadPe32File(path: String): String
    private external fun nativeVerifyIntegrity(root: String, manifestJson: String): String
    private external fun nativeSha256File(path: String): String
    private external fun nativeSanitizeArchivePath(path: String): String

    sealed interface NativeResult<out T> {
        data class Success<T>(val value: T) : NativeResult<T>
        data class Failure(val code: String, val detail: String) : NativeResult<Nothing>
    }

    // ------------------------------------------------------------------ helpers

    private inline fun <T> guarded(block: () -> T): NativeResult<T> =
        if (!isLoaded) {
            NativeResult.Failure("LIBRARY_NOT_LOADED", loadFailure ?: "lib$LIBRARY.so could not be loaded.")
        } else {
            try {
                NativeResult.Success(block())
            } catch (error: UnsatisfiedLinkError) {
                NativeResult.Failure("LINK_ERROR", error.message ?: "JNI symbol missing.")
            } catch (error: Throwable) {
                NativeResult.Failure("NATIVE_EXCEPTION", "${error.javaClass.simpleName}: ${error.message ?: ""}")
            }
        }

    /** Decodes a native JSON document, converting an `ok:false` payload into a failure. */
    private inline fun <reified T> decode(document: String): NativeResult<T> {
        return try {
            val element = Json.parseToJsonElement(document).jsonObject
            val ok = element["ok"]?.jsonPrimitive?.content
            val errorCode = element["errorCode"]?.jsonPrimitive?.content
            if (ok == "false" && errorCode != null) {
                val detail = element["errorDetail"]?.jsonPrimitive?.content ?: ""
                NativeResult.Failure(errorCode, detail)
            } else {
                NativeResult.Success(ArachnidJson.decodeFromString<T>(document))
            }
        } catch (error: Throwable) {
            NativeResult.Failure("DECODE_ERROR", "${error.javaClass.simpleName}: ${error.message ?: ""} :: $document")
        }
    }

    // ------------------------------------------------------------- public surface

    fun version(): String = when (val result = guarded { nativeVersion() }) {
        is NativeResult.Success -> result.value
        is NativeResult.Failure -> "unavailable (${result.code})"
    }

    fun inspectExecutableFile(path: String): NativeResult<PeInspection> =
        guarded { nativeInspectPeFile(path) }.flatMap { decode<PeInspection>(it) }

    fun inspectExecutableDescriptor(fd: Int, declaredSize: Long): NativeResult<PeInspection> =
        guarded { nativeInspectPeFd(fd, declaredSize) }.flatMap { decode<PeInspection>(it) }

    fun deviceSnapshot(internalDir: String, externalDir: String): NativeResult<DeviceSnapshot> =
        guarded { nativeDeviceSnapshot(internalDir, externalDir) }.flatMap { decode<DeviceSnapshot>(it) }

    fun vulkanProbe(): NativeResult<VulkanSnapshot> =
        guarded { nativeVulkanProbe() }.flatMap { decode<VulkanSnapshot>(it) }

    fun runProcess(request: ProcessRequest): NativeResult<ProcessOutcome> =
        guarded { nativeRunProcess(ArachnidJson.encodeToString(ProcessRequest.serializer(), request)) }
            .flatMap { decode<ProcessOutcome>(it) }

    fun probeExecCapability(directory: String, appWritable: Boolean): NativeResult<ExecCapability> =
        guarded { nativeProbeExecCapability(directory, appWritable) }.flatMap { decode<ExecCapability>(it) }

    fun extractArchive(archivePath: String, destination: String, overwrite: Boolean): NativeResult<ExtractReport> =
        guarded { nativeExtractArchive(archivePath, destination, overwrite) }.flatMap { decode<ExtractReport>(it) }

    /** Extracts a .tar.gz artifact (used for upstream release archives such as DXVK). */
    fun extractTarGz(archivePath: String, destination: String, overwrite: Boolean = false): NativeResult<ExtractReport> =
        guarded { nativeExtractTarGz(archivePath, destination, overwrite) }.flatMap { decode<ExtractReport>(it) }

    /** Reads an ELF header so an ARM64 binary can be proven ARM64 before it is installed. */
    fun inspectElfFile(path: String): NativeResult<ElfInspection> =
        guarded { nativeInspectElfFile(path) }.flatMap { decode<ElfInspection>(it) }

    /**
     * Maps a 32-bit PE and lists every import that cannot be bound. This is the
     * honest measurement of how far execution can get: the image lays out, and
     * the symbols Win32 would have to provide are named.
     */
    fun loadPe32Image(path: String): NativeResult<PeLoadReport> =
        guarded { nativeLoadPe32File(path) }.flatMap { decode<PeLoadReport>(it) }

    fun verifyIntegrity(root: String, manifestJson: String): NativeResult<IntegrityReport> =
        guarded { nativeVerifyIntegrity(root, manifestJson) }.flatMap { decode<IntegrityReport>(it) }

    fun sha256File(path: String): NativeResult<String> =
        guarded { nativeSha256File(path) }.flatMap { document ->
            if (document.startsWith("{")) {
                NativeResult.Failure("HASH_ERROR", document)
            } else {
                NativeResult.Success(document)
            }
        }

    fun sanitizeArchivePath(path: String): NativeResult<String> = guarded { nativeSanitizeArchivePath(path) }
        .flatMap { document ->
            val element = runCatching { Json.parseToJsonElement(document).jsonObject }.getOrNull()
            val ok = element?.get("ok")?.jsonPrimitive?.content
            val sanitized = element?.get("path")?.jsonPrimitive?.content
            if (ok == "true" && sanitized != null) {
                NativeResult.Success(sanitized)
            } else {
                NativeResult.Failure(
                    element?.get("errorCode")?.jsonPrimitive?.content ?: "UNKNOWN",
                    element?.get("errorDetail")?.jsonPrimitive?.content ?: document,
                )
            }
        }

    private inline fun <T, R> NativeResult<T>.flatMap(transform: (T) -> NativeResult<R>): NativeResult<R> =
        when (this) {
            is NativeResult.Success -> transform(value)
            is NativeResult.Failure -> this
        }
}
