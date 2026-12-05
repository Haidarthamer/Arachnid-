package com.arachnid.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Serialisation settings shared by the app and the tests. Unknown keys are
 * ignored so an older build can read data written by a newer one, but every
 * field this build writes is explicit.
 */
val ArachnidJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
    explicitNulls = false
}

// ---------------------------------------------------------------- PE inspection

@Serializable
data class PeSection(
    val name: String = "",
    val virtualAddress: Long = 0,
    val virtualSize: Long = 0,
    val rawOffset: Long = 0,
    val rawSize: Long = 0,
    val executable: Boolean = false,
    val writable: Boolean = false,
    val entropy: Double = 0.0,
)

@Serializable
data class PeImport(
    val module: String = "",
    val functionCount: Int = 0,
    val delayLoaded: Boolean = false,
)

/**
 * Result of inspecting a Windows PE image. Mirrors the JSON emitted by the
 * native inspector; nothing here implies the image can be executed.
 */
@Serializable
data class PeInspection(
    val valid: Boolean = false,
    val errorCode: String = "",
    val errorDetail: String = "",
    val machine: String = "",
    val machineCode: Int = 0,
    val format: String = "",
    val numberOfSections: Int = 0,
    val timeDateStamp: Long = 0,
    val isDll: Boolean = false,
    val entryPointRva: Long = 0,
    val imageBaseHex: String = "",
    val sectionAlignment: Long = 0,
    val fileAlignment: Long = 0,
    val sizeOfImage: Long = 0,
    val checksumPresent: Boolean = false,
    val checksumMatches: Boolean = false,
    val subsystem: Int = 0,
    val subsystemName: String = "",
    val aslrEnabled: Boolean = false,
    val depEnabled: Boolean = false,
    val sections: List<PeSection> = emptyList(),
    val importedLibraries: List<PeImport> = emptyList(),
    val warnings: List<String> = emptyList(),
) {
    /** Architecture bucket used by the runtime planner. */
    val architecture: PeArchitecture
        get() = when (machineCode) {
            0x014C -> PeArchitecture.X86
            0x8664 -> PeArchitecture.X86_64
            0xAA64 -> PeArchitecture.ARM64
            0x01C0, 0x01C4 -> PeArchitecture.ARM32
            else -> PeArchitecture.UNKNOWN
        }

    val buildTimestampUtc: String?
        get() = if (timeDateStamp > 0) java.time.Instant.ofEpochSecond(timeDateStamp).toString() else null
}

@Serializable
enum class PeArchitecture(val label: String, val description: String) {
    X86("x86", "32-bit x86 Windows binary"),
    X86_64("x86-64", "64-bit x86 Windows binary"),
    ARM64("ARM64", "64-bit ARM Windows binary"),
    ARM32("ARM", "32-bit ARM Windows binary"),
    UNKNOWN("Unknown", "Unrecognised machine type"),
}

// ------------------------------------------------------------------- game entry

@Serializable
data class GameEntry(
    val id: String,
    val title: String,
    val executableUri: String,
    val executableName: String,
    val executablePath: String = "",
    val workDirectoryUri: String = "",
    val importedAtEpochMillis: Long = System.currentTimeMillis(),
    val architecture: String = PeArchitecture.UNKNOWN.label,
    val peFormat: String = "",
    val subsystemName: String = "",
    val importedLibraries: List<String> = emptyList(),
    val fileSizeBytes: Long = 0,
    val sha256: String = "",
    val compatibility: CompatibilityStatus = CompatibilityStatus.NOT_TESTED,
    val notes: String = "",
    val lastLaunchEpochMillis: Long? = null,
    val lastLaunchSummary: String = "",
    /** Full inspection result captured at import time; used by the launch planner. */
    val inspection: PeInspection? = null,
)

