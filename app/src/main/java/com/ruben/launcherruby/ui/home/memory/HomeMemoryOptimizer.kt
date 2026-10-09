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
        data class Ready(
            val mode: MemoryDiscoveryMode,
            val processes: List<ProcessSnapshot>,
            val applications: Map<String, ApplicationSnapshot>,
            val lastUsed: Map<String, Long>,
            val notifying: Set<String>,
            val now: Long,
            val threshold: Long
        ) : DiscoveryState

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
        val state = when (val prep = prepareDiscovery(inactivityOptionId)) {
            is DiscoveryState.Failed -> {
                val res = stopped(prep.status, prep.mode, memoryBefore)
                currentCoroutineContext().ensureActive()
                lastResult = res
                return res
            }
            is DiscoveryState.Ready -> prep
        }

        val evaluation = evaluateCandidates(state, protectedPackages())
        logEvaluationDecision(state, evaluation)

        val cleanup = executeCleanupRequests(
            candidates = evaluation.candidates,
            state = state,
            protectedPackages = protectedPackages
        )
        if (cleanup.accepted > 0) backend.awaitReclaim()

        val memoryAfter = readAvailableMemory()
        val reclaimedBytes = computeReclaimedBytes(memoryBefore, memoryAfter)

        val result = buildOptimizationResult(
            cleanup = cleanup,
            state = state,
            evaluation = evaluation,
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

    private fun prepareDiscovery(inactivityOptionId: String): DiscoveryState {
        if (!memoryOperation(backend::hasUsageAccess).getOrDefault(false)) {
            return DiscoveryState.Failed(HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED)
        }

        val processes = memoryOperation(backend::runningProcesses).getOrDefault(emptyList())
        val mode = if (hasForeignProcess(processes)) {
            MemoryDiscoveryMode.STRICT_PROCESS
        } else {
            MemoryDiscoveryMode.LIMITED_COMPATIBILITY
        }
        val notificationAccess = memoryOperation(backend::hasNotificationAccess).getOrElse {
            return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        }
        if (mode == MemoryDiscoveryMode.LIMITED_COMPATIBILITY && !notificationAccess) {
            return DiscoveryState.Failed(HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED, mode)
        }

        val now = memoryOperation(backend::nowEpochMs).getOrElse {
            return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        }
        if (ClockSanity.isImplausible(now)) return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        val threshold = HomeMemoryInactivityPolicy.durationMs(inactivityOptionId)
        val applications = loadApplications(mode, processes) ?: run {
            return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        }
        val lastUsed = memoryOperation {
            backend.lastUsedByPackage(now - threshold, now)
        }.getOrNull()
        usageSafetyFailure()?.let { return DiscoveryState.Failed(it, mode) }
        if (lastUsed.isNullOrEmpty()) return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        val notifying = if (notificationAccess) {
            memoryOperation(backend::activeNotificationPackages).getOrElse {
                return DiscoveryState.Failed(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
            }
        } else {
            emptySet()
        }

        return DiscoveryState.Ready(
            mode = mode,
            processes = processes,
            applications = applications,
            lastUsed = lastUsed,
            notifying = notifying,
            now = now,
            threshold = threshold
        )
    }

    private fun loadApplications(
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

    private fun evaluateCandidates(
        state: DiscoveryState.Ready,
        protected: Set<String>
    ): MemoryEvaluationResult = HomeMemoryOptimizationPolicy.evaluate(
        MemoryEvaluationContext(
            processes = state.processes,
            applications = state.applications,
            lastUsedByPackage = state.lastUsed,
            protectedPackages = protected,
            activeNotificationPackages = state.notifying,
            cachedImportanceThreshold = backend.cachedImportanceThreshold,
            nowEpochMs = state.now,
            inactivityThresholdMs = state.threshold,
            mode = state.mode
        )
    )

    private fun logEvaluationDecision(
        state: DiscoveryState.Ready,
        evaluation: MemoryEvaluationResult
    ) {
        val protectedCount = evaluation.exclusions.count { it.value == MemoryExclusionReason.PROTECTED }
        val activeNotificationCount = evaluation.exclusions.count { it.value == MemoryExclusionReason.ACTIVE_NOTIFICATION }
        val vendorSystemCount = evaluation.exclusions.count { it.value == MemoryExclusionReason.VENDOR_OR_SYSTEM }
        val recentlyUsedCount = evaluation.exclusions.count { it.value == MemoryExclusionReason.RECENTLY_USED }

        backend.logDecision(
            "mode=${state.mode} total=${evaluation.totalAnalyzed} candidates=${evaluation.candidates.size} " +
                "protected=$protectedCount notifying=$activeNotificationCount vendor=$vendorSystemCount " +
                "recent=$recentlyUsedCount api=${backend.apiLevel} patch=${backend.securityPatch}"
        )
    }

    private suspend fun executeCleanupRequests(
        candidates: Set<String>,
        state: DiscoveryState.Ready,
        protectedPackages: () -> Set<String>
    ): CleanupExecution {
        var accepted = 0
        var failed = 0
        var status = HomeMemoryOptimizationStatus.COMPLETED

        for (packageName in candidates) {
            currentCoroutineContext().ensureActive()
            val eligible = checkCandidateEligibility(packageName, state, protectedPackages)
            when (eligible) {
                EligibilityResult.INELIGIBLE -> continue
                is EligibilityResult.Error -> {
                    status = eligible.status
                    break
                }
                EligibilityResult.ELIGIBLE -> {
                    val ageMs = state.lastUsed[packageName]?.let { state.now - it }
                    backend.logDecision("request=$packageName age=${ageBucket(ageMs, state.threshold)} mode=${state.mode}")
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
            }
        }
        return CleanupExecution(accepted, failed, status)
    }

    private sealed interface EligibilityResult {
        data object ELIGIBLE : EligibilityResult
        data object INELIGIBLE : EligibilityResult
        data class Error(val status: HomeMemoryOptimizationStatus) : EligibilityResult
    }

    private fun checkCandidateEligibility(
        packageName: String,
        state: DiscoveryState.Ready,
        protectedPackages: () -> Set<String>
    ): EligibilityResult {
        if (!memoryOperation(backend::hasUsageAccess).getOrDefault(false)) {
            return EligibilityResult.Error(HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED)
        }
        val currentNow = memoryOperation(backend::nowEpochMs).getOrNull()
            ?: return EligibilityResult.Error(HomeMemoryOptimizationStatus.UNSUPPORTED)
        if (ClockSanity.isImplausible(currentNow)) return EligibilityResult.Error(HomeMemoryOptimizationStatus.UNSUPPORTED)
        val currentUsage = memoryOperation { backend.lastUsedByPackage(currentNow - state.threshold, currentNow) }.getOrNull()
        usageSafetyFailure()?.let { return EligibilityResult.Error(it) }
        if (currentUsage.isNullOrEmpty()) return EligibilityResult.Error(HomeMemoryOptimizationStatus.UNSUPPORTED)

        val notificationAccess = memoryOperation(backend::hasNotificationAccess).getOrNull()
            ?: return EligibilityResult.Error(HomeMemoryOptimizationStatus.UNSUPPORTED)

        if (!notificationAccess && state.mode == MemoryDiscoveryMode.LIMITED_COMPATIBILITY) {
            return EligibilityResult.Error(HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED)
        }
        val notifications = if (notificationAccess) {
            memoryOperation(backend::activeNotificationPackages).getOrNull()
                ?: return EligibilityResult.Error(HomeMemoryOptimizationStatus.UNSUPPORTED)
        } else {
            emptySet()
        }
        val processes = memoryOperation(backend::runningProcesses).getOrNull()
            ?: return EligibilityResult.Error(HomeMemoryOptimizationStatus.UNSUPPORTED)
        val currentMode = if (state.mode == MemoryDiscoveryMode.STRICT_PROCESS || hasForeignProcess(processes)) {
            MemoryDiscoveryMode.STRICT_PROCESS
        } else {
            MemoryDiscoveryMode.LIMITED_COMPATIBILITY
        }

        val stillEligible = HomeMemoryOptimizationPolicy.selectCandidates(
            MemoryEvaluationContext(
                processes = processes,
                applications = mapOfNotNull(packageName, state.applications[packageName]),
                lastUsedByPackage = currentUsage,
                protectedPackages = protectedPackages(),
                activeNotificationPackages = notifications,
                cachedImportanceThreshold = backend.cachedImportanceThreshold,
                nowEpochMs = currentNow,
                inactivityThresholdMs = state.threshold,
                mode = currentMode
            )
        ).contains(packageName)

        return if (stillEligible) EligibilityResult.ELIGIBLE else EligibilityResult.INELIGIBLE
    }

    private fun usageSafetyFailure(): HomeMemoryOptimizationStatus? {
        if (!memoryOperation(backend::hasUsageAccess).getOrDefault(false)) return HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED
        val now = memoryOperation(backend::nowEpochMs).getOrNull()
        return if (now == null || ClockSanity.isImplausible(now)) HomeMemoryOptimizationStatus.UNSUPPORTED else null
    }

    private fun computeReclaimedBytes(before: Long, after: Long): Long =
        if (before > 0L && after > before) after - before else 0L

    private fun buildOptimizationResult(
        cleanup: CleanupExecution,
        state: DiscoveryState.Ready,
        evaluation: MemoryEvaluationResult,
        memoryBefore: Long,
        memoryAfter: Long,
        reclaimedBytes: Long
    ) = HomeMemoryOptimizationResult(
        requestedPackageCount = cleanup.accepted,
        reclaimedBytes = reclaimedBytes,
        failedRequestCount = cleanup.failed,
        status = cleanup.status,
        mode = state.mode,
        totalAnalyzedCount = evaluation.totalAnalyzed,
        candidateCount = evaluation.candidates.size,
        protectedCount = evaluation.exclusions.count { it.value == MemoryExclusionReason.PROTECTED },
        activeNotificationCount = evaluation.exclusions.count { it.value == MemoryExclusionReason.ACTIVE_NOTIFICATION },
        recentlyUsedCount = evaluation.exclusions.count { it.value == MemoryExclusionReason.RECENTLY_USED },
        vendorSystemCount = evaluation.exclusions.count { it.value == MemoryExclusionReason.VENDOR_OR_SYSTEM },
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

    private fun readAvailableMemory(): Long =
        memoryOperation(backend::availableMemoryBytes).getOrDefault(0L)

    private fun mapOfNotNull(
        packageName: String,
        application: ApplicationSnapshot?
    ): Map<String, ApplicationSnapshot> =
        application?.let { mapOf(packageName to it) }.orEmpty()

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
    override fun application(packageName: String): ApplicationSnapshot? =
        memoryOperation { packageManager.getApplicationInfo(packageName, 0).toSnapshot() }.getOrNull()

    @Suppress("DEPRECATION")
    override fun installedApplications(): List<ApplicationSnapshot> =
        packageManager.getInstalledApplications(0).map { it.toSnapshot() }

    override fun lastUsedByPackage(startEpochMs: Long, endEpochMs: Long): Map<String, Long>? =
        usageStatsManager.queryUsageStats(
            UsageStatsManager.INTERVAL_BEST,
            startEpochMs,
            endEpochMs
        )?.associate { stats -> stats.packageName to stats.lastTimeUsed }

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

private inline fun <T> memoryOperation(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it is CancellationException) throw it }
