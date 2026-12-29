package com.ruben.launcherruby.core.diagnostics.performance

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import java.util.WeakHashMap

/** Window registrations belong to Main. Only metric delivery runs on the shared frame thread. */
internal class PerfFrameListenerHost(
    private val wantsFrames: (String) -> Boolean,
    private val record: (FrameMetrics, String, Int) -> Unit,
    private val onUnavailable: (Window, String) -> Unit
) {
    private class Entry(val label: String) {
        @Volatile var listener: Window.OnFrameMetricsAvailableListener? = null
    }

    private val windows = WeakHashMap<Window, Entry>()
    private var handler: Handler? = null

    fun attach(window: Window, label: String): Boolean {
        if (window in windows) return false
        windows[window] = Entry(label)
        sync()
        return true
    }

    fun detach(window: Window) {
        windows.remove(window)?.let { removeListener(window, it) }
        quitIfIdle()
    }

    fun sync() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post { sync() }
            return
        }
        windows.forEach { (window, entry) ->
            if (!wantsFrames(entry.label)) {
                removeListener(window, entry)
            } else if (entry.listener == null) {
                val target = handler ?: Handler(HandlerThread("perfprobe-frames").apply { start() }.looper)
                    .also { handler = it }
                val listener = object : Window.OnFrameMetricsAvailableListener {
                    override fun onFrameMetricsAvailable(w: Window, metrics: FrameMetrics, dropped: Int) {
                        if (entry.listener === this) record(metrics, entry.label, dropped)
                    }
                }
                entry.listener = listener
                runCatching { window.addOnFrameMetricsAvailableListener(listener, target) }.onFailure {
                    entry.listener = null
                    onUnavailable(window, entry.label)
                }
            }
        }
        quitIfIdle()
    }

    private fun removeListener(window: Window, entry: Entry) {
        val listener = entry.listener ?: return
        entry.listener = null
        runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
    }

    private fun quitIfIdle() {
        if (windows.values.none { it.listener != null }) {
            handler?.looper?.quitSafely()
            handler = null
        }
    }
}
