package com.arachnid.core

import kotlinx.serialization.Serializable

/**
 * Game-specific installation validation.
 *
 * The runtime supports one primary title, described by a [GameDefinition] that
 * records *why* every expectation exists (`evidence`) and whether it has been
 * confirmed by a source (`confirmed`). Validation only ever reports what the
 * files on disk prove; it never upgrades a stage on its own.
 *
 * The stages deliberately separate facts that are routinely conflated:
 *
 *  - files were found                 ([InstallStage.FILES_DETECTED])
 *  - the installation looks complete  ([InstallStage.INSTALLATION_VALIDATED])
 *  - the runtime pieces are present   ([InstallStage.RUNTIME_READY])
 *  - a launch was attempted           ([InstallStage.LAUNCH_ATTEMPTED])
 *  - the game actually produced frames ([InstallStage.BOOTED])
 *
 * Only the last two come from execution, and [GameInstallValidator.withAttempt]
 * refuses to invent them.
 */

@Serializable
enum class DrmKind(val label: String) {
    NONE("No DRM recorded"),
    STEAM("Steam"),
    OTHER("Other DRM"),
    UNKNOWN("Not established"),
}

@Serializable
enum class GameFileRole(val label: String) {
    EXECUTABLE("Game executable"),
    LAUNCHER("Launcher"),
    ENGINE_LIBRARY("Engine library"),
    GRAPHICS_LIBRARY("Graphics library"),
    MIDDLEWARE_LIBRARY("Middleware library"),
    DATA_ARCHIVE("Data archive"),
    VIDEO("Video"),
    AUDIO("Audio"),
    CONFIG("Configuration"),
    UNKNOWN("Unclassified"),
}

/** One expected path. `path` is relative to the game root; `*` matches a tail. */
@Serializable
data class GameFileRequirement(
    val path: String,
    val role: GameFileRole = GameFileRole.UNKNOWN,
    val required: Boolean = true,
    val minimumBytes: Long = 0,
    /** Why the runtime expects this file. Empty means "unconfirmed guess". */
    val evidence: String = "",
    /** True only when a cited source confirms the name. */
    val confirmed: Boolean = false,
)

/** A known-good file digest used to identify a game version. None are bundled. */
@Serializable
data class GameFingerprint(
    val label: String,
    val sha256: String,
    val note: String = "",
)

@Serializable
data class GameDefinition(
    val gameId: String,
    val title: String,
    val developer: String = "",
    val publisher: String = "",
    val engine: String = "",
    val mainExecutable: String,
    val launcherExecutable: String = "",
    val expectedArchitecture: PeArchitecture = PeArchitecture.X86,
    val requiredLibraries: List<String> = emptyList(),
    val requiredImports: List<String> = emptyList(),
    val requiredFiles: List<GameFileRequirement> = emptyList(),
    val optionalFiles: List<GameFileRequirement> = emptyList(),
    val fingerprints: List<GameFingerprint> = emptyList(),
    val drm: DrmKind = DrmKind.UNKNOWN,
    /** Runtime component ids the launch planner needs; matches the catalogue. */
    val runtimeComponents: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val sources: List<String> = emptyList(),
)

/** One file observed in the user's selected directory. */
@Serializable
data class InventoryFile(val path: String, val sizeBytes: Long)

@Serializable
data class InstallInventory(val files: List<InventoryFile> = emptyList()) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }
}

/** What the PE inspector established about the main executable. */
@Serializable
data class ExecutableFacts(
    val relativePath: String = "",
    val architecture: PeArchitecture = PeArchitecture.UNKNOWN,
    val imports: List<String> = emptyList(),
    val subsystemName: String = "",
    val sha256: String = "",
)

/** Whether a runtime component is installed and verified. */
@Serializable
data class RuntimeReadiness(
    val componentId: String,
    val verified: Boolean,
    val detail: String = "",
)

@Serializable
enum class InstallStage(val rank: Int, val label: String, val description: String) {
    NO_FILES(0, "No files", "No supported game files were found in the selected folder."),
    FILES_DETECTED(1, "Files detected", "At least one expected game file is present; the installation is not complete."),
    INSTALLATION_VALIDATED(2, "Installation validated", "Every required file is present and the executable matches the expected architecture."),
    RUNTIME_READY(3, "Runtime ready", "The required compatibility components are installed and verified."),
    LAUNCH_ATTEMPTED(4, "Launch attempted", "A launch was attempted and its outcome was recorded."),
    BOOTED(5, "Game booted", "The game produced frames and its output was captured."),
}

@Serializable
data class FoundFile(
    val path: String,
    val sizeBytes: Long,
    val role: GameFileRole,
    val matchedRequirement: String,
)

