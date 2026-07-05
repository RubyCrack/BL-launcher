package com.ruben.launcherruby.hardware.jancar.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JancarMediaSourceClientTest {

    @Test fun snapshotDiagnosticLines_incluyeFuenteLegibleYEdad() {
        val snapshot = JancarMediaSourceClient.MediaSourceSnapshot(
            source = 1,
            lastSampleAtMs = 1_000L,
            lastEvent = "active_source"
        )

        assertEquals(
            listOf(
                "source=1",
                "sourceName=RADIO",
                "radioActive=true",
                "btMusicActive=false",
                "lastSampleAgeMs=500",
                "lastEvent=active_source"
            ),
            snapshot.toDiagnosticLines(nowMs = 1_500L)
        )
    }

    @Test fun isRadioSource_onlyAcceptsOemRadioSource() {
        assertTrue(JancarMediaSourceClient.isRadioSource(1))
        assertFalse(JancarMediaSourceClient.isRadioSource(7))
        assertFalse(JancarMediaSourceClient.isRadioSource(-1))
    }

    @Test fun isNoMediaSource_onlyAcceptsOemNoneSource() {
        assertTrue(JancarMediaSourceClient.isNoMediaSource(-1))
        assertFalse(JancarMediaSourceClient.isNoMediaSource(1))
        assertFalse(JancarMediaSourceClient.isNoMediaSource(7))
    }
}
