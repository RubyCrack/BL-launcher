package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumArtVisualEffectsStateTest {

    @Test
    fun newerAuraInvalidatesPreviousTicket() {
        val state = HomeAlbumArtVisualEffectsState()
        val stale = requireNotNull(state.beginAura(ArtworkIdentity(1, 1)))
        val current = requireNotNull(state.beginAura(ArtworkIdentity(2, 1)))

        assertFalse(state.isCurrent(stale))
        assertTrue(state.isCurrent(current))
    }

    @Test
    fun cancellingSlotInvalidatesOnlyThatSlot() {
        val state = HomeAlbumArtVisualEffectsState()
        val aura = requireNotNull(state.beginAura(ArtworkIdentity(1, 1)))
        val palette = state.beginPalette(ArtworkIdentity(1, 1)) as HomeAlbumArtPaletteRequest.Start

        state.cancel(HomeAlbumArtVisualEffectSlot.AURA)

        assertFalse(state.isCurrent(aura))
        assertTrue(state.isCurrent(palette.ticket))

        state.cancel(HomeAlbumArtVisualEffectSlot.PALETTE)

        assertFalse(state.isCurrent(palette.ticket))
        assertFalse(state.completePalette(palette.ticket, HomePaletteExtractor.Result(1, 2, null)))
    }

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
        val aura = requireNotNull(state.beginAura(identity))

        state.onPause()
        state.onResume()

        assertFalse(state.isCurrent(aura))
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
        assertNull(state.beginAura(identity))
        assertEquals(HomeAlbumArtPaletteRequest.Rejected, state.beginPalette(identity))
    }

    @Test
    fun destroyInvalidatesPendingWorkAndCannotBeReactivated() {
        val state = HomeAlbumArtVisualEffectsState()
        val identity = ArtworkIdentity(1, 1)
        val palette = state.beginPalette(identity) as HomeAlbumArtPaletteRequest.Start
        state.completePalette(palette.ticket, HomePaletteExtractor.Result(1, 2, null))
        val aura = requireNotNull(state.beginAura(identity))

        state.onDestroy()
        state.onResume()

        assertFalse(state.isCurrent(aura))
        assertNull(state.beginAura(identity))
        assertEquals(HomeAlbumArtPaletteRequest.Rejected, state.beginPalette(identity))
        assertNull(state.privateField("cachedIdentity"))
        assertNull(state.privateField("cachedPalette"))
    }

    private fun HomeAlbumArtVisualEffectsState.privateField(name: String): Any? =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
}
