package com.ruben.launcherruby.features.music

import android.media.session.MediaController
import android.os.Looper
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.policy.playbackIdentity
import com.ruben.launcherruby.features.music.session.MusicSessionConnectionController
import com.ruben.launcherruby.features.music.session.seekAction
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/** Preflights and dispatches seek requests only while session, profile, source, and power match. */
internal class MusicSeekCoordinator(
    private val sessionConnection: () -> MusicSessionConnectionController,
    private val transportController: () -> MusicTransportController,
    private val profilePrefs: ProfilePrefsManager,
    private val lifecycleGeneration: AtomicLong,
    private val synchronizePlaybackContext: () -> Boolean,
    private val playbackContextRevision: () -> Long,
    private val playbackProfileId: () -> String,
    private val playbackMediaSource: () -> Int,
    private val invalidatePerfilCache: () -> Unit,
    private val publicarEstado: (Long) -> Unit,
    private val currentState: () -> MusicManager.MusicState
) {
    private class SeekPreflight(
        val ctrl: MediaController,
        val contextRevision: Long,
        val powerRevision: Long,
        val generation: Long,
        val profile: String,
        val source: Int,
        @Volatile var sessionRevision: Long,
        val callbackSequence: Long
    )

    suspend fun seekTo(positionMs: Long, expectedState: MusicManager.MusicState): Boolean {
        val connection = sessionConnection()
        val preflight = onMainThread {
            synchronizePlaybackContext()
            val contextRevision = expectedState.playbackContextRevision
            if (contextRevision != playbackContextRevision()) return@onMainThread null
            val ctrl = connection.activeController ?: return@onMainThread null
            val power = JancarMcuEventMonitor.state.value
            if (!power.powerAwake) return@onMainThread null
            SeekPreflight(
                ctrl = ctrl, contextRevision = contextRevision, powerRevision = power.powerRevision,
                generation = lifecycleGeneration.get(), profile = playbackProfileId(), source = playbackMediaSource(),
                sessionRevision = connection.seekRevision, callbackSequence = connection.currentCallbackSequence()
            )
        } ?: return false
        fun isCurrent(): Boolean {
            val livePower = JancarMcuEventMonitor.state.value
            return preflight.generation == lifecycleGeneration.get() &&
                preflight.sessionRevision == connection.seekRevision &&
                preflight.ctrl === connection.activeController &&
                preflight.contextRevision == playbackContextRevision() &&
                profilePrefs.activeProfile == preflight.profile &&
                JancarMediaSourceClient.source.value == preflight.source &&
                livePower.powerAwake && livePower.powerRevision == preflight.powerRevision
        }

        // Publication is sampled; query the live track before sending to the captured controller.
        val live = connection.read { preflight.ctrl.metadata to preflight.ctrl.playbackState } ?: return false
        val command = onMainThread {
            if (!isCurrent()) return@onMainThread null
            val updatedRevision = connection.applyLiveSeekSnapshot(
                preflight.ctrl, preflight.sessionRevision, preflight.callbackSequence, live.first, live.second
            ) ?: return@onMainThread null
            if (updatedRevision != preflight.sessionRevision) {
                preflight.sessionRevision = updatedRevision
                invalidatePerfilCache()
            }
            publicarEstado(preflight.generation)
            val state = currentState()
            if (!isCurrent() || !state.soportaSeek || expectedState.playbackIdentity() != state.playbackIdentity()) {
                return@onMainThread null
            }
            // Capture the validated session's controls in the same Main turn as state.soportaSeek check.
            transportController().prepareSeek(positionMs, state.duracion)
        } ?: return false
        val job = currentCoroutineContext()[Job]
        return transportController().dispatchSeek(command) { send ->
            connection.read {
                job?.isActive != false && isCurrent() && preflight.ctrl.playbackState.seekAction() != 0L && send()
            } == true
        }
    }

    private suspend inline fun <T> onMainThread(crossinline block: () -> T): T =
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else withContext(DispatcherProvider.mainImmediate) { block() }
}
