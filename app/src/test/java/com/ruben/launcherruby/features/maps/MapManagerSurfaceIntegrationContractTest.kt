package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapManagerSurfaceIntegrationContractTest {

    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt"
    ).readText()
    private val attachBody = source
        .substringAfter("private fun attachMap(map: GoogleMap) {")
        .substringBefore("private fun detachMap(map: GoogleMap)")
    private val detachBody = source
        .substringAfter("private fun detachMap(map: GoogleMap) {")
        .substringBefore("fun actualizarPosicion(location: Location)")

    @Test
    fun facadeOwnsNoMapViewOrGoogleMapState() {
        val mapStateDeclaration = Regex(
            """\b(?:val|var)\s+\w+\s*:\s*(?:MapView|GoogleMap)\??(?=\s|=|$)"""
        )

        assertTrue(source.contains("private val surfaceController = MapSurfaceController("))
        assertTrue(source.contains("private val cameraController = MapCameraController("))
        assertFalse(mapStateDeclaration.containsMatchIn(source))
        assertFalse(Regex("""\bOnMapReadyCallback\b""").containsMatchIn(source))
    }

    @Test
    fun attachTransactionOrdersSetupAndRollback() {
        val cameraAttach = attachBody.indexOf("cameraController.attachMap(map")
        val tryBlock = attachBody.indexOf("try {")
        val radarAttach = attachBody.indexOf("radarCoordinator.attachMap(map)")
        val catchBlock = attachBody.indexOf("catch (error: Exception)")
        val radarDetach = attachBody.indexOf("radarCoordinator.detachMap()")
        val cameraDetach = attachBody.indexOf("cameraController.detachMap(map)")
        val rethrow = attachBody.indexOf("throw error")
        val functionEnd = attachBody.lastIndexOf("}")
        val catchEnd = attachBody.lastIndexOf("}", functionEnd - 1)

        assertTrue(cameraAttach >= 0)
        assertTrue(cameraAttach < tryBlock)
        assertTrue(tryBlock < radarAttach)
        assertTrue(radarAttach < catchBlock)
        assertTrue(catchBlock < radarDetach)
        assertTrue(radarDetach < cameraDetach)
        assertTrue(cameraDetach < rethrow)
        assertTrue(rethrow < catchEnd)
    }

    @Test
    fun detachDisconnectsBothAttachedMapConsumers() {
        assertTrue(detachBody.contains("cameraController.detachMap(map)"))
        assertTrue(detachBody.contains("radarCoordinator.detachMap()"))
    }

    @Test
    fun facadeForwardsImmutableRadarRecordsAndAnimationOnly() {
        assertTrue(source.contains("fun updateRadarRecords(records: List<RadarRecord>)"))
        assertTrue(source.contains("radarCoordinator.updateRecords(records)"))
        assertTrue(source.contains("fun animateNearbyRadar(location: Location)"))
        assertTrue(source.contains("radarCoordinator.animateNearby(location)"))
        assertFalse(source.contains("RadarRepository"))
        assertFalse(source.contains("RadarCacheStore"))
        assertFalse(source.contains("queryIfNeeded"))
        assertFalse(source.contains("relevantRadar"))
    }
}
