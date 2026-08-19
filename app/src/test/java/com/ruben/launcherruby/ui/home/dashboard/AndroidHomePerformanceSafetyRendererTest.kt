package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidHomePerformanceSafetyRendererTest {

    private val views = FakeViewPort()
    private val renderer = AndroidHomePerformanceSafetyRenderer(views)

    @Test
    fun safetyModeShowsSafetySurfacesAndHidesPerformanceAndSpeed() {
        renderer.setMode(active = true, showSpeed = true)

        assertEquals(true, views.cardSafetyMode)
        assertEquals(false, views.performanceTachoVisible)
        assertEquals(true, views.performanceSafetyVisible)
        assertEquals(true, views.cruiseSafetyMode)
        assertEquals(false, views.performanceTelemetryVisible)
        assertEquals(false, views.speedVisible)
    }

    @Test
    fun tachoModeRestoresPerformanceSurfacesAndConfiguredSpeed() {
        renderer.setMode(active = false, showSpeed = true)

        assertEquals(false, views.cardSafetyMode)
        assertEquals(true, views.performanceTachoVisible)
        assertEquals(false, views.performanceSafetyVisible)
        assertEquals(false, views.cruiseSafetyMode)
        assertEquals(true, views.performanceTelemetryVisible)
        assertEquals(true, views.speedVisible)

        renderer.setMode(active = false, showSpeed = false)

        assertEquals(false, views.speedVisible)
    }

    @Test
    fun renderDeliversTheSameSnapshotToAllSafetySurfaces() {
        val snapshot = HomePerformanceSafetyController.Snapshot(
            radarTitle = "RADAR",
            radarDistance = "300 m",
            radarAhead = true,
            canLogActive = true,
            perfLogActive = false,
            rangeKm = 420,
            fpsLogActive = true
        )

        renderer.render(snapshot)

        assertEquals(snapshot, views.cardSnapshot)
        assertEquals(snapshot, views.performanceSnapshot)
        assertEquals(snapshot, views.classicSnapshot)
    }

    private class FakeViewPort : HomePerformanceSafetyViewPort {
        var cardSafetyMode: Boolean? = null
        var performanceTachoVisible: Boolean? = null
        var performanceSafetyVisible: Boolean? = null
        var cruiseSafetyMode: Boolean? = null
        var performanceTelemetryVisible: Boolean? = null
        var speedVisible: Boolean? = null
        var cardSnapshot: HomePerformanceSafetyController.Snapshot? = null
        var performanceSnapshot: HomePerformanceSafetyController.Snapshot? = null
        var classicSnapshot: HomePerformanceSafetyController.Snapshot? = null

        override fun setCardSafetyMode(active: Boolean) {
            cardSafetyMode = active
        }

        override fun setPerformanceTachoVisible(visible: Boolean) {
            performanceTachoVisible = visible
        }

        override fun setPerformanceSafetyVisible(visible: Boolean) {
            performanceSafetyVisible = visible
        }

        override fun setCruiseSafetyMode(active: Boolean) {
            cruiseSafetyMode = active
        }

        override fun setPerformanceTelemetryVisible(visible: Boolean) {
            performanceTelemetryVisible = visible
        }

        override fun setSpeedVisible(visible: Boolean) {
            speedVisible = visible
        }

        override fun renderCard(snapshot: HomePerformanceSafetyController.Snapshot) {
            cardSnapshot = snapshot
        }

        override fun renderPerformance(snapshot: HomePerformanceSafetyController.Snapshot) {
            performanceSnapshot = snapshot
        }

        override fun renderClassic(snapshot: HomePerformanceSafetyController.Snapshot) {
            classicSnapshot = snapshot
        }
    }
}
