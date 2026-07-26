package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.core.startup.ProfileSessionStore
import com.ruben.launcherruby.features.music.MusicArtworkBitmapIdentity
import com.ruben.launcherruby.features.music.MusicArtworkRevisionState
import com.ruben.launcherruby.features.music.MusicArtworkSemanticIdentity
import com.ruben.launcherruby.features.music.MusicArtworkSource
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.ui.home.music.HomeAcceptedArtworkTrackState
import com.ruben.launcherruby.ui.home.music.HomeAlbumArtDeadlineState
import com.ruben.launcherruby.ui.home.music.HomeAlbumArtHandoffState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeReleaseCandidateScenarioTest {
    @Test
    fun coldStartDelayedArtwork_recreationKeepsOnlyCurrentSnapshotRequest() {
        val profileStore = FakeProfileSessionStore()
        val profileSession = ProfileSessionCoordinator(profileStore) { "boot-1" }
        val revisions = MusicArtworkRevisionState()
        val spotifyKey = AlbumArtSnapshotKey("RUBEN", SPOTIFY)
        profileSession.activate("RUBEN")
        assertEquals(
            ProfileSessionCoordinator.StartupAction.LaunchProfile("RUBEN", reuseHome = true),
            profileSession.resolveStartup(openedFromDrawer = false, hasHomeCategory = true)
        )

        val firstHome = HomeAlbumArtHandoffState()
        val missingArtwork = source(revisions, packageName = SPOTIFY, artwork = null)
        assertNotNull(
            firstHome.onPublication(
                missingArtwork,
                spotifyKey,
                PlaybackStatus.PLAYING,
                hasRealArtwork = false
            )
        )
        val firstHomeRequest = firstHome.activate(spotifyKey)

        val realArtwork = source(
            revisions,
            packageName = SPOTIFY,
            artwork = MusicArtworkBitmapIdentity(instanceId = 41, generationId = 2)
        )
        assertNotNull(
            firstHome.onPublication(
                realArtwork,
                spotifyKey,
                PlaybackStatus.PLAYING,
                hasRealArtwork = true
            )
        )
        firstHome.onRealArtwork()
        assertFalse(firstHome.accepts(firstHomeRequest))

        val recreatedHome = HomeAlbumArtHandoffState()
        val currentPublication = recreatedHome.onPublication(
            realArtwork,
            spotifyKey,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true
        )
        val wrongProfileRequest = recreatedHome.activate(
            AlbumArtSnapshotKey("PAPA", SPOTIFY)
        )
        val currentRequest = recreatedHome.activate(spotifyKey)

        assertNotNull(currentPublication)
        assertTrue(recreatedHome.isCurrent(currentPublication!!.token))
        assertFalse(recreatedHome.accepts(wrongProfileRequest))
        assertTrue(recreatedHome.accepts(currentRequest))
    }

    @Test
    fun profileSwitch_rejectsOldSnapshotAndAcceptsCurrentPublication() {
        val profileStore = FakeProfileSessionStore()
        val profileSession = ProfileSessionCoordinator(profileStore) { "boot-1" }
        val handoff = HomeAlbumArtHandoffState()
        val source = MusicArtworkSource(
            packageName = SPOTIFY,
            title = "Current track",
            artist = "Artist",
            album = "Album",
            revision = 1L
        )
        val rubenKey = AlbumArtSnapshotKey("RUBEN", SPOTIFY)
        val papaKey = AlbumArtSnapshotKey("PAPA", SPOTIFY)

        profileSession.activate("RUBEN")
        val oldPublication = handoff.onPublication(
            source,
            rubenKey,
            PlaybackStatus.PAUSED
        )!!
        val oldSnapshot = handoff.activate(rubenKey)

        profileSession.activate("PAPA")
        val currentPublication = handoff.onPublication(
            source,
            papaKey,
            PlaybackStatus.PAUSED
        )

        assertEquals("PAPA", profileStore.activeProfile)
        assertFalse(handoff.accepts(oldSnapshot))
        assertFalse(handoff.isCurrent(oldPublication.token))
        assertNotNull(currentPublication)
        assertTrue(handoff.isCurrent(currentPublication!!.token))
        assertEquals(papaKey, handoff.activeKey)
    }

    @Test
    fun spotifyRadioBluetooth_rejectsLateSpotifyPublication() {
        val revisions = MusicArtworkRevisionState()
        val handoff = HomeAlbumArtHandoffState()
        val spotify = source(revisions, SPOTIFY, title = "Spotify")
        val radio = source(revisions, RADIO, title = "Radio")
        val bluetooth = source(revisions, BLUETOOTH, title = "Bluetooth")

        assertNotNull(
            handoff.onPublication(
                spotify,
                AlbumArtSnapshotKey("RUBEN", SPOTIFY),
                PlaybackStatus.PLAYING
            )
        )
        assertNotNull(
            handoff.onPublication(
                radio,
                AlbumArtSnapshotKey("RUBEN", RADIO),
                PlaybackStatus.PLAYING
            )
        )
        val bluetoothPublication = handoff.onPublication(
            bluetooth,
            AlbumArtSnapshotKey("RUBEN", BLUETOOTH),
            PlaybackStatus.PLAYING
        )!!

        assertNull(
            handoff.onPublication(
                spotify,
                AlbumArtSnapshotKey("RUBEN", SPOTIFY),
                PlaybackStatus.PLAYING
            )
        )
        assertTrue(handoff.isCurrent(bluetoothPublication.token))
        assertEquals(AlbumArtSnapshotKey("RUBEN", BLUETOOTH), handoff.activeKey)
    }

    @Test
    fun realNullRealTrackChange_animatesOnlyAcceptedNewArtwork() {
        val revisions = MusicArtworkRevisionState()
        val handoff = HomeAlbumArtHandoffState()
        val acceptedTracks = HomeAcceptedArtworkTrackState()
        val key = AlbumArtSnapshotKey("RUBEN", SPOTIFY)
        val firstReal = source(
            revisions,
            packageName = SPOTIFY,
            title = "First",
            artwork = MusicArtworkBitmapIdentity(instanceId = 11, generationId = 1)
        )
        val missing = source(
            revisions,
            packageName = SPOTIFY,
            title = "First",
            artwork = null
        )
        val secondReal = source(
            revisions,
            packageName = SPOTIFY,
            title = "Second",
            artwork = MusicArtworkBitmapIdentity(instanceId = 12, generationId = 1)
        )

        val animationDecisions = mutableListOf<Boolean>()
        animationDecisions += acceptedArtworkStartsAnimation(
            handoff,
            acceptedTracks,
            firstReal,
            key,
            hasRealArtwork = true
        )
        animationDecisions += acceptedArtworkStartsAnimation(
            handoff,
            acceptedTracks,
            missing,
            key,
            hasRealArtwork = false
        )
        animationDecisions += acceptedArtworkStartsAnimation(
            handoff,
            acceptedTracks,
            secondReal,
            key,
            hasRealArtwork = true
        )
        animationDecisions += acceptedArtworkStartsAnimation(
            handoff,
            acceptedTracks,
            firstReal,
            key,
            hasRealArtwork = true
        )

        assertEquals(listOf(true, false, true, false), animationDecisions)
    }

    @Test
    fun pauseResume_preservesDeadlineAndSemanticRevision() {
        val revisions = MusicArtworkRevisionState()
        val identity = semanticIdentity(
            packageName = SPOTIFY,
            title = "Long track",
            artwork = MusicArtworkBitmapIdentity(instanceId = 91, generationId = 3)
        )
        val initialRevision = revisions.revisionFor(identity)
        val source = identity.toSource(initialRevision)
        val key = AlbumArtSnapshotKey("RUBEN", SPOTIFY)
        val handoff = HomeAlbumArtHandoffState()
        val deadline = HomeAlbumArtDeadlineState()

        handoff.onPublication(
            source,
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true
        )
        assertEquals(
            8_000L,
            deadline.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.PLAYING,
                nowMs = 1_000L,
                restart = true
            )
        )

        val paused = handoff.onPublication(
            identity.toSource(revisions.revisionFor(identity)),
            key,
            PlaybackStatus.PAUSED,
            hasRealArtwork = true
        )!!
        assertNull(
            deadline.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.PAUSED,
                nowMs = 4_000L,
                restart = false
            )
        )

        val resumed = handoff.onPublication(
            identity.toSource(revisions.revisionFor(identity)),
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true
        )!!
        val remainingDelay = deadline.nextDelay(
            hasVisibleArtwork = true,
            playbackStatus = PlaybackStatus.PLAYING,
            nowMs = 6_500L,
            restart = false
        )

        assertEquals(1L, initialRevision)
        assertEquals(initialRevision, paused.token.source.revision)
        assertEquals(initialRevision, resumed.token.source.revision)
        assertFalse(paused.trackChanged)
        assertFalse(resumed.trackChanged)
        assertEquals(2_500L, remainingDelay)
    }

    private fun acceptedArtworkStartsAnimation(
        handoff: HomeAlbumArtHandoffState,
        acceptedTracks: HomeAcceptedArtworkTrackState,
        source: MusicArtworkSource,
        key: AlbumArtSnapshotKey,
        hasRealArtwork: Boolean
    ): Boolean {
        val transition = handoff.onPublication(
            source,
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = hasRealArtwork
        ) ?: return false
        return acceptedTracks.onArtwork(
            source,
            acceptedRealArtwork = hasRealArtwork && handoff.isCurrent(transition.token)
        )
    }

    private fun source(
        revisions: MusicArtworkRevisionState,
        packageName: String,
        title: String = "Track",
        artwork: MusicArtworkBitmapIdentity? = null
    ): MusicArtworkSource {
        val identity = semanticIdentity(packageName, title, artwork)
        return identity.toSource(revisions.revisionFor(identity))
    }

    private fun semanticIdentity(
        packageName: String,
        title: String,
        artwork: MusicArtworkBitmapIdentity?
    ) = MusicArtworkSemanticIdentity(
        packageName = packageName,
        title = title,
        artist = "Artist",
        album = "Album",
        artwork = artwork
    )

    private fun MusicArtworkSemanticIdentity.toSource(revision: Long) = MusicArtworkSource(
        packageName = packageName,
        title = title,
        artist = artist,
        album = album,
        revision = revision
    )

    private class FakeProfileSessionStore : ProfileSessionStore {
        override var activeProfile: String? = null
        override var confirmed: Boolean = false
        override var bootId: String? = null

        override fun clear() {
            activeProfile = null
            confirmed = false
            bootId = null
        }

        override fun consumeConfirmation() {
            confirmed = false
        }

        override fun save(activeProfile: String, bootId: String?) {
            this.activeProfile = activeProfile
            confirmed = true
            this.bootId = bootId
        }
    }

    private companion object {
        const val SPOTIFY = "com.spotify.music"
        const val RADIO = "com.jancar.radio"
        const val BLUETOOTH = "com.android.bluetooth"
    }
}
