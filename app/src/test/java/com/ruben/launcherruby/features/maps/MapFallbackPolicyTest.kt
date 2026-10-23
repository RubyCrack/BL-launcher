package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Test

class MapFallbackPolicyTest {
    @Test fun unknownEnvironmentIsNeitherUsableNorAConfigurationFailure() {
        val unknown = state().copy(environment = null)
        org.junit.Assert.assertFalse(unknown.usable)
        assertEquals(MapFallbackPolicy.Mode.HIDDEN, MapFallbackPolicy.resolve(unknown).mode)
        assertEquals("UNKNOWN", MapDiagnostics.compactStatus(unknown))
    }

    @Test fun fatalEvidenceRemainsVisibleBeforeEnvironmentIsSampled() {
        val unknown = state(lastError = "SDK failure", lastErrorFatal = true)
            .copy(environment = null)
        assertEquals(MapFallbackPolicy.FatalReason.STARTUP_FAILURE,
            MapFallbackPolicy.resolve(unknown).fatalReason)
    }


    @Test fun mapaListoConRed_ocultaAvisos() {
        assertEquals(MapFallbackPolicy.Mode.HIDDEN, MapFallbackPolicy.resolve(state()).mode)
    }

    @Test fun mapaListoSinRed_muestraAvisoNoBloqueante() {
        assertEquals(
            MapFallbackPolicy.Mode.NETWORK_WARNING,
            MapFallbackPolicy.resolve(state(internetLikelyOk = false)).mode
        )
    }

    @Test fun errorAntesDePrimerMapa_muestraFallbackFatal() {
        assertEquals(
            MapFallbackPolicy.Mode.FATAL,
            MapFallbackPolicy.resolve(
                state(lastMapReadyAgeMs = null, lastError = "MapView init")
            ).mode
        )
    }

    @Test fun errorNoFatalTrasMapaListo_noTapaElMapa() {
        assertEquals(
            MapFallbackPolicy.Mode.HIDDEN,
            MapFallbackPolicy.resolve(state(lastError = "Map style")).mode
        )
    }

    @Test fun falloFatalDeArranque_tapaInclusoUnMapaListoAnterior() {
        assertEquals(
            MapFallbackPolicy.Mode.FATAL,
            MapFallbackPolicy.resolve(
                state(lastError = "Map ready config", lastErrorFatal = true)
            ).mode
        )
    }

    @Test fun faltaDePlayServices_esFatalAunqueHayaRed() {
        assertEquals(
            MapFallbackPolicy.Mode.FATAL,
            MapFallbackPolicy.resolve(state(playServicesOk = false)).mode
        )
    }

    @Test fun faltaDeApiKey_exponeMotivoDeConfiguracion() {
        assertEquals(
            MapFallbackPolicy.FatalReason.MISSING_CONFIGURATION,
            MapFallbackPolicy.resolve(state(apiKeyPresent = false)).fatalReason
        )
    }

    @Test fun faltaDePlayServices_exponeMotivoDeServicios() {
        assertEquals(
            MapFallbackPolicy.FatalReason.PLAY_SERVICES,
            MapFallbackPolicy.resolve(state(playServicesOk = false)).fatalReason
        )
    }

    @Test fun falloFatalExponeMotivoDeArranque() {
        assertEquals(
            MapFallbackPolicy.FatalReason.STARTUP_FAILURE,
            MapFallbackPolicy.resolve(
                state(lastMapReadyAgeMs = null, lastError = "MapView init")
            ).fatalReason
        )
    }

    private fun state(
        apiKeyPresent: Boolean = true,
        playServicesOk: Boolean = true,
        internetLikelyOk: Boolean = true,
        lastMapReadyAgeMs: Long? = 1_000L,
        lastError: String? = null,
        lastErrorFatal: Boolean = false
    ) = MapDiagnostics.State(
        environment = MapDiagnostics.Environment(
            apiKeyPresent = apiKeyPresent,
            playServicesOk = playServicesOk,
            playServicesStatus = if (playServicesOk) "OK" else "SERVICE_MISSING",
            internetLikelyOk = internetLikelyOk
        ),
        lastMapReadyAgeMs = lastMapReadyAgeMs,
        lastError = lastError,
        lastErrorFatal = lastErrorFatal
    )
}
