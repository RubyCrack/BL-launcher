package com.ruben.launcherruby.ui.home.map

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLocationStatusControllerContractTest {

    @Test
    fun controllerPublishesTypedGnssSignalWithoutReplacingFusionCallback() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
        ).readText()

        assertTrue(source.contains("updateGnssSignal: (GnssSignalSnapshot) -> Unit"))
        assertTrue(source.contains("GnssSignalSnapshot(nuevaCalidad, usados, cn0Max)"))
        assertTrue(source.contains("updateGnssQuality(nuevaCalidad)"))
        assertTrue(source.contains("if (snapshot != controller.lastGnssSignal)"))
        assertTrue(source.contains("updateGnssSignal(GnssSignalSnapshot())"))
    }

    @Test
    fun connectivityControllerTreatsRedactedConnectedWifiAsNeutral() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicConnectivityController.kt"
        ).readText()

        assertTrue(source.contains("if (connected && ssid == null)"))
        assertTrue(source.contains("return@runCatching neutralRow(WIFI_TITLE)"))
    }
}
