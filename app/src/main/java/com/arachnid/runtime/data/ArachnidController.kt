package com.arachnid.runtime.data

import android.app.Application
import android.net.Uri
import com.arachnid.core.AcquisitionPolicy
import com.arachnid.core.ContainerRuntime
import com.arachnid.core.ContainerState
import com.arachnid.core.StreamingDigest
import com.arachnid.core.RuntimeStackPreflight
import com.arachnid.core.StackReadiness
import com.arachnid.core.ArachnidJson
import com.arachnid.core.ComponentSelfTests
import com.arachnid.core.DownloadDecision
import com.arachnid.core.InstallPhase
import com.arachnid.core.InstallRecord
import com.arachnid.core.InstallTransaction
import com.arachnid.core.SelfTestFacts
import com.arachnid.core.SelfTestPlan
import com.arachnid.core.SelfTestResult
import com.arachnid.core.AppSettings
import com.arachnid.core.CompatibilityRules
import com.arachnid.core.CompatibilityStatus
import com.arachnid.core.ComponentFile
import com.arachnid.core.Digest
import com.arachnid.core.DrmKind
import com.arachnid.core.ExecCapability
import com.arachnid.core.ExecutableFacts
import com.arachnid.core.GameDefinition
import com.arachnid.core.GameInstallValidator
import com.arachnid.core.InstallInventory
import com.arachnid.core.InstallationReport
import com.arachnid.core.InventoryFile
import com.arachnid.core.RuntimeReadiness
import com.arachnid.core.GameEntry
import com.arachnid.core.GameProfile
import com.arachnid.core.InstallAction
import com.arachnid.core.InstalledComponent
import com.arachnid.core.IntegrityState
import com.arachnid.core.LaunchAttempt
import com.arachnid.core.LaunchOutcome
import com.arachnid.core.LaunchPlanner
import com.arachnid.core.LaunchStep
import com.arachnid.core.LoggingLevel
import com.arachnid.core.PeArchitecture
import com.arachnid.core.ProcessRequest
import com.arachnid.core.RuntimeCatalog
import com.arachnid.core.RuntimeComponentManifest
import com.arachnid.core.RuntimeValidator
import com.arachnid.core.StepStatus
import com.arachnid.core.DeviceSnapshot
import com.arachnid.core.VulkanSnapshot
import com.arachnid.runtime.nativebridge.NativeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.util.UUID

/**
 * Single owner of application state.
 *
 * Everything the screens display is produced here from real sources: files on
 * disk, the native library, or the Android APIs. When a value cannot be
 * established, the state records why instead of inventing a plausible number.
 */
