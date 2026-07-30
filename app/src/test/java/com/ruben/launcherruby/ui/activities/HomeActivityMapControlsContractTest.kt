package com.ruben.launcherruby.ui.activities

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeActivityMapControlsContractTest {

    private val source = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt")
        .readText()

    @Test
    fun classicAndCardZoomControlsDelegateToMapManager() {
        assertTrue(source.contains("onMapZoomIn = { mapManager?.zoomIn() }"))
        assertTrue(source.contains("onMapZoomOut = { mapManager?.zoomOut() }"))
        assertTrue(source.contains("b.btnZoomIn.setOnClickListener { mapManager?.zoomIn() }"))
        assertTrue(source.contains("b.btnZoomOut.setOnClickListener { mapManager?.zoomOut() }"))
        assertFalse(source.contains("mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn())"))
        assertFalse(source.contains("mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut())"))
    }
}
