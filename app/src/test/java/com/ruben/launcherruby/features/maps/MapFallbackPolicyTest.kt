package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Test

class MapFallbackPolicyTest {

    @Test fun mapaListoConRed_ocultaAvisos() {
        assertEquals(MapFallbackPolicy.Mode.HIDDEN, MapFallbackPolicy.resolve(state()))
    }

    @Test fun mapaListoSinRed_muestraAvisoNoBloqueante() {
        assertEquals(
            MapFallbackPolicy.Mode.NETWORK_WARNING,
            MapFallbackPolicy.resolve(state(internetLikelyOk = false))
        )
    }

    @Test fun errorAntesDePrimerMapa_muestraFallbackFatal() {
        assertEquals(
            MapFallbackPolicy.Mode.FATAL,
            MapFallbackPolicy.resolve(state(lastMapReadyAgeMs = null, lastError = "MapView init"))
        )
    }

    @Test fun errorNoFatalTrasMapaListo_noTapaElMapa() {
        assertEquals(
            MapFallbackPolicy.Mode.HIDDEN,
            MapFallbackPolicy.resolve(state(lastError = "Map style"))
        )
    }

    @Test fun falloFatalDeArranque_tapaInclusoUnMapaListoAnterior() {
        assertEquals(
            MapFallbackPolicy.Mode.FATAL,
            MapFallbackPolicy.resolve(
                state(lastError = "Map ready config", lastErrorFatal = true)
            )
        )
    }

    @Test fun faltaDePlayServices_esFatalAunqueHayaRed() {
        assertEquals(
            MapFallbackPolicy.Mode.FATAL,
            MapFallbackPolicy.resolve(state(playServicesOk = false))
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
        apiKeyPresent = apiKeyPresent,
        playServicesOk = playServicesOk,
        playServicesStatus = if (playServicesOk) "OK" else "SERVICE_MISSING",
        internetLikelyOk = internetLikelyOk,
        lastMapReadyAgeMs = lastMapReadyAgeMs,
        lastError = lastError,
        lastErrorFatal = lastErrorFatal
    )
}
