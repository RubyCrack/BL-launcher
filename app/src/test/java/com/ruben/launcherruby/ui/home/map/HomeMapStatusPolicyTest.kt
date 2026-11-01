package com.ruben.launcherruby.ui.home.map

import com.ruben.launcherruby.features.maps.MapDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeMapStatusPolicyTest {
    @Test fun gpsFailureCausesRemainDistinctWithoutOverridingMapFailures() {
        val cases = mapOf(
            HomeGpsStatus.DISABLED to HomeMapStatusMessage.GPS_DISABLED,
            HomeGpsStatus.PERMISSION_REQUIRED to HomeMapStatusMessage.GPS_PERMISSION_REQUIRED,
            HomeGpsStatus.PROVIDERS_DISABLED to HomeMapStatusMessage.GPS_PROVIDERS_DISABLED,
            HomeGpsStatus.UNAVAILABLE to HomeMapStatusMessage.GPS_UNAVAILABLE
        )
        cases.forEach { (gps, expected) ->
            assertEquals(expected, HomeMapStatusPolicy.resolve(state(), gps, false))
            assertEquals(HomeMapStatusMessage.NETWORK,
                HomeMapStatusPolicy.resolve(state(internetLikelyOk = false), gps, false))
            assertEquals(HomeMapStatusMessage.FATAL_CONFIGURATION,
                HomeMapStatusPolicy.resolve(state(apiKeyPresent = false), gps, false))
        }
    }


    @Test
    fun fatalAndNetworkStatusesHavePriorityOverMapAndGps() {
        assertEquals(
            HomeMapStatusMessage.FATAL_CONFIGURATION,
            HomeMapStatusPolicy.resolve(
                state(apiKeyPresent = false, internetLikelyOk = false),
                HomeGpsStatus.WAITING,
                mapLoadTimedOut = true
            )
        )
        assertEquals(
            HomeMapStatusMessage.NETWORK,
            HomeMapStatusPolicy.resolve(
                state(internetLikelyOk = false, lastMapLoadedAgeMs = null),
                HomeGpsStatus.DISABLED,
                mapLoadTimedOut = true
            )
        )
    }

    @Test
    fun configuredMapWithoutLoadedCallbackStopsShowingLoadingAfterWatchdog() {
        val mapState = state(lastMapLoadedAgeMs = null)

        assertEquals(
            HomeMapStatusMessage.MAP_LOADING,
            HomeMapStatusPolicy.resolve(mapState, HomeGpsStatus.WAITING, mapLoadTimedOut = false)
        )
        assertEquals(
            HomeMapStatusMessage.GPS_WAITING,
            HomeMapStatusPolicy.resolve(mapState, HomeGpsStatus.WAITING, mapLoadTimedOut = true)
        )
        assertEquals(
            HomeMapStatusMessage.NONE,
            HomeMapStatusPolicy.resolve(mapState, HomeGpsStatus.FRESH, mapLoadTimedOut = true)
        )
    }

    @Test
    fun startupWatchdogCoversMapThatNeverReachesReadyCallback() {
        val mapState = state(lastMapReadyAgeMs = null, lastMapLoadedAgeMs = null)

        assertEquals(
            HomeMapStatusMessage.MAP_LOADING,
            HomeMapStatusPolicy.resolve(
                mapState,
                HomeGpsStatus.WAITING,
                mapLoadTimedOut = false,
                mapInitializationActive = true
            )
        )
        assertEquals(
            HomeMapStatusMessage.MAP_UNCONFIRMED,
            HomeMapStatusPolicy.resolve(
                mapState,
                HomeGpsStatus.WAITING,
                mapLoadTimedOut = true,
                mapInitializationActive = true
            )
        )
    }

    @Test
    fun gpsStatusesAppearOnlyAfterMapRenderingIsConfirmed() {
        val loadedMap = state(lastMapLoadedAgeMs = 100L)

        assertEquals(
            HomeMapStatusMessage.GPS_DISABLED,
            HomeMapStatusPolicy.resolve(loadedMap, HomeGpsStatus.DISABLED, mapLoadTimedOut = false)
        )
        assertEquals(
            HomeMapStatusMessage.GPS_STALE,
            HomeMapStatusPolicy.resolve(loadedMap, HomeGpsStatus.STALE, mapLoadTimedOut = false)
        )
        assertEquals(
            HomeMapStatusMessage.NONE,
            HomeMapStatusPolicy.resolve(loadedMap, HomeGpsStatus.INACTIVE, mapLoadTimedOut = false)
        )
    }

    private fun state(
        apiKeyPresent: Boolean = true,
        playServicesOk: Boolean = true,
        internetLikelyOk: Boolean = true,
        lastMapReadyAgeMs: Long? = 1_000L,
        lastMapLoadedAgeMs: Long? = 500L,
    ) = MapDiagnostics.State(
        environment = MapDiagnostics.Environment(
            apiKeyPresent = apiKeyPresent,
            playServicesOk = playServicesOk,
            playServicesStatus = if (playServicesOk) "OK" else "SERVICE_MISSING",
            internetLikelyOk = internetLikelyOk
        ),
        lastMapReadyAgeMs = lastMapReadyAgeMs,
        lastError = null,
        lastErrorFatal = false,
        lastMapLoadedAgeMs = lastMapLoadedAgeMs,
    )
}
