package com.ruben.launcherruby.ui.home.music

data class ArtworkIdentity(
    val bitmapIdentity: Int,
    val generationId: Int
)

class HomeMusicBackdropState {
    data class RequestToken(
        val requestId: Long,
        val identity: ArtworkIdentity
    )

    private var nextRequestId = 0L
    private var currentIdentity: ArtworkIdentity? = null
    private var pendingToken: RequestToken? = null

    val isShowing: Boolean
        get() = currentIdentity != null

    fun begin(identity: ArtworkIdentity): RequestToken? {
        if (currentIdentity == identity || pendingToken?.identity == identity) return null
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

    fun clear() {
        pendingToken = null
        currentIdentity = null
    }

    fun hasCurrent(identity: ArtworkIdentity): Boolean = currentIdentity == identity

    fun isPending(token: RequestToken): Boolean = pendingToken == token
}
