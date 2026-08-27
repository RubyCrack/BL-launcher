package com.ruben.launcherruby.ui.home.music

internal enum class HomeAlbumArtVisualEffectSlot { AURA, PALETTE }

internal data class HomeAlbumArtVisualEffectTicket(
    val slot: HomeAlbumArtVisualEffectSlot,
    val generation: Long,
    val identity: ArtworkIdentity
)

internal sealed interface HomeAlbumArtPaletteRequest {
    data class Start(val ticket: HomeAlbumArtVisualEffectTicket) : HomeAlbumArtPaletteRequest
    data class Cached(val result: HomePaletteExtractor.Result) : HomeAlbumArtPaletteRequest
    data object Rejected : HomeAlbumArtPaletteRequest
}

internal class HomeAlbumArtVisualEffectsState {
    private var auraGeneration = 0L
    private var paletteGeneration = 0L
    private var active = true
    private var destroyed = false
    private var cachedIdentity: ArtworkIdentity? = null
    private var cachedPalette: HomePaletteExtractor.Result? = null

    fun beginAura(identity: ArtworkIdentity): HomeAlbumArtVisualEffectTicket? {
        if (!active) return null
        return HomeAlbumArtVisualEffectTicket(
            slot = HomeAlbumArtVisualEffectSlot.AURA,
            generation = ++auraGeneration,
            identity = identity
        )
    }

    fun beginPalette(identity: ArtworkIdentity): HomeAlbumArtPaletteRequest {
        if (!active) return HomeAlbumArtPaletteRequest.Rejected
        if (cachedIdentity == identity) {
            return HomeAlbumArtPaletteRequest.Cached(requireNotNull(cachedPalette))
        }
        return HomeAlbumArtPaletteRequest.Start(
            HomeAlbumArtVisualEffectTicket(
                slot = HomeAlbumArtVisualEffectSlot.PALETTE,
                generation = ++paletteGeneration,
                identity = identity
            )
        )
    }

    fun isCurrent(ticket: HomeAlbumArtVisualEffectTicket): Boolean =
        active && when (ticket.slot) {
            HomeAlbumArtVisualEffectSlot.AURA -> ticket.generation == auraGeneration
            HomeAlbumArtVisualEffectSlot.PALETTE -> ticket.generation == paletteGeneration
        }

    fun completePalette(
        ticket: HomeAlbumArtVisualEffectTicket,
        result: HomePaletteExtractor.Result
    ): Boolean {
        if (ticket.slot != HomeAlbumArtVisualEffectSlot.PALETTE || !isCurrent(ticket)) {
            return false
        }
        cachedIdentity = ticket.identity
        cachedPalette = result
        return true
    }

    fun cancel(slot: HomeAlbumArtVisualEffectSlot) {
        when (slot) {
            HomeAlbumArtVisualEffectSlot.AURA -> auraGeneration++
            HomeAlbumArtVisualEffectSlot.PALETTE -> paletteGeneration++
        }
    }

    fun onPause() {
        if (destroyed) return
        active = false
        invalidateWork()
    }

    fun onResume() {
        if (!destroyed) active = true
    }

    fun onMemoryPressure() {
        if (destroyed) return
        invalidateWork()
        clearCache()
    }

    fun onDestroy() {
        destroyed = true
        active = false
        invalidateWork()
        clearCache()
    }

    private fun invalidateWork() {
        cancel(HomeAlbumArtVisualEffectSlot.AURA)
        cancel(HomeAlbumArtVisualEffectSlot.PALETTE)
    }

    private fun clearCache() {
        cachedIdentity = null
        cachedPalette = null
    }
}
