package com.ruben.launcherruby.features.music

import android.media.session.PlaybackState
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSourceProfileResolverTest {
    private val resolver = MusicSourceProfileResolver()
    private val radioStates = setOf(
        PlaybackState.STATE_PLAYING,
        PlaybackState.STATE_BUFFERING
    )

    @Test
    fun `known package profiles preserve every current field`() {
        val expected = mapOf(
            "com.android.car.radio" to radio("Radio FM", skip = false, native = true),
            "fm.rockfm.radio" to radio("Rock FM"),
            "com.ivoox.app.android" to radio("iVoox"),
            "es.cope.android" to radio("COPE"),
            "com.onda.android" to radio("Onda Cero"),
            "es.cadenaser.android" to radio("Cadena SER"),
            "com.mytuner.radio" to radio("myTuner Radio"),
            "com.ilv.vradio" to radio("VRadio"),
            "com.radio.fmradio" to radio("FM Radio", skip = false, native = true),
            "com.jancar.radio" to radio("Radio", skip = false, native = true),
            "com.xyauto.radio" to radio("Radio", skip = false, native = true)
        )

        expected.forEach { (packageName, profile) ->
            assertEquals(
                packageName,
                profile,
                resolver.profile(
                    packageName = packageName,
                    source = MediaSourceResolver.Source.STANDARD,
                    genericRadioDetected = { false }
                )
            )
        }
    }

    @Test
    fun `native radio source takes precedence over known and generic profiles`() {
        assertEquals(
            radio("Radio", native = true),
            resolver.profile(
                packageName = "fm.rockfm.radio",
                source = MediaSourceResolver.Source.NATIVE_RADIO,
                genericRadioDetected = { true }
            )
        )
    }

    @Test
    fun `known profile takes precedence over generic radio detection`() {
        assertEquals(
            radio("Rock FM"),
            resolver.profile(
                packageName = "fm.rockfm.radio",
                source = MediaSourceResolver.Source.STANDARD,
                genericRadioDetected = { true }
            )
        )
    }

    @Test
    fun `unknown generic radio uses generic profile and regular app has none`() {
        assertEquals(
            radio(name = null),
            resolver.profile(
                packageName = "unknown.radio",
                source = MediaSourceResolver.Source.STANDARD,
                genericRadioDetected = { true }
            )
        )
        assertNull(
            resolver.profile(
                packageName = "com.spotify.music",
                source = MediaSourceResolver.Source.STANDARD,
                genericRadioDetected = { false }
            )
        )
    }

    @Test
    fun `generic detection remains lazy when a higher priority rule resolves profile`() {
        var evaluations = 0
        val genericDetection = {
            evaluations++
            true
        }

        resolver.profile(
            packageName = "unknown.radio",
            source = MediaSourceResolver.Source.NATIVE_RADIO,
            genericRadioDetected = genericDetection
        )
        resolver.profile(
            packageName = "fm.rockfm.radio",
            source = MediaSourceResolver.Source.STANDARD,
            genericRadioDetected = genericDetection
        )

        assertEquals(0, evaluations)
    }

    @Test
    fun `source classification preserves radio priority over bluetooth for proxy`() {
        assertEquals(
            MediaSourceResolver.Source.NATIVE_RADIO,
            resolver.source(
                MediaSourceResolver.Input(
                    radioSourceActive = true,
                    bluetoothSourceActive = true,
                    nativeRadioPackage = false,
                    nativeBluetoothPackage = false,
                    oemProxyPackage = true
                )
            )
        )
    }

    @Test
    fun `native radio persistence prefers valid saved package then catalog fallback`() {
        val preferred = resolver.resolvePackages(
            controllerPackage = "com.jancar.services",
            source = MediaSourceResolver.Source.NATIVE_RADIO,
            preferredPackage = "com.jancar.radio",
            preferredPackageIsNativeRadio = true,
            preferredNativeRadioPackage = { "com.xyauto.radio" }
        )
        assertEquals(
            "com.jancar.radio",
            preferred.persistentPackage
        )
        assertEquals("com.jancar.radio", preferred.visualPackage)

        val fallback = resolver.resolvePackages(
            controllerPackage = "com.jancar.services",
            source = MediaSourceResolver.Source.NATIVE_RADIO,
            preferredPackage = "com.spotify.music",
            preferredPackageIsNativeRadio = false,
            preferredNativeRadioPackage = { "com.xyauto.radio" }
        )
        assertEquals(
            "com.xyauto.radio",
            fallback.persistentPackage
        )
        assertEquals("com.xyauto.radio", fallback.visualPackage)
    }

    @Test
    fun `regular package passes through and missing radio fallback keeps controller visually`() {
        val regular = resolver.resolvePackages(
            controllerPackage = "com.spotify.music",
            source = MediaSourceResolver.Source.STANDARD,
            preferredPackage = "com.jancar.radio",
            preferredPackageIsNativeRadio = true,
            preferredNativeRadioPackage = { null }
        )
        assertEquals("com.spotify.music", regular.persistentPackage)
        assertEquals("com.spotify.music", regular.visualPackage)

        val missingRadio = resolver.resolvePackages(
            controllerPackage = "com.jancar.services",
            source = MediaSourceResolver.Source.NATIVE_RADIO,
            preferredPackage = null,
            preferredPackageIsNativeRadio = false,
            preferredNativeRadioPackage = { null }
        )
        assertNull(missingRadio.persistentPackage)
        assertEquals("com.jancar.services", missingRadio.visualPackage)
    }

    @Test
    fun `confirmed bluetooth can replace FM but preserves the preferred music app`() {
        val bluetooth = "com.jancar.bluetooth"
        fun preferredAfter(source: MediaSourceResolver.Source, previous: String?) =
            resolver.resolvePackages(bluetooth, source, previous, preferredNativeRadioPackage = { null }).persistentPackage

        assertEquals(bluetooth, preferredAfter(MediaSourceResolver.Source.NATIVE_BLUETOOTH, "com.jancar.radio"))
        assertNull(preferredAfter(MediaSourceResolver.Source.NATIVE_BLUETOOTH, "com.spotify.music"))
        assertNull(preferredAfter(MediaSourceResolver.Source.STANDARD, null))
        assertNull(resolver.resolvePackages("com.jancar.services", MediaSourceResolver.Source.NATIVE_BLUETOOTH,
            "com.jancar.radio", preferredNativeRadioPackage = { null }).persistentPackage)
        assertEquals("com.jancar.music", resolver.resolvePackages("com.jancar.music",
            MediaSourceResolver.Source.NATIVE_BLUETOOTH, "com.jancar.radio", preferredNativeRadioPackage = { null }).persistentPackage)
    }

    @Test
    fun `installed radio fallback stays lazy when preferred package is already valid`() {
        var fallbackLookups = 0

        val resolution = resolver.resolvePackages(
            controllerPackage = "com.jancar.services",
            source = MediaSourceResolver.Source.NATIVE_RADIO,
            preferredPackage = "com.jancar.radio",
            preferredPackageIsNativeRadio = true,
            preferredNativeRadioPackage = {
                fallbackLookups++
                "com.xyauto.radio"
            }
        )
        assertEquals("com.jancar.radio", resolution.persistentPackage)
        assertEquals("com.jancar.radio", resolution.visualPackage)
        assertEquals(0, fallbackLookups)
    }

    @Test fun resolvedNullIsCachedUntilInvalidation() {
        var calls = 0
        repeat(20) {
            assertNull(resolver.currentProfile(true) { calls++; null })
        }
        assertEquals(1, calls)
        resolver.invalidateProfileCache()
        assertNull(resolver.currentProfile(true) { calls++; null })
        assertEquals(2, calls)
    }

    @Test fun absentSessionDoesNotResolveOrPoisonLaterSession() {
        var calls = 0
        assertNull(resolver.currentProfile(false) { calls++; radio("unexpected") })
        assertEquals(0, calls)
        val profile = radio("VRadio")
        assertSame(profile, resolver.currentProfile(true) { calls++; profile })
        assertEquals(1, calls)
    }

    @Test fun cachedProfileKeepsIdentityAndInvalidationReconcilesChangedSource() {
        var source = MediaSourceResolver.Source.STANDARD
        val resolve = {
            resolver.profile("com.jancar.services", source) { false }
        }
        assertNull(resolver.currentProfile(true, resolve))
        source = MediaSourceResolver.Source.NATIVE_RADIO
        assertNull(resolver.currentProfile(true, resolve))
        resolver.invalidateProfileCache()
        val native = resolver.currentProfile(true, resolve)!!
        assertTrue(native.esRadioNativa)
        assertSame(native, resolver.currentProfile(true) { error("cached profile was recomputed") })
        // Preserve the old manager's cache-first ordering during session teardown.
        assertSame(native, resolver.currentProfile(false) { error("no session") })
        resolver.invalidateProfileCache()
        assertNull(resolver.currentProfile(false, resolve))
    }

    @Test fun nativeRadioNameUsesTrimmedRdsAndFallbackWithoutAppLookup() {
        var station = "  ROCK FM  "
        var appLookups = 0
        fun name() = resolver.sourceName(MediaSourceResolver.Source.NATIVE_RADIO,
            { station }, { appLookups++; "OEM proxy" })
        assertEquals("ROCK FM", name())
        station = "   "
        assertEquals("Radio", name())
        assertEquals(0, appLookups)
    }

    @Test fun standardAndBluetoothNamesNeverReadStationRds() {
        for (source in listOf(MediaSourceResolver.Source.STANDARD, MediaSourceResolver.Source.NATIVE_BLUETOOTH)) {
            assertEquals("Spotify", resolver.sourceName(source,
                { error("irrelevant RDS lookup") }, { "Spotify" }))
        }
    }

    @Test fun knownRadioProfileSkipsGenericMetadataDetection() {
        val profile = resolver.profile("com.ilv.vradio", MediaSourceResolver.Source.STANDARD) {
            error("known package should bypass metadata heuristics")
        }!!
        assertTrue(profile.esRadio)
        assertEquals("VRadio", profile.nombreMostrable)
    }

    @Test fun standardSessionPredicateExcludesNativeRadioBluetoothAndOemProxies() {
        assertTrue(resolver.isStandardSessionPackage("com.spotify.music"))
        assertFalse(resolver.isStandardSessionPackage("com.jancar.radio"))
        assertFalse(resolver.isStandardSessionPackage("com.jancar.bluetooth"))
    }

    private fun radio(
        name: String?,
        skip: Boolean = true,
        native: Boolean = false
    ) = MusicAppProfile(
        esRadio = true,
        nombreMostrable = name,
        ignorarDuracion = true,
        estadosReproduciendo = radioStates,
        usaSkipParaEmisora = skip,
        esRadioNativa = native
    )
}
