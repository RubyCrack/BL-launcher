package com.ruben.launcherruby.features.weather

import android.app.Application
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AndroidWeatherGeocoderTest {
    @Test fun availabilityFailureFallsBackToWebAndArmsCooldown() = runBlocking {
        val gps = WeatherLocationPolicy.Coordinates(40.0, -3.0)
        var availabilityCalls = 0
        val resolver = AndroidWeatherGeocoder(
            platformLookup = { _, _ -> error("unexpected lookup") },
            webLookup = { _, _ -> "Madrid" },
            currentGps = { gps },
            gpsRevision = MutableStateFlow(0L),
            elapsedNowMs = { 1_000L },
            platformAvailable = {
                availabilityCalls++
                throw IllegalStateException("binder failure")
            }
        )
        assertEquals(WeatherCityResolver.City("Madrid", 0L), resolver.resolve(40.0, -3.0))
        assertEquals(WeatherCityResolver.City("Madrid", 0L), resolver.resolve(40.0, -3.0))
        assertEquals(1, availabilityCalls)
    }
    @Test fun unavailablePlatformFallsBackWithoutCallingPlatformLookup() = runBlocking {
        val gps = WeatherLocationPolicy.Coordinates(40.0, -3.0)
        var platformCalls = 0
        val resolver = AndroidWeatherGeocoder(
            platformLookup = { _, _ -> platformCalls++; "Platform city" },
            webLookup = { _, _ -> "Madrid" },
            currentGps = { gps },
            gpsRevision = MutableStateFlow(0L),
            platformAvailable = { false }
        )
        assertEquals(WeatherCityResolver.City("Madrid", 0L), resolver.resolve(40.0, -3.0))
        assertEquals(0, platformCalls)
    }

    @Test fun blockedAvailabilityTimesOutAndFallsBackToWeb() = runBlocking {
        val gps = WeatherLocationPolicy.Coordinates(40.0, -3.0)
        val release = CountDownLatch(1)
        val resolver = AndroidWeatherGeocoder(
            platformLookup = { _, _ -> error("lookup must not run") },
            webLookup = { _, _ -> "Madrid" },
            currentGps = { gps },
            gpsRevision = MutableStateFlow(0L),
            platformAvailable = {
                release.await(5, TimeUnit.SECONDS)
                true
            },
            platformTimeoutMs = 50L
        )
        try {
            assertEquals(WeatherCityResolver.City("Madrid", 0L), resolver.resolve(40.0, -3.0))
        } finally {
            release.countDown()
        }
    }

    @Test fun optOutDuringWebLookupDiscardsGpsCity() = runBlocking {
        var gps: WeatherLocationPolicy.Coordinates? = WeatherLocationPolicy.Coordinates(40.0, -3.0)
        val resolver = AndroidWeatherGeocoder(
            platformLookup = { _, _ -> null },
            webLookup = { _, _ ->
                gps = null
                "Madrid"
            },
            currentGps = { gps },
            gpsRevision = MutableStateFlow(0L)
        )
        assertNull(resolver.resolve(40.0, -3.0))
    }

    @Test fun sameFixAfterOptInDoesNotReusePreviousConsentOrCacheItsResult() = runBlocking {
        val fix = WeatherLocationPolicy.Coordinates(40.0, -3.0)
        var gps: WeatherLocationPolicy.Coordinates? = fix
        val revision = MutableStateFlow(0L)
        var webRequests = 0
        val lookupStarted = CompletableDeferred<Unit>()
        val lookupCancelled = CompletableDeferred<Unit>()
        val geocoder = AndroidWeatherGeocoder(
            platformLookup = { _, _ -> null },
            webLookup = { _, _ ->
                if (++webRequests == 1) {
                    lookupStarted.complete(Unit)
                    try { awaitCancellation() } finally { lookupCancelled.complete(Unit) }
                } else "Madrid"
            },
            currentGps = { gps },
            gpsRevision = revision
        )
        val resolver = WeatherCityResolver(geocoder::resolve)
        val oldRequest = async { resolver.resolve(40.0, -3.0) }
        withTimeout(5_000L) { lookupStarted.await() }
        gps = null
        revision.value++
        gps = fix
        withTimeout(5_000L) { lookupCancelled.await() }

        assertNull(oldRequest.await())
        assertNull(resolver.cachedCity(40.0, -3.0))
        assertEquals(WeatherCityResolver.City("Madrid", 1L), resolver.resolve(40.0, -3.0))
        assertEquals(2, webRequests)
    }
}
