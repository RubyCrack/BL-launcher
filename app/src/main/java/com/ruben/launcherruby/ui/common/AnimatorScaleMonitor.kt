package com.ruben.launcherruby.ui.common

import android.animation.ValueAnimator
import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/** Single process-wide observer for ANIMATOR_DURATION_SCALE with a 500ms catch-up recheck. */
internal object AnimatorScaleMonitor {
    private val listeners = linkedSetOf<(Boolean) -> Unit>()
    private var observedResolver: ContentResolver? = null
    private val handler = Handler(Looper.getMainLooper())
    private val dispatchRunnable = Runnable {
        if (listeners.isEmpty()) return@Runnable
        val enabled = ValueAnimator.areAnimatorsEnabled()
        // Snapshot so unsubscribing during dispatch cannot throw CME or fire removed listeners.
        listeners.toList().forEach { if (it in listeners) it(enabled) }
    }
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = scheduleDispatch()
        override fun onChange(selfChange: Boolean, uri: Uri?) = scheduleDispatch()
    }

    fun addListener(context: Context, listener: (Boolean) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper()) { "AnimatorScaleMonitor requires main thread" }
        if (!listeners.add(listener)) return
        if (observedResolver == null) {
            val resolver = context.applicationContext?.contentResolver ?: context.contentResolver
            try {
                resolver.registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                    false,
                    observer
                )
            } catch (t: Throwable) {
                listeners.remove(listener)
                throw t
            }
            observedResolver = resolver
        }
    }

    fun removeListener(listener: (Boolean) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper()) { "AnimatorScaleMonitor requires main thread" }
        if (!listeners.remove(listener)) return
        if (listeners.isEmpty()) {
            handler.removeCallbacks(dispatchRunnable)
            observedResolver?.unregisterContentObserver(observer)
            observedResolver = null
        }
    }

    private fun scheduleDispatch() {
        if (listeners.isEmpty()) return
        handler.removeCallbacks(dispatchRunnable)
        handler.post(dispatchRunnable)
        // Android may apply the updated scale slightly after the settings observer fires.
        handler.postDelayed(dispatchRunnable, SCALE_CATCH_UP_DELAY_MS)
    }

    private const val SCALE_CATCH_UP_DELAY_MS = 500L
}
