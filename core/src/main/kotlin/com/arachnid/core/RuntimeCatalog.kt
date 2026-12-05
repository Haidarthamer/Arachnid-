package com.arachnid.core

import kotlinx.serialization.Serializable

/** Outcome of comparing a manifest against what is installed on disk. */
@Serializable
data class ComponentPlan(
    val componentId: String,
    val displayName: String,
    val requestedVersion: String,
    val installedVersion: String? = null,
    val action: InstallAction,
    val blockingReason: String = "",
)

@Serializable
enum class InstallAction { INSTALL, UPDATE, KEEP, BLOCKED }

object RuntimeValidator {

    /**
     * Validates a parsed catalogue and returns the problems that make it
     * unusable. A component without an integrity-bearing download URL is not an
     * error — it is simply not installable from the network, and the installer
     * must say so rather than inventing a source.
     */
    fun validate(catalog: RuntimeCatalog): List<String> {
        val problems = mutableListOf<String>()
        // Schema 1 is the original catalogue, 2 adds acquisition provenance,
        // 3 adds digests measured from downloaded artifacts. All describe the
        // same component list.
        if (catalog.schemaVersion !in 1..3) {
            problems += "Unsupported manifest schema version ${catalog.schemaVersion}."
        }
        if (catalog.components.isEmpty()) problems += "Manifest contains no components."
        val ids = mutableSetOf<String>()
        for (component in catalog.components) {
            if (component.id.isBlank()) problems += "Component with a blank id."
            if (!ids.add(component.id)) problems += "Duplicate component id '${component.id}'."
            if (component.version.isBlank()) problems += "Component '${component.id}' has no version."
            if (component.files.isEmpty()) problems += "Component '${component.id}' declares no files to verify."
            problems += AcquisitionPolicy.provenanceProblems(component)
            if (!component.downloadUrl.isNullOrBlank() && !component.hasVerifiableDownload) {
                problems += "Component '${component.id}' has a download URL but no valid SHA-256; it must not be downloaded."
            }
            for (file in component.files) {
                val sanitized = PathPolicy.sanitize(file.path)
                if (sanitized is PathPolicy.Result.Rejected) {
                    problems += "Component '${component.id}' file '${file.path}': ${sanitized.reason}"
                }
                if (file.sha256.isNotBlank() && !Digest.isSha256(file.sha256)) {
                    problems += "Component '${component.id}' file '${file.path}' has a malformed SHA-256."
                }
            }
        }
        for (component in catalog.components) {
            for (dependency in component.requiresComponents) {
                if (!ids.contains(dependency)) {
                    problems += "Component '${component.id}' requires unknown component '$dependency'."
                }
            }
        }
        return problems
    }

    /** Simple numeric version comparison; returns null when either side is unparseable. */
    fun compareVersions(left: String, right: String): Int? {
        fun parts(value: String): List<Int>? {
            val cleaned = value.trim().removePrefix("v").substringBefore('-')
            if (cleaned.isEmpty()) return null
            return cleaned.split('.').map { it.toIntOrNull() ?: return null }
        }
        val a = parts(left) ?: return null
        val b = parts(right) ?: return null
        val size = maxOf(a.size, b.size)
        for (index in 0 until size) {
            val x = a.getOrElse(index) { 0 }
            val y = b.getOrElse(index) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    /**
     * Decides what to do for a component. Installation is only offered when the
     * manifest carries a verifiable digest; otherwise the action is BLOCKED with
     * a reason the UI shows verbatim.
     */
    fun plan(component: RuntimeComponentManifest, installed: InstalledComponent?): ComponentPlan {
        if (installed == null) {
            return if (component.hasVerifiableDownload) {
                ComponentPlan(component.id, component.displayName, component.version, action = InstallAction.INSTALL)
            } else {
                ComponentPlan(
                    component.id,
                    component.displayName,
                    component.version,
                    action = InstallAction.BLOCKED,
                    blockingReason = "No verified download source is recorded for this component. " +
                        "Arachnid will not fetch an unverified payload. Supply a package manually to install it.",
                )
            }
        }
        val comparison = compareVersions(component.version, installed.version)
            ?: return ComponentPlan(
                component.id,
                component.displayName,
                component.version,
                installed.version,
                InstallAction.KEEP,
                "Version strings cannot be compared; keeping the installed copy.",
            )
        return when {
            comparison > 0 && component.hasVerifiableDownload ->
                ComponentPlan(component.id, component.displayName, component.version, installed.version, InstallAction.UPDATE)

            comparison > 0 -> ComponentPlan(
                component.id,
                component.displayName,
                component.version,
                installed.version,
                InstallAction.KEEP,
                "A newer version is described but no verified download source exists; keeping the installed copy.",
            )

            else -> ComponentPlan(component.id, component.displayName, component.version, installed.version, InstallAction.KEEP)
        }
    }
}

/** Disk-space planning for a runtime installation. */
object InstallPlanner {
    fun requiredBytes(component: RuntimeComponentManifest, safetyMarginPercent: Int = 10): Long {
        val declared = component.archiveSizeBytes.takeIf { it > 0 }
            ?: component.files.sumOf { it.sizeBytes }
        if (declared <= 0) return 0
        return declared + (declared * safetyMarginPercent / 100)
    }

    fun hasSpaceFor(requiredBytes: Long, freeBytes: Long): Boolean = freeBytes >= requiredBytes
}
