package com.ruben.launcherruby.ui.home.music

internal data class HomeAlbumArtVisualEffectTicket(
    val generation: Long,
    val identity: ArtworkIdentity
)

internal sealed interface HomeAlbumArtPaletteRequest {
    data class Start(val ticket: HomeAlbumArtVisualEffectTicket) : HomeAlbumArtPaletteRequest
    data class Cached(val result: HomePaletteExtractor.Result) : HomeAlbumArtPaletteRequest
    data object Rejected : HomeAlbumArtPaletteRequest
}

internal class HomeAlbumArtVisualEffectsState {
    private var paletteGeneration = 0L
    private var active = true
    private var destroyed = false
    private var cachedIdentity: ArtworkIdentity? = null
    private var cachedPalette: HomePaletteExtractor.Result? = null

    fun beginPalette(identity: ArtworkIdentity): HomeAlbumArtPaletteRequest {
        if (!active) return HomeAlbumArtPaletteRequest.Rejected
        if (cachedIdentity == identity) {
            return HomeAlbumArtPaletteRequest.Cached(requireNotNull(cachedPalette))
        }
        return HomeAlbumArtPaletteRequest.Start(
            HomeAlbumArtVisualEffectTicket(
                generation = ++paletteGeneration,
                identity = identity
            )
        )
    }

    fun isCurrent(ticket: HomeAlbumArtVisualEffectTicket): Boolean =
        active && ticket.generation == paletteGeneration

    fun completePalette(
        ticket: HomeAlbumArtVisualEffectTicket,
        result: HomePaletteExtractor.Result
    ): Boolean {
        if (!isCurrent(ticket)) {
            return false
        }
        cachedIdentity = ticket.identity
        cachedPalette = result
        return true
    }

    fun cancelPalette() { paletteGeneration++ }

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
        cancelPalette()
    }

    private fun clearCache() {
        cachedIdentity = null
        cachedPalette = null
    }
}
