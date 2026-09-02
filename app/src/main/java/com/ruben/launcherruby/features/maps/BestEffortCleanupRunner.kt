package com.ruben.launcherruby.features.maps

internal object BestEffortCleanupRunner {
    fun run(vararg steps: () -> Unit): Throwable? {
        var firstFailure: Throwable? = null
        steps.forEach { step ->
            try {
                step()
            } catch (failure: Throwable) {
                if (firstFailure == null) {
                    firstFailure = failure
                } else if (failure !== firstFailure) {
                    firstFailure.addSuppressed(failure)
                }
            }
        }
        return firstFailure
    }
}

internal object MapReleaseCleanup {
    fun run(
        detachSurface: () -> Unit,
        releaseCamera: () -> Unit,
        releaseRadar: () -> Unit,
        releaseSurface: () -> Unit
    ): Throwable? = BestEffortCleanupRunner.run(
        detachSurface,
        releaseCamera,
        releaseRadar,
        releaseSurface
    )
}

internal object MapConsumerDetachCleanup {
    fun run(
        detachCamera: () -> Unit,
        detachRadar: () -> Unit
    ): Throwable? = BestEffortCleanupRunner.run(
        detachCamera,
        detachRadar
    )
}

internal object MapSurfaceReleaseCleanup {
    fun run(
        detachMap: () -> Unit,
        releaseStartup: () -> Unit,
        releaseAssets: () -> Unit,
        destroyMapView: () -> Unit,
        clearMapView: () -> Unit
    ): Throwable? = BestEffortCleanupRunner.run(
        detachMap,
        releaseStartup,
        releaseAssets,
        destroyMapView,
        clearMapView
    )
}