@Serializable
data class MissingFile(
    val path: String,
    val role: GameFileRole,
    val required: Boolean,
    val reason: String,
    val confirmed: Boolean,
    val evidence: String,
)

@Serializable
data class ExtensionCount(val extension: String, val count: Int)

@Serializable
data class VersionGuess(
    val label: String = "Unknown",
    val identified: Boolean = false,
    val reason: String = "No verified fingerprint matched the main executable.",
)

@Serializable
data class InstallationReport(
    val gameId: String,
    val stage: InstallStage = InstallStage.NO_FILES,
    val foundFiles: List<FoundFile> = emptyList(),
    val missingFiles: List<MissingFile> = emptyList(),
    val unsupportedFiles: List<String> = emptyList(),
    val unrecognisedExtensions: List<ExtensionCount> = emptyList(),
    val version: VersionGuess = VersionGuess(),
    val mainExecutable: String = "",
    val architectureFinding: String = "Not inspected.",
    val importFindings: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val blocking: List<String> = emptyList(),
    val evidence: List<String> = emptyList(),
    val totalBytes: Long = 0,
    val scannedFiles: Int = 0,
    val runtime: List<RuntimeReadiness> = emptyList(),
) {
    val requiredMissing: List<MissingFile> get() = missingFiles.filter { it.required }
    val canAttemptLaunch: Boolean get() = stage == InstallStage.RUNTIME_READY || stage == InstallStage.LAUNCH_ATTEMPTED
}

object GameInstallValidator {

