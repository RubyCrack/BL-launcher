package com.ruben.launcherruby.features.music.playback

import com.ruben.launcherruby.features.music.policy.OptimisticPlayPausePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class MusicOptimisticPlaybackCoordinator(
    private val publicationLock: Any,
    private val scopeProvider: () -> CoroutineScope,
    private val currentGeneration: () -> Long,
    private val nowMs: () -> Long,
    private val displayedPlaying: () -> Boolean,
    private val emitPlaying: (Boolean) -> Unit,
    private val waitMs: suspend (Long) -> Unit = { delay(it) }
) {
    private val policy = OptimisticPlayPausePolicy()
    private var reproduciendoReal = false
    private var optimisticRollbackJob: Job? = null

    fun resumeOnly(dispatch: (() -> Boolean) -> Boolean) {
        if (displayedPlaying()) return
        requestPlayback(resumeOnly = true, dispatch)
    }

    fun togglePlayPause(dispatch: (() -> Boolean) -> Boolean) =
        requestPlayback(resumeOnly = false, dispatch)

    private fun requestPlayback(resumeOnly: Boolean, dispatch: (() -> Boolean) -> Boolean) {
        val now = nowMs()
        val dispatched = runCatching {
            dispatch {
                synchronized(publicationLock) {
                    val displayed = displayedPlaying()
                    if (resumeOnly && displayed) return@synchronized true
                    policy.onToggleRequested(displayed, now)
                    !displayed
                }
            }
        }.getOrDefault(false)
        if (!dispatched) {
            synchronized(publicationLock) {
                policy.reset()
                reemit(now)
            }
            return
        }
        synchronized(publicationLock) { reemit(now) }
        scheduleRollback()
    }

    fun applyOptimism(realPlaying: Boolean): Boolean = synchronized(publicationLock) {
        reproduciendoReal = realPlaying
        val displayed = policy.resolveDisplayedPlaying(realPlaying, nowMs())
        if (displayed == realPlaying) cancelRollback()
        displayed
    }

    private fun reemit(now: Long) {
        val displayed = policy.resolveDisplayedPlaying(reproduciendoReal, now)
        if (displayedPlaying() != displayed) emitPlaying(displayed)
    }

    private fun scheduleRollback() {
        cancelRollback()
        val generation = currentGeneration()
        optimisticRollbackJob = scopeProvider().launch {
            waitMs(OptimisticPlayPausePolicy.WINDOW_MS + ROLLBACK_SLACK_MS)
            synchronized(publicationLock) {
                if (generation != currentGeneration()) return@launch
                reemit(nowMs())
            }
        }
    }

    fun cancelRollback() = synchronized(publicationLock) {
        optimisticRollbackJob?.cancel()
        optimisticRollbackJob = null
    }

    fun onContextChanged() = synchronized(publicationLock) {
        policy.reset()
        cancelRollback()
    }

    // Release cancels the timer first and resets real state after clearing the publication.
    fun reset() = synchronized(publicationLock) {
        policy.reset()
        reproduciendoReal = false
    }

    private companion object {
        const val ROLLBACK_SLACK_MS = 50L
    }
}