@Serializable
data class GameProfile(
    /** Empty when used as a template (for example by [ProfileValidator.applyPreset]). */
    val gameId: String = "",
    val runtimeBackendId: String = "windows-native-arm64",
    val graphicsBackendId: String = "vulkan-system",
    val resolutionScalePercent: Int = 100,
    val targetFps: Int = 30,
    val vsync: Boolean = true,
    val framePacing: FramePacing = FramePacing.BALANCED,
    val shaderCacheEnabled: Boolean = true,
    val cpuTranslationBackendId: String = "none",
    val audioEnabled: Boolean = true,
    val touchControlsEnabled: Boolean = true,
    val environment: Map<String, String> = emptyMap(),
    val launchArguments: List<String> = emptyList(),
    val preset: PerformancePreset = PerformancePreset.BALANCED,
)

@Serializable
enum class FramePacing { OFF, BALANCED, STRICT }

@Serializable
enum class PerformancePreset(val label: String, val description: String) {
    COMPATIBILITY("Compatibility", "Lowest resolution scale, conservative frame limit. Chosen when stability matters more than image quality."),
    BALANCED("Balanced", "100% resolution scale and a 30 FPS target. Default for untested titles."),
    PERFORMANCE("Performance", "Reduced resolution scale and a higher frame target. Requires thermal headroom."),
    QUALITY("Quality", "Supersampling and a strict frame pacer. Heavy on the GPU; test before relying on it."),
}

// --------------------------------------------------------------- runtime pieces

@Serializable
enum class RuntimeComponentKind {
    WINDOWS_COMPATIBILITY,
    CPU_TRANSLATION,
    GRAPHICS_TRANSLATION,
    VULKAN_DRIVER,
    SUPPORT_LIBRARY,
}

@Serializable
enum class IntegrityState {
    /** Manifest carries a SHA-256 value and every file matched it. */
    VERIFIED,

    /** Files exist and match declared sizes, but the manifest has no digests. */
    UNVERIFIED,

    /** Files are missing or do not match the manifest. */
    FAILED,

    /** Not installed yet. */
    ABSENT,
}

@Serializable
data class ComponentFile(
    val path: String,
    val sizeBytes: Long = 0,
    val sha256: String = "",
)

@Serializable
data class RuntimeComponentManifest(
    val id: String,
    val displayName: String,
    val kind: RuntimeComponentKind,
    val version: String,
    val architecture: String = "arm64-v8a",
    val license: String = "",
    val homepage: String = "",
    val sourceUrl: String? = null,
    val downloadUrl: String? = null,
    val archiveSha256: String? = null,
    val archiveSizeBytes: Long = 0,
    val requiresComponents: List<String> = emptyList(),
    val files: List<ComponentFile> = emptyList(),
    val description: String = "",
    val limitations: List<String> = emptyList(),
    /** Where the artifact comes from and whether it can be obtained at all. */
    val acquisition: AcquisitionProvenance? = null,
) {
    val hasVerifiableDownload: Boolean
        get() = !downloadUrl.isNullOrBlank() && !archiveSha256.isNullOrBlank() && archiveSha256!!.matches(SHA256_REGEX)

    companion object {
        val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
    }
}

@Serializable
data class InstalledComponent(
    val id: String,
    val version: String,
    val installedAtEpochMillis: Long,
    val integrity: IntegrityState,
    val detail: String = "",
    val sizeBytes: Long = 0,
    val fileCount: Int = 0,
)

@Serializable
data class RuntimeCatalog(
    val generatedBy: String = "Arachnid runtime manifest",
    val schemaVersion: Int = 1,
    val components: List<RuntimeComponentManifest> = emptyList(),
)

// ------------------------------------------------------------------- diagnostics

@Serializable
data class CpuSnapshot(
    val logicalProcessors: Int = 0,
    val implementer: String = "",
    val partNumber: String = "",
    val architecture: String = "",
    val modelName: String = "",
    val features: List<String> = emptyList(),
)

@Serializable
data class MemorySnapshot(
    val totalKb: Long = 0,
    val availableKb: Long = 0,
    val freeKb: Long = 0,
    val swapTotalKb: Long = 0,
    val availableFraction: Double = 0.0,
)

@Serializable
data class StorageSnapshot(
    val internalTotalBytes: Long = 0,
    val internalFreeBytes: Long = 0,
    val externalTotalBytes: Long = 0,
    val externalFreeBytes: Long = 0,
)

@Serializable
data class ThermalZone(val type: String = "", val celsius: Double = 0.0)