    /**
     * Files that are never part of an installation the runtime can use, with the
     * reason they are reported instead of silently ignored.
     */
    private val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "iso", "cab", "tar", "gz", "001")
    private val KNOWN_EXTENSIONS = setOf(
        "exe", "dll", "usm", "bik", "bnk", "wem", "wav", "ogg", "txt", "ini", "cfg", "xml",
        "dat", "pak", "bin", "dds", "tga", "lua", "json", "log", "cfg4", "reg", "lic",
    )
    private const val MAX_UNRECOGNISED = 8

    /** Lower-cased, forward-slash, no leading or trailing separator. */
    fun normalize(path: String): String {
        var value = path.replace('\\', '/')
        while (value.startsWith("./")) value = value.removePrefix("./")
        value = value.trim('/')
        while (value.contains("//")) value = value.replace("//", "/")
        return value.lowercase()
    }

    fun extensionOf(path: String): String {
        val name = normalize(path).substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1)
    }

    fun fileNameOf(path: String): String = normalize(path).substringAfterLast('/')

    /**
     * A requirement matches a file when the normalised paths are equal, when the
     * requirement names a trailing wildcard, or when the requirement is a bare
     * file name that appears anywhere in the tree.
     */
    fun matches(requirement: String, file: String): Boolean {
        val pattern = normalize(requirement)
        val candidate = normalize(file)
        if (pattern.isEmpty() || candidate.isEmpty()) return false
        if (pattern.contains('*')) {
            val prefix = pattern.substringBefore('*')
            val suffix = pattern.substringAfter('*')
            // A requirement is relative to the game root, but the user may have
            // selected a parent folder, so the pattern may match below any
            // directory boundary.
            var remainder: String = candidate
            while (true) {
                if (remainder.length >= prefix.length + suffix.length &&
                    remainder.startsWith(prefix) && remainder.endsWith(suffix)
                ) {
                    return true
                }
                val boundary = remainder.indexOf('/')
                if (boundary < 0) return false
                remainder = remainder.substring(boundary + 1)
            }
        }
        if (pattern == candidate) return true
        if (!pattern.contains('/') && fileNameOf(candidate) == pattern) return true
        return candidate.endsWith("/$pattern")
    }

    fun validate(
        definition: GameDefinition,
        inventory: InstallInventory,
        executable: ExecutableFacts? = null,
        runtime: List<RuntimeReadiness> = emptyList(),
    ): InstallationReport {
        val files = inventory.files.filter { it.path.isNotBlank() }
        val evidence = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val blocking = mutableListOf<String>()

        // ---- required and optional files -------------------------------------
        val found = mutableListOf<FoundFile>()
        val missing = mutableListOf<MissingFile>()
        val requirements = definition.requiredFiles + definition.optionalFiles

        for (requirement in requirements) {
            val match = files.firstOrNull { matches(requirement.path, it.path) }
            if (match == null) {
                missing += MissingFile(
                    path = requirement.path,
                    role = requirement.role,
                    required = requirement.required,
                    reason = "Not found in the selected folder.",
                    confirmed = requirement.confirmed,
                    evidence = requirement.evidence,
                )
            } else if (requirement.minimumBytes > 0 && match.sizeBytes < requirement.minimumBytes) {
                missing += MissingFile(
                    path = requirement.path,
                    role = requirement.role,
                    required = requirement.required,
                    reason = "Found but only ${match.sizeBytes} bytes; at least ${requirement.minimumBytes} expected.",
                    confirmed = requirement.confirmed,
                    evidence = requirement.evidence,
                )
            } else {
                found += FoundFile(
                    path = match.path,
                    sizeBytes = match.sizeBytes,
                    role = requirement.role,
                    matchedRequirement = requirement.path,
                )
            }
        }

        // The main executable is resolved separately: it may not be listed in
        // requiredFiles, and its location determines whether we found a game.
        val mainName = fileNameOf(definition.mainExecutable)
        val mainFile = files
            .filter { fileNameOf(it.path) == mainName }
            .minByOrNull { it.path.count { character -> character == '/' } }
        val launcherName = fileNameOf(definition.launcherExecutable)
        val launcherFile = if (launcherName.isBlank()) null else files.firstOrNull { fileNameOf(it.path) == launcherName }

        if (mainFile == null) {
            blocking += "The main executable `${definition.mainExecutable}` was not found in the selected folder. " +
                "Select the folder that contains the installed game, not a parent folder or an archive."
        } else {
            evidence += "pe: main executable found at `${mainFile.path}` (${mainFile.sizeBytes} bytes)"
            if (launcherFile != null) {
                evidence += "files: launcher `${launcherFile.path}` present"
            }
        }

        // ---- architecture and imports ----------------------------------------
        var architectureOk = false
        val architectureFinding: String
        if (executable != null && executable.architecture != PeArchitecture.UNKNOWN) {
            architectureOk = executable.architecture == definition.expectedArchitecture
            architectureFinding = if (architectureOk) {
                "${definition.expectedArchitecture.label} as expected."
            } else {
                "${executable.architecture.label}; this title expects ${definition.expectedArchitecture.label}."
            }
            if (architectureOk) {
                evidence += "pe: architecture ${definition.expectedArchitecture.label} confirmed"
            } else {
                blocking += "The main executable is ${executable.architecture.label} but `${definition.title}` " +
                    "ships as ${definition.expectedArchitecture.label}. This is a different build, so the " +
                    "compatibility work does not apply to it."
            }
        } else if (mainFile != null) {
            architectureFinding = "The executable could not be inspected, so its architecture is unconfirmed."
            warnings += "The main executable could not be inspected; architecture is unconfirmed."
        } else {
            architectureFinding = "No executable to inspect."
        }

        // Import findings are advisory: a missing import can mean a protected or
        // patched build, which is a reason to warn rather than to refuse.
        val importFindings = mutableListOf<String>()
        definition.requiredImports.forEach { required ->
            val present = executable?.imports?.any { it.equals(required, ignoreCase = true) } == true
            importFindings += if (present) {
                "Imports `$required` as documented."
            } else {
                "Does not import `$required`. The executable may be packed, patched, or a different build; " +
                    "the graphics path cannot be confirmed."
            }
            if (!present) {
                warnings += "Import of `$required` was not observed in the executable."
            }
        }

        // ---- runtime readiness ------------------------------------------------
        val pendingComponents = definition.runtimeComponents.filter { id ->
            runtime.none { it.componentId == id && it.verified }
        }
        if (definition.runtimeComponents.isNotEmpty()) {
            if (pendingComponents.isEmpty()) {
                evidence += "runtime: ${definition.runtimeComponents.size} required components installed and verified"
            } else {
                blocking += "Required runtime components are not installed or not verified: " +
                    pendingComponents.joinToString(", ") + ". Nothing can be launched without them."
            }
        }

        // ---- unexpected and unrecognised content ------------------------------
        val unsupported = mutableListOf<String>()
        val knownNames = setOf(mainName, launcherName).filter { it.isNotBlank() }.toSet()
        files.forEach { file ->
            val extension = extensionOf(file.path)
            val name = fileNameOf(file.path)
            if (requiredLibrariesAreKnown(definition, name)) return@forEach
            when {
                extension == "exe" && name !in knownNames ->
                    unsupported += "`${file.path}` is an unexpected executable; it is not part of the supported installation."
                extension in ARCHIVE_EXTENSIONS ->
                    unsupported += "`${file.path}` is an archive; extract it and select the extracted folder."
            }
        }

        val extensionCounts = files
            .map { extensionOf(it.path) }
            .filter { it.isNotEmpty() && it !in KNOWN_EXTENSIONS }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(MAX_UNRECOGNISED)
            .map { ExtensionCount(it.key, it.value) }
        if (extensionCounts.isNotEmpty()) {
            warnings += "Unrecognised file types are present (${extensionCounts.joinToString(", ") { "${it.extension}×${it.count}" }}). " +
                "They are stored untouched; the runtime does not interpret them yet."
        }

        // ---- DRM --------------------------------------------------------------
        when (definition.drm) {
            DrmKind.STEAM -> warnings += "This title ships with Steam DRM. Arachnid does not bypass DRM: the game " +
                "starts only if a Steam client running in the same Windows environment is signed in to the " +
                "account that owns it."
            DrmKind.OTHER -> warnings += "A DRM system is recorded for this title; expect the launch to fail until " +
                "the vendor's runtime is available in the Windows environment."
            DrmKind.NONE, DrmKind.UNKNOWN -> Unit
        }
        warnings += definition.notes

        // ---- version ----------------------------------------------------------
        val version = identifyVersion(definition, executable)

        // ---- stage ------------------------------------------------------------
        val requiredMissing = missing.count { it.required }
        val stage = when {
            mainFile == null -> InstallStage.NO_FILES
            requiredMissing == 0 && architectureOk && blocking.isEmpty() && pendingComponents.isEmpty() &&
                definition.runtimeComponents.isNotEmpty() -> InstallStage.RUNTIME_READY
            requiredMissing == 0 && architectureOk -> InstallStage.INSTALLATION_VALIDATED
            else -> InstallStage.FILES_DETECTED
        }
        if (stage == InstallStage.INSTALLATION_VALIDATED && definition.runtimeComponents.isNotEmpty()) {
            evidence += "install: required files complete; the runtime stage is still blocked"
        }
        if (requiredMissing > 0) {
            blocking += "$requiredMissing required file(s) are missing; the installation is incomplete."
        }

        return InstallationReport(
            gameId = definition.gameId,
            stage = stage,
            foundFiles = found,
            missingFiles = missing,
            unsupportedFiles = unsupported,
            unrecognisedExtensions = extensionCounts,
            version = version,
            mainExecutable = mainFile?.path ?: "",
            architectureFinding = architectureFinding,
            importFindings = importFindings,
            warnings = warnings.distinct(),
            blocking = blocking.distinct(),
            evidence = evidence,
            totalBytes = inventory.totalBytes,
            scannedFiles = files.size,
            runtime = runtime,
        )
    }

    private fun requiredLibrariesAreKnown(definition: GameDefinition, fileName: String): Boolean {
        if (definition.requiredLibraries.any { it.equals(fileName, ignoreCase = true) }) return true
        return definition.requiredFiles.any { fileNameOf(it.path).equals(fileName, ignoreCase = true) }
    }

    fun identifyVersion(definition: GameDefinition, executable: ExecutableFacts?): VersionGuess {
        val digest = executable?.sha256?.lowercase().orEmpty()
        if (digest.isBlank()) {
            return VersionGuess(
                reason = "The main executable was not hashed, so no fingerprint could be compared.",
            )
        }
        val match = definition.fingerprints.firstOrNull { it.sha256.lowercase() == digest }
        return if (match != null) {
            VersionGuess(label = match.label, identified = true, reason = "SHA-256 matched the recorded fingerprint.")
        } else {
            VersionGuess(
                reason = "No recorded fingerprint matches this executable. " +
                    "${definition.fingerprints.size} fingerprint(s) are known for this title; none were bundled " +
                    "from a redistributable source.",
            )
        }
    }

    /**
     * Folds a real launch attempt into a report.
     *
     * [InstallStage.LAUNCH_ATTEMPTED] requires that process creation succeeded.
     * [InstallStage.BOOTED] additionally requires `frame:` evidence, which only
     * a renderer that produced an actual frame can supply. Nothing here can
     * promote a report on its own.
     */
    fun withAttempt(
        report: InstallationReport,
        outcome: LaunchOutcome,
        evidence: List<String>,
    ): InstallationReport {
        if (outcome != LaunchOutcome.EXECUTED) {
            return report.copy(
                blocking = (report.blocking + "The last launch attempt did not start the process.").distinct(),
                evidence = report.evidence + evidence,
            )
        }
        val producedFrames = evidence.any { it.startsWith("frame:") }
        val stage = if (producedFrames) InstallStage.BOOTED else InstallStage.LAUNCH_ATTEMPTED
        return report.copy(
            stage = stage,
            evidence = (report.evidence + evidence).distinct(),
            warnings = if (!producedFrames) {
                (report.warnings + "Process creation succeeded, which is not the same as a running game; " +
                    "no rendered frame has been captured yet.").distinct()
            } else {
                report.warnings
            },
        )
    }
}
