package com.ruben.launcherruby.ui.activities

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeActivityMapControlsContractTest {

    private val source = File("src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt")
        .readText()

    @Test
    fun cardMapControlsDelegateToMapManager() {
        assertTrue(source.contains("onMapZoomIn = { host.mapManager?.zoomIn() }"))
        assertTrue(source.contains("onMapZoomOut = { host.mapManager?.zoomOut() }"))
        assertTrue(source.contains("onMapCenter = { host.mapManager?.centrarEnMiUbicacion() }"))
        assertFalse(source.contains("mapManager?.googleMap"))
    }
}