@Serializable
data class DeviceSnapshot(
    val kernelSysname: String = "",
    val kernelRelease: String = "",
    val kernelVersion: String = "",
    val kernelMachine: String = "",
    val androidApiLevel: Int = 0,
    val androidRelease: String = "",
    val androidSdk: String = "",
    val deviceManufacturer: String = "",
    val deviceModel: String = "",
    val deviceSoc: String = "",
    val buildFingerprint: String = "",
    val securityPatch: String = "",
    val nativeAbi: String = "",
    val pointerWidth: Int = 0,
    val pageSizeBytes: Long = 0,
    val configuredProcessors: Int = 0,
    val onlineProcessors: Int = 0,
    val cpu: CpuSnapshot = CpuSnapshot(),
    val memory: MemorySnapshot = MemorySnapshot(),
    val storage: StorageSnapshot = StorageSnapshot(),
    val thermalZones: List<ThermalZone> = emptyList(),
) {
    val totalMemoryBytes: Long get() = memory.totalKb * 1024
    val availableMemoryBytes: Long get() = memory.availableKb * 1024
    val hottestZone: ThermalZone? get() = thermalZones.maxByOrNull { it.celsius }
}

@Serializable
data class VulkanSnapshot(
    val vulkanAvailable: Boolean = false,
    val errorDetail: String = "",
    val instanceApiVersion: String = "",
    val loaderVersion: String = "",
    val physicalDeviceCount: Int = 0,
    val deviceName: String = "",
    val deviceType: String = "",
    val vendorId: Long = 0,
    val vendorName: String = "",
    val deviceId: Long = 0,
    val deviceApiVersion: String = "",
    val driverVersion: String = "",
    val driverId: String = "",
    val driverInfo: String = "",
    val conformanceVersion: String = "",
    val queueFamilyCount: Int = 0,
    val hasGraphicsQueue: Boolean = false,
    val hasComputeQueue: Boolean = false,
    val hasTransferQueue: Boolean = false,
    val deviceLocalMemoryBytes: Long = 0,
    val totalMemoryHeapBytes: Long = 0,
    val extensionCount: Int = 0,
    val supportsSamplerAnisotropy: Boolean = false,
    val supportsFillModeNonSolid: Boolean = false,
    val supportsLargePoints: Boolean = false,
    val supportsDualSourceBlend: Boolean = false,
    val supportsIndependentBlend: Boolean = false,
    val supportsDepthClamp: Boolean = false,
    val maxImageDimension2D: Long = 0,
    val maxFramebufferWidth: Long = 0,
    val maxFramebufferHeight: Long = 0,
    val hasSwapchain: Boolean = false,
    val hasMaintenance1: Boolean = false,
    val hasMaintenance3: Boolean = false,
    val hasMemoryBudget: Boolean = false,
    val hasExternalMemoryFd: Boolean = false,
    val hasTimelineSemaphore: Boolean = false,
    val hasDescriptorIndexing: Boolean = false,
    val hasDrawIndirectCount: Boolean = false,
    val hasPipelineCreationCacheControl: Boolean = false,
    val hasRobustness2: Boolean = false,
    val hasTransformFeedback: Boolean = false,
    val hasGeometryShader: Boolean = false,
    val androidHardwareBufferSupport: String = "",
) {
    /** True when the feature set needed by a D3D9 -> Vulkan path is present. */
    val supportsD3D9Translation: Boolean
        get() = vulkanAvailable && hasGraphicsQueue && hasSwapchain &&
            (hasMaintenance1 || deviceApiVersion.startsWith("1.1") || deviceApiVersion.startsWith("1.2") ||
                deviceApiVersion.startsWith("1.3") || deviceApiVersion.startsWith("1.4"))
}

// ------------------------------------------------------------- process / launch

@Serializable
data class ProcessRequest(
    val executable: String,
    val arguments: List<String> = emptyList(),
    val environment: List<String> = emptyList(),
    val workingDirectory: String = "",
    val timeoutMillis: Long = 30_000,
    val maxOutputBytes: Long = 262_144,
    val mergeStderrIntoStdout: Boolean = false,
)

