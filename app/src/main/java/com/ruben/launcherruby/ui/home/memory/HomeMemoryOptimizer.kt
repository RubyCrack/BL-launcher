package com.ruben.launcherruby.ui.home.memory

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.ruben.launcherruby.core.notifications.NotificationReceiver
import com.ruben.launcherruby.features.music.policy.NotificationAccessPolicy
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
    val mode: MemoryDiscoveryMode? = null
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
    suspend fun optimize(
        protectedPackages: () -> Set<String>,
        inactivityOptionId: String
    ): HomeMemoryOptimizationResult {
        if (!runCatching(backend::hasUsageAccess).getOrDefault(false)) {
            return stopped(HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED)
        }

        val processes = runCatching(backend::runningProcesses).getOrDefault(emptyList())
        val mode = if (hasForeignProcess(processes)) {
            MemoryDiscoveryMode.STRICT_PROCESS
        } else {
            MemoryDiscoveryMode.LIMITED_COMPATIBILITY
        }
        val notificationAccess = runCatching(backend::hasNotificationAccess).getOrElse {
            return stopped(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        }
        if (mode == MemoryDiscoveryMode.LIMITED_COMPATIBILITY && !notificationAccess) {
            return stopped(HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED, mode)
        }

        val now = runCatching(backend::nowEpochMs).getOrElse {
            return stopped(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        }
        val threshold = HomeMemoryInactivityPolicy.durationMs(inactivityOptionId)
        val applications = when (mode) {
            MemoryDiscoveryMode.STRICT_PROCESS -> processes
                .flatMapTo(linkedSetOf()) { it.packageNames }
                .mapNotNull { packageName ->
                    runCatching { backend.application(packageName.trim()) }.getOrNull()
                }
            MemoryDiscoveryMode.LIMITED_COMPATIBILITY -> runCatching {
                backend.installedApplications()
            }.getOrElse {
                return stopped(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
            }
        }.associateBy(ApplicationSnapshot::packageName)
        val lastUsed = runCatching {
            backend.lastUsedByPackage(now - threshold, now)
        }.getOrNull() ?: run {
            return stopped(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
        }
        val notifying = if (notificationAccess) {
            runCatching(backend::activeNotificationPackages).getOrElse {
                return stopped(HomeMemoryOptimizationStatus.UNSUPPORTED, mode)
            }
        } else emptySet()
        val memoryBefore = readAvailableMemory()
        val candidates = HomeMemoryOptimizationPolicy.selectCandidates(
            processes = processes,
            applications = applications,
            lastUsedByPackage = lastUsed,
            protectedPackages = protectedPackages(),
            activeNotificationPackages = notifying,
            cachedImportanceThreshold = backend.cachedImportanceThreshold,
            nowEpochMs = now,
            inactivityThresholdMs = threshold,
            mode = mode
        )

        backend.logDecision(
            "mode=$mode candidates=${candidates.size} api=${backend.apiLevel} patch=${backend.securityPatch}"
        )
        var acceptedRequests = 0
        var failedRequests = 0
        var finalStatus = HomeMemoryOptimizationStatus.COMPLETED
        for (packageName in candidates) {
            val currentNow = runCatching(backend::nowEpochMs).getOrNull()
            val currentUsage = currentNow?.let { timestamp ->
                runCatching {
                    backend.lastUsedByPackage(timestamp - threshold, timestamp)
                }.getOrNull()
            }
            if (currentNow == null || currentUsage == null) {
                finalStatus = HomeMemoryOptimizationStatus.UNSUPPORTED
                break
            }
            val currentNotificationAccess = runCatching(backend::hasNotificationAccess).getOrNull()
            if (currentNotificationAccess == null) {
                finalStatus = HomeMemoryOptimizationStatus.UNSUPPORTED
                break
            }
            if (!currentNotificationAccess && mode == MemoryDiscoveryMode.LIMITED_COMPATIBILITY) {
                finalStatus = HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED
                break
            }
            val currentNotifications = if (currentNotificationAccess) {
                runCatching(backend::activeNotificationPackages).getOrNull()
            } else emptySet()
            if (currentNotifications == null) {
                finalStatus = HomeMemoryOptimizationStatus.UNSUPPORTED
                break
            }
            val currentProcesses = if (mode == MemoryDiscoveryMode.STRICT_PROCESS) {
                runCatching(backend::runningProcesses).getOrNull() ?: continue
            } else {
                emptyList()
            }
            val stillEligible = HomeMemoryOptimizationPolicy.selectCandidates(
                processes = currentProcesses,
                applications = mapOfNotNull(packageName, applications[packageName]),
                lastUsedByPackage = currentUsage,
                protectedPackages = protectedPackages(),
                activeNotificationPackages = currentNotifications.orEmpty(),
                cachedImportanceThreshold = backend.cachedImportanceThreshold,
                nowEpochMs = currentNow,
                inactivityThresholdMs = threshold,
                mode = mode
            ).contains(packageName)
            if (!stillEligible) continue
            val ageMs = lastUsed[packageName]?.let { now - it }
            backend.logDecision("request=$packageName age=${ageBucket(ageMs, threshold)} mode=$mode")
            if (runCatching { backend.requestCleanup(packageName) }.isSuccess) {
                acceptedRequests += 1
            } else {
                failedRequests += 1
            }
        }
        if (acceptedRequests > 0) backend.awaitReclaim()

        val memoryAfter = readAvailableMemory()
        val reclaimedBytes = if (memoryBefore > 0L && memoryAfter > memoryBefore) {
            memoryAfter - memoryBefore
        } else {
            0L
        }
        return HomeMemoryOptimizationResult(
            requestedPackageCount = acceptedRequests,
            reclaimedBytes = reclaimedBytes,
            failedRequestCount = failedRequests,
            status = finalStatus,
            mode = mode
        )
    }

    suspend fun optimize(protectedPackages: Set<String>): HomeMemoryOptimizationResult =
        optimize({ protectedPackages }, HomeMemoryInactivityPolicy.DEFAULT_ID)

    private fun stopped(
        status: HomeMemoryOptimizationStatus,
        mode: MemoryDiscoveryMode? = null
    ) = HomeMemoryOptimizationResult(0, 0L, status = status, mode = mode)

    private fun hasForeignProcess(processes: List<ProcessSnapshot>): Boolean =
        processes.any { process ->
            process.packageNames.any { it.isNotBlank() && it.trim() != backend.launcherPackageName }
        }

    private fun readAvailableMemory(): Long =
        runCatching(backend::availableMemoryBytes).getOrDefault(0L)

    private fun Iterable<String>.normalized(): Set<String> =
        mapTo(hashSetOf(), String::trim).filterTo(hashSetOf(), String::isNotBlank)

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

    override fun application(packageName: String): ApplicationSnapshot? =
        runCatching { packageManager.getPackageInfo(packageName, PackageManager.GET_SERVICES) }
            .getOrNull()
            ?.let { packageInfo ->
                packageInfo.applicationInfo?.toSnapshot(
                    hasDeclaredServices = !packageInfo.services.isNullOrEmpty()
                )
            }

    @Suppress("DEPRECATION")
    override fun installedApplications(): List<ApplicationSnapshot> =
        packageManager.getInstalledPackages(PackageManager.GET_SERVICES).mapNotNull { packageInfo ->
            packageInfo.applicationInfo?.toSnapshot(
                hasDeclaredServices = !packageInfo.services.isNullOrEmpty()
            )
        }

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

    private fun ApplicationInfo.toSnapshot(hasDeclaredServices: Boolean) = ApplicationSnapshot(
        packageName = packageName,
        isSystemApp = flags and ApplicationInfo.FLAG_SYSTEM != 0,
        isUpdatedSystemApp = flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
        enabled = enabled,
        hasDeclaredServices = hasDeclaredServices
    )

    private companion object {
        const val TAG = "MemoryOptimizer"
        const val RECLAIM_SETTLE_MS = 350L
    }
}
