package com.ruben.launcherruby.ui.home.theme

import com.ruben.launcherruby.ui.home.JavapBytecode

import android.location.Location
import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.features.maps.location.SolarDaylightCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    private val mapNightStates = mutableListOf<Boolean>()
    private val modeAlphas = mutableListOf<Float>()

    @Test
    fun forcedModesOverrideScheduleAndSolarResult() {
        val controller = controller(solarNight = { error("Forced mode must not calculate solar night") })
        controller.onLocation(Location("known-position"))
        currentHour = 12
        controller.setMode("on")
        controller.apply()
        currentHour = 23
        controller.setMode("off")
        controller.apply()

        assertEquals(listOf(true, false), mapNightStates)
    }

    @Test
    fun gpsWithoutSolarResultFallsBackToSchedule() {
        val controller = controller(solarNight = { null })
        controller.setMode("gps")
        currentHour = 23
        controller.onLocation(Location("solar-unavailable"))
        currentHour = 12
        controller.applyIfAutomatic()

        assertEquals(listOf(true, false), mapNightStates)
    }

    @Test
    fun automaticAndUnknownModesFollowScheduleOnClockTicksWithoutCalculatingSolarNight() {
        for (mode in listOf("auto", "unknown", "")) {
            mapNightStates.clear()
            val controller = controller(solarNight = { error("Schedule must not calculate solar night") })
            controller.onLocation(Location("known-position"))
            controller.setMode(mode)
            currentHour = 12
            controller.apply()
            currentHour = 23
            controller.applyIfAutomatic()
            controller.applyIfAutomatic()
            currentHour = 12
            controller.applyIfAutomatic()
            controller.applyIfAutomatic()

            assertEquals(mode, listOf(false, true, false), mapNightStates)
        }
    }

    @Test
    fun clearDiscardsSolarPositionAndReplaysTheScheduledState() {
        val controller = controller(solarNight = { false })
        controller.setMode("gps")
        currentHour = 23
        controller.onLocation(Location("daylight-position"))
        controller.clear()
        controller.apply()

        assertEquals(listOf(false, true), mapNightStates)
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

    private fun fix(utc: Long, elapsed: Long) = object : Location("gps") {
        override fun getTime() = utc
        override fun getElapsedRealtimeNanos() = elapsed
    }

    @Test
    fun nearbyGpsFixRestoresSolarNightAfterColdStartWithFirmwareDate() {
        currentHour = 23
        distanceMeters = 10f
        val controller = controller { if (ClockSanity.isImplausible(it.time)) null else false }
        controller.setMode("gps")
        val validTime = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 43_200_000L
        controller.onLocation(fix(1_528_027_200_000L, 1_000_000_000L))
        controller.onLocation(fix(validTime, 2_000_000_000L))
        controller.onLocation(fix(validTime + 1_000L, 3_000_000_000L))

        assertEquals(listOf(true, false), mapNightStates)
        assertEquals(2, modeAlphas.size)
    }

    @Test
    fun nearbyGpsFixWithElapsedRealtimeReplacesZeroElapsedBaselineOnce() {
        currentHour = 23
        distanceMeters = 10f
        val controller = controller()
        controller.setMode("gps")
        val validTime = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 43_200_000L
        controller.onLocation(fix(validTime, 0L))
        controller.onLocation(fix(validTime, 2_000_000_000L))
        controller.onLocation(fix(validTime + 1_000L, 3_000_000_000L))

        assertEquals(2, locationCopies)
    }

    @Test
    fun locationReevaluatesOnlyAtTenKilometreBoundary() {
        val controller = controller()
        controller.setMode("auto")
        currentHour = 23

        val utc = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS
        controller.onLocation(fix(utc, 1_000_000_000L))
        distanceMeters = 9_999f
        controller.onLocation(fix(utc + 1_000L, 2_000_000_000L))
        distanceMeters = 10_000f
        controller.onLocation(fix(utc + 2_000L, 3_000_000_000L))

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

    @Test
    fun solarNightTimestampUsesSystemClockWhenPlausibleAndFallsBackToGpsTimeWithElapsedDelta() {
        val validSystemMs = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 86_400_000L
        val validGpsMs = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 12 * 3_600_000L
        val implausible2018Ms = 1_528_027_200_000L

        assertEquals(
            validSystemMs,
            HomeNightModeController.resolveSolarNightMillis(
                locationTimeMs = validGpsMs,
                locationElapsedNanos = 5_000_000_000L,
                systemNowMs = validSystemMs,
                elapsedNowMs = 15_000L
            )
        )

        assertEquals(
            validGpsMs + 10_000L,
            HomeNightModeController.resolveSolarNightMillis(
                locationTimeMs = validGpsMs,
                locationElapsedNanos = 5_000_000_000L,
                systemNowMs = implausible2018Ms,
                elapsedNowMs = 15_000L
            )
        )

        // Robolectric/JVM safety: zero elapsedRealtimeNanos must not add uptime onto location.time.
        assertEquals(
            validGpsMs,
            HomeNightModeController.resolveSolarNightMillis(
                locationTimeMs = validGpsMs,
                locationElapsedNanos = 0L,
                systemNowMs = implausible2018Ms,
                elapsedNowMs = 500_000L
            )
        )

        // If both clocks are implausible, SolarDaylightCalculator returns null and schedule wins.
        val resolvedBothBad = HomeNightModeController.resolveSolarNightMillis(
            locationTimeMs = implausible2018Ms,
            locationElapsedNanos = 5_000_000_000L,
            systemNowMs = 0L,
            elapsedNowMs = 15_000L
        )
        assertNull(SolarDaylightCalculator.isNight(40.4168, -3.7038, resolvedBothBad))
    }

    private fun controller(
        solarNight: (Location) -> Boolean? = { null }
    ) = HomeNightModeController(
        currentHour = { currentHour },
        nightStartHour = { startHour },
        nightEndHour = { endHour },
        applyMapNight = { mapNightStates += it },
        applyModeAlpha = { modeAlphas += it },
        solarNight = solarNight,
        distanceTo = { _, _ -> distanceMeters },
        copyLocation = {
            locationCopies++
            it
        }
    )
}
