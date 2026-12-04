package com.arachnid.runtime.data

import com.arachnid.core.LoggingLevel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LogEntry(
    val timestamp: Long,
    val level: LoggingLevel,
    val tag: String,
    val message: String,
) {
    fun format(): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(timestamp))
        return "$stamp ${level.name.padEnd(7)} [$tag] $message"
    }
}

/**
 * Append-only log with an in-memory view for the UI and a size-capped file for
 * export. Every runtime decision the user can see is written here first.
 */
class LogStore(private val directory: File) {

    private val file = File(directory, "arachnid.log")
    private val entries = ArrayDeque<LogEntry>()
    private val lock = Any()

    var minimumLevel: LoggingLevel = LoggingLevel.INFO

    fun snapshot(): List<LogEntry> = synchronized(lock) { entries.toList() }

    fun log(level: LoggingLevel, tag: String, message: String) {
        val entry = LogEntry(System.currentTimeMillis(), level, tag, message)
        synchronized(lock) {
            entries.addLast(entry)
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
            if (level.ordinal <= minimumLevel.ordinal) {
                appendToFile(entry)
            }
        }
    }

    fun info(tag: String, message: String) = log(LoggingLevel.INFO, tag, message)
    fun warn(tag: String, message: String) = log(LoggingLevel.WARN, tag, message)
    fun error(tag: String, message: String) = log(LoggingLevel.ERROR, tag, message)

    fun exportText(): String {
        val header = buildString {
            appendLine("# Arachnid diagnostics log")
            appendLine("# exported ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine()
        }
        return header + synchronized(lock) { entries.joinToString("\n") { it.format() } }
    }

    fun tail(limit: Int): String =
        synchronized(lock) { entries.takeLast(limit).joinToString("\n") { it.format() } }

    private fun appendToFile(entry: LogEntry) {
        try {
            directory.mkdirs()
            if (file.length() > MAX_FILE_BYTES) {
                val previous = File(directory, "arachnid.log.1")
                if (previous.exists()) previous.delete()
                file.renameTo(previous)
            }
            file.appendText(entry.format() + "\n")
        } catch (error: Exception) {
            // Logging must never take the app down.
            android.util.Log.w("ArachnidLog", "cannot append to log file: ${error.message}")
        }
    }

    private companion object {
        const val MAX_ENTRIES = 2000
        const val MAX_FILE_BYTES = 2L * 1024 * 1024
    }
}
