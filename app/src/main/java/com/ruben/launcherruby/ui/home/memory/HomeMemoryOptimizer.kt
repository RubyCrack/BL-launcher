package com.ruben.launcherruby.ui.home.memory

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.core.notifications.NotificationReceiver
import com.ruben.launcherruby.features.music.policy.NotificationAccessPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay

internal enum class HomeMemoryOptimizationStatus {
    COMPLETED,
    USAGE_ACCESS_REQUIRED,
    NOTIFICATION_ACCESS_REQUIRED,
    UNSUPPORTED
}

internal data class HomeMemoryOptimizationResult(
    val requestedPackageCount: Int,
    val reclaimedBytes: Long,
    val failedRequestCount: Int = 0,
    val status: HomeMemoryOptimizationStatus = HomeMemoryOptimizationStatus.COMPLETED,
    val mode: MemoryDiscoveryMode? = null,
    val totalAnalyzedCount: Int = 0,
    val candidateCount: Int = 0,
    val protectedCount: Int = 0,
    val activeNotificationCount: Int = 0,
    val recentlyUsedCount: Int = 0,
    val vendorSystemCount: Int = 0,
    val memoryBeforeBytes: Long = 0L,
    val memoryAfterBytes: Long = 0L,
    val exclusionBreakdown: Map<String, String> = emptyMap()
)

internal interface HomeMemoryOptimizationBackend {
    val cachedImportanceThreshold: Int
    val launcherPackageName: String
    val apiLevel: Int
    val securityPatch: String

    fun runningProcesses(): List<ProcessSnapshot>
    fun application(packageName: String): ApplicationSnapshot?
    fun installedApplications(): List<ApplicationSnapshot>
    fun lastUsedByPackage(startEpochMs: Long, endEpochMs: Long): Map<String, Long>?
    fun hasUsageAccess(): Boolean
    fun hasNotificationAccess(): Boolean
    fun activeNotificationPackages(): Set<String>
    fun nowEpochMs(): Long
    fun availableMemoryBytes(): Long
    fun requestCleanup(packageName: String)
    suspend fun awaitReclaim()
    fun logDecision(message: String) = Unit
}

