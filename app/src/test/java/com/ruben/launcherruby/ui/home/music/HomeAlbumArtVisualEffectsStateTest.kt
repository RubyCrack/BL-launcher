package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumArtVisualEffectsStateTest {

    @Test
    fun completedPaletteIsReturnedFromSingleEntryCache() {
        val state = HomeAlbumArtVisualEffectsState()
        val identity = ArtworkIdentity(1, 1)
        val result = HomePaletteExtractor.Result(1, 2, 3)
        val start = state.beginPalette(identity) as HomeAlbumArtPaletteRequest.Start

        assertTrue(state.completePalette(start.ticket, result))

        assertEquals(
            HomeAlbumArtPaletteRequest.Cached(result),
            state.beginPalette(identity)
        )
    }

    @Test
    fun pauseInvalidatesWorkButPreservesPaletteCache() {
        val state = HomeAlbumArtVisualEffectsState()
        val identity = ArtworkIdentity(1, 1)
        val result = HomePaletteExtractor.Result(1, 2, null)
        val palette = state.beginPalette(identity) as HomeAlbumArtPaletteRequest.Start
        state.completePalette(palette.ticket, result)
        val pending = state.beginPalette(ArtworkIdentity(2, 1)) as HomeAlbumArtPaletteRequest.Start

        state.onPause()
        state.onResume()

        assertFalse(state.isCurrent(pending.ticket))
        assertEquals(HomeAlbumArtPaletteRequest.Cached(result), state.beginPalette(identity))
    }

    @Test
    fun memoryPressureClearsCacheAndDestroyRejectsNewWork() {
        val state = HomeAlbumArtVisualEffectsState()
        val identity = ArtworkIdentity(1, 1)
        val start = state.beginPalette(identity) as HomeAlbumArtPaletteRequest.Start
        state.completePalette(start.ticket, HomePaletteExtractor.Result(1, 2, null))

        state.onMemoryPressure()
        assertTrue(state.beginPalette(identity) is HomeAlbumArtPaletteRequest.Start)

        state.onDestroy()
        assertEquals(HomeAlbumArtPaletteRequest.Rejected, state.beginPalette(identity))
    }

    @Test
    fun destroyInvalidatesPendingWorkAndCannotBeReactivated() {
        val state = HomeAlbumArtVisualEffectsState()
        val identity = ArtworkIdentity(1, 1)
        val palette = state.beginPalette(identity) as HomeAlbumArtPaletteRequest.Start
        state.completePalette(palette.ticket, HomePaletteExtractor.Result(1, 2, null))
        val pending = state.beginPalette(ArtworkIdentity(2, 1)) as HomeAlbumArtPaletteRequest.Start

        state.onDestroy()
        state.onResume()

        assertFalse(state.isCurrent(pending.ticket))
        assertEquals(HomeAlbumArtPaletteRequest.Rejected, state.beginPalette(identity))
        assertNull(state.privateField("cachedIdentity"))
        assertNull(state.privateField("cachedPalette"))
    }

    private fun HomeAlbumArtVisualEffectsState.privateField(name: String): Any? =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
}
