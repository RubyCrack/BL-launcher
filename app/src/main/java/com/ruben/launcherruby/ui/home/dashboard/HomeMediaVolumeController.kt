package com.ruben.launcherruby.ui.home.dashboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.view.View
import android.widget.SeekBar
import androidx.core.content.ContextCompat

class HomeMediaVolumeController(
    context: Context,
    private val seekBar: SeekBar,
    private val decrease: View,
    private val increase: View
) {
    private val appContext = context.applicationContext
    private val audioManager = checkNotNull(
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    )
    private var receiverRegistered = false
    private var released = false

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!receiverRegistered || intent?.action != VOLUME_CHANGED_ACTION) return
            refresh()
        }
    }

    init {
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val state = MediaVolumeState.normalize(
                    current = progress,
                    maximum = audioManager.getStreamMaxVolume(STREAM_MUSIC)
                )
                audioManager.setStreamVolume(STREAM_MUSIC, state.current, 0)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        decrease.setOnClickListener { adjustVolume(AudioManager.ADJUST_LOWER) }
        increase.setOnClickListener { adjustVolume(AudioManager.ADJUST_RAISE) }
    }

    fun start() {
        if (released) return
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                appContext,
                volumeReceiver,
                IntentFilter(VOLUME_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        refresh()
    }

    fun refresh() {
        if (released) return
        val state = MediaVolumeState.normalize(
            current = audioManager.getStreamVolume(STREAM_MUSIC),
            maximum = audioManager.getStreamMaxVolume(STREAM_MUSIC)
        )
        seekBar.max = state.maximum
        seekBar.progress = state.current
    }

    fun stop() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { appContext.unregisterReceiver(volumeReceiver) }
    }

    fun release() {
        if (released) return
        stop()
        released = true
        seekBar.setOnSeekBarChangeListener(null)
        decrease.setOnClickListener(null)
        increase.setOnClickListener(null)
    }

    private fun adjustVolume(direction: Int) {
        if (released) return
        audioManager.adjustStreamVolume(STREAM_MUSIC, direction, 0)
        refresh()
    }

    private companion object {
        private const val STREAM_MUSIC = AudioManager.STREAM_MUSIC
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
    }
}
