package com.ruben.launcherruby.ui.home.theme

import com.ruben.launcherruby.ui.home.JavapBytecode

import android.location.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNightModeControllerTest {
    @Test
    fun dashboardInflationAppliesThePersistedNightMode() {
        JavapBytecode.assertInOrder(
            JavapBytecode.methodNamed("com.ruben.launcherruby.ui.home.dashboard.HomeDashboardCoordinator", "inflate"),
            JavapBytecode.constant("String modo_noche"),
            JavapBytecode.invocation("ProfilePrefsManager.getString:"),
            JavapBytecode.invocation("HomeNightModeController.setMode:")
        )
    }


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
    fun firstUnknownHeadlightValueKeepsTheCurrentTheme() {
        val controller = controller()
        controller.setMode("auto")

        controller.onLightsChanged(null)

        assertTrue(headlightThemes.isEmpty())
    }

    @Test
    fun returningToAutomaticModeAppliesTheTransitionIgnoredWhileForced() {
        val controller = controller()
        controller.setMode("auto")
        controller.onLightsChanged(true)
        controller.setMode("on")
        controller.onLightsChanged(false)

        controller.setMode("auto")
        controller.onLightsChanged(false)

        assertEquals(listOf(true, false), headlightThemes)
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

    @Test
    fun mapCreatedAfterInitialNoOpReceivesTheCurrentState() {
        var mapReady = false
        val delivered = mutableListOf<Boolean>()
        val controller = HomeNightModeController(
            currentHour = { 23 },
            nightStartHour = { 21 },
            nightEndHour = { 7 },
            applyHeadlightTheme = {},
            applyMapNight = { if (mapReady) delivered += it },
            applyModeAlpha = {}
        )
        controller.setMode("auto")

        controller.apply()
        mapReady = true
        controller.reapplyAfterMapInflation()

        assertEquals(listOf(true), delivered)
    }

    @Test
    fun resolvedModesDoNotReadUnusedScheduleProviders() {
        var hourReads = 0
        var startReads = 0
        var endReads = 0
        val controller = HomeNightModeController(
            currentHour = { hourReads++; 12 },
            nightStartHour = { startReads++; 21 },
            nightEndHour = { endReads++; 7 },
            applyHeadlightTheme = {},
            applyMapNight = {},
            applyModeAlpha = {},
            solarNight = { true },
            distanceTo = { _, _ -> 10_000f },
            copyLocation = { Location(it) }
        )

        controller.setMode("on")
        controller.apply()
        controller.setMode("off")
        controller.apply()
        controller.setMode("gps")
        controller.onLocation(Location("gps"))

        assertEquals(0, hourReads)
        assertEquals(0, startReads)
        assertEquals(0, endReads)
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
