package com.ruben.launcherruby.features.music

import android.media.session.PlaybackState
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