internal class HomeMemoryOptimizer(
    private val backend: HomeMemoryOptimizationBackend
) {
    companion object {
        @Volatile
        var lastResult: HomeMemoryOptimizationResult? = null
            private set
    }

    private sealed interface DiscoveryState {
        data class Ready(val context: MemoryEvaluationContext) : DiscoveryState

        data class Failed(
            val status: HomeMemoryOptimizationStatus,
            val mode: MemoryDiscoveryMode? = null
        ) : DiscoveryState
    }

    private data class CleanupExecution(
        val accepted: Int,
        val failed: Int,
        val status: HomeMemoryOptimizationStatus
    )

    suspend fun optimize(
        protectedPackages: () -> Set<String>,
        inactivityOptionId: String
    ): HomeMemoryOptimizationResult {
        currentCoroutineContext().ensureActive()
        val memoryBefore = readAvailableMemory()
        val context = when (val prep = prepareDiscovery(inactivityOptionId)) {
            is DiscoveryState.Failed -> {
                val res = stopped(prep.status, prep.mode, memoryBefore)
                currentCoroutineContext().ensureActive()
                lastResult = res
                return res
            }
            is DiscoveryState.Ready -> prep.context
        }

        val evaluation = HomeMemoryOptimizationPolicy.evaluate(context.copy(protectedPackages = protectedPackages()))
        val exclusionCounts = evaluation.exclusions.values.groupingBy { it }.eachCount()
        logEvaluationDecision(context, evaluation, exclusionCounts)

        val cleanup = executeCleanupRequests(
            candidates = evaluation.candidates,
            context = context,
            protectedPackages = protectedPackages
        )
        if (cleanup.accepted > 0) backend.awaitReclaim()

        val memoryAfter = readAvailableMemory()
        val reclaimedBytes = computeReclaimedBytes(memoryBefore, memoryAfter)

        val result = buildOptimizationResult(
            cleanup = cleanup,
            context = context,
            evaluation = evaluation,
            exclusionCounts = exclusionCounts,
            memoryBefore = memoryBefore,
            memoryAfter = memoryAfter,
            reclaimedBytes = reclaimedBytes
        )
        currentCoroutineContext().ensureActive()
        lastResult = result
        return result
    }

    suspend fun optimize(protectedPackages: Set<String>): HomeMemoryOptimizationResult =
        optimize({ protectedPackages }, HomeMemoryInactivityPolicy.DEFAULT_ID)

    private suspend fun prepareDiscovery(inactivityOptionId: String): DiscoveryState =
        sampleRuntimeSnapshot(
            threshold = HomeMemoryInactivityPolicy.durationMs(inactivityOptionId),
            checkNotificationAccessBeforeUsage = true,
            resolveApplications = ::loadApplications
        )

    private suspend fun loadApplications(
        mode: MemoryDiscoveryMode,
        processes: List<ProcessSnapshot>
    ): Map<String, ApplicationSnapshot>? = when (mode) {
        MemoryDiscoveryMode.STRICT_PROCESS -> processes
            .flatMapTo(linkedSetOf()) { it.packageNames }
            .mapNotNull { packageName ->
                memoryOperation { backend.application(packageName.trim()) }.getOrNull()
            }
            .associateBy(ApplicationSnapshot::packageName)
        MemoryDiscoveryMode.LIMITED_COMPATIBILITY -> memoryOperation {
            backend.installedApplications().associateBy(ApplicationSnapshot::packageName)
        }.getOrNull()
    }

    private fun logEvaluationDecision(
        context: MemoryEvaluationContext,
        evaluation: MemoryEvaluationResult,
        exclusionCounts: Map<MemoryExclusionReason, Int>
    ) {
        val protectedCount = exclusionCounts[MemoryExclusionReason.PROTECTED] ?: 0
        val activeNotificationCount = exclusionCounts[MemoryExclusionReason.ACTIVE_NOTIFICATION] ?: 0
        val vendorSystemCount = exclusionCounts[MemoryExclusionReason.VENDOR_OR_SYSTEM] ?: 0
        val recentlyUsedCount = exclusionCounts[MemoryExclusionReason.RECENTLY_USED] ?: 0

        backend.logDecision(
            "mode=${context.mode} total=${evaluation.totalAnalyzed} candidates=${evaluation.candidates.size} " +
                "protected=$protectedCount notifying=$activeNotificationCount vendor=$vendorSystemCount " +
                "recent=$recentlyUsedCount api=${backend.apiLevel} patch=${backend.securityPatch}"
        )
    }

    private suspend fun executeCleanupRequests(
        candidates: Set<String>,
        context: MemoryEvaluationContext,
        protectedPackages: () -> Set<String>
    ): CleanupExecution {
        var accepted = 0
        var failed = 0
        var status = HomeMemoryOptimizationStatus.COMPLETED

        for (packageName in candidates) {
            currentCoroutineContext().ensureActive()
            val revalidatedContext = when (
                val snapshot = sampleRuntimeSnapshot(
                    threshold = context.inactivityThresholdMs,
                    checkNotificationAccessBeforeUsage = false,
                    initialMode = context.mode,
                    resolveApplications = { _, _ -> context.applications }
                )
            ) {
                is DiscoveryState.Failed -> {
                    status = snapshot.status
                    break
                }
                is DiscoveryState.Ready -> snapshot.context
            }
            val reason = HomeMemoryOptimizationPolicy.exclusionReason(
                packageName,
                revalidatedContext.copy(protectedPackages = protectedPackages())
            )
            if (reason != null) continue

            val ageMs = revalidatedContext.lastUsedByPackage[packageName]?.let { revalidatedContext.nowEpochMs - it }
            backend.logDecision("request=$packageName age=${ageBucket(ageMs, revalidatedContext.inactivityThresholdMs)} mode=${revalidatedContext.mode}")
            val unsafe = usageSafetyFailure()
            if (unsafe != null) {
                status = unsafe
                break
            }
            currentCoroutineContext().ensureActive()
            if (memoryOperation { backend.requestCleanup(packageName) }.isSuccess) {
                accepted += 1
            } else {
                failed += 1
            }
        }
        return CleanupExecution(accepted, failed, status)
    }

    private suspend fun sampleRuntimeSnapshot(
        threshold: Long,
        checkNotificationAccessBeforeUsage: Boolean,
        initialMode: MemoryDiscoveryMode? = null,
        resolveApplications: suspend (MemoryDiscoveryMode, List<ProcessSnapshot>) -> Map<String, ApplicationSnapshot>?
    ): DiscoveryState {
        if (!memoryOperation(backend::hasUsageAccess).getOrDefault(false)) {
            return DiscoveryState.Failed(HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED)
        }
        val processes = memoryOperation(backend::runningProcesses).getOrElse {
            return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED)
        }
        val mode = if (initialMode == MemoryDiscoveryMode.STRICT_PROCESS || hasForeignProcess(processes)) {
            MemoryDiscoveryMode.STRICT_PROCESS
        } else {
            MemoryDiscoveryMode.LIMITED_COMPATIBILITY
        }
        suspend fun readNotificationAccessOrFail(): Boolean? {
            val access = memoryOperation(backend::hasNotificationAccess).getOrElse { return null }
            return access
        }
        var notificationAccess = false
        if (checkNotificationAccessBeforeUsage) {
            notificationAccess = readNotificationAccessOrFail()
                ?: return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
            if (mode == MemoryDiscoveryMode.LIMITED_COMPATIBILITY && !notificationAccess) {
                return DiscoveryState.Failed(HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED, mode)
            }
        }

        val now = memoryOperation(backend::nowEpochMs).getOrElse {
            return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        }
        if (ClockSanity.isImplausible(now)) return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        val applications = resolveApplications(mode, processes)
            ?: return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        val lastUsed = memoryOperation {
            backend.lastUsedByPackage(now - threshold, now)
        }.getOrNull()
        usageSafetyFailure()?.let { return DiscoveryState.Failed(it, mode) }
        if (lastUsed.isNullOrEmpty()) return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)

        if (!checkNotificationAccessBeforeUsage) {
            notificationAccess = readNotificationAccessOrFail()
                ?: return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
            if (mode == MemoryDiscoveryMode.LIMITED_COMPATIBILITY && !notificationAccess) {
                return DiscoveryState.Failed(HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED, mode)
            }
        }
        val notifying = if (notificationAccess) {
            memoryOperation(backend::activeNotificationPackages).getOrElse {
                return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
            }
        } else {
            emptySet()
        }

        return DiscoveryState.Ready(MemoryEvaluationContext(
            mode = mode,
            processes = processes,
            applications = applications,
            lastUsedByPackage = lastUsed,
            activeNotificationPackages = notifying,
            cachedImportanceThreshold = backend.cachedImportanceThreshold,
            nowEpochMs = now,
            inactivityThresholdMs = threshold
        ))
    }

    private suspend fun usageSafetyFailure(): HomeMemoryOptimizationStatus? {
        if (!memoryOperation(backend::hasUsageAccess).getOrDefault(false)) return HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED
        val now = memoryOperation(backend::nowEpochMs).getOrNull()
        return if (now == null || ClockSanity.isImplausible(now)) HomeMemoryOptimizationStatus.UNSUPPORTED else null
    }

    private fun computeReclaimedBytes(before: Long, after: Long): Long =
        if (before > 0L && after > before) after - before else 0L

    private fun buildOptimizationResult(
        cleanup: CleanupExecution,
        context: MemoryEvaluationContext,
        evaluation: MemoryEvaluationResult,
        exclusionCounts: Map<MemoryExclusionReason, Int>,
        memoryBefore: Long,
        memoryAfter: Long,
        reclaimedBytes: Long
    ) = HomeMemoryOptimizationResult(
        requestedPackageCount = cleanup.accepted,
        reclaimedBytes = reclaimedBytes,
        failedRequestCount = cleanup.failed,
        status = cleanup.status,
        mode = context.mode,
        totalAnalyzedCount = evaluation.totalAnalyzed,
        candidateCount = evaluation.candidates.size,
        protectedCount = exclusionCounts[MemoryExclusionReason.PROTECTED] ?: 0,
        activeNotificationCount = exclusionCounts[MemoryExclusionReason.ACTIVE_NOTIFICATION] ?: 0,
        recentlyUsedCount = exclusionCounts[MemoryExclusionReason.RECENTLY_USED] ?: 0,
        vendorSystemCount = exclusionCounts[MemoryExclusionReason.VENDOR_OR_SYSTEM] ?: 0,
        memoryBeforeBytes = memoryBefore,
        memoryAfterBytes = memoryAfter,
        exclusionBreakdown = evaluation.exclusions.mapValues { it.value.name }
    )

    private fun stopped(
        status: HomeMemoryOptimizationStatus,
        mode: MemoryDiscoveryMode? = null,
        memoryBefore: Long = 0L
    ) = HomeMemoryOptimizationResult(
        requestedPackageCount = 0,
        reclaimedBytes = 0L,
        status = status,
        mode = mode,
        memoryBeforeBytes = memoryBefore,
        memoryAfterBytes = memoryBefore
    )

    private fun hasForeignProcess(processes: List<ProcessSnapshot>): Boolean =
        processes.any { process ->
            process.packageNames.any { it.isNotBlank() && it.trim() != backend.launcherPackageName }
        }

    private suspend fun readAvailableMemory(): Long =
        memoryOperation(backend::availableMemoryBytes).getOrDefault(0L)

    private fun ageBucket(ageMs: Long?, thresholdMs: Long): String = when {
        ageMs == null -> "unknown"
        ageMs < thresholdMs -> "recent"
        ageMs < thresholdMs * 2 -> "stale"
        else -> "very_stale"
    }
}

