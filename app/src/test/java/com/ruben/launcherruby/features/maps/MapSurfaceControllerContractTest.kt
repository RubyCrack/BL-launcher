package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapSurfaceControllerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/maps/MapSurfaceController.kt"
    )

    @Test
    fun ownsMapViewLifecycleAndExplicitAttachment() {
        assertTrue(source.exists())
        val text = source.readText()
        assertTrue(text.contains("internal class MapSurfaceController"))
        assertTrue(text.contains("fun initialize(savedInstanceState: Bundle?)"))
        assertTrue(text.contains("fun saveState(outState: Bundle)"))
        assertTrue(text.contains("onMapAttached: (GoogleMap) -> Unit"))
        assertTrue(text.contains("onMapDetached: (GoogleMap) -> Unit"))
        assertTrue(text.contains("fun detachCurrentMap()"))
        assertTrue(text.contains("fun release()"))
        assertFalse(text.contains("MapRadarCoordinator"))
        assertFalse(text.contains("MapCameraPolicy"))
    }

    @Test
    fun guardsAsyncCallbacksByReleaseAndMapIdentity() {
        val text = source.readText()

        assertTrue(text.contains("!released && attachedMap === map"))
        assertTrue(text.contains("resolveStyleResId() == resId"))
        assertTrue(text.contains("onCarIconLoaded(descriptor)"))
        assertTrue(text.contains("onMapLoaded()"))
    }

    @Test
    fun publishesConfiguredMapAndDetachesBeforeDestroy() {
        val text = source.readText()
        val ready = text.substringAfter("override fun onMapReady(map: GoogleMap)")
            .substringBefore("private fun applyMapStyle()")
        val detach = text.substringAfter("fun detachCurrentMap()")
            .substringBefore("fun release()")
        val release = text.substringAfter("fun release()")
            .substringBefore("private fun applyMapStyle()")

        assertTrue(ready.indexOf("detachCurrentMap()") < ready.indexOf("MAP_READY_START"))
        assertTrue(ready.indexOf("map.uiSettings.isCompassEnabled = false") < ready.indexOf("onMapAttached(map)"))
        assertTrue(ready.indexOf("onMapAttached(map)") < ready.indexOf("MAP_READY_CONFIGURED"))
        assertTrue(detach.indexOf("attachedMap = null") < detach.indexOf("onMapDetached(map)"))
        assertTrue(detach.contains("BestEffortCleanupRunner.run("))
        assertTrue(release.indexOf("detachCurrentMap()") < release.indexOf("mapView?.onDestroy()"))
        assertTrue(release.contains("MapSurfaceReleaseCleanup.run("))
        assertTrue(release.contains("if (released) return"))
    }

    @Test
    fun attachesMapAndRequestsCarIconBeforeRegisteringLoadedCallback() {
        val ready = source.readText()
            .substringAfter("override fun onMapReady(map: GoogleMap)")
            .substringBefore("fun detachCurrentMap()")

        val attachIndex = ready.indexOf("onMapAttached(map)")
        val loadCarIconIndex = ready.indexOf("loadCarIcon(map)")
        val loadedCallbackIndex = ready.indexOf("map.setOnMapLoadedCallback")

        assertTrue(attachIndex >= 0)
        assertTrue(loadCarIconIndex >= 0)
        assertTrue(loadedCallbackIndex >= 0)
        assertTrue(attachIndex < loadCarIconIndex)
        assertTrue(loadCarIconIndex < loadedCallbackIndex)
    }

    @Test
    fun setupFailureClearsCandidateListenersEvenBeforeMapPublication() {
        val catchBlock = source.readText()
            .substringAfter("} catch (error: Throwable) {")
            .substringBefore("MapDiagnostics.markFatalError(\"Map ready config:")

        val ownershipCaptureIndex = catchBlock.indexOf("val ownsAttachment = attachedMap === map")
        val identityClearIndex = catchBlock.indexOf("if (ownsAttachment) attachedMap = null")
        val listenerCleanupIndex = catchBlock.indexOf("{ clearMapListeners(map) }")
        val detachIndex = catchBlock.indexOf(
            "{ if (mapPublished && ownsAttachment) onMapDetached(map) }"
        )

        assertTrue(ownershipCaptureIndex >= 0)
        assertTrue(identityClearIndex > ownershipCaptureIndex)
        assertTrue(listenerCleanupIndex > identityClearIndex)
        assertTrue(detachIndex > listenerCleanupIndex)
        assertFalse(catchBlock.substringBefore("{ clearMapListeners(map) }").contains("if (ownsAttachment) {"))
    }
}