@Serializable
data class ProcessOutcome(
    val started: Boolean = false,
    val exitCode: Int = -1,
    val exitedNormally: Boolean = false,
    val timedOut: Boolean = false,
    val killedBySignal: Boolean = false,
    val terminationSignal: Int = 0,
    val stdoutTruncated: Boolean = false,
    val stderrTruncated: Boolean = false,
    val durationMillis: Long = 0,
    val stdout: String = "",
    val stderr: String = "",
    val errorCode: String = "",
    val errorDetail: String = "",
)

@Serializable
data class ExecCapability(
    val executableExists: Boolean = false,
    val executablePermission: Boolean = false,
    val spawned: Boolean = false,
    val executed: Boolean = false,
    val detail: String = "",
)

@Serializable
data class ExtractReport(
    val ok: Boolean = false,
    val errorCode: String = "",
    val errorDetail: String = "",
    val destination: String = "",
    val totalBytes: Long = 0,
    val files: List<ExtractedFile> = emptyList(),
    val skipped: List<SkippedArchiveEntry> = emptyList(),
)

@Serializable
data class ExtractedFile(val path: String = "", val size: Long = 0, val sha256: String = "")

@Serializable
data class SkippedArchiveEntry(val path: String = "", val reason: String = "")

@Serializable
data class IntegrityReport(
    val verified: Boolean = false,
    val hashVerified: Boolean = false,
    val checkedFiles: Int = 0,
    val totalExpected: Int = 0,
    val totalBytes: Long = 0,
    val issues: List<IntegrityIssue> = emptyList(),
    val notes: List<String> = emptyList(),
)

@Serializable
data class IntegrityIssue(val path: String = "", val problem: String = "")

@Serializable
data class LaunchAttempt(
    val id: String,
    val gameId: String,
    val timestampEpochMillis: Long,
    val outcome: LaunchOutcome,
    val summary: String,
    val steps: List<LaunchStep>,
    val processOutcome: ProcessOutcome? = null,
)

@Serializable
data class LaunchStep(
    val name: String,
    val status: StepStatus,
    val detail: String = "",
)

@Serializable
enum class StepStatus { PASSED, FAILED, SKIPPED }

@Serializable
enum class LaunchOutcome { BLOCKED, EXECUTED, FAILED }

// ------------------------------------------------------------------ application

@Serializable
data class AppSettings(
    val defaultGraphicsBackendId: String = "vulkan-system",
    val defaultCpuBackendId: String = "none",
    val resolutionScalePercent: Int = 100,
    val targetFps: Int = 30,
    val vsync: Boolean = true,
    val framePacing: FramePacing = FramePacing.BALANCED,
    val shaderCacheEnabled: Boolean = true,
    val audioEnabled: Boolean = true,
    val touchControlsEnabled: Boolean = true,
    val loggingLevel: LoggingLevel = LoggingLevel.INFO,
    val performancePreset: PerformancePreset = PerformancePreset.BALANCED,
    val keepScreenOnInGame: Boolean = true,
)

@Serializable
enum class LoggingLevel { ERROR, WARN, INFO, DEBUG, VERBOSE }

/** One import a PE image asked for, and whether the host could bind it. */
@Serializable
data class PeImportedSymbol(
    val module: String = "",
    val function: String = "",
    val ordinal: Int = 0,
    val resolved: Boolean = false,
    val address: Long = 0,
)

/**
 * Result of mapping a PE32 image for execution.
 *
 * [missingImports] is the important field: it is the list of Windows API
 * functions the image needs and this platform cannot provide, which is the real
 * size of the remaining work rather than an opinion about it.
 */
@Serializable
data class PeLoadReport(
    val ok: Boolean = false,
    val errorCode: String = "",
    val errorDetail: String = "",
    val preferredBase: Long = 0,
    val mappedBase: Long = 0,
    val entryPoint: Long = 0,
    val sizeOfImage: Long = 0,
    val stackReserve: Long = 0,
    val stackCommit: Long = 0,
    val subsystem: Int = 0,
    val mappedBytes: Long = 0,
    val relocatedCount: Long = 0,
    val importCount: Int = 0,
    val imports: List<PeImportedSymbol> = emptyList(),
    val missingImports: List<String> = emptyList(),
)
