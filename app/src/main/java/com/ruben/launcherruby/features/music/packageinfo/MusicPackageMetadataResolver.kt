package com.ruben.launcherruby.features.music.packageinfo

import com.ruben.launcherruby.features.music.policy.InFlightKeyGate
import com.ruben.launcherruby.features.music.policy.LatestPackageRequestGate

internal data class MusicPackagePresentation(
    val packageName: String = "",
    val appName: String = ""
)

internal fun interface MusicPackageBackend {
    fun loadLabel(packageName: String): String?
}

internal interface MusicPackageTaskRunner {
    fun background(task: () -> Unit)
    fun foreground(task: () -> Unit)
}

internal class MusicPackageMetadataResolver(
    private val backend: MusicPackageBackend,
    private val taskRunner: MusicPackageTaskRunner,
    private val isCurrentGeneration: (Long) -> Boolean,
    cacheSize: Int = DEFAULT_CACHE_SIZE
) {
    private val labelCache = object : LinkedHashMap<String, String?>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, String?>
        ): Boolean = size > cacheSize
    }
    private val preloadGate = InFlightKeyGate<String>()
    private val fallbackGate = LatestPackageRequestGate()

    fun labelFor(packageName: String): String = synchronized(labelCache) {
        labelCache[packageName]
    } ?: packageName

    fun preload(packageName: String, generation: Long, onLoaded: () -> Unit) {
        if (packageName.isBlank() || hasCachedLabel(packageName)) return
        val lease = preloadGate.acquire(packageName) ?: return
        taskRunner.background {
            val label = backend.loadLabel(packageName)
            if (!isCurrentGeneration(generation) || !preloadGate.isCurrent(lease)) {
                preloadGate.release(lease)
                return@background
            }
            synchronized(labelCache) {
                labelCache[packageName] = label
            }
            preloadGate.release(lease)
            taskRunner.foreground {
                if (isCurrentGeneration(generation)) onLoaded()
            }
        }
    }

    fun resolveFallback(
        requestedPackage: String,
        generation: Long,
        onResolved: (MusicPackagePresentation) -> Unit
    ) {
        val lease = fallbackGate.acquire(requestedPackage) ?: return
        taskRunner.background {
            val presentation = requestedPackage
                .takeIf { it.isNotBlank() }
                ?.let { packageName ->
                    val cachedLabel = synchronized(labelCache) { labelCache[packageName] }
                    (cachedLabel ?: backend.loadLabel(packageName))?.let { label ->
                        MusicPackagePresentation(packageName, label)
                    }
                }
                ?: MusicPackagePresentation()
            taskRunner.foreground {
                try {
                    if (!isCurrentGeneration(generation) || !fallbackGate.isCurrent(lease)) {
                        return@foreground
                    }
                    if (presentation.packageName.isNotBlank()) {
                        synchronized(labelCache) {
                            labelCache[presentation.packageName] = presentation.appName
                        }
                    }
                    onResolved(presentation)
                } finally {
                    fallbackGate.release(lease)
                }
            }
        }
    }

    fun clear() {
        preloadGate.clear()
        fallbackGate.clear()
        synchronized(labelCache) {
            labelCache.clear()
        }
    }

    private fun hasCachedLabel(packageName: String): Boolean = synchronized(labelCache) {
        labelCache.containsKey(packageName)
    }

    private companion object {
        const val DEFAULT_CACHE_SIZE = 20
    }
}
