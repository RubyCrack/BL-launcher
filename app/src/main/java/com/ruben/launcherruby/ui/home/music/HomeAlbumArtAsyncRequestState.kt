package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey

internal enum class HomeAlbumArtAsyncSlot {
    SNAPSHOT_READ,
    RADIO_ICON,
    FALLBACK
}

internal data class HomeAlbumArtRadioRequest(
    val packageName: String,
    val key: AlbumArtSnapshotKey,
    val publicationToken: HomeAlbumArtHandoffState.PublicationToken
) {
    val loadIdentity = HomeAlbumArtRadioLoadIdentity(packageName, key)
}

internal data class HomeAlbumArtRadioLoadIdentity(
    val packageName: String,
    val key: AlbumArtSnapshotKey
)

internal class HomeAlbumArtAsyncRequestState {
    class Ticket internal constructor(
        internal val slot: HomeAlbumArtAsyncSlot,
        internal val generation: Long
    )

    private val generations = LongArray(HomeAlbumArtAsyncSlot.values().size)
    private var activeRadioRequest: HomeAlbumArtRadioRequest? = null

    val hasPendingRadio: Boolean
        get() = activeRadioRequest != null

    fun begin(slot: HomeAlbumArtAsyncSlot): Ticket =
        Ticket(slot, ++generations[slot.ordinal])

    fun beginRadio(request: HomeAlbumArtRadioRequest): Ticket? {
        if (activeRadioRequest?.loadIdentity == request.loadIdentity) {
            activeRadioRequest = request
            return null
        }
        activeRadioRequest = request
        return begin(HomeAlbumArtAsyncSlot.RADIO_ICON)
    }

    fun currentRadioRequest(ticket: Ticket): HomeAlbumArtRadioRequest? =
        activeRadioRequest?.takeIf { isCurrent(ticket) }

    fun completeRadio(ticket: Ticket) {
        if (isCurrent(ticket)) activeRadioRequest = null
    }

    fun cancel(slot: HomeAlbumArtAsyncSlot) {
        generations[slot.ordinal]++
        if (slot == HomeAlbumArtAsyncSlot.RADIO_ICON) activeRadioRequest = null
    }

    fun cancelAll() {
        HomeAlbumArtAsyncSlot.values().forEach(::cancel)
    }

    fun isCurrent(ticket: Ticket): Boolean =
        generations[ticket.slot.ordinal] == ticket.generation
}
