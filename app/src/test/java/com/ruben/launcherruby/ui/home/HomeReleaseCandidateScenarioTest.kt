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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeReleaseCandidateScenarioTest {
    @Test
    fun coldStartDelayedArtwork_recreationKeepsOnlyCurrentSnapshotRequest() {
        val profile = ProfileFixture()
        val launch = profile.activate("RUBEN")
        val publications = PublicationFixture()
        val key = AlbumArtSnapshotKey(launch.profile, SPOTIFY)
        val firstHome = HomeAlbumArtHandoffState()
        val missing = publications.source(artwork = null)
        firstHome.onPublication(missing, key, PlaybackStatus.PLAYING)
        val delayedRequest = firstHome.activate(key)

        val real = publications.source(artwork = artwork(41))
        firstHome.onPublication(
            real,
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true
        )
        firstHome.onRealArtwork()

        val recreatedHome = HomeAlbumArtHandoffState()
        val currentPublication = recreatedHome.onPublication(
            real,
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true
        )!!
        val wrongPackageRequest = recreatedHome.activate(
            AlbumArtSnapshotKey(launch.profile, RADIO)
        )
        val currentRequest = recreatedHome.activate(
            AlbumArtSnapshotKey(launch.profile, SPOTIFY)
        )

        assertFalse(firstHome.accepts(delayedRequest))
        assertTrue(recreatedHome.isCurrent(currentPublication.token))
        assertFalse(recreatedHome.accepts(wrongPackageRequest))
        assertTrue(recreatedHome.accepts(currentRequest))
    }

    @Test
    fun profileSwitch_rejectsOldSnapshotAndAcceptsCurrentPublication() {
        val profile = ProfileFixture()
        val publications = PublicationFixture()
        val handoff = HomeAlbumArtHandoffState()

        val rubenLaunch = profile.activate("RUBEN")
        val rubenKey = AlbumArtSnapshotKey(
            rubenLaunch.profile,
            "".ifBlank { SPOTIFY }
        )
        val source = publications.source()
        val oldToken = handoff.onPublication(
            source,
            rubenKey,
            PlaybackStatus.PAUSED
        )!!.token
        val oldSnapshot = handoff.activate(rubenKey)

        val papaLaunch = profile.activate("PAPA")
        val papaFallbackKey = AlbumArtSnapshotKey(
            papaLaunch.profile,
            "".ifBlank { SPOTIFY }
        )
        val papaRadioKey = AlbumArtSnapshotKey(
            papaLaunch.profile,
            RADIO.ifBlank { SPOTIFY }
        )
        val currentToken = handoff.onPublication(
            publications.source(packageName = RADIO),
            papaRadioKey,
            PlaybackStatus.PAUSED
        )!!.token

        assertEquals(AlbumArtSnapshotKey("RUBEN", SPOTIFY), rubenKey)
        assertEquals(AlbumArtSnapshotKey("PAPA", SPOTIFY), papaFallbackKey)
        assertEquals(AlbumArtSnapshotKey("PAPA", RADIO), papaRadioKey)
        assertFalse(handoff.accepts(oldSnapshot))
        assertFalse(handoff.isCurrent(oldToken))
        assertTrue(handoff.isCurrent(currentToken))
    }

    @Test
    fun spotifyRadioBluetooth_rejectsLateSpotifyPublication() {
        val launch = ProfileFixture().activate("RUBEN")
        val publications = PublicationFixture()
        val handoff = HomeAlbumArtHandoffState()
        val spotify = publications.source(packageName = SPOTIFY)
        val radio = publications.source(packageName = RADIO)
        val bluetooth = publications.source(packageName = BLUETOOTH)

        handoff.onPublication(
            spotify,
            AlbumArtSnapshotKey(launch.profile, SPOTIFY),
            PlaybackStatus.PLAYING
        )
        handoff.onPublication(
            radio,
            AlbumArtSnapshotKey(launch.profile, RADIO),
            PlaybackStatus.PLAYING
        )
        val currentToken = handoff.onPublication(
            bluetooth,
            AlbumArtSnapshotKey(launch.profile, BLUETOOTH),
            PlaybackStatus.PLAYING
        )!!.token

        assertNull(
            handoff.onPublication(
                spotify,
                AlbumArtSnapshotKey(launch.profile, SPOTIFY),
                PlaybackStatus.PLAYING
            )
        )
        assertTrue(handoff.isCurrent(currentToken))
    }

    @Test
    fun snapshotKeyFor_bytecodeReadsProfileAndUsesPreferredPackageOnlyAsFallback() {
        val method = JavapBytecode.method(
            "com.ruben.launcherruby.ui.home.music.HomeAlbumArtController",
            "private final com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey " +
                "snapshotKeyFor(com.ruben.launcherruby.features.music.MusicArtworkPublication);"
        )

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("ProfilePrefsManager.getActiveProfile:"),
            JavapBytecode.invocation("MusicArtworkPublication.getSource:"),
            JavapBytecode.invocation("MusicArtworkSource.getPackageName:")
        )
        JavapBytecode.assertBlankFallbackFlow(
            method = method,
            sourceValue = JavapBytecode.invocation("MusicArtworkSource.getPackageName:"),
            blankCheck = JavapBytecode.invocation("StringsKt.isBlank:"),
            branch = JavapBytecode.branch("ifeq"),
            fallbackConstant = JavapBytecode.constant("String musica_paquete_preferido"),
            fallbackInvocation = JavapBytecode.invocation("ProfilePrefsManager.getString:"),
            constructor = JavapBytecode.invocation(
                "AlbumArtSnapshotKey.\"<init>\":",
                opcode = "invokespecial"
            )
        )
    }

    @Test
    fun realNullRealTrackChange_animatesOnlyAcceptedNewArtwork() {
        val publications = PublicationFixture()
        val handoff = HomeAlbumArtHandoffState()
        val tracks = HomeAcceptedArtworkTrackState()
        val key = AlbumArtSnapshotKey("RUBEN", SPOTIFY)
        val firstReal = publications.source(title = "First", artwork = artwork(11))
        val missing = publications.source(title = "First", artwork = null)
        val secondReal = publications.source(title = "Second", artwork = artwork(12))

        assertEquals(
            listOf(true, false, true, false),
            listOf(
                acceptsAnimation(handoff, tracks, firstReal, key, hasArtwork = true),
                acceptsAnimation(handoff, tracks, missing, key, hasArtwork = false),
                acceptsAnimation(handoff, tracks, secondReal, key, hasArtwork = true),
                acceptsAnimation(handoff, tracks, firstReal, key, hasArtwork = true)
            )
        )
    }

    @Test
    fun pauseResume_preservesDeadlineAndSemanticRevision() {
        val publications = PublicationFixture()
        val handoff = HomeAlbumArtHandoffState()
        val deadline = HomeAlbumArtDeadlineState()
        val playing = publications.source(artwork = artwork(91))
        val key = AlbumArtSnapshotKey("RUBEN", SPOTIFY)

        handoff.onPublication(
            playing,
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true
        )
        deadline.nextDelay(true, PlaybackStatus.PLAYING, nowMs = 1_000L, restart = true)
        val paused = publications.source(artwork = artwork(91))
        handoff.onPublication(paused, key, PlaybackStatus.PAUSED, hasRealArtwork = true)
        deadline.nextDelay(true, PlaybackStatus.PAUSED, nowMs = 4_000L, restart = false)
        val resumed = publications.source(artwork = artwork(91))
        val resumedToken = handoff.onPublication(
            resumed,
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true
        )!!.token

        assertEquals(playing.revision, paused.revision)
        assertEquals(playing.revision, resumedToken.source.revision)
        assertEquals(
            2_500L,
            deadline.nextDelay(
                true,
                PlaybackStatus.PLAYING,
                nowMs = 6_500L,
                restart = false
            )
        )
    }

    private fun acceptsAnimation(
        handoff: HomeAlbumArtHandoffState,
        tracks: HomeAcceptedArtworkTrackState,
        source: MusicArtworkSource,
        key: AlbumArtSnapshotKey,
        hasArtwork: Boolean
    ): Boolean {
        val transition = handoff.onPublication(
            source,
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = hasArtwork
        ) ?: return false
        return tracks.onArtwork(
            source,
            acceptedRealArtwork = hasArtwork && handoff.isCurrent(transition.token)
        )
    }

    private class ProfileFixture {
        private val store = FakeProfileSessionStore()
        private val coordinator = ProfileSessionCoordinator(store) { "boot-1" }

        fun activate(profile: String): ProfileSessionCoordinator.StartupAction.LaunchProfile {
            coordinator.activate(profile)
            return coordinator.resolveStartup(
                openedFromDrawer = false,
                hasHomeCategory = true
            ) as ProfileSessionCoordinator.StartupAction.LaunchProfile
        }
    }

    private class PublicationFixture {
        private val revisions = MusicArtworkRevisionState()

        fun source(
            packageName: String = SPOTIFY,
            title: String = TRACK,
            artwork: MusicArtworkBitmapIdentity? = null
        ): MusicArtworkSource {
            val identity = MusicArtworkSemanticIdentity(
                packageName = packageName,
                title = title,
                artist = ARTIST,
                album = ALBUM,
                artwork = artwork
            )
            return MusicArtworkSource(
                packageName = packageName,
                title = title,
                artist = ARTIST,
                album = ALBUM,
                revision = revisions.revisionFor(identity)
            )
        }
    }

    private class FakeProfileSessionStore : ProfileSessionStore {
        override var activeProfile: String? = null
        override var confirmed = false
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

    private fun artwork(instanceId: Int) =
        MusicArtworkBitmapIdentity(instanceId, generationId = 1)

    private companion object {
        const val SPOTIFY = "com.spotify.music"
        const val RADIO = "com.jancar.radio"
        const val BLUETOOTH = "com.android.bluetooth"
        const val TRACK = "Track"
        const val ARTIST = "Artist"
        const val ALBUM = "Album"
    }
}
