package com.ruben.launcherruby.ui.home.memory

internal enum class MemoryDiscoveryMode {
    STRICT_PROCESS,
    LIMITED_COMPATIBILITY
}

internal enum class MemoryExclusionReason {
    PROTECTED,
    ACTIVE_NOTIFICATION,
    VENDOR_OR_SYSTEM,
    DISABLED,
    RECENTLY_USED,
    NOT_CACHED_PROCESS
}

internal data class ProcessSnapshot(
    val packageNames: List<String>,
    val importance: Int
)

internal fun List<ProcessSnapshot>.distinctPackageNames(): Set<String> = buildSet {
    for (process in this@distinctPackageNames) {
        for (name in process.packageNames) {
            val pkg = name.trim()
            if (pkg.isNotEmpty()) add(pkg)
        }
    }
}

internal data class ApplicationSnapshot(
    val packageName: String,
    val isSystemApp: Boolean,
    val isUpdatedSystemApp: Boolean,
    val enabled: Boolean
)

internal data class MemoryEvaluationContext(
    val processes: List<ProcessSnapshot> = emptyList(),
    val applications: Map<String, ApplicationSnapshot> = emptyMap(),
    val lastUsedByPackage: Map<String, Long> = emptyMap(),
    val protectedPackages: Set<String> = emptySet(),
    val activeNotificationPackages: Set<String> = emptySet(),
    val cachedImportanceThreshold: Int = 400,
    val nowEpochMs: Long = 0L,
    val inactivityThresholdMs: Long = 3_600_000L,
    val mode: MemoryDiscoveryMode = MemoryDiscoveryMode.STRICT_PROCESS
)

internal data class MemoryEvaluationResult(
    val candidates: Set<String>,
    val exclusions: Map<String, MemoryExclusionReason>,
    val totalAnalyzed: Int
)

internal object HomeMemoryOptimizationPolicy {

    fun evaluate(context: MemoryEvaluationContext): MemoryEvaluationResult {
        val protected = context.protectedPackages.normalized()
        val notifying = context.activeNotificationPackages.normalized()
        val packageNames = when (context.mode) {
            MemoryDiscoveryMode.STRICT_PROCESS -> context.processes.distinctPackageNames()
            MemoryDiscoveryMode.LIMITED_COMPATIBILITY -> context.applications.keys
        }

        val candidates = linkedSetOf<String>()
        val exclusions = linkedMapOf<String, MemoryExclusionReason>()

        for (packageName in packageNames) {
            val reason = exclusionReason(packageName, context, protected, notifying)
            if (reason != null) {
                exclusions[packageName] = reason
            } else {
                candidates.add(packageName)
            }
        }

        return MemoryEvaluationResult(
            candidates = candidates,
            exclusions = exclusions,
            totalAnalyzed = packageNames.size
        )
    }

    fun selectCandidates(context: MemoryEvaluationContext): Set<String> =
        evaluate(context).candidates

    fun exclusionReason(packageName: String, context: MemoryEvaluationContext): MemoryExclusionReason? =
        exclusionReason(packageName, context, context.protectedPackages.normalized(), context.activeNotificationPackages.normalized())

    private fun exclusionReason(
        packageName: String,
        context: MemoryEvaluationContext,
        protected: Set<String>,
        notifying: Set<String>
    ): MemoryExclusionReason? {
        val application = context.applications[packageName]
        return when {
            packageName in protected -> MemoryExclusionReason.PROTECTED
            packageName in notifying -> MemoryExclusionReason.ACTIVE_NOTIFICATION
            isVendorPackage(packageName) || application?.isSystemApp == true || application?.isUpdatedSystemApp == true ->
                MemoryExclusionReason.VENDOR_OR_SYSTEM
            application == null || !application.enabled -> MemoryExclusionReason.DISABLED
            !isStale(context.lastUsedByPackage[packageName], context.nowEpochMs, context.inactivityThresholdMs) ->
                MemoryExclusionReason.RECENTLY_USED
            context.mode == MemoryDiscoveryMode.STRICT_PROCESS &&
                !isExclusivelyCached(packageName, context.processes, context.cachedImportanceThreshold) ->
                MemoryExclusionReason.NOT_CACHED_PROCESS
            else -> null
        }
    }

    fun isExclusivelyCached(
        packageName: String,
        processes: List<ProcessSnapshot>,
        threshold: Int
    ): Boolean {
        var found = false
        for (process in processes) {
            if (process.packageNames.none { it.trim() == packageName }) continue
            if (process.importance < threshold) return false
            if (process.packageNames.any { it.isNotBlank() && it.trim() != packageName }) return false
            found = true
        }
        return found
    }

    private fun isStale(lastUsedEpochMs: Long?, nowEpochMs: Long, thresholdMs: Long): Boolean =
        lastUsedEpochMs == null || nowEpochMs - lastUsedEpochMs >= thresholdMs

    private fun Set<String>.normalized(): Set<String> {
        if (all { it.isNotEmpty() && it == it.trim() }) return this
        return mapNotNullTo(hashSetOf()) { it.trim().ifEmpty { null } }
    }

    private fun isVendorPackage(packageName: String): Boolean =
        packageName == "android" ||
            packageName.startsWith("com.android.") ||
            packageName.startsWith("com.jancar.")
}