internal class AndroidHomeMemoryOptimizationBackend(context: Context) :
    HomeMemoryOptimizationBackend {

    private val appContext = context.applicationContext
    private val activityManager =
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val appOpsManager = appContext.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    private val usageStatsManager =
        appContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val packageManager = appContext.packageManager

    override val cachedImportanceThreshold: Int =
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
    override val launcherPackageName: String = appContext.packageName
    override val apiLevel: Int = Build.VERSION.SDK_INT
    override val securityPatch: String = Build.VERSION.SECURITY_PATCH.orEmpty()

    override fun runningProcesses(): List<ProcessSnapshot> =
        activityManager.runningAppProcesses.orEmpty().map { process ->
            ProcessSnapshot(process.pkgList?.toList().orEmpty(), process.importance)
        }

    @Suppress("DEPRECATION")
    override fun application(packageName: String): ApplicationSnapshot =
        packageManager.getApplicationInfo(packageName, 0).toSnapshot()

    @Suppress("DEPRECATION")
    override fun installedApplications(): List<ApplicationSnapshot> =
        packageManager.getInstalledApplications(0).map { it.toSnapshot() }

    override fun lastUsedByPackage(startEpochMs: Long, endEpochMs: Long): Map<String, Long>? =
        usageStatsManager.queryAndAggregateUsageStats(startEpochMs, endEpochMs)
            .mapValues { (_, stats) -> stats.lastTimeUsed }

    @Suppress("DEPRECATION")
    override fun hasUsageAccess(): Boolean =
        appOpsManager.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            launcherPackageName
        ) == AppOpsManager.MODE_ALLOWED

    override fun hasNotificationAccess(): Boolean =
        NotificationAccessPolicy.isComponentEnabled(
            enabledListeners = Settings.Secure.getString(
                appContext.contentResolver,
                "enabled_notification_listeners"
            ),
            packageName = appContext.packageName,
            listenerClass = NotificationReceiver::class.java.name
        )

    override fun activeNotificationPackages(): Set<String> =
        NotificationReceiver.notificationSnapshot().let { snapshot ->
            check(snapshot.connected) {
                "Notification listener is not connected"
            }
            snapshot.activePackages
        }

    override fun nowEpochMs(): Long = System.currentTimeMillis()

    override fun availableMemoryBytes(): Long {
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return memoryInfo.availMem
    }

    override fun requestCleanup(packageName: String) {
        activityManager.killBackgroundProcesses(packageName)
    }

    override suspend fun awaitReclaim() {
        delay(RECLAIM_SETTLE_MS)
    }

    override fun logDecision(message: String) {
        Log.i(TAG, message)
    }

    private fun ApplicationInfo.toSnapshot() = ApplicationSnapshot(
        packageName = packageName,
        isSystemApp = flags and ApplicationInfo.FLAG_SYSTEM != 0,
        isUpdatedSystemApp = flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
        enabled = enabled
    )

    private companion object {
        const val TAG = "MemoryOptimizer"
        const val RECLAIM_SETTLE_MS = 350L
    }
}

private suspend inline fun <T> memoryOperation(block: () -> T): Result<T> {
    currentCoroutineContext().ensureActive()
    val result = runCatching(block).onFailure { if (it is CancellationException) throw it }
    currentCoroutineContext().ensureActive()
    return result
}
