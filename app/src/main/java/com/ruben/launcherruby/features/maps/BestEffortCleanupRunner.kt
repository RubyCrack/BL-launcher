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
        releaseOverlay: () -> Unit,
        releaseSurface: () -> Unit
    ): Throwable? = BestEffortCleanupRunner.run(
        detachSurface,
        releaseCamera,
        releaseOverlay,
        releaseSurface
    )
}

internal object MapConsumerDetachCleanup {
    fun run(
        detachCamera: () -> Unit,
        detachOverlay: () -> Unit
    ): Throwable? = BestEffortCleanupRunner.run(
        detachCamera,
        detachOverlay
    )
}

internal object MapCameraReleaseCleanup {
    fun run(
        removeAutoCenterCallback: () -> Unit,
        releaseAutoCenter: () -> Unit,
        releaseMarkerMotion: () -> Unit,
        resetHeadingReliability: () -> Unit,
        releaseGpsUpdates: () -> Unit,
        removeHandlerCallbacks: () -> Unit,
        clearMapAttachment: () -> Unit,
        clearCameraState: () -> Unit
    ): Throwable? = BestEffortCleanupRunner.run(
        removeAutoCenterCallback,
        releaseAutoCenter,
        releaseMarkerMotion,
        resetHeadingReliability,
        releaseGpsUpdates,
        removeHandlerCallbacks,
        clearMapAttachment,
        clearCameraState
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
