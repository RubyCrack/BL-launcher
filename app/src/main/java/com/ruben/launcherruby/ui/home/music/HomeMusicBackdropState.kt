package com.ruben.launcherruby.ui.home.music

data class ArtworkIdentity(
    val bitmapIdentity: Int,
    val generationId: Int
)

class HomeMusicBackdropState(
    initiallyActive: Boolean = true
) {
    data class RequestToken(
        val requestId: Long,
        val identity: ArtworkIdentity
    )

    private var nextRequestId = 0L
    private var currentIdentity: ArtworkIdentity? = null
    private var pendingToken: RequestToken? = null
    private var active = initiallyActive

    val isShowing: Boolean
        get() = currentIdentity != null

    fun begin(identity: ArtworkIdentity): RequestToken? {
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
        cancelPending()
    }

    fun clear() {
        pendingToken = null
        currentIdentity = null
    }

    fun hasCurrent(identity: ArtworkIdentity): Boolean = currentIdentity == identity

    fun isPending(token: RequestToken): Boolean = pendingToken == token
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
