package com.ruben.launcherruby.ui.settings

import android.app.ActivityManager
import android.content.Context

private fun loadPackageManagerLabel(context: Context, packageName: String): String? = runCatching {
    val packageManager = context.packageManager
    val applicationInfo = packageManager.getApplicationInfo(packageName, 0)
    packageManager.getApplicationLabel(applicationInfo).toString()
}.getOrNull()

internal interface SettingsExternalAppMemoryBackend {
    val launcherPackageName: String

    fun visibleProcesses(): List<SettingsVisibleProcess>?

    fun readPssKb(pids: List<Int>): List<Long>?

    fun loadLabel(packageName: String): String?
}

internal class SettingsExternalAppMemoryReader(
    private val backend: SettingsExternalAppMemoryBackend
) {

    suspend fun read(): SettingsExternalAppMemorySnapshot {
        val visibleProcesses = readSettingsResource { backend.visibleProcesses() }.getOrThrow()
            ?: return unavailable()
        val processes = visibleProcesses
            .asSequence()
            .filter { it.pid > 0 }
            .filter { process ->
                process.packageNames.isNotEmpty() &&
                    backend.launcherPackageName !in process.packageNames
            }
            .take(MAX_VISIBLE_PROCESSES)
            .toList()
        if (processes.isEmpty()) return noVisibleProcesses()

        val pssKb = readSettingsResource { backend.readPssKb(processes.map { it.pid }) }.getOrThrow()
            ?: return unavailable()
        val rankedApps = SettingsExternalAppMemoryRanker.rank(
            samples = processes.zip(pssKb).map { (process, pss) ->
                SettingsProcessMemorySample(process.processName, process.packageNames, pss)
            },
            launcherPackageName = backend.launcherPackageName,
            labelsByPackage = emptyMap()
        )
        if (rankedApps.isEmpty()) return noVisibleProcesses()

        return SettingsExternalAppMemorySnapshot(
            status = SettingsExternalAppMemoryStatus.PARTIAL,
            apps = rankedApps.map { app ->
                app.copy(label = readSettingsResource { backend.loadLabel(app.packageName) }.getOrThrow() ?: app.packageName)
            }
        )
    }

    private fun unavailable() = SettingsExternalAppMemorySnapshot(
        status = SettingsExternalAppMemoryStatus.UNAVAILABLE,
        apps = emptyList()
    )

    private fun noVisibleProcesses() = SettingsExternalAppMemorySnapshot(
        status = SettingsExternalAppMemoryStatus.NO_VISIBLE_PROCESSES,
        apps = emptyList()
    )

    private companion object {
        const val MAX_VISIBLE_PROCESSES = 24
    }
}

internal class AndroidSettingsExternalAppMemoryBackend private constructor(
    override val launcherPackageName: String,
    private val activityManager: ActivityManager?,
    private val loadPackageManagerLabel: (String) -> String?
) : SettingsExternalAppMemoryBackend {

    constructor(context: Context) : this(
        launcherPackageName = context.applicationContext.packageName,
        activityManager = context.applicationContext
            .getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager,
        loadPackageManagerLabel = { packageName ->
            loadPackageManagerLabel(context.applicationContext, packageName)
        }
    )

    internal constructor(
        launcherPackageName: String,
        loadPackageManagerLabel: (String) -> String?
    ) : this(launcherPackageName, null, loadPackageManagerLabel)

    private val labelsByPackage = mutableMapOf<String, String?>()

    override fun visibleProcesses(): List<SettingsVisibleProcess>? = runCatching {
        activityManager?.runningAppProcesses?.map { process ->
            SettingsVisibleProcess(
                pid = process.pid,
                processName = process.processName,
                packageNames = process.pkgList?.toList().orEmpty()
            )
        }
    }.getOrNull()

    override fun readPssKb(pids: List<Int>): List<Long>? = runCatching {
        activityManager?.getProcessMemoryInfo(pids.toIntArray())?.map { it.totalPss.toLong() }
    }.getOrNull()

    override fun loadLabel(packageName: String): String? {
        if (packageName in labelsByPackage) return labelsByPackage[packageName]

        return loadPackageManagerLabel(packageName).also { label ->
            labelsByPackage[packageName] = label
        }
    }
}
