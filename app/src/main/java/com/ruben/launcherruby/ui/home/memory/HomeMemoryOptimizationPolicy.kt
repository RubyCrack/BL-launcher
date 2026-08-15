package com.ruben.launcherruby.ui.home.memory

internal enum class MemoryDiscoveryMode {
    STRICT_PROCESS,
    LIMITED_COMPATIBILITY
}

internal data class ProcessSnapshot(
    val packageNames: List<String>,
    val importance: Int
)

internal data class ApplicationSnapshot(
    val packageName: String,
    val isSystemApp: Boolean,
    val isUpdatedSystemApp: Boolean,
    val enabled: Boolean,
    val hasDeclaredServices: Boolean = false
)

internal object HomeMemoryOptimizationPolicy {

    fun selectCandidates(
        processes: List<ProcessSnapshot>,
        applications: Map<String, ApplicationSnapshot>,
        lastUsedByPackage: Map<String, Long>,
        protectedPackages: Set<String>,
        activeNotificationPackages: Set<String>,
        cachedImportanceThreshold: Int,
        nowEpochMs: Long,
        inactivityThresholdMs: Long,
        mode: MemoryDiscoveryMode
    ): Set<String> {
        val protected = protectedPackages.normalized()
        val notifying = activeNotificationPackages.normalized()
        val packageNames = when (mode) {
            MemoryDiscoveryMode.STRICT_PROCESS -> processes
                .flatMapTo(linkedSetOf()) { it.packageNames }
                .mapTo(linkedSetOf()) { it.trim() }
            MemoryDiscoveryMode.LIMITED_COMPATIBILITY -> applications.keys.toCollection(linkedSetOf())
        }

        return packageNames.filterTo(linkedSetOf()) { packageName ->
            val application = applications[packageName]
            packageName.isNotBlank() &&
                packageName !in protected &&
                packageName !in notifying &&
                !isVendorPackage(packageName) &&
                application != null &&
                application.enabled &&
                !application.isSystemApp &&
                !application.isUpdatedSystemApp &&
                (mode != MemoryDiscoveryMode.LIMITED_COMPATIBILITY ||
                    !application.hasDeclaredServices) &&
                isStale(lastUsedByPackage[packageName], nowEpochMs, inactivityThresholdMs) &&
                (mode != MemoryDiscoveryMode.STRICT_PROCESS ||
                    isExclusivelyCached(packageName, processes, cachedImportanceThreshold))
        }
    }

    fun isExclusivelyCached(
        packageName: String,
        processes: List<ProcessSnapshot>,
        threshold: Int
    ): Boolean {
        val matches = processes.filter { process ->
            packageName in process.packageNames.map(String::trim)
        }
        return matches.isNotEmpty() && matches.all { process ->
            process.importance >= threshold &&
                process.packageNames.mapTo(linkedSetOf(), String::trim)
                    .count(String::isNotBlank) == 1
        }
    }

    private fun isStale(lastUsedEpochMs: Long?, nowEpochMs: Long, thresholdMs: Long): Boolean =
        lastUsedEpochMs == null || nowEpochMs - lastUsedEpochMs >= thresholdMs

    private fun Iterable<String>.normalized(): Set<String> =
        mapTo(hashSetOf(), String::trim).filterTo(hashSetOf(), String::isNotBlank)

    private fun isVendorPackage(packageName: String): Boolean =
        packageName == "android" ||
            packageName.startsWith("com.android.") ||
            packageName.startsWith("com.jancar.")
}
