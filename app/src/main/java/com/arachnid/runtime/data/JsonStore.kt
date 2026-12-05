package com.arachnid.runtime.data

import com.arachnid.core.ArachnidJson
import kotlinx.serialization.KSerializer
import java.io.File
import java.io.IOException

/**
 * Small atomic JSON file store.
 *
 * Writes go to a sibling temporary file that is renamed over the target, so a
 * crash mid-write cannot leave a truncated document that the next start would
 * fail to parse.
 */
class JsonStore(private val file: File) {

    fun <T> read(serializer: KSerializer<T>, fallback: T): T {
        if (!file.isFile) return fallback
        return try {
            ArachnidJson.decodeFromString(serializer, file.readText())
        } catch (error: Exception) {
            // Corrupt or incompatible data must not brick the app; keep a copy
            // for diagnostics and fall back to defaults.
            runCatching {
                file.copyTo(File(file.parentFile, file.name + ".corrupt"), overwrite = true)
            }
            fallback
        }
    }

    fun <T> write(serializer: KSerializer<T>, value: T): Boolean {
        file.parentFile?.mkdirs()
        val temporary = File(file.parentFile, file.name + ".tmp")
        return try {
            temporary.writeText(ArachnidJson.encodeToString(serializer, value))
            if (file.exists() && !file.delete()) {
                temporary.delete()
                return false
            }
            temporary.renameTo(file)
        } catch (error: IOException) {
            temporary.delete()
            false
        }
    }
}
