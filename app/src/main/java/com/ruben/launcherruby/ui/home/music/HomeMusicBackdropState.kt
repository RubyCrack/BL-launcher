package com.ruben.launcherruby.ui.home.music

data class ArtworkIdentity(
    val bitmapIdentity: Int,
    val generationId: Int
)

internal data class HomeMusicBackdropRequestKey(
    val artwork: ArtworkIdentity,
    val geometry: HomeMusicBackdropGeometry
)

internal class HomeMusicBackdropState(
    initiallyActive: Boolean = true
) {
    data class RequestToken(
        val requestId: Long,
        val identity: HomeMusicBackdropRequestKey
    )

    private var nextRequestId = 0L
    private var currentIdentity: HomeMusicBackdropRequestKey? = null
    private var pendingToken: RequestToken? = null
    private var active = initiallyActive

    val isShowing: Boolean
        get() = currentIdentity != null

    fun begin(identity: HomeMusicBackdropRequestKey): RequestToken? {
        if (!active) return null
        if (currentIdentity == identity) {
            pendingToken = null
            return null
        }
        if (pendingToken?.identity == identity) return null
        return RequestToken(++nextRequestId, identity).also { pendingToken = it }
    }

    fun complete(token: RequestToken): Boolean {
        if (pendingToken != token) return false
        pendingToken = null
        currentIdentity = token.identity
        return true
    }

    fun cancelPending() {
        pendingToken = null
    }

    fun pause() {
        active = false
        cancelPending()
    }

    fun resume() {
        active = true
    }

    fun trimMemory() {
        val replacingArtwork = pendingToken?.identity?.artwork?.let { it != currentIdentity?.artwork } == true
        cancelPending()
        if (!active || replacingArtwork) currentIdentity = null
    }

    fun clear() {
        pendingToken = null
        currentIdentity = null
    }

    /** Removes a displayed mask before any foreground view can move into an unprotected area. */
    fun clearIfGeometryChanged(nextGeometry: HomeMusicBackdropGeometry): Boolean {
        val current = currentIdentity ?: return false
        if (current.geometry == nextGeometry) return false
        clear()
        return true
    }

    fun hasCurrent(identity: HomeMusicBackdropRequestKey): Boolean = currentIdentity == identity

    fun isPending(token: RequestToken): Boolean = pendingToken == token

    fun isPending(identity: HomeMusicBackdropRequestKey): Boolean = pendingToken?.identity == identity
}

internal data class HomeMusicBackdropPresentationKey(
    val profileId: String,
    val animatedMode: Int,
    val backgroundStyle: String
)

internal enum class HomeMusicBackdropRefreshAction {
    KEEP_CURRENT,
    SUBMIT_ARTWORK,
    FALLBACK
}

internal class HomeMusicBackdropRefreshState {
    private var presentationKey: HomeMusicBackdropPresentationKey? = null

    fun resolve(
        nextPresentationKey: HomeMusicBackdropPresentationKey,
        hasCurrentRealArtwork: Boolean
    ): HomeMusicBackdropRefreshAction {
        val presentationChanged = presentationKey != nextPresentationKey
        presentationKey = nextPresentationKey
        return when {
            hasCurrentRealArtwork -> HomeMusicBackdropRefreshAction.SUBMIT_ARTWORK
            presentationChanged -> HomeMusicBackdropRefreshAction.FALLBACK
            else -> HomeMusicBackdropRefreshAction.KEEP_CURRENT
        }
    }
}

internal class HomeMusicPresentationLifecycleState(
    initiallyResumed: Boolean = false
) {
    var allowsDecorativeWork: Boolean = initiallyResumed
        private set

    fun pause() {
        allowsDecorativeWork = false
    }

    fun resume() {
        allowsDecorativeWork = true
    }
}
