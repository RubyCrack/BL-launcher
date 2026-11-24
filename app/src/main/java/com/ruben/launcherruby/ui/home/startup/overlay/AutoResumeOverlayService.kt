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
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger

/** Renders the pill; Home owns return priority, focus guards and cancellation. */
class AutoResumeOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var viewAdded = false
    private var countDownTimer: CountDownTimer? = null
    private var callback: ResultReceiver? = null
    private var receiverRegistered = false
    private var presentation: AutoResumeOverlayPresentation? = null
    private val countdown = AutoResumeCountdownController(
        render = { presentation?.render(it) },
        send = { event -> callback?.send(event.code, null) }
    )

    private val homeButtonReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_CLOSE_SYSTEM_DIALOGS &&
                intent.getStringExtra(SYSTEM_DIALOG_REASON_KEY) == SYSTEM_DIALOG_REASON_HOME_KEY
            ) {
                countdown.cancel()
                stopSelf()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        receiverRegistered = runCatching {
            ContextCompat.registerReceiver(
                this,
                homeButtonReceiver,
                IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS),
                ContextCompat.RECEIVER_EXPORTED
            )
        }.isSuccess
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        callback = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_CALLBACK, ResultReceiver::class.java) }
        countDownTimer?.cancel()
        if (callback == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val durationMs = intent?.getLongExtra(EXTRA_DURATION_MS, AutoResumeCountdownController.DURATION_MS)
            ?.takeIf { it > 0L } ?: AutoResumeCountdownController.DURATION_MS
        val session = countdown.start(durationMs)
        val shown = runCatching {
            check(Settings.canDrawOverlays(this)) { "overlay permission unavailable" }
            if (overlayView == null) createOverlayView()
            val themeName = ProfilePrefsManager(applicationContext).getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
            presentation?.applyTheme(themeName)
            presentation?.render(countdown.state)
        }.onFailure { error ->
            CanBusDiagnosticLogger.log("AUTO_RETURN_OVERLAY_FAILURE operation=show type=${error.javaClass.simpleName}")
        }.isSuccess
        if (shown) {
            startCountdown(session, durationMs)
        } else {
            countdown.unavailable()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun createOverlayView() {
        val layoutParams = WindowManager.LayoutParams(
            (600 * resources.displayMetrics.density).toInt().coerceAtMost(
                resources.displayMetrics.widthPixels - (32 * resources.displayMetrics.density).toInt()
            ).coerceAtLeast(1),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (32 * resources.displayMetrics.density).toInt()
        }
        val themedContext = android.view.ContextThemeWrapper(this, R.style.Theme_LauncherRuby)
        val view = LayoutInflater.from(themedContext).inflate(R.layout.layout_auto_resume_overlay, null)
        overlayView = view
        presentation = AutoResumeOverlayPresentation(view, onClick = {
            countdown.click()
            countDownTimer?.cancel()
            if (countdown.state.phase == AutoResumeCountdownController.Phase.FINISHED) stopSelf()
        }, onReturnNow = {
            countdown.returnNow()
            countDownTimer?.cancel()
            stopSelf()
        })
        windowManager.addView(view, layoutParams)
        viewAdded = true
    }

    private fun startCountdown(session: Long, durationMs: Long) {
        countDownTimer = object : CountDownTimer(
            durationMs, AutoResumeCountdownController.TICK_INTERVAL_MS
        ) {
            override fun onTick(millisUntilFinished: Long) = countdown.tick(session, millisUntilFinished)
            override fun onFinish() {
                countdown.finish(session)
                if (countdown.state.phase == AutoResumeCountdownController.Phase.FINISHED) stopSelf()
            }
        }.start()
    }

    override fun onDestroy() {
        // System shutdown of a background service must not leave return ownership stuck.
        countdown.destroy()
        countDownTimer?.cancel()
        countDownTimer = null
        if (receiverRegistered) runCatching { unregisterReceiver(homeButtonReceiver) }
        overlayView?.let { view ->
            if (viewAdded) {
                viewAdded = false
                runCatching { windowManager.removeViewImmediate(view) }
            }
        }
        overlayView = null
        presentation = null
        callback = null
        super.onDestroy()
    }

    internal companion object {
        const val EXTRA_CALLBACK = "com.ruben.launcherruby.AUTO_RESUME_OVERLAY_CALLBACK"
        const val EXTRA_DURATION_MS = "com.ruben.launcherruby.AUTO_RESUME_OVERLAY_DURATION_MS"
        private const val SYSTEM_DIALOG_REASON_KEY = "reason"
        private const val SYSTEM_DIALOG_REASON_HOME_KEY = "homekey"
    }
}
