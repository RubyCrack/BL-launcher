package com.ruben.launcherruby.ui.settings

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class SettingsProcessMemorySample(
    val processName: String,
    val packageNames: List<String>,
    val pssKb: Long
)

internal data class SettingsExternalAppMemoryEntry(
    val packageName: String,
    val label: String,
    val pssKb: Long
)

internal data class SettingsVisibleProcess(
    val pid: Int,
    val processName: String,
    val packageNames: List<String>
)

internal enum class SettingsExternalAppMemoryStatus {
    PARTIAL,
    NO_VISIBLE_PROCESSES,
    UNAVAILABLE
}

internal data class SettingsExternalAppMemorySnapshot(
    val status: SettingsExternalAppMemoryStatus,
    val apps: List<SettingsExternalAppMemoryEntry>
)

internal class SettingsExternalAppMemorySampler(
    private val reader: SettingsExternalAppMemoryReader
) {
    private var cachedSnapshot: SettingsExternalAppMemorySnapshot? = null
    private var lastReadElapsedMs: Long? = null

    suspend fun sample(nowElapsedMs: Long): SettingsExternalAppMemorySnapshot {
        currentCoroutineContext().ensureActive()
        val previousReadElapsedMs = lastReadElapsedMs
        if (
            cachedSnapshot == null ||
            previousReadElapsedMs == null ||
            nowElapsedMs < previousReadElapsedMs ||
            nowElapsedMs - previousReadElapsedMs >= REFRESH_INTERVAL_MS
        ) {
            return reader.read().also { snapshot ->
                cachedSnapshot = snapshot
                lastReadElapsedMs = nowElapsedMs
            }
        }
        return cachedSnapshot!!
    }

    internal companion object {
        const val REFRESH_INTERVAL_MS = 6_000L
    }
}

internal object SettingsExternalAppMemoryRanker {

    fun rank(
        samples: List<SettingsProcessMemorySample>,
        launcherPackageName: String,
        labelsByPackage: Map<String, String>,
        limit: Int = DEFAULT_LIMIT
    ): List<SettingsExternalAppMemoryEntry> {
        val pssByPackage = samples
            .asSequence()
            .filter { it.pssKb > 0L }
            .mapNotNull { sample ->
                val processPackage = sample.processName.substringBefore(':')
                val packageName = if (processPackage in sample.packageNames) {
                    processPackage
                } else {
                    sample.packageNames.singleOrNull()
                }
                packageName?.let { it to sample.pssKb }
            }
            .filter { (packageName, _) -> packageName != launcherPackageName }
            .groupingBy { it.first }
            .fold(0L) { total, sample -> total + sample.second }

        return pssByPackage
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(limit.coerceAtLeast(0))
            .map { (packageName, pssKb) ->
                SettingsExternalAppMemoryEntry(
                    packageName = packageName,
                    label = labelsByPackage[packageName] ?: packageName,
                    pssKb = pssKb
                )
            }
    }

    private const val DEFAULT_LIMIT = 3
}
