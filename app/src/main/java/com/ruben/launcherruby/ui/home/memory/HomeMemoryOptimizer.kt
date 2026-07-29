package com.ruben.launcherruby.ui.home.memory

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.delay

internal data class HomeMemoryOptimizationResult(
    val optimizedPackageCount: Int,
    val reclaimedBytes: Long
)

internal interface HomeMemoryOptimizationBackend {
    val cachedImportanceThreshold: Int

    fun runningProcesses(): List<ProcessSnapshot>
    fun application(packageName: String): ApplicationSnapshot?
    fun availableMemoryBytes(): Long
    fun requestCleanup(packageName: String)
    suspend fun awaitReclaim()
}

internal class HomeMemoryOptimizer(
    private val backend: HomeMemoryOptimizationBackend
) {
    suspend fun optimize(protectedPackages: Set<String>): HomeMemoryOptimizationResult {
        val memoryBefore = readAvailableMemory()
        val processes = runCatching(backend::runningProcesses).getOrDefault(emptyList())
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

        var successfulRequests = 0
        candidates.forEach { packageName ->
            if (runCatching { backend.requestCleanup(packageName) }.isSuccess) {
                successfulRequests += 1
            }
        }
        if (successfulRequests > 0) backend.awaitReclaim()

        val memoryAfter = readAvailableMemory()
        val reclaimedBytes = if (memoryBefore > 0L && memoryAfter > memoryBefore) {
            memoryAfter - memoryBefore
        } else {
            0L
        }
        return HomeMemoryOptimizationResult(successfulRequests, reclaimedBytes)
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
        activityManager.runningAppProcesses.orEmpty().map { process ->
            ProcessSnapshot(
                packageNames = process.pkgList?.toList().orEmpty(),
                importance = process.importance
            )
        }

    @Suppress("DEPRECATION")
    override fun application(packageName: String): ApplicationSnapshot? =
        runCatching { packageManager.getApplicationInfo(packageName, 0) }
            .getOrNull()
            ?.let { info ->
                ApplicationSnapshot(
                    packageName = packageName,
                    isSystemApp = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    isUpdatedSystemApp =
                        info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
                    enabled = info.enabled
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

    override suspend fun awaitReclaim() {
        delay(RECLAIM_SETTLE_MS)
    }

    private companion object {
        const val RECLAIM_SETTLE_MS = 350L
    }
}