class ArachnidController(private val application: Application) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val filesDir: File = application.filesDir
    private val externalDir: File? = application.getExternalFilesDir(null)
    private val runtimeDir = File(filesDir, "runtime")
    private val stateDir = File(filesDir, "state")

    val logs = LogStore(File(filesDir, "logs"))

    private val settingsStore = JsonStore(File(stateDir, "settings.json"))
    private val gamesStore = JsonStore(File(stateDir, "games.json"))
    private val profilesStore = JsonStore(File(stateDir, "profiles.json"))
    private val installedStore = JsonStore(File(stateDir, "installed.json"))
    private val attemptsStore = JsonStore(File(stateDir, "launch-attempts.json"))

    private val _settings = MutableStateFlow(settingsStore.read(AppSettings.serializer(), AppSettings()))
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _games = MutableStateFlow(gamesStore.read(ListSerializer(GameEntry.serializer()), emptyList()))
    val games: StateFlow<List<GameEntry>> = _games.asStateFlow()

    private val _profiles = MutableStateFlow(
        profilesStore.read(MapSerializer(String.serializer(), GameProfile.serializer()), emptyMap()),
    )
    val profiles: StateFlow<Map<String, GameProfile>> = _profiles.asStateFlow()

    private val _catalog = MutableStateFlow(RuntimeCatalog())
    val catalog: StateFlow<RuntimeCatalog> = _catalog.asStateFlow()

    private val _catalogProblems = MutableStateFlow<List<String>>(emptyList())
    val catalogProblems: StateFlow<List<String>> = _catalogProblems.asStateFlow()

    private val _installed = MutableStateFlow(
        installedStore.read(ListSerializer(InstalledComponent.serializer()), emptyList()),
    )
    val installed: StateFlow<List<InstalledComponent>> = _installed.asStateFlow()

    private val _attempts = MutableStateFlow(
        attemptsStore.read(ListSerializer(LaunchAttempt.serializer()), emptyList()),
    )
    val attempts: StateFlow<List<LaunchAttempt>> = _attempts.asStateFlow()

    private val _device = MutableStateFlow<DeviceSnapshot?>(null)
    val device: StateFlow<DeviceSnapshot?> = _device.asStateFlow()

    private val _vulkan = MutableStateFlow<VulkanSnapshot?>(null)
    val vulkan: StateFlow<VulkanSnapshot?> = _vulkan.asStateFlow()

    private val _execCapability = MutableStateFlow<ExecCapability?>(null)
    val execCapability: StateFlow<ExecCapability?> = _execCapability.asStateFlow()

    private val _busyMessage = MutableStateFlow<String?>(null)
    val busyMessage: StateFlow<String?> = _busyMessage.asStateFlow()

    private val _statusMessage = MutableStateFlow("")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _diagnosticsRefreshedAt = MutableStateFlow<Long?>(null)
    val diagnosticsRefreshedAt: StateFlow<Long?> = _diagnosticsRefreshedAt.asStateFlow()

    val nativeVersion: String get() = NativeBridge.version()
    val nativeLoaded: Boolean get() = NativeBridge.isLoaded
    val nativeLoadFailure: String? get() = NativeBridge.loadFailure

    init {
        logs.minimumLevel = _settings.value.loggingLevel
        logs.info("Arachnid", "controller created; native library loaded=${NativeBridge.isLoaded}")
        if (!NativeBridge.isLoaded) {
            logs.error("Native", "libarachnid_native.so failed to load: ${NativeBridge.loadFailure}")
        }
        loadCatalog()
        loadGameDefinition()
        scope.launch { refreshDiagnostics() }
        restoreValidationAnchor()
    }

    // ------------------------------------------------------------------ catalogue

    private fun loadCatalog() {
        val text = runCatching {
            application.assets.open("runtime-catalog.json").bufferedReader().use { it.readText() }
        }.getOrNull()
        if (text == null) {
            _catalogProblems.value = listOf("The bundled runtime catalogue (assets/runtime-catalog.json) is missing.")
            logs.error("Runtime", "bundled runtime catalogue could not be read")
            return
        }
        val catalog = runCatching { ArachnidJson.decodeFromString(RuntimeCatalog.serializer(), text) }.getOrElse {
            _catalogProblems.value = listOf("Catalogue could not be parsed: ${it.message}")
            logs.error("Runtime", "catalogue parse failure: ${it.message}")
            return
        }
        _catalog.value = catalog
        _catalogProblems.value = RuntimeValidator.validate(catalog)
        logs.info(
            "Runtime",
            "catalogue loaded: ${catalog.components.size} components, ${_catalogProblems.value.size} problems",
        )
    }

    fun planFor(component: RuntimeComponentManifest) =
        RuntimeValidator.plan(component, _installed.value.firstOrNull { it.id == component.id })

    fun componentDirectory(componentId: String) = File(runtimeDir, componentId)

    fun installedComponent(id: String) = _installed.value.firstOrNull { it.id == id }

    // ----------------------------------------------------------------- settings

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        settingsStore.write(AppSettings.serializer(), updated)
        logs.minimumLevel = updated.loggingLevel
        logs.info("Settings", "settings updated")
    }

    fun profileFor(gameId: String): GameProfile =
        _profiles.value[gameId] ?: GameProfile(gameId = gameId)

    fun saveProfile(profile: GameProfile) {
        val updated = _profiles.value + (profile.gameId to profile)
        _profiles.value = updated
        profilesStore.write(MapSerializer(String.serializer(), GameProfile.serializer()), updated)
        logs.info("Profile", "profile saved for ${profile.gameId}")
    }

    // -------------------------------------------------------------------- games

    fun importExecutable(uri: Uri, onFinished: (String) -> Unit) {
        _busyMessage.value = "Inspecting executable"
        scope.launch {
            val message = withContext(Dispatchers.IO) { doImportExecutable(uri) }
            _busyMessage.value = null
            _statusMessage.value = message
            onFinished(message)
        }
    }

    private fun doImportExecutable(uri: Uri): String {
        val name = ImportService.displayName(application, uri)
        val size = ImportService.sizeOf(application, uri)
        val (inspection, error) = ImportService.inspect(application, uri)
        if (inspection == null || !inspection.valid) {
            logs.error("Import", "$name rejected: ${error.ifBlank { inspection?.errorDetail ?: "unknown" }}")
            return "$name could not be imported: ${error.ifBlank { inspection?.errorDetail ?: "not a PE image" }}"
        }
        if (_games.value.any { it.executableUri == uri.toString() }) {
            return "$name is already in the library."
        }
        val hash = ImportService.hash(application, uri, size)
        val entry = buildEntry(
            title = titleFrom(name),
            uri = uri.toString(),
            name = name,
            size = size,
            inspection = inspection,
            sha256 = hash,
        )
        _games.value = _games.value + entry
        persistGames()
        logs.info(
            "Import",
            "imported ${entry.title} (${inspection.architecture.label}, ${inspection.format}, ${size} bytes)",
        )
        return "Imported ${entry.title} — ${inspection.architecture.label} ${inspection.format}."
    }

    fun scanDirectory(treeUri: Uri, onFinished: (List<ScannedExecutable>, String) -> Unit) {
        _busyMessage.value = "Scanning directory"
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { ImportService.scanTree(application, treeUri) }
            _busyMessage.value = null
            val message = when {
                outcome.executables.isEmpty() ->
                    "No Windows executables were found in that directory."
                else ->
                    "Found ${outcome.executables.size} executable(s) in ${outcome.totalScanned} entries."
            }
            logs.info("Import", "$message ${outcome.skipped.take(5).joinToString().take(200)}")
            _statusMessage.value = message
            onFinished(outcome.executables, message)
        }
    }

    fun addScannedExecutable(candidate: ScannedExecutable, workDirectoryUri: String): String {
        val inspection = candidate.inspection ?: return "No inspection data."
        if (_games.value.any { it.executableUri == candidate.uri }) {
            return "${candidate.displayName} is already in the library."
        }
        val entry = buildEntry(
            title = titleFrom(candidate.displayName),
            uri = candidate.uri,
            name = candidate.displayName,
            size = candidate.sizeBytes,
            inspection = inspection,
            sha256 = "",
        ).copy(workDirectoryUri = workDirectoryUri)
        _games.value = _games.value + entry
        persistGames()
        logs.info("Import", "added ${entry.title} from directory scan")
        return "Added ${entry.title}."
    }

    private fun buildEntry(
        title: String,
        uri: String,
        name: String,
        size: Long,
        inspection: com.arachnid.core.PeInspection,
        sha256: String,
    ): GameEntry = GameEntry(
        id = UUID.randomUUID().toString(),
        title = title,
        executableUri = uri,
        executableName = name,
        architecture = inspection.architecture.label,
        peFormat = inspection.format,
        subsystemName = inspection.subsystemName,
        importedLibraries = inspection.importedLibraries.map { it.module },
        fileSizeBytes = size,
        sha256 = sha256,
        inspection = inspection,
    )

    private fun titleFrom(fileName: String): String {
        val base = fileName.substringBeforeLast('.')
        return base
            .replace('_', ' ')
            .replace('-', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                if (word.length <= 2 && word.uppercase() == word) word else word.replaceFirstChar { it.uppercase() }
            }
            .ifBlank { fileName }
    }

    fun removeGame(gameId: String, alsoDeleteFiles: Boolean = false) {
        val entry = _games.value.firstOrNull { it.id == gameId } ?: return
        if (alsoDeleteFiles) {
            // Deleting user-supplied game data is intentionally limited: the app
            // only ever removes files it created itself.
            logs.warn("Library", "file deletion requested for ${entry.title}; original game files are never removed")
        }
        _games.value = _games.value.filterNot { it.id == gameId }
        val profiles = _profiles.value - gameId
        _profiles.value = profiles
        profilesStore.write(MapSerializer(String.serializer(), GameProfile.serializer()), profiles)
        persistGames()
        logs.info("Library", "removed ${entry.title} from the library")
    }

    fun updateGame(entry: GameEntry) {
        _games.value = _games.value.map { if (it.id == entry.id) entry else it }
        persistGames()
    }

    private fun persistGames() {
        gamesStore.write(ListSerializer(GameEntry.serializer()), _games.value)
    }

    // -------------------------------------------------------------- diagnostics

    suspend fun refreshDiagnostics() {
        _busyMessage.value = "Probing device"
        withContext(Dispatchers.IO) {
            when (val snapshot = NativeBridge.deviceSnapshot(filesDir.absolutePath, externalDir?.absolutePath ?: "")) {
                is NativeBridge.NativeResult.Success -> {
                    _device.value = snapshot.value
                    logs.info("Diagnostics", "device snapshot: ${snapshot.value.deviceModel} ${snapshot.value.nativeAbi}")
                }

                is NativeBridge.NativeResult.Failure ->
                    logs.error("Diagnostics", "device snapshot failed: ${snapshot.code} ${snapshot.detail}")
            }
            when (val probe = NativeBridge.vulkanProbe()) {
                is NativeBridge.NativeResult.Success -> {
                    _vulkan.value = probe.value
                    if (probe.value.vulkanAvailable) {
                        logs.info(
                            "Diagnostics",
                            "Vulkan ${probe.value.deviceApiVersion} on ${probe.value.deviceName} " +
                                "(${probe.value.extensionCount} extensions)",
                        )
                    } else {
                        logs.warn("Diagnostics", "Vulkan unavailable: ${probe.value.errorDetail}")
                    }
                }

                is NativeBridge.NativeResult.Failure ->
                    logs.error("Diagnostics", "Vulkan probe failed: ${probe.code} ${probe.detail}")
            }
            when (val capability = NativeBridge.probeExecCapability(filesDir.absolutePath, true)) {
                is NativeBridge.NativeResult.Success -> {
                    _execCapability.value = capability.value
                    logs.info(
                        "Diagnostics",
                        "exec probe: spawned=${capability.value.spawned} executed=${capability.value.executed}",
                    )
                }

                is NativeBridge.NativeResult.Failure ->
                    logs.error("Diagnostics", "exec probe failed: ${capability.code} ${capability.detail}")
            }
            _diagnosticsRefreshedAt.value = System.currentTimeMillis()
        }
        _busyMessage.value = null
    }

    // ------------------------------------------------------------------ runtime

    fun verifyComponent(componentId: String) {
        _busyMessage.value = "Verifying $componentId"
        scope.launch {
            withContext(Dispatchers.IO) { doVerifyComponent(componentId) }
            _busyMessage.value = null
        }
    }

    private fun doVerifyComponent(componentId: String) {
        val manifest = _catalog.value.components.firstOrNull { it.id == componentId }
        val installed = _installed.value.firstOrNull { it.id == componentId }
        if (manifest == null && installed == null) {
            _statusMessage.value = "Unknown component $componentId."
            return
        }
        val directory = componentDirectory(componentId)
        if (!directory.isDirectory) {
            _statusMessage.value = "Component $componentId is not installed."
            upsertInstalled(
                InstalledComponent(componentId, installed?.version ?: "0", 0, IntegrityState.ABSENT, "not installed"),
                remove = true,
            )
            return
        }
        val files = manifest?.files ?: emptyList()
        val report = if (files.isEmpty()) {
            Digest.verifyFiles(directory, emptyList())
        } else {
            Digest.verifyFiles(directory, files)
        }
        val state = when {
            !report.verified -> IntegrityState.FAILED
            report.hashVerified -> IntegrityState.VERIFIED
            else -> IntegrityState.UNVERIFIED
        }
        val detail = buildString {
            append("${report.checkedFiles}/${report.totalExpected} files checked")
            if (report.issues.isNotEmpty()) append("; ${report.issues.size} issue(s)")
            if (!report.hashVerified) append("; no digest recorded")
        }
        upsertInstalled(
            InstalledComponent(
                id = componentId,
                version = installed?.version ?: manifest?.version ?: "unknown",
                installedAtEpochMillis = installed?.installedAtEpochMillis ?: System.currentTimeMillis(),
                integrity = state,
                detail = detail,
                sizeBytes = report.totalBytes,
                fileCount = report.checkedFiles,
            ),
        )
        logs.info("Runtime", "verify $componentId -> $state ($detail)")
        _statusMessage.value = "$componentId: $state ($detail)"
    }

    fun removeComponent(componentId: String) {
        scope.launch {
            withContext(Dispatchers.IO) {
                val directory = componentDirectory(componentId)
                val removed = directory.deleteRecursively()
                upsertInstalled(
                    InstalledComponent(
                        componentId,
                        installedComponent(componentId)?.version ?: "0",
                        System.currentTimeMillis(),
                        IntegrityState.ABSENT,
                        if (removed) "removed" else "removal failed",
                    ),
                    remove = true,
                )
                logs.info("Runtime", "remove $componentId removed=$removed")
                _statusMessage.value = if (removed) "$componentId removed." else "$componentId could not be removed."
            }
        }
    }

    /**
     * Installs a component from a package the user selected.
     *
     * The package is copied into app storage while its SHA-256 is computed. It is
     * only unpacked when the manifest carries a digest that matches. Otherwise the
     * package is quarantined and the computed digest is reported to the user, so
     * nothing is ever marked verified on an assumption.
     */
    fun installPackage(uri: Uri, componentId: String) {
        _busyMessage.value = "Installing $componentId"
        scope.launch {
            val message = withContext(Dispatchers.IO) { doInstallPackage(uri, componentId) }
            _busyMessage.value = null
            _statusMessage.value = message
        }
    }

    private fun doInstallPackage(uri: Uri, componentId: String): String {
        val manifest = _catalog.value.components.firstOrNull { it.id == componentId }
            ?: return "Unknown component $componentId."
        val directory = componentDirectory(componentId)
        val staging = File(filesDir, "packages/$componentId")
        staging.mkdirs()
        val packageFile = File(staging, "package.bin")
        packageFile.delete()

        val digest = java.security.MessageDigest.getInstance("SHA-256")
        var total = 0L
        val input = runCatching { application.contentResolver.openInputStream(uri) }.getOrNull()
            ?: return "The selected package could not be opened."
        input.use { stream ->
            packageFile.outputStream().use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_PACKAGE_BYTES) {
                        packageFile.delete()
                        return "Package exceeds the ${MAX_PACKAGE_BYTES / (1024 * 1024)} MiB limit."
                    }
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
            }
        }
        val actualDigest = Digest.toHex(digest.digest())
        val expected = manifest.archiveSha256
        if (expected.isNullOrBlank()) {
            logs.error("Install", "$componentId: manifest has no digest; package quarantined (sha256=$actualDigest)")
            val quarantine = File(staging, "quarantined-$actualDigest.bin")
            packageFile.renameTo(quarantine)
            return "Cannot install $componentId: the manifest records no SHA-256 for its package, so the download " +
                "cannot be authenticated. The file was kept at ${quarantine.name} with digest $actualDigest."
        }
        if (!expected.equals(actualDigest, ignoreCase = true)) {
            logs.error("Install", "$componentId digest mismatch expected=$expected actual=$actualDigest")
            packageFile.delete()
            return "Package rejected: SHA-256 $actualDigest does not match the manifest value $expected."
        }

        directory.deleteRecursively()
        directory.mkdirs()
        val extraction = NativeBridge.extractArchive(packageFile.absolutePath, directory.absolutePath, false)
        packageFile.delete()
        return when (extraction) {
            is NativeBridge.NativeResult.Failure ->
                "Extraction failed: ${extraction.code} ${extraction.detail}"
            is NativeBridge.NativeResult.Success -> {
                val report = extraction.value
                if (!report.ok) {
                    return "Extraction failed: ${report.errorCode} ${report.errorDetail}"
                }
                logs.info("Install", "$componentId extracted ${report.files.size} files (${report.totalBytes} bytes)")
                doVerifyComponent(componentId)
                "Installed $componentId: ${report.files.size} files, ${report.totalBytes} bytes extracted."
            }
        }
    }

    private fun upsertInstalled(component: InstalledComponent, remove: Boolean = false) {
        val updated = _installed.value.filterNot { it.id == component.id } + if (remove) emptyList() else listOf(component)
        _installed.value = updated
        installedStore.write(ListSerializer(InstalledComponent.serializer()), updated)
    }

    // ------------------------------------------------------------------- launch

    fun launch(gameId: String, onFinished: (LaunchAttempt) -> Unit) {
        _busyMessage.value = "Preparing launch"
        scope.launch {
            val attempt = withContext(Dispatchers.IO) { doLaunch(gameId) }
            _busyMessage.value = null
            _statusMessage.value = attempt.summary
            onFinished(attempt)
        }
    }

    private fun doLaunch(gameId: String): LaunchAttempt {
        val game = _games.value.firstOrNull { it.id == gameId }
            ?: return recordAttempt(
                LaunchAttempt(
                    id = UUID.randomUUID().toString(),
                    gameId = gameId,
                    timestampEpochMillis = System.currentTimeMillis(),
                    outcome = LaunchOutcome.FAILED,
                    summary = "The library entry no longer exists.",
                    steps = emptyList(),
                ),
            )
        val profile = profileFor(gameId)
        val steps = LaunchPlanner.plan(
            LaunchPlanner.Requirements(
                peInspection = game.inspection,
                installedComponents = _installed.value,
                execCapability = _execCapability.value,
                vulkan = _vulkan.value,
                profile = profile,
            ),
            installation = _installation.value,
            steamRequired = _definition.value?.drm == DrmKind.STEAM,
        ).toMutableList()

        var processOutcome: com.arachnid.core.ProcessOutcome? = null
        if (LaunchPlanner.isLaunchable(steps)) {
            // All prerequisites reported themselves satisfied; the runtime
            // launcher is the only component that can start a Windows image.
            val launcher = File(runtimeDir, "launcher/arachnid-launcher")
            if (!launcher.isFile) {
                steps += LaunchStep(
                    "Runtime launcher",
                    StepStatus.FAILED,
                    "No runtime launcher is installed at ${launcher.absolutePath}; the prerequisites are met but no " +
                        "component can start the image yet.",
                )
            } else {
                val outcome = NativeBridge.runProcess(
                    ProcessRequest(
                        executable = launcher.absolutePath,
                        arguments = listOf(game.executablePath.ifBlank { game.executableUri }) + profile.launchArguments,
                        // The launcher resolves its own prefix; passing a working
                        // directory would need API 34+ on Android.
                        timeoutMillis = 20_000,
                        maxOutputBytes = 128 * 1024,
                        mergeStderrIntoStdout = false,
                    ),
                )
                when (outcome) {
                    is NativeBridge.NativeResult.Success -> {
                        processOutcome = outcome.value
                        steps += LaunchStep(
                            "Runtime launcher",
                            if (outcome.value.started) StepStatus.PASSED else StepStatus.FAILED,
                            outcome.value.errorDetail.ifBlank { "exit=${outcome.value.exitCode} in ${outcome.value.durationMillis} ms" },
                        )
                    }

                    is NativeBridge.NativeResult.Failure -> steps += LaunchStep(
                        "Runtime launcher",
                        StepStatus.FAILED,
                        "${outcome.code}: ${outcome.detail}",
                    )
                }
            }
        }

        val launchable = LaunchPlanner.isLaunchable(steps)
        val outcome = when {
            !launchable -> LaunchOutcome.BLOCKED
            processOutcome?.started == true -> LaunchOutcome.EXECUTED
            else -> LaunchOutcome.FAILED
        }
        val summary = when (outcome) {
            LaunchOutcome.BLOCKED -> "Launch blocked: " + (steps.firstOrNull { it.status == StepStatus.FAILED }?.detail ?: "")
            LaunchOutcome.EXECUTED -> "Process started; gameplay has not been verified."
            LaunchOutcome.FAILED -> "The runtime launcher could not start the image."
        }
        val attempt = LaunchAttempt(
            id = UUID.randomUUID().toString(),
            gameId = gameId,
            timestampEpochMillis = System.currentTimeMillis(),
            outcome = outcome,
            summary = summary,
            steps = steps,
            processOutcome = processOutcome,
        )
        logs.info("Launch", "${game.title}: $outcome — $summary")
        steps.filter { it.status == StepStatus.FAILED }.forEach { logs.warn("Launch", "${it.name}: ${it.detail}") }

        updateGame(
            game.copy(
                lastLaunchEpochMillis = attempt.timestampEpochMillis,
                lastLaunchSummary = summary,
                compatibility = CompatibilityRules.statusFromAttempt(attempt),
            ),
        )
        return recordAttempt(attempt)
    }

    private fun recordAttempt(attempt: LaunchAttempt): LaunchAttempt {
        val updated = (listOf(attempt) + _attempts.value).take(20)
        _attempts.value = updated
        attemptsStore.write(ListSerializer(LaunchAttempt.serializer()), updated)
        return attempt
    }

    fun lastAttemptFor(gameId: String): LaunchAttempt? = _attempts.value.firstOrNull { it.gameId == gameId }

    // ------------------------------------------------------------------ helpers

    fun compatibilityFor(game: GameEntry): CompatibilityStatus = game.compatibility

    /** Short health verdict shown on the Home screen, derived from real probes. */
    fun runtimeHealth(): RuntimeHealth {
        val vulkan = _vulkan.value
        val problems = mutableListOf<String>()
        if (!nativeLoaded) problems += "Native library not loaded: ${nativeLoadFailure ?: "unknown"}"
        if (vulkan == null) {
            problems += "Vulkan probe has not completed."
        } else if (!vulkan.vulkanAvailable) {
            problems += "Vulkan unavailable: ${vulkan.errorDetail}"
        }
        if (_installed.value.none { it.id.startsWith("wine") && it.integrity == IntegrityState.VERIFIED }) {
            problems += "No verified Windows compatibility layer is installed."
        }
        if (_installed.value.none { it.integrity == IntegrityState.VERIFIED }) {
            problems += "No runtime component has been verified on this device."
        }
        return RuntimeHealth(
            ready = problems.isEmpty(),
            headline = if (problems.isEmpty()) "Runtime prerequisites satisfied" else "Runtime not ready",
            details = problems,
        )
    }

    data class RuntimeHealth(val ready: Boolean, val headline: String, val details: List<String>)

    fun ensureDirectories() {
        listOf(runtimeDir, stateDir, File(filesDir, "logs"), File(filesDir, "packages")).forEach { it.mkdirs() }
    }

    fun planSummary(): List<Pair<String, InstallAction>> =
        _catalog.value.components.map { it.id to planFor(it).action }

    fun exportLogsTo(file: File): Boolean = runCatching {
        file.parentFile?.mkdirs()
        file.writeText(logs.exportText())
        true
    }.getOrDefault(false)

    fun architectureSupport(): List<Pair<PeArchitecture, Boolean>> = listOf(
        PeArchitecture.X86 to installedAndVerified("box64"),
        PeArchitecture.X86_64 to installedAndVerified("box64"),
        PeArchitecture.ARM64 to installedAndVerified("wine-arm64"),
        PeArchitecture.ARM32 to false,
    )

    private fun installedAndVerified(prefix: String): Boolean =
        _installed.value.any { it.id.startsWith(prefix) && it.integrity == IntegrityState.VERIFIED }

    fun logLevel(level: LoggingLevel) {
        logs.minimumLevel = level
    }

    fun logCompatibility(record: String) {
        logs.info("Compatibility", record)
    }

    // ---- container (rootfs + runtime initialisation) ----------------------

    private val containerDir = File(filesDir, "container")
    private val rootfsDir = File(containerDir, "rootfs")
    private val containerStore = JsonStore(File(stateDir, "container.json"))

    private val _container = MutableStateFlow(
        containerStore.read(ContainerState.serializer(), ContainerState()),
    )

    /** What is actually on disk for the container, not what was planned. */
    val container: StateFlow<ContainerState> = _container.asStateFlow()

    fun containerLayout(): Map<String, String> = ContainerRuntime.layout(filesDir.absolutePath)

    private fun refreshContainerProbe(state: ContainerState): ContainerState {
        val wine = File(rootfsDir, "usr/bin/wine").exists() || File(rootfsDir, "opt/wine/bin/wine").exists()
        val box64 = File(rootfsDir, "usr/local/bin/box64").exists() || File(rootfsDir, "usr/bin/box64").exists()
        val layout = containerLayout()
        return state.copy(
            winePresent = wine,
            box64Present = box64,
            lastPreflight = ContainerRuntime.preflight(layout, haveWine = wine, haveBox64 = box64),
        )
    }

    private fun publishContainer(state: ContainerState) {
        _container.value = state
        containerStore.write(ContainerState.serializer(), state)
    }

    /**
     * Imports a user-supplied rootfs archive (tar.gz). The digest is computed from
     * the copied bytes and stored, so the same archive can be identified later; a
     * corrupt or truncated archive fails extraction and nothing is installed.
     */
    fun importRootfs(uri: Uri) {
        _busyMessage.value = "Importing rootfs"
        scope.launch {
            val staging = File(containerDir, "rootfs.staging.tar.gz")
            containerDir.mkdirs()
            val digest = StreamingDigest(4L * 1024 * 1024 * 1024)
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    application.contentResolver.openInputStream(uri)?.use { input ->
                        staging.outputStream().use { output ->
                            val buffer = ByteArray(256 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                digest.update(buffer, read)
                                output.write(buffer, 0, read)
                            }
                        }
                    } != null
                }.getOrDefault(false)
            }
            if (!copied) {
                _busyMessage.value = null
                _statusMessage.value = "The rootfs archive could not be read."
                return@launch
            }
            rootfsDir.deleteRecursively()
            rootfsDir.mkdirs()
            val extraction = NativeBridge.extractTarGz(staging.path, rootfsDir.path, true)
            staging.delete()
            when (extraction) {
                is NativeBridge.NativeResult.Failure -> {
                    _busyMessage.value = null
                    _statusMessage.value = "Rootfs extraction failed: ${extraction.detail}"
                }

                is NativeBridge.NativeResult.Success -> {
                    if (!extraction.value.ok || extraction.value.files.isEmpty()) {
                        _busyMessage.value = null
                        _statusMessage.value = "The archive produced no files: ${extraction.value.errorDetail}"
                        return@launch
                    }
                    val state = refreshContainerProbe(
                        ContainerState(
                            rootfsInstalled = true,
                            rootfsDigest = digest.hex(),
                            rootfsBytes = digest.bytesRead,
                            rootfsFileCount = extraction.value.files.size,
                            installedAtEpochMillis = System.currentTimeMillis(),
                            detail = "Extracted ${extraction.value.files.size} files from a user-supplied archive.",
                        ),
                    )
                    publishContainer(state)
                    _busyMessage.value = null
                    _statusMessage.value = "Rootfs imported: ${extraction.value.files.size} files, " +
                        "sha256 ${digest.hex().take(12)}…"
                    logs.info("Container", "rootfs imported, ${extraction.value.files.size} files")
                }
            }
        }
    }

    /** Creates the container layout and records what is present. Never claims a runtime works. */
    fun initializeContainer() {
        val layout = containerLayout()
        layout.values.forEach { File(it).mkdirs() }
        val state = refreshContainerProbe(_container.value.copy(initialized = true, initializedAtEpochMillis = System.currentTimeMillis()))
        publishContainer(state)
        logs.info("Container", "initialised; box64=${state.box64Present} wine=${state.winePresent}")
        _statusMessage.value = if (state.lastPreflight.isEmpty()) {
            "Container initialised. All expected components are present."
        } else {
            "Container initialised, but it cannot launch yet: ${state.lastPreflight.joinToString(" ")}"
        }
    }

    /** Maps the selected PE and reports the imports the platform cannot bind. */
    fun diagnoseExecutable(path: String, label: String) {
        scope.launch {
            when (val result = NativeBridge.loadPe32Image(path)) {
                is NativeBridge.NativeResult.Failure -> {
                    _statusMessage.value = "$label: PE loader rejected the file — ${result.detail}"
                }

                is NativeBridge.NativeResult.Success -> {
                    val report = result.value
                    _statusMessage.value = buildString {
                        append("$label: mapped ")
                        append(report.mappedBytes)
                        append(" bytes, entry 0x")
                        append(report.entryPoint.toString(16))
                        append(", ")
                        append(report.importCount)
                        append(" imports, ")
                        append(report.missingImports.size)
                        append(" unresolvable.")
                    }
                    logs.info("PE", "$label mapped; missing ${report.missingImports.take(8)}")
                }
            }
        }
    }

    // ---- runtime component acquisition ------------------------------------

    private val acquisitionStore = JsonStore(File(stateDir, "acquisitions.json"))
    private val componentsDir = File(runtimeDir, "components")
    private val downloadsDir = File(runtimeDir, "downloads")

    private val _acquisitions = MutableStateFlow(
        acquisitionStore.read(
            MapSerializer(String.serializer(), InstallRecord.serializer()),
            emptyMap(),
        ),
    )

    /** Per-component install transactions, including rejected and rolled-back ones. */
    val acquisitions: StateFlow<Map<String, InstallRecord>> = _acquisitions.asStateFlow()

    fun decisionFor(component: RuntimeComponentManifest): DownloadDecision = AcquisitionPolicy.decide(component)

    /** Per-component readiness of the stack Approach B + C needs, computed from evidence. */
    fun stackReadiness(): StackReadiness =
        RuntimeStackPreflight.assess(_catalog.value, _installed.value)

    /**
     * Downloads, verifies, extracts, self-tests and only then commits a
     * component. Any failure leaves the previous install untouched and the
     * record explains what happened.
     */
    fun acquireComponent(componentId: String) {
        val component = _catalog.value.components.firstOrNull { it.id == componentId }
        if (component == null) {
            logs.warn("Acquire", "unknown component '$componentId'")
            return
        }
        val decision = AcquisitionPolicy.decide(component)
        if (decision is DownloadDecision.Refused) {
            logs.warn("Acquire", "refused ${component.id}: ${decision.reason}")
            _statusMessage.value = "Cannot download ${component.displayName}: ${decision.reason}"
            return
        }
        val allowed = decision as DownloadDecision.Allowed
        _busyMessage.value = "Downloading ${component.displayName}"
        _statusMessage.value = "Downloading ${allowed.artifactName}…"
        scope.launch {
            var record = InstallTransaction.begin(
                componentId = component.id,
                version = component.version,
                decision = allowed,
                previousVersion = _installed.value.firstOrNull { it.id == component.id }?.version,
            )
            record = record.copy(phase = InstallPhase.DOWNLOADING)
            publishAcquisition(record)

            val artifact = File(downloadsDir, allowed.artifactName)
            val outcome = ComponentDownloader.download(
                url = allowed.url,
                target = artifact,
                maxBytes = allowed.expectedBytes.coerceAtLeast(1),
            ) { bytes ->
                publishAcquisition(record.copy(phase = InstallPhase.DOWNLOADING, observedBytes = bytes))
            }

            when (outcome) {
                is ComponentDownloader.Outcome.Failure -> {
                    record = InstallTransaction.afterDownload(record, "", 0).copy(
                        phase = InstallPhase.DIGEST_REJECTED,
                        detail = "${outcome.code}: ${outcome.detail}",
                    )
                    publishAcquisition(record)
                    _busyMessage.value = null
                    _statusMessage.value = "Download failed: ${outcome.detail}"
                    logs.error("Acquire", "${component.id}: ${outcome.code} ${outcome.detail}")
                    return@launch
                }

                is ComponentDownloader.Outcome.Success -> {
                    record = InstallTransaction.afterDownload(record, outcome.sha256, outcome.bytes)
                    publishAcquisition(record)
                    if (record.phase != InstallPhase.DOWNLOADED) {
                        artifact.delete()
                        _busyMessage.value = null
                        _statusMessage.value = "Rejected: the artifact did not match the manifest digest."
                        logs.error("Acquire", "${component.id}: ${record.detail}")
                        return@launch
                    }
                    record = extractedAndTested(component, record, artifact)
                    publishAcquisition(record)
                    artifact.delete()
                    _busyMessage.value = null
                    _statusMessage.value = if (record.phase == InstallPhase.COMMITTED) {
                        "${component.displayName} installed and verified."
                    } else {
                        "${component.displayName}: ${record.detail}"
                    }
                    logs.info("Acquire", "${component.id}: ${record.phase.name} ${record.detail}")
                }
            }
        }
    }

    private fun publishAcquisition(record: InstallRecord) {
        _acquisitions.value = _acquisitions.value + (record.componentId to record)
        acquisitionStore.write(
            MapSerializer(String.serializer(), InstallRecord.serializer()),
            _acquisitions.value,
        )
    }

    private fun extractedAndTested(
        component: RuntimeComponentManifest,
        downloadRecord: InstallRecord,
        artifact: File,
    ): InstallRecord {
        val staging = File(componentsDir, "${component.id}.staging")
        staging.deleteRecursively()
        if (!staging.mkdirs()) {
            return InstallTransaction.rolledBack(downloadRecord, "The staging directory could not be created.")
        }

        val format = component.acquisition?.archiveFormat.orEmpty()
        val extractionDetail = when (format) {
            "tar.gz" -> when (val extraction = NativeBridge.extractTarGz(artifact.path, staging.path, true)) {
                is NativeBridge.NativeResult.Failure ->
                    return InstallTransaction.rolledBack(downloadRecord, "Extraction failed: ${extraction.detail}")

                is NativeBridge.NativeResult.Success -> {
                    if (!extraction.value.ok || extraction.value.files.isEmpty()) {
                        return InstallTransaction.rolledBack(
                            downloadRecord,
                            "Extraction produced no files: ${extraction.value.errorDetail.ifBlank { "empty archive" }}",
                        )
                    }
                    "Extracted ${extraction.value.files.size} file(s), ${extraction.value.totalBytes} bytes."
                }
            }

            else -> return InstallTransaction.rolledBack(
                downloadRecord,
                "The artifact format '$format' has no extractor in this build.",
            )
        }

        var record = InstallTransaction.extracted(downloadRecord, extractionDetail)
        val results = ComponentSelfTests.planFor(component).map { plan -> runSelfTest(staging, plan) }
        val passed = ComponentSelfTests.allPassed(results)
        val detail = results.joinToString("; ") { result -> result.detail }
        record = InstallTransaction.selfTested(record, passed, detail)
        if (!passed) {
            staging.deleteRecursively()
            return InstallTransaction.rolledBack(record, "Self-test failed: ${record.detail}")
        }

        // Commit: keep exactly one previous install for rollback.
        val finalDir = File(componentsDir, component.id)
        val previousDir = File(componentsDir, "${component.id}.previous")
        if (finalDir.exists()) {
            previousDir.deleteRecursively()
            if (!finalDir.renameTo(previousDir)) {
                staging.deleteRecursively()
                return InstallTransaction.rolledBack(record, "The existing install could not be moved aside.")
            }
        }
        if (!staging.renameTo(finalDir)) {
            if (previousDir.exists()) previousDir.renameTo(finalDir)
            return InstallTransaction.rolledBack(record, "The verified files could not be moved into place.")
        }

        val fileCount = finalDir.walkTopDown().count { it.isFile }
        val sizeBytes = finalDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        upsertInstalled(
            InstalledComponent(
                id = component.id,
                version = component.version,
                installedAtEpochMillis = System.currentTimeMillis(),
                integrity = InstallTransaction.integrity(record),
                detail = detail.take(400),
                sizeBytes = sizeBytes,
                fileCount = fileCount,
            ),
        )
        return record
    }

    private fun runSelfTest(root: File, plan: SelfTestPlan): SelfTestResult {
        val target = File(root, plan.relativePath)
        if (!target.isFile) {
            return SelfTestResult(plan, false, "${plan.relativePath} is missing from the extracted artifact.")
        }
        return when (plan.kind) {
            com.arachnid.core.SelfTestKind.PE_X86_DLL -> when (val inspected = NativeBridge.inspectExecutableFile(target.path)) {
                is NativeBridge.NativeResult.Failure -> ComponentSelfTests.evaluate(
                    plan,
                    SelfTestFacts(relativePath = plan.relativePath, inspectorError = inspected.detail),
                )

                is NativeBridge.NativeResult.Success -> ComponentSelfTests.evaluate(
                    plan,
                    SelfTestFacts(
                        relativePath = plan.relativePath,
                        peMachineCode = inspected.value.machineCode,
                        peIsDll = inspected.value.isDll,
                    ),
                )
            }

            com.arachnid.core.SelfTestKind.ELF_AARCH64 -> when (val inspected = NativeBridge.inspectElfFile(target.path)) {
                is NativeBridge.NativeResult.Failure -> ComponentSelfTests.evaluate(
                    plan,
                    SelfTestFacts(relativePath = plan.relativePath, inspectorError = inspected.detail),
                )

                is NativeBridge.NativeResult.Success -> ComponentSelfTests.evaluate(
                    plan,
                    SelfTestFacts(
                        relativePath = plan.relativePath,
                        elfMachine = inspected.value.machine,
                        elfIs64Bit = inspected.value.is64Bit,
                    ),
                )
            }

            com.arachnid.core.SelfTestKind.VERSION_OUTPUT -> SelfTestResult(
                plan,
                false,
                "Version execution is not available in this build, so ${plan.relativePath} cannot be proven.",
            )
        }
    }

    // ---- game-specific installation validation ---------------------------

    private val validationStore = JsonStore(File(stateDir, "game-validation.json"))

    private val _definition = MutableStateFlow<GameDefinition?>(null)

    /** The bundled description of the supported title, or null if unavailable. */
    val gameDefinition: StateFlow<GameDefinition?> = _definition.asStateFlow()

    private val _definitionProblems = MutableStateFlow<List<String>>(emptyList())
    val definitionProblems: StateFlow<List<String>> = _definitionProblems.asStateFlow()

    private val _installation = MutableStateFlow<InstallationReport?>(null)
    val installation: StateFlow<InstallationReport?> = _installation.asStateFlow()

    private val _validating = MutableStateFlow(false)
    val validating: StateFlow<Boolean> = _validating.asStateFlow()

    private val _validationNotes = MutableStateFlow<List<String>>(emptyList())
    val validationNotes: StateFlow<List<String>> = _validationNotes.asStateFlow()

    private fun loadGameDefinition() {
        val assetName = GAME_DEFINITION_ASSET
        val text = runCatching { application.assets.open(assetName).bufferedReader().use { it.readText() } }.getOrNull()
        if (text == null) {
            _definitionProblems.value = listOf(
                "The bundled game definition (assets/$assetName) is missing from this build, so installation " +
                    "validation cannot run.",
            )
            logs.error("Validation", "game definition asset $assetName not found")
            return
        }
        runCatching { ArachnidJson.decodeFromString(GameDefinition.serializer(), text) }
            .onSuccess { definition ->
                _definition.value = definition
                _definitionProblems.value = emptyList()
                logs.info("Validation", "loaded game definition ${definition.gameId} (${definition.title})")
            }
            .onFailure { error ->
                _definitionProblems.value = listOf("The bundled game definition could not be parsed: ${error.message}")
                logs.error("Validation", "game definition parse failed: ${error.message}")
            }
    }

    /**
     * Validates a user-selected folder against the supported title.
     *
     * Everything here comes from the files on disk and the native PE inspector.
     * A folder that is missing files, has the wrong architecture, or lacks the
     * runtime components is reported as such and never promoted.
     */
    fun validateInstallation(treeUri: Uri) {
        val definition = _definition.value
        if (definition == null) {
            _definitionProblems.value = _definitionProblems.value.ifEmpty {
                listOf("The bundled game definition is unavailable, so validation cannot run.")
            }
            return
        }
        _validating.value = true
        scope.launch {
            val report = withContext(Dispatchers.IO) { buildInstallationReport(definition, treeUri) }
            _installation.value = report
            _validating.value = false
            validationStore.write(ValidationAnchor.serializer(), ValidationAnchor(treeUri.toString(), System.currentTimeMillis()))
            logs.info(
                "Validation",
                "installation scan finished: stage=${report.stage.label} files=${report.scannedFiles} " +
                    "missing=${report.requiredMissing.size} blocking=${report.blocking.size}",
            )
        }
    }

    fun forgetInstallation() {
        _installation.value = null
        _validationNotes.value = emptyList()
        validationStore.write(ValidationAnchor.serializer(), ValidationAnchor())
        logs.info("Validation", "installation report cleared")
    }

    private fun restoreValidationAnchor() {
        val anchor = validationStore.read(ValidationAnchor.serializer(), ValidationAnchor())
        if (anchor.treeUri.isBlank()) return
        runCatching { validateInstallation(Uri.parse(anchor.treeUri)) }
            .onFailure { logs.warn("Validation", "stored game folder could not be re-validated: ${it.message}") }
    }

    private fun buildInstallationReport(definition: GameDefinition, treeUri: Uri): InstallationReport {
        val outcome = inventoryOf(application, treeUri)
        _validationNotes.value = outcome.notes
        val inventory = InstallInventory(outcome.entries.map { InventoryFile(it.relativePath, it.sizeBytes) })

        val mainName = GameInstallValidator.fileNameOf(definition.mainExecutable)
        val mainEntry = outcome.entries
            .filter { GameInstallValidator.fileNameOf(it.relativePath) == mainName }
            .minByOrNull { it.relativePath.count { character -> character == '/' } }

        var facts: ExecutableFacts? = null
        if (mainEntry != null) {
            val mainUri = Uri.parse(mainEntry.uri)
            val (inspection, failure) = ImportService.inspect(application, mainUri)
            if (inspection != null) {
                facts = ExecutableFacts(
                    relativePath = mainEntry.relativePath,
                    architecture = inspection.architecture,
                    imports = inspection.importedLibraries.map { it.module },
                    subsystemName = inspection.subsystemName,
                    sha256 = ImportService.hash(application, mainUri, mainEntry.sizeBytes),
                )
            } else {
                logs.warn("Validation", "main executable could not be inspected: $failure")
            }
        }

        val runtime = definition.runtimeComponents.map { id ->
            val installed = _installed.value.firstOrNull { it.id == id }
            RuntimeReadiness(
                componentId = id,
                verified = installed?.integrity == IntegrityState.VERIFIED,
                detail = installed?.detail?.ifBlank { installed.integrity.name } ?: "not installed",
            )
        }

        return GameInstallValidator.validate(definition, inventory, facts, runtime)
    }

    companion object {
        private const val MAX_PACKAGE_BYTES = 4L * 1024 * 1024 * 1024
        const val GAME_DEFINITION_ASSET = "the-amazing-spider-man-2012.json"
    }
}

/** Remembers which folder the user last asked to validate. */
@Serializable
data class ValidationAnchor(
    val treeUri: String = "",
    val validatedAtEpochMillis: Long = 0,
)
