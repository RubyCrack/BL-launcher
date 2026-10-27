package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsConnectionsStateTest {

    @Test fun obdStopsBeforeLeavingAndOnPauseAndResumesWithoutWifi() {
        val state = SettingsConnectionsState()
        assertEquals(listOf(SettingsConnectionsAction.SHOW_OBD), state.select(SettingsConnectionTab.OBD))
        assertEquals(listOf(SettingsConnectionsAction.STOP_OBD), state.onPause())
        assertEquals(emptyList<SettingsConnectionsAction>(), state.onPause())
        assertEquals(listOf(SettingsConnectionsAction.SHOW_OBD), state.onResume())
        assertEquals(listOf(SettingsConnectionsAction.STOP_OBD, SettingsConnectionsAction.SHOW_RADIO),
            state.select(SettingsConnectionTab.RADIO))
        assertEquals(SettingsRoute(SettingsSection.CONNECTIONS, "obd"), SettingsNavigationPolicy.restore("connections", "obd"))
    }

    @Test
    fun initialWifiSelectionShowsWifi() {
        val state = SettingsConnectionsState()

        val actions = state.select(SettingsConnectionTab.WIFI)

        assertEquals(
            listOf(SettingsConnectionsAction.SHOW_WIFI),
            actions
        )
    }

    @Test
    fun switchingToRadioStopsWifiBeforeShowingRadio() {
        val state = SettingsConnectionsState()
        state.select(SettingsConnectionTab.WIFI)

        val actions = state.select(SettingsConnectionTab.RADIO)

        assertEquals(
            listOf(
                SettingsConnectionsAction.STOP_WIFI,
                SettingsConnectionsAction.SHOW_RADIO
            ),
            actions
        )
    }

    @Test
    fun pauseStopsActiveWifi() {
        val state = SettingsConnectionsState()
        state.select(SettingsConnectionTab.WIFI)

        val actions = state.onPause()

        assertEquals(
            listOf(SettingsConnectionsAction.STOP_WIFI),
            actions
        )
    }

    @Test
    fun resumeRestartsOnlyWhenWifiIsSelected() {
        val wifiState = SettingsConnectionsState()
        wifiState.select(SettingsConnectionTab.WIFI)
        wifiState.onPause()

        val wifiActions = wifiState.onResume()

        assertEquals(
            listOf(SettingsConnectionsAction.SHOW_WIFI),
            wifiActions
        )

        val radioState = SettingsConnectionsState()
        radioState.select(SettingsConnectionTab.RADIO)
        radioState.onPause()

        val radioActions = radioState.onResume()

        assertEquals(emptyList<SettingsConnectionsAction>(), radioActions)
    }

    @Test
    fun repeatedPauseAndResumeAreIdempotent() {
        val state = SettingsConnectionsState()
        state.select(SettingsConnectionTab.WIFI)

        assertEquals(
            listOf(SettingsConnectionsAction.STOP_WIFI),
            state.onPause()
        )
        assertEquals(emptyList<SettingsConnectionsAction>(), state.onPause())

        assertEquals(
            listOf(SettingsConnectionsAction.SHOW_WIFI),
            state.onResume()
        )
        assertEquals(emptyList<SettingsConnectionsAction>(), state.onResume())
    }

    @Test
    fun reentryCreatesOneFreshWifiActivation() {
        val firstEntry = SettingsConnectionsState()
        firstEntry.select(SettingsConnectionTab.WIFI)
        firstEntry.onPause()

        val reentry = SettingsConnectionsState(SettingsConnectionTab.WIFI)

        val actions = reentry.select(SettingsConnectionTab.WIFI)

        assertEquals(
            listOf(SettingsConnectionsAction.SHOW_WIFI),
            actions
        )
    }
}
