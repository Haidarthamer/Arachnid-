package com.arachnid.core

/**
 * Archive and import path policy.
 *
 * This is the Kotlin counterpart of `sanitizeArchivePath` in the native layer.
 * Both are used: the Kotlin copy lets the UI reject a plan before touching the
 * filesystem or the native library, and the native copy is the enforcement point
 * that runs immediately before a write. The rules are identical, and
 * `PathPolicyTest` pins the behaviour on both sides of the boundary.
 */
object PathPolicy {

    private val controlCharacters = Regex("[\\u0000-\\u001F\\u007F]")
    private val illegalWindowsCharacters = Regex("[<>:\"|?*]")
    private val reservedNames = setOf("CON", "PRN", "AUX", "NUL") +
        (1..9).flatMap { listOf("COM$it", "LPT$it") }

    sealed interface Result {
        data class Accepted(val normalized: String) : Result
        data class Rejected(val reason: String) : Result
    }

    fun sanitize(rawPath: String, maxLength: Int = 512, maxComponents: Int = 32): Result {
        if (rawPath.isEmpty()) return Result.Rejected("Entry path is empty.")
        if (rawPath.length > maxLength) return Result.Rejected("Entry path exceeds $maxLength characters.")
        if (controlCharacters.containsMatchIn(rawPath)) {
            return Result.Rejected("Entry path contains a control character.")
        }
        var normalized = rawPath.replace('\\', '/')
        while (normalized.length > 1 && normalized.endsWith('/')) {
            normalized = normalized.dropLast(1)
        }
        if (normalized.isEmpty() || normalized == ".") {
            return Result.Rejected("Entry path is empty after normalisation.")
        }
        if (normalized.startsWith("/")) return Result.Rejected("Absolute path rejected: $normalized")
        if (normalized.startsWith("//")) return Result.Rejected("UNC-style path rejected: $normalized")
        if (normalized.length >= 2 && normalized[1] == ':' && normalized[0].isLetter()) {
            return Result.Rejected("Drive-qualified path rejected: $normalized")
        }
        val components = normalized.split('/')
        if (components.size > maxComponents) {
            return Result.Rejected("Entry path has more than $maxComponents components.")
        }
        for (component in components) {
            if (component.isEmpty()) return Result.Rejected("Entry path contains an empty component: $normalized")
            if (component == "." || component == "..") {
                return Result.Rejected("Traversal component rejected: $normalized")
            }
            if (component.length > 255) return Result.Rejected("Component too long: $component")
            if (component.endsWith(" ") || component.endsWith(".")) {
                return Result.Rejected("Component ends with a space or dot: $component")
            }
            if (illegalWindowsCharacters.containsMatchIn(component)) {
                return Result.Rejected("Component contains a character Windows rejects: $component")
            }
            val stem = component.substringBefore('.').uppercase()
            if (stem.isNotEmpty() && reservedNames.contains(stem)) {
                return Result.Rejected("Reserved Windows device name: $component")
            }
        }
        return Result.Accepted(normalized)
    }

    fun isAcceptable(rawPath: String): Boolean = sanitize(rawPath) is Result.Accepted

    /** Lower-case extension without the dot, or an empty string. */
    fun extensionOf(name: String): String {
        val index = name.lastIndexOf('.')
        if (index <= 0 || index == name.length - 1) return ""
        return name.substring(index + 1).lowercase()
    }

    val windowsExecutableExtensions = setOf("exe", "dll", "sys", "bat", "cmd", "msi")

    fun looksLikeWindowsBinary(name: String): Boolean = extensionOf(name) in windowsExecutableExtensions

    /** Names that strongly suggest the primary launcher of a game install. */
    private val launcherHints = listOf("launcher", "setup", "unins", "uninstall", "config", "crash", "redist")

    /**
     * Scores a candidate executable from a scanned directory so the library can
     * pre-select a plausible launcher. This is a heuristic for the *import* step
     * only; it never determines what the runtime does.
     */
    fun guessPrimaryExecutable(candidates: List<Pair<String, Long>>): Pair<String, Long>? {
        if (candidates.isEmpty()) return null
        return candidates
            .filter { extensionOf(it.first) == "exe" }
            .sortedWith(
                compareByDescending<Pair<String, Long>> { candidate ->
                    launcherHints.none { hint -> candidate.first.lowercase().contains(hint) }
                }.thenByDescending { it.second },
            )
            .firstOrNull()
    }
}
