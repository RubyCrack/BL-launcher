package com.ruben.launcherruby.ui.home.dashboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.View
import android.widget.SeekBar
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.ui.views.VerticalVolumeSliderView
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong

class HomeMediaVolumeController internal constructor(
    context: Context,
    private val seekBar: SeekBar,
    private val decrease: View,
    private val increase: View,
    private val audio: MediaVolumeAccess,
    private val verticalSlider: VerticalVolumeSliderView? = null
) {
    constructor(
        context: Context,
        seekBar: SeekBar,
        decrease: View,
        increase: View,
        verticalSlider: VerticalVolumeSliderView? = null
    ) : this(context, seekBar, decrease, increase, AndroidMediaVolumeAccess(context), verticalSlider)

    private val appContext = context.applicationContext
    private var receiverRegistered = false
    private var released = false
    private val generation = AtomicLong()
    private val latestRequest = AtomicLong()
    private val weakSelf = WeakReference(this)
    private var tracking = false
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var pendingSet: Runnable? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!receiverRegistered || intent?.action != VOLUME_CHANGED_ACTION) return
            if (intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, STREAM_MUSIC) != STREAM_MUSIC) return
            refresh()
        }
    }

    init {
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                enqueue(replacePendingSet = true) { set(progress) }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) { tracking = receiverRegistered }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                tracking = false
                refresh()
            }
        })
        verticalSlider?.onVolumeInteraction = { progress, finished ->
            tracking = receiverRegistered && !finished
            if (progress != null) enqueue(replacePendingSet = true) { set(progress) }
            else if (finished) refresh()
        }
        decrease.setOnClickListener { adjustVolume(AudioManager.ADJUST_LOWER) }
        increase.setOnClickListener { adjustVolume(AudioManager.ADJUST_RAISE) }
    }

    fun start() {
        if (released || receiverRegistered) return
        ContextCompat.registerReceiver(
            appContext,
            volumeReceiver,
            IntentFilter(VOLUME_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
        generation.incrementAndGet()
        if (workerHandler == null) {
            val thread = HandlerThread("home-volume").apply { start() }
            workerThread = thread
            workerHandler = Handler(thread.looper)
        }
        refresh()
    }

    private fun refresh() = enqueue()

    private fun enqueue(replacePendingSet: Boolean = false, command: (MediaVolumeAccess.() -> Unit)? = null) {
        if (released || !receiverRegistered) return
        val worker = workerHandler ?: return
        val sessionGate = generation
        val requestGate = latestRequest
        val token = sessionGate.get()
        val request = requestGate.incrementAndGet()
        val access = audio
        val main = uiHandler
        val owner = weakSelf
        if (replacePendingSet) pendingSet?.let(worker::removeCallbacks)
        // A relative step must retain the absolute value queued before it.
        if (command != null && !replacePendingSet) pendingSet = null
        val task = Runnable sample@{
            if (sessionGate.get() != token || (command == null && requestGate.get() != request)) return@sample
            command?.let { kotlin.runCatching { it(access) } }
            if (sessionGate.get() != token || requestGate.get() != request) return@sample
            val state = kotlin.runCatching { access.read() }.getOrNull() ?: return@sample
            main.post publish@{
                val current = owner.get() ?: return@publish
                if (sessionGate.get() != token || requestGate.get() != request || current.released || !current.receiverRegistered) return@publish
                current.seekBar.max = state.maximum
                current.verticalSlider?.max = state.maximum
                if (!current.tracking) {
                    current.seekBar.progress = state.current
                    current.verticalSlider?.progress = state.current
                }
            }
        }
        if (replacePendingSet) pendingSet = task
        worker.post(task)
    }

    fun stop() {
        if (!receiverRegistered) return
        receiverRegistered = false
        generation.incrementAndGet()
        tracking = false
        pendingSet = null
        workerHandler?.removeCallbacksAndMessages(null)
        uiHandler.removeCallbacksAndMessages(null)
        runCatching { appContext.unregisterReceiver(volumeReceiver) }
    }

    fun release() {
        if (released) return
        stop()
        released = true
        workerThread?.quitSafely()
        workerThread = null
        workerHandler = null
        seekBar.setOnSeekBarChangeListener(null)
        verticalSlider?.onVolumeInteraction = null
        decrease.setOnClickListener(null)
        increase.setOnClickListener(null)
    }

    private fun adjustVolume(direction: Int) {
        enqueue { adjust(direction) }
    }

    private companion object {
        private const val STREAM_MUSIC = AudioManager.STREAM_MUSIC
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    }
}

internal interface MediaVolumeAccess {
    fun read(): MediaVolumeState
    fun set(value: Int)
    fun adjust(direction: Int)
}

private class AndroidMediaVolumeAccess(context: Context) : MediaVolumeAccess {
    private val manager = checkNotNull(context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)

    override fun read(): MediaVolumeState = MediaVolumeState.normalize(
        manager.getStreamVolume(AudioManager.STREAM_MUSIC), manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    )

    override fun set(value: Int) {
        val state = MediaVolumeState.normalize(value, manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        manager.setStreamVolume(AudioManager.STREAM_MUSIC, state.current, 0)
    }

    override fun adjust(direction: Int) = manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
}
