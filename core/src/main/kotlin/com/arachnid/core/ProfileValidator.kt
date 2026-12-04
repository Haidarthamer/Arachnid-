package com.arachnid.core

/** Validation for user-editable profile values, so no setting can be silently ignored. */
object ProfileValidator {

    const val MIN_RESOLUTION_SCALE = 50
    const val MAX_RESOLUTION_SCALE = 200
    val ALLOWED_FRAME_TARGETS = listOf(0, 24, 30, 40, 45, 60, 90, 120)

    data class Validation(val valid: Boolean, val problems: List<String>) {
        val normalized: String get() = if (valid) "ok" else problems.joinToString("; ")
    }

    fun validate(profile: GameProfile): Validation {
        val problems = mutableListOf<String>()
        if (profile.resolutionScalePercent !in MIN_RESOLUTION_SCALE..MAX_RESOLUTION_SCALE) {
            problems += "Resolution scale must be between $MIN_RESOLUTION_SCALE% and $MAX_RESOLUTION_SCALE%."
        }
        if (profile.targetFps !in ALLOWED_FRAME_TARGETS) {
            problems += "Frame target ${profile.targetFps} is not one of $ALLOWED_FRAME_TARGETS."
        }
        if (profile.runtimeBackendId.isBlank()) problems += "A runtime backend must be selected."
        if (profile.graphicsBackendId.isBlank()) problems += "A graphics backend must be selected."
        for ((key, value) in profile.environment) {
            if (!key.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                problems += "Environment variable name '$key' is not a valid identifier."
            }
            if (value.contains('\u0000')) problems += "Environment variable '$key' contains a NUL byte."
        }
        for (argument in profile.launchArguments) {
            if (argument.contains('\u0000')) problems += "Launch argument contains a NUL byte."
        }
        return Validation(problems.isEmpty(), problems)
    }

    fun applyPreset(preset: PerformancePreset): GameProfile = when (preset) {
        PerformancePreset.COMPATIBILITY -> GameProfile(
            runtimeBackendId = "windows-native-arm64",
            resolutionScalePercent = 75,
            targetFps = 30,
            vsync = true,
            framePacing = FramePacing.BALANCED,
            shaderCacheEnabled = true,
            preset = preset,
        )

        PerformancePreset.BALANCED -> GameProfile(preset = preset)
        PerformancePreset.PERFORMANCE -> GameProfile(
            resolutionScalePercent = 85,
            targetFps = 60,
            vsync = false,
            framePacing = FramePacing.STRICT,
            shaderCacheEnabled = true,
            preset = preset,
        )

        PerformancePreset.QUALITY -> GameProfile(
            resolutionScalePercent = 150,
            targetFps = 30,
            vsync = true,
            framePacing = FramePacing.STRICT,
            shaderCacheEnabled = true,
            preset = preset,
        )
    }
}
