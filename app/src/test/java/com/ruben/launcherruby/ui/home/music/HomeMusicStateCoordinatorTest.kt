package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.PlaybackPositionEstimator
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HomeMusicStateCoordinatorTest {

    @Test fun legacyReplayKeepsPositionAnchor() {
        val events = mutableListOf<String>()
        val coordinator = HomeMusicStateCoordinator(output(events))
        val legacy = MusicManager.MusicState(titulo = "Track", posicion = 10_000, duracion = 60_000,
            playbackSpeed = 1f, playbackStatus = PlaybackStatus.PLAYING)
        coordinator.onMusicStateChanged(legacy, 1_000L, false)
        coordinator.onMusicStateChanged(legacy, 5_000L, false)
        assertEquals(1_000L, coordinator.lastTimestampMs)
        assertEquals(14_000L, PlaybackPositionEstimator.estimate(legacy.posicion, legacy.duracion,
            legacy.playbackStatus, legacy.playbackSpeed, 0L, coordinator.lastTimestampMs, 5_000L))
        assertEquals(20, events.size)
    }

    @Test fun presentationOnlyChangeKeepsIdentityAndAnchor() {
        val coordinator = HomeMusicStateCoordinator(output(mutableListOf()))
        val initial = MusicManager.MusicState(mediaId = "track-1", playbackStatus = PlaybackStatus.PLAYING, playbackSpeed = 1f,
            metadataOrigin = MetadataOrigin.MEDIA_SESSION)
        coordinator.onMusicStateChanged(initial, 1_000L, false)
        coordinator.onMusicStateChanged(initial.copy(appName = "New label", titulo = "Corrected"), 2_000L, false)
        assertEquals(1_000L, coordinator.lastTimestampMs)
    }

    @Test fun playbackSamplesResetAnchorWhenTimingOrIdentityChanges() {
        val initial = MusicManager.MusicState(mediaId = "A", posicion = 10_000, playbackSpeed = 1f,
            playbackStatus = PlaybackStatus.PLAYING, metadataOrigin = MetadataOrigin.MEDIA_SESSION)
        for (replacement in listOf(initial.copy(posicion = 20_000), initial.copy(playbackSpeed = 2f),
            initial.copy(playbackStatus = PlaybackStatus.PAUSED), initial.copy(mediaId = "B"),
            initial.copy(playbackContextRevision = 1), initial.copy(positionUpdatedAtMs = 1_500))) {
            val coordinator = HomeMusicStateCoordinator(output(mutableListOf()))
            coordinator.onMusicStateChanged(initial, 1_000L, false)
            coordinator.onMusicStateChanged(replacement, 2_000L, false)
            assertEquals(2_000L, coordinator.lastTimestampMs)
        }
    }

    @Test fun oemTrackChangeResetsAnchorDespiteUnchangedControllerId() {
        val coordinator = HomeMusicStateCoordinator(output(mutableListOf()))
        val first = MusicManager.MusicState(mediaId = "stale", titulo = "A", metadataOrigin = MetadataOrigin.OEM_BLUETOOTH,
            playbackStatus = PlaybackStatus.PLAYING, playbackSpeed = 1f)
        coordinator.onMusicStateChanged(first, 1_000L, false)
        coordinator.onMusicStateChanged(first.copy(titulo = "B"), 2_000L, false)
        assertEquals(2_000L, coordinator.lastTimestampMs)
    }

    private val state = MusicManager.MusicState(titulo = "Track", reproduciendo = true)

    @Test
    fun stateIsPublishedBeforeCallbacksRunInLegacyOrder() {
        val events = mutableListOf<String>()
        lateinit var coordinator: HomeMusicStateCoordinator
        coordinator = HomeMusicStateCoordinator(output(events) {
            assertSame(state, coordinator.currentState)
            assertEquals(42L, coordinator.lastTimestampMs)
        })
        coordinator.onMusicStateChanged(state, 42L, allowRadioWave = true)
        assertEquals(
            listOf(
                "controls", "nativeRadio", "wave", "icon", "progress", "background",
                "modes", "vinyl", "cruise", "diagnostic"
            ),
            events
        )
    }

    @Test
    fun deniedRadioWaveBudgetHidesInsteadOfManaging() {
        val events = mutableListOf<String>()
        HomeMusicStateCoordinator(output(events))
            .onMusicStateChanged(state, 7L, allowRadioWave = false)
        assertEquals("waveHidden", events[2])
    }

    @Test
    fun repeatedPausedStatesAreDeliveredWithoutDeduplication() {
        val events = mutableListOf<String>()
        val coordinator = HomeMusicStateCoordinator(output(events))
        val paused = state.copy(reproduciendo = false)
        coordinator.onMusicStateChanged(paused, 10L, allowRadioWave = true)
        coordinator.onMusicStateChanged(paused, 11L, allowRadioWave = true)
        assertEquals(20, events.size)
        assertSame(paused, coordinator.currentState)
        assertEquals(10L, coordinator.lastTimestampMs)
    }

    private fun output(
        events: MutableList<String>,
        assertPublished: () -> Unit = {}
    ) = HomeMusicStateCoordinator.Output(
        updateControls = { events += "controls"; assertPublished() },
        updateNativeRadio = { events += "nativeRadio" },
        manageRadioWave = { events += "wave" },
        hideRadioWave = { events += "waveHidden" },
        updateAppIcon = { events += "icon" },
        updateProgress = { events += "progress" },
        updateAnimatedBackground = { events += "background" },
        updateModes = { events += "modes" },
        updateVinyl = { events += "vinyl" },
        updateCruisePanel = { events += "cruise" },
        recordControlsLayout = { events += "diagnostic" }
    )
}
