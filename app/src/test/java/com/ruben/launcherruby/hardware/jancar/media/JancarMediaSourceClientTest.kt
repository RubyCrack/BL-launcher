package com.ruben.launcherruby.hardware.jancar.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JancarMediaSourceClientTest {
    @Test fun activeRadioForStartupRequiresFreshEvidenceFromTheSamePowerCycle() {
        val snapshot = JancarMediaSourceClient.MediaSourceSnapshot(
            source = MediaSourceCatalog.SOURCE_RADIO, lastSampleAtMs = 1_000L, powerRevision = 7L
        )
        assertTrue(snapshot.isCurrentRadio(nowMs = 2_000L, revision = 7L))
        assertFalse(snapshot.isCurrentRadio(nowMs = 6_001L, revision = 7L))
        assertFalse(snapshot.isCurrentRadio(nowMs = 2_000L, revision = 8L))
        assertFalse(snapshot.copy(source = MediaSourceCatalog.SOURCE_NONE).isCurrentRadio(2_000L, 7L))
    }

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

    // Los predicados se prueban en MediaSourceCatalog: llamarlos sobre el singleton
    // dispara su <clinit> (Binder.attachInterface), que no existe en la JVM.
    @Test fun isRadioSource_onlyAcceptsOemRadioSource() {
        assertTrue(MediaSourceCatalog.isRadioSource(1))
        assertFalse(MediaSourceCatalog.isRadioSource(7))
        assertFalse(MediaSourceCatalog.isRadioSource(-1))
    }

    @Test fun isNoMediaSource_onlyAcceptsOemNoneSource() {
        assertTrue(MediaSourceCatalog.isNoMediaSource(-1))
        assertFalse(MediaSourceCatalog.isNoMediaSource(1))
        assertFalse(MediaSourceCatalog.isNoMediaSource(7))
    }

    @Test fun sourceName_mapeaElVocabularioDelOem() {
        assertEquals("NONE", MediaSourceCatalog.sourceName(-1))
        assertEquals("MUSIC", MediaSourceCatalog.sourceName(0))
        assertEquals("RADIO", MediaSourceCatalog.sourceName(1))
        assertEquals("VIDEO", MediaSourceCatalog.sourceName(2))
        assertEquals("DVD", MediaSourceCatalog.sourceName(4))
        assertEquals("AUX", MediaSourceCatalog.sourceName(5))
        assertEquals("BT_MUSIC", MediaSourceCatalog.sourceName(7))
        assertEquals("UNKNOWN", MediaSourceCatalog.sourceName(99))
    }

    @Test fun metadataSnapshotUsesContentEqualityForArtPixels() {
        val first = JancarMediaSourceClient.MediaMetadataSnapshot(
            mediaType = 7, name = "Track", artPixels = byteArrayOf(1, 2, 3)
        )
        val second = JancarMediaSourceClient.MediaMetadataSnapshot(
            mediaType = 7, name = "Track", artPixels = byteArrayOf(1, 2, 3)
        )
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
    }
}
