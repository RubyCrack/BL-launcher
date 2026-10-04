package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MapManagerRadarPauseContractTest {
    private val source = File("src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt").readText()

    @Test fun pauseAndStopSuspendRadarMotionBeforePausingTheSurface() {
        for ((method, surface) in listOf("pausar" to "pause", "detener" to "stop")) {
            val body = source.substringAfter("fun $method()").substringBefore("fun ")
            val radarPause = body.indexOf("radarCoordinator.pause()")
            assertTrue("$method must suspend the radar pulse", radarPause >= 0)
            assertTrue(radarPause < body.indexOf("surfaceController.$surface()"))
        }
    }

    @Test fun resumeRestoresRadarMotionOnlyAfterSurfaceResume() {
        val body = source.substringAfter("fun reanudar()").substringBefore("fun pausar")
        assertTrue(body.contains("radarCoordinator.resume()"))
        assertTrue(body.indexOf("surfaceController.resume()") < body.indexOf("radarCoordinator.resume()"))
    }
}
