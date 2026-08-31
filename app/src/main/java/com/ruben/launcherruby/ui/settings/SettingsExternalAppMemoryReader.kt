package com.ruben.launcherruby.ui.settings

import android.app.ActivityManager
import android.content.Context

internal interface SettingsExternalAppMemoryBackend {
    val launcherPackageName: String

    fun visibleProcesses(): List<SettingsVisibleProcess>?

    fun readPssKb(pids: List<Int>): List<Long>?

    fun loadLabel(packageName: String): String?
}

internal class SettingsExternalAppMemoryReader(
    private val backend: SettingsExternalAppMemoryBackend
) {

    fun read(): SettingsExternalAppMemorySnapshot {
        val visibleProcesses = backend.visibleProcesses()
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

        val pssKb = backend.readPssKb(processes.map { it.pid })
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
                app.copy(label = backend.loadLabel(app.packageName) ?: app.packageName)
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

internal class AndroidSettingsExternalAppMemoryBackend(context: Context) :
    SettingsExternalAppMemoryBackend {

    private val appContext = context.applicationContext
    private val activityManager =
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    private val packageManager = appContext.packageManager
    private val labelsByPackage = mutableMapOf<String, String?>()

    override val launcherPackageName: String = appContext.packageName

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

    override fun loadLabel(packageName: String): String? = labelsByPackage.getOrPut(packageName) {
        runCatching {
            val applicationInfo = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(applicationInfo).toString()
        }.getOrNull()
    }
}
