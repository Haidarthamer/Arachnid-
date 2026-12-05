package com.arachnid.runtime.data

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.arachnid.core.Digest
import com.arachnid.core.PathPolicy
import com.arachnid.core.PeInspection
import com.arachnid.runtime.nativebridge.NativeBridge
import java.io.File

data class ScannedExecutable(
    val displayName: String,
    val uri: String,
    val sizeBytes: Long,
    val inspection: PeInspection?,
    val inspectionError: String = "",
    val sha256: String = "",
)

data class ScanOutcome(
    val executables: List<ScannedExecutable>,
    val skipped: List<String>,
    val totalScanned: Int,
)

/**
 * Reads user-selected Windows binaries without copying or modifying them.
 *
 * The primary path hands the descriptor straight to the native inspector, so a
 * large executable is never buffered in the Java heap. Hashing is bounded and
 * skipped (with a stated reason) when a file is too large.
 */
object ImportService {

    const val MAX_HASH_BYTES = 256L * 1024 * 1024
    private const val MAX_SCAN_DEPTH = 4
    private const val MAX_SCAN_FILES = 4000
    private const val MAX_CANDIDATES = 200
    const val MAX_INVENTORY_DEPTH = 6
    const val MAX_INVENTORY_ENTRIES = 20000

    fun displayName(context: Context, uri: Uri): String {
        if (uri.scheme == "file") return File(uri.path ?: "").name
        var name = uri.lastPathSegment ?: "selected file"
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor: Cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) {
                    val value = cursor.getString(index)
                    if (!value.isNullOrBlank()) name = value
                }
            }
        }
        return name
    }

    fun sizeOf(context: Context, uri: Uri): Long {
        if (uri.scheme == "file") return File(uri.path ?: "").length()
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor: Cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    size = cursor.getLong(index)
                }
            }
        }
        return size
    }

    fun inspect(context: Context, uri: Uri): Pair<PeInspection?, String> {
        val descriptor = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            ?: return null to "The selected file cannot be opened for reading."
        return descriptor.use { parcel ->
            when (val result = NativeBridge.inspectExecutableDescriptor(parcel.fd, parcel.statSize)) {
                is NativeBridge.NativeResult.Success -> result.value to ""
                is NativeBridge.NativeResult.Failure -> null to "${result.code}: ${result.detail}"
            }
        }
    }

    fun hash(context: Context, uri: Uri, sizeBytes: Long): String {
        if (sizeBytes > MAX_HASH_BYTES) return ""
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull() ?: return ""
        return stream.use { input ->
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > MAX_HASH_BYTES) return ""
                digest.update(buffer, 0, read)
            }
            Digest.toHex(digest.digest())
        }
    }

    /**
     * Scans a SAF tree for Windows executables. Directories are walked breadth
     * first with depth and count limits so a pathological tree cannot hang the
     * UI thread or exhaust memory.
     */
    fun scanTree(context: Context, treeUri: Uri): ScanOutcome {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return ScanOutcome(emptyList(), listOf("The selected directory could not be opened."), 0)
        val executables = mutableListOf<ScannedExecutable>()
        val skipped = mutableListOf<String>()
        var visited = 0

        fun walk(directory: DocumentFile, depth: Int) {
            if (depth > MAX_SCAN_DEPTH) return
            val children = runCatching { directory.listFiles() }.getOrNull() ?: return
            for (child in children) {
                if (visited >= MAX_SCAN_FILES) {
                    skipped += "Scan stopped after $MAX_SCAN_FILES entries."
                    return
                }
                visited++
                if (child.isDirectory) {
                    walk(child, depth + 1)
                    continue
                }
                val name = child.name ?: continue
                if (!PathPolicy.looksLikeWindowsBinary(name)) continue
                if (PathPolicy.extensionOf(name) != "exe") continue
                if (executables.size >= MAX_CANDIDATES) {
                    skipped += "More than $MAX_CANDIDATES executables found; use the single-file import."
                    return
                }
                val (inspection, inspectionError) = inspect(context, child.uri)
                if (inspection == null || !inspection.valid) {
                    skipped += "$name: ${inspectionError.ifBlank { inspection?.errorDetail ?: "not a PE image" }}"
                    continue
                }
                executables += ScannedExecutable(
                    displayName = name,
                    uri = child.uri.toString(),
                    sizeBytes = child.length(),
                    inspection = inspection,
                )
            }
        }

        walk(root, 0)
        return ScanOutcome(executables, skipped, visited)
    }
}

/** One file in a user-selected tree, relative to the selected root. */
data class InventoryEntry(
    val relativePath: String,
    val sizeBytes: Long,
    val uri: String,
)

data class InventoryOutcome(
    val entries: List<InventoryEntry>,
    val truncated: Boolean,
    val notes: List<String>,
)

/**
 * Builds a file inventory of a selected tree for installation validation.
 *
 * This walks deeper than [scanTree] because a Windows installation keeps its
 * libraries and video next to the executable, and reports rather than hides the
 * limits it hits: a truncated inventory is a stated fact, never a silent one.
 */
fun inventoryOf(context: Context, treeUri: Uri): InventoryOutcome {
    val root = DocumentFile.fromTreeUri(context, treeUri)
        ?: return InventoryOutcome(emptyList(), false, listOf("The selected directory could not be opened."))
    val entries = mutableListOf<InventoryEntry>()
    val notes = mutableListOf<String>()
    var visited = 0
    var truncated = false

    fun walk(directory: DocumentFile, prefix: String, depth: Int) {
        if (truncated) return
        if (depth > ImportService.MAX_INVENTORY_DEPTH) {
            truncated = true
            notes += "Inventory stopped at ${ImportService.MAX_INVENTORY_DEPTH} directory levels."
            return
        }
        val children = runCatching { directory.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (entries.size >= ImportService.MAX_INVENTORY_ENTRIES) {
                truncated = true
                notes += "Inventory stopped after ${ImportService.MAX_INVENTORY_ENTRIES} files."
                return
            }
            visited++
            val name = child.name ?: continue
            val path = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                walk(child, path, depth + 1)
            } else {
                entries += InventoryEntry(path, child.length(), child.uri.toString())
            }
        }
    }

    walk(root, "", 0)
    notes += "Inventoried ${entries.size} file(s) after visiting $visited entries."
    return InventoryOutcome(entries, truncated, notes)
}
