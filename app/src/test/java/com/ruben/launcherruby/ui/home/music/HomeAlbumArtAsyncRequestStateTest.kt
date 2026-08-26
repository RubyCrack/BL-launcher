package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicArtworkSource
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumArtAsyncRequestStateTest {

    @Test fun newerRequestInvalidatesPreviousTicket() {
        val state = HomeAlbumArtAsyncRequestState()
        val stale = state.begin(HomeAlbumArtAsyncSlot.SNAPSHOT_READ)
        val current = state.begin(HomeAlbumArtAsyncSlot.SNAPSHOT_READ)

        assertFalse(state.isCurrent(stale))
        assertTrue(state.isCurrent(current))
    }

    @Test fun equivalentPendingRadioRequestIsDeduplicated() {
        val state = HomeAlbumArtAsyncRequestState()
        val request = radioRequest(revision = 1L)

        val first = state.beginRadio(request)
        val duplicate = state.beginRadio(request)

        assertNotNull(first)
        assertNull(duplicate)
        assertTrue(state.hasPendingRadio)
    }

    @Test fun sameRadioLoadIdentityUpdatesPublicationWithoutInvalidatingTicket() {
        val state = HomeAlbumArtAsyncRequestState()
        val active = requireNotNull(state.beginRadio(radioRequest(revision = 1L)))

        val duplicate = state.beginRadio(radioRequest(revision = 2L))

        assertNull(duplicate)
        assertTrue(state.isCurrent(active))
        assertEquals(
            2L,
            requireNotNull(state.currentRadioRequest(active)).publicationToken.source.revision
        )
    }

    @Test fun changedRadioLoadIdentityInvalidatesPreviousTicket() {
        val state = HomeAlbumArtAsyncRequestState()
        val old = requireNotNull(state.beginRadio(radioRequest(revision = 1L)))
        val current = requireNotNull(
            state.beginRadio(radioRequest(revision = 2L, packageName = "com.other.radio"))
        )

        assertFalse(state.isCurrent(old))
        assertTrue(state.isCurrent(current))
    }

    @Test fun cancelAllRejectsEverySlotAndClearsPendingRadio() {
        val state = HomeAlbumArtAsyncRequestState()
        val snapshot = state.begin(HomeAlbumArtAsyncSlot.SNAPSHOT_READ)
        val fallback = state.begin(HomeAlbumArtAsyncSlot.FALLBACK)
        val radio = requireNotNull(state.beginRadio(radioRequest(revision = 1L)))

        state.cancelAll()

        assertFalse(state.isCurrent(snapshot))
        assertFalse(state.isCurrent(fallback))
        assertFalse(state.isCurrent(radio))
        assertFalse(state.hasPendingRadio)
    }

    private fun radioRequest(
        revision: Long,
        packageName: String = "com.jancar.radio"
    ): HomeAlbumArtRadioRequest {
        val key = AlbumArtSnapshotKey("RUBEN", packageName)
        val source = MusicArtworkSource(
            packageName = packageName,
            title = "Radio",
            revision = revision
        )
        return HomeAlbumArtRadioRequest(
            packageName = source.packageName,
            key = key,
            publicationToken = HomeAlbumArtHandoffState.PublicationToken(source, key)
        )
    }
}
