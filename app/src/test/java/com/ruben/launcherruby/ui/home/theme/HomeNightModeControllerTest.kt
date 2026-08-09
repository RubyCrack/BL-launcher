package com.ruben.launcherruby.ui.home.theme

import android.location.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNightModeControllerTest {

    private var currentHour = 12
    private var startHour = 21
    private var endHour = 7
    private var distanceMeters = 0f
    private var locationCopies = 0
    private val headlightThemes = mutableListOf<Boolean?>()
    private val mapNightStates = mutableListOf<Boolean>()
    private val modeAlphas = mutableListOf<Float>()

    @Test
    fun forcedModesIgnoreHeadlightChanges() {
        val controller = controller()

        controller.setMode("on")
        controller.onLightsChanged(true)
        controller.onLightsChanged(false)
        controller.setMode("off")
        controller.onLightsChanged(true)

        assertTrue(headlightThemes.isEmpty())
    }

    @Test
    fun automaticModesApplyOnlyHeadlightTransitions() {
        val controller = controller()
        controller.setMode("auto")

        controller.onLightsChanged(true)
        controller.onLightsChanged(true)
        controller.onLightsChanged(false)
        controller.onLightsChanged(false)
        controller.onLightsChanged(null)

        assertEquals(listOf(true, false, null), headlightThemes)
    }

    @Test
    fun repeatedApplyKeepsAlphaCurrentWithoutReapplyingMapState() {
        val controller = controller()
        controller.setMode("auto")
        currentHour = 23

        controller.apply()
        controller.apply()

        assertEquals(listOf(true), mapNightStates)
        assertEquals(listOf(0.75f, 0.75f), modeAlphas)
    }

    @Test
    fun changingModeRefreshesAlphaEvenWhenNightStateDoesNotChange() {
        val controller = controller()
        currentHour = 23

        controller.setMode("auto")
        controller.apply()
        controller.setMode("on")
        controller.apply()

        assertEquals(listOf(true), mapNightStates)
        assertEquals(listOf(0.75f, 1f), modeAlphas)
    }

    @Test
    fun gpsUsesSolarResultFromLatestAcceptedLocation() {
        var solarNight = true
        val controller = controller(solarNight = { solarNight })
        controller.setMode("gps")

        controller.onLocation(Location("first"))
        solarNight = false
        distanceMeters = 10_000f
        controller.onLocation(Location("second"))

        assertEquals(listOf(true, false), mapNightStates)
    }

    @Test
    fun locationReevaluatesOnlyAtTenKilometreBoundary() {
        val controller = controller()
        controller.setMode("auto")
        currentHour = 23

        controller.onLocation(Location("first"))
        distanceMeters = 9_999f
        controller.onLocation(Location("near"))
        distanceMeters = 10_000f
        controller.onLocation(Location("far"))

        assertEquals(2, locationCopies)
        assertEquals(listOf(0.75f, 0.75f), modeAlphas)
    }

    @Test
    fun mapInflationForcesCurrentNightStateIntoNewMap() {
        val controller = controller()
        controller.setMode("auto")
        currentHour = 23

        controller.apply()
        controller.reapplyAfterMapInflation()

        assertEquals(listOf(true, true), mapNightStates)
    }

    private fun controller(
        solarNight: (Location) -> Boolean? = { null }
    ) = HomeNightModeController(
        currentHour = { currentHour },
        nightStartHour = { startHour },
        nightEndHour = { endHour },
        applyHeadlightTheme = { headlightThemes += it },
        applyMapNight = { mapNightStates += it },
        applyModeAlpha = { modeAlphas += it },
        solarNight = solarNight,
        distanceTo = { _, _ -> distanceMeters },
        copyLocation = {
            locationCopies++
            Location(it)
        }
    )
}
