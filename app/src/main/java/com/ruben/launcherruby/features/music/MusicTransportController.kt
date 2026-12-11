package com.ruben.launcherruby.features.music

import android.support.v4.media.session.PlaybackStateCompat

internal class MusicTransportController(
    private val backend: Backend,
    private val actionMinIntervalMs: Long,
    private val nowMs: () -> Long
) {
    interface Backend {
        val shuffleMode: Int?
        val repeatMode: Int?
        val supportsSeek: Boolean?

        fun togglePlayPause(targetPlaying: () -> Boolean): Boolean
        fun skipToNext()
        fun skipToPrevious()
        fun setShuffleMode(mode: Int)
        fun setRepeatMode(mode: Int)
        fun seekCommand(positionMs: Long): () -> Boolean
        fun seekNativeRadio(forward: Boolean)
        fun requestRefresh()
    }

    private var lastActionAtMs: Long? = null

    private fun acquireActionSlot(): Boolean {
        val now = nowMs()
        val previous = lastActionAtMs
        if (previous != null && (now - previous) in 0L until actionMinIntervalMs) return false
        lastActionAtMs = now
        return true
    }

    fun togglePlayPause(targetPlaying: () -> Boolean): Boolean {
        return backend.togglePlayPause(targetPlaying)
    }

    fun toggleShuffle() {
        val mode = backend.shuffleMode ?: return
        val enabled = mode == PlaybackStateCompat.SHUFFLE_MODE_ALL ||
            mode == PlaybackStateCompat.SHUFFLE_MODE_GROUP
        backend.setShuffleMode(
            if (enabled) PlaybackStateCompat.SHUFFLE_MODE_NONE
            else PlaybackStateCompat.SHUFFLE_MODE_ALL
        )
    }

    fun cycleRepeat() {
        val mode = backend.repeatMode ?: return
        val next = when (mode) {
            PlaybackStateCompat.REPEAT_MODE_NONE -> PlaybackStateCompat.REPEAT_MODE_ALL
            PlaybackStateCompat.REPEAT_MODE_ALL,
            PlaybackStateCompat.REPEAT_MODE_GROUP -> PlaybackStateCompat.REPEAT_MODE_ONE
            else -> PlaybackStateCompat.REPEAT_MODE_NONE
        }
        backend.setRepeatMode(next)
    }

    fun prepareSeek(positionMs: Long, durationMs: Long, ignoreDuration: Boolean): (() -> Boolean)? {
        if (backend.supportsSeek != true || durationMs <= 0L || ignoreDuration) return null
        return backend.seekCommand(positionMs.coerceIn(0L, durationMs))
    }

    suspend fun dispatchSeek(command: () -> Boolean, dispatch: suspend (() -> Boolean) -> Boolean): Boolean {
        if (!dispatch(command)) return false
        backend.requestRefresh()
        return true
    }

    fun next(isRadioActive: Boolean, isNativeRadio: Boolean, radioUsesSkip: Boolean) {
        if (!acquireActionSlot()) return
        if (isRadioActive) routeNext(isNativeRadio, radioUsesSkip) else backend.skipToNext()
    }

    fun previous(isRadioActive: Boolean, isNativeRadio: Boolean, radioUsesSkip: Boolean) {
        if (!acquireActionSlot()) return
        if (isRadioActive) routePrevious(isNativeRadio, radioUsesSkip) else backend.skipToPrevious()
    }

    private fun routeNext(isNativeRadio: Boolean, radioUsesSkip: Boolean) {
        when {
            isNativeRadio -> backend.seekNativeRadio(forward = true)
            radioUsesSkip -> backend.skipToNext()
        }
    }

    private fun routePrevious(isNativeRadio: Boolean, radioUsesSkip: Boolean) {
        when {
            isNativeRadio -> backend.seekNativeRadio(forward = false)
            radioUsesSkip -> backend.skipToPrevious()
        }
    }
}
