package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.features.maps.MapDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeStartupMapWarningPolicyTest {

    @Test fun pendingEnvironmentOnlyWarnsForActualStartupFailure() {
        val pending = state().copy(environment = null)
        assertNull(HomeStartupMapWarningPolicy.resolve(pending))
        assertEquals("Maps ERR", HomeStartupMapWarningPolicy.resolve(
            pending.copy(lastError = "SDK failure", lastErrorFatal = true)))
    }

    @Test
    fun networkObservationAloneDoesNotCreateStartupMapWarning() {
        assertNull(HomeStartupMapWarningPolicy.resolve(state(internetLikelyOk = false)))
    }

    @Test
    fun configurationPlayServicesAndFatalStartupErrorsRemainVisible() {
        assertEquals(
            "Maps KEY",
            HomeStartupMapWarningPolicy.resolve(state(apiKeyPresent = false, internetLikelyOk = false))
        )
        assertEquals(
            "Maps PLAY",
            HomeStartupMapWarningPolicy.resolve(state(playServicesOk = false))
        )
        assertEquals(
            "Maps ERR",
            HomeStartupMapWarningPolicy.resolve(state(lastError = "Map startup failed", lastMapReadyAgeMs = null))
        )
    }

    @Test
    fun networkCodeIsOmittedWhenAFatalMapIssueIsAlsoPresent() {
        assertEquals(
            "Maps KEY, PLAY, ERR",
            HomeStartupMapWarningPolicy.resolve(
                state(
                    apiKeyPresent = false,
                    playServicesOk = false,
                    internetLikelyOk = false,
                    lastError = "Map startup failed",
                    lastMapReadyAgeMs = null
                )
            )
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
