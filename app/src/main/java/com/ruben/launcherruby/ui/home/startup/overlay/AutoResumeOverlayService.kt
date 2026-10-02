package com.ruben.launcherruby.ui.home.startup.overlay

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.CountDownTimer
import android.os.IBinder
import android.os.ResultReceiver
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.IntentCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.home.startup.AutoResumeOverlayReturnController.Event

/** Renders the pill; Home owns return priority, focus guards and cancellation. */
class AutoResumeOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var countDownTimer: CountDownTimer? = null
    private var callback: ResultReceiver? = null
    private var receiverRegistered = false
    private var terminalEventSent = false
    private var isManualMode = false
    private val totalTimeMs = 5000L

    private val homeButtonReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_CLOSE_SYSTEM_DIALOGS) {
                send(Event.CANCELLED)
                stopSelf()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        receiverRegistered = runCatching {
            registerReceiver(homeButtonReceiver, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
        }.isSuccess
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        callback = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_CALLBACK, ResultReceiver::class.java) }
        countDownTimer?.cancel()
        terminalEventSent = false
        isManualMode = false
        if (callback == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val shown = runCatching {
            check(Settings.canDrawOverlays(this)) { "overlay permission unavailable" }
            if (overlayView == null) createOverlayView()
            resetUI()
        }.onFailure { error ->
            CanBusDiagnosticLogger.log("AUTO_RETURN_OVERLAY_FAILURE operation=show type=${error.javaClass.simpleName}")
        }.isSuccess
        if (shown) {
            startCountdown()
        } else {
            send(Event.UNAVAILABLE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun createOverlayView() {
        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 50
        }
        val themedContext = android.view.ContextThemeWrapper(this, R.style.Theme_LauncherRuby)
        val view = LayoutInflater.from(themedContext).inflate(R.layout.layout_auto_resume_overlay, null)
        overlayView = view
        view.findViewById<View>(R.id.contentContainer).setOnClickListener {
            if (!isManualMode) switchToManualMode() else requestReturn()
        }
        windowManager.addView(view, layoutParams)
    }

    private fun resetUI() {
        overlayView?.let { view ->
            view.findViewById<ProgressBar>(R.id.progressBar).apply {
                visibility = View.VISIBLE
                progress = 100
            }
            view.findViewById<ImageView>(R.id.btnAction).setImageResource(android.R.drawable.ic_media_pause)
            view.findViewById<TextView>(R.id.tvMessage).text = getString(R.string.auto_resume_returning, 5L)
        }
    }

    private fun startCountdown() {
        val progressBar = overlayView?.findViewById<ProgressBar>(R.id.progressBar)
        val tvMessage = overlayView?.findViewById<TextView>(R.id.tvMessage)
        var lastSeconds = -1L
        countDownTimer = object : CountDownTimer(totalTimeMs, 50) {
            override fun onTick(millisUntilFinished: Long) {
                progressBar?.progress = ((millisUntilFinished * 100) / totalTimeMs).toInt()
                val seconds = (millisUntilFinished + 999) / 1000
                if (seconds != lastSeconds) {
                    lastSeconds = seconds
                    tvMessage?.text = getString(R.string.auto_resume_returning, seconds)
                }
            }
            override fun onFinish() {
                if (!isManualMode) requestReturn()
            }
        }.start()
    }

    private fun switchToManualMode() {
        isManualMode = true
        countDownTimer?.cancel()
        send(Event.MANUAL)
        overlayView?.let { view ->
            view.findViewById<ProgressBar>(R.id.progressBar).visibility = View.GONE
            view.findViewById<TextView>(R.id.tvMessage).text = getString(R.string.auto_resume_manual_return)
            view.findViewById<ImageView>(R.id.btnAction).setImageResource(android.R.drawable.ic_menu_revert)
        }
    }

    private fun requestReturn() {
        send(Event.RETURN)
        stopSelf()
    }

    private fun send(event: Event) {
        if (event != Event.MANUAL) terminalEventSent = true
        callback?.send(event.code, null)
    }

    override fun onDestroy() {
        // System shutdown of a background service must not leave return ownership stuck.
        if (!terminalEventSent) send(Event.UNAVAILABLE)
        countDownTimer?.cancel()
        countDownTimer = null
        if (receiverRegistered) runCatching { unregisterReceiver(homeButtonReceiver) }
        overlayView?.let { view ->
            if (view.isAttachedToWindow) runCatching { windowManager.removeView(view) }
        }
        overlayView = null
        callback = null
        super.onDestroy()
    }

    internal companion object {
        const val EXTRA_CALLBACK = "com.ruben.launcherruby.AUTO_RESUME_OVERLAY_CALLBACK"
    }
}
