package com.ruben.launcherruby.ui.home.memory

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import kotlinx.coroutines.delay

internal data class HomeMemoryOptimizationResult(
    val requestedPackageCount: Int,
    val reclaimedBytes: Long,
    val failedRequestCount: Int = 0
)

internal interface HomeMemoryOptimizationBackend {
    val cachedImportanceThreshold: Int

    fun runningProcesses(): List<ProcessSnapshot>
    fun application(packageName: String): ApplicationSnapshot?
    fun availableMemoryBytes(): Long
    fun isPackageStillCached(packageName: String): Boolean
    fun requestCleanup(packageName: String)
    suspend fun awaitReclaim()
}

internal class HomeMemoryOptimizer(
    private val backend: HomeMemoryOptimizationBackend
) {
    suspend fun optimize(protectedPackages: Set<String>): HomeMemoryOptimizationResult {
        val memoryBefore = readAvailableMemory()
        val processes = backend.runningProcesses()
        val packageNames = processes
            .flatMapTo(linkedSetOf()) { process -> process.packageNames }
            .mapTo(linkedSetOf()) { packageName -> packageName.trim() }
        val applications = packageNames.mapNotNull { packageName ->
            runCatching { backend.application(packageName) }
                .getOrNull()
                ?.let { application -> packageName to application }
        }.toMap()
        val candidates = HomeMemoryOptimizationPolicy.selectCandidates(
            processes = processes,
            applications = applications,
            protectedPackages = protectedPackages,
            cachedImportanceThreshold = backend.cachedImportanceThreshold
        )

        var acceptedRequests = 0
        var failedRequests = 0
        candidates.forEach { packageName ->
            if (!backend.isPackageStillCached(packageName)) return@forEach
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
            failedRequestCount = failedRequests
        )
    }

    private fun readAvailableMemory(): Long =
        runCatching(backend::availableMemoryBytes).getOrDefault(0L)
}

internal class AndroidHomeMemoryOptimizationBackend(context: Context) :
    HomeMemoryOptimizationBackend {

    private val appContext = context.applicationContext
    private val activityManager =
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val packageManager = appContext.packageManager

    override val cachedImportanceThreshold: Int =
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED

    override fun runningProcesses(): List<ProcessSnapshot> =
        checkNotNull(activityManager.runningAppProcesses) {
            "Running process information is unavailable"
        }.map { process ->
            ProcessSnapshot(
                packageNames = process.pkgList?.toList().orEmpty(),
                importance = process.importance
            )
        }

    @Suppress("DEPRECATION")
    override fun application(packageName: String): ApplicationSnapshot? =
        runCatching {
            packageManager.getPackageInfo(packageName, PackageManager.GET_SERVICES)
        }
            .getOrNull()
            ?.let { packageInfo ->
                val info = packageInfo.applicationInfo ?: return@let null
                ApplicationSnapshot(
                    packageName = packageName,
                    isSystemApp = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    isUpdatedSystemApp =
                        info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
                    enabled = info.enabled,
                    hasDeclaredServices = !packageInfo.services.isNullOrEmpty()
                )
            }

    override fun availableMemoryBytes(): Long {
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return memoryInfo.availMem
    }

    override fun requestCleanup(packageName: String) {
        activityManager.killBackgroundProcesses(packageName)
    }

    override fun isPackageStillCached(packageName: String): Boolean {
        val runningProcesses = checkNotNull(activityManager.runningAppProcesses) {
            "Running process information is unavailable during revalidation"
        }
        val matchingProcesses = runningProcesses
            .filter { process -> packageName in process.pkgList.orEmpty() }
        return matchingProcesses.isNotEmpty() && matchingProcesses.all { process ->
            process.importance >= cachedImportanceThreshold &&
                process.pkgList.orEmpty()
                    .mapTo(hashSetOf()) { it.trim() }
                    .count { it.isNotBlank() } == 1
        }
    }

    override suspend fun awaitReclaim() {
        delay(RECLAIM_SETTLE_MS)
    }

    private companion object {
        const val RECLAIM_SETTLE_MS = 350L
    }
}
