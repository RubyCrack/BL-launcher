package com.ruben.launcherruby.ui.home.startup.overlay

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.CountDownTimer
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.activities.HomeActivity

class AutoResumeOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var countDownTimer: CountDownTimer? = null

    private var isManualMode = false
    private val totalTimeMs = 5000L

    // Receiver to catch physical Home button press
    private val homeButtonReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_CLOSE_SYSTEM_DIALOGS) {
                stopSelf() // User pressed physical Home button, destroy overlay
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val filter = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        registerReceiver(homeButtonReceiver, filter)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Reset state on every new auto-resume trigger
        isManualMode = false
        countDownTimer?.cancel()
        
        if (overlayView == null) {
            createOverlayView()
        } else {
            // Reset UI if it was already showing
            resetUI()
        }
        
        startCountdown()
        return START_NOT_STICKY
    }

    private fun createOverlayView() {
        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 50 // small offset from top
        }

        // CRITICAL BUG FIX: Services don't have UI themes. Using '?attr/' in XML will crash here.
        // We must wrap the context with our app's theme before inflating.
        val themedContext = android.view.ContextThemeWrapper(this, R.style.Theme_LauncherRuby)
        overlayView = LayoutInflater.from(themedContext).inflate(R.layout.layout_auto_resume_overlay, null)
        
        overlayView?.let { view ->
            // Enlarge touch target: clicking anywhere in the container triggers the action
            val container = view.findViewById<View>(R.id.contentContainer)
            val btnAction = view.findViewById<ImageView>(R.id.btnAction)
            
            container.setOnClickListener {
                if (!isManualMode) {
                    switchToManualMode()
                } else {
                    returnToHome()
                }
            }

            windowManager.addView(view, layoutParams)
        }
    }

    private fun resetUI() {
        overlayView?.let { view ->
            val progressBar = view.findViewById<ProgressBar>(R.id.progressBar)
            val btnAction = view.findViewById<ImageView>(R.id.btnAction)
            progressBar.visibility = View.VISIBLE
            btnAction.setImageResource(android.R.drawable.ic_media_pause)
        }
    }

    private fun startCountdown() {
        val progressBar = overlayView?.findViewById<ProgressBar>(R.id.progressBar)
        val tvMessage = overlayView?.findViewById<TextView>(R.id.tvMessage)

        countDownTimer = object : CountDownTimer(totalTimeMs, 50) {
            override fun onTick(millisUntilFinished: Long) {
                val progress = ((millisUntilFinished.toFloat() / totalTimeMs) * 100).toInt()
                progressBar?.progress = progress
                val seconds = (millisUntilFinished / 1000) + 1
                tvMessage?.text = getString(R.string.auto_resume_returning, seconds)
            }

            override fun onFinish() {
                if (!isManualMode) {
                    returnToHome()
                }
            }
        }.start()
    }

    private fun switchToManualMode() {
        isManualMode = true
        countDownTimer?.cancel()

        overlayView?.let { view ->
            val progressBar = view.findViewById<ProgressBar>(R.id.progressBar)
            val tvMessage = view.findViewById<TextView>(R.id.tvMessage)
            val btnAction = view.findViewById<ImageView>(R.id.btnAction)

            progressBar.visibility = View.GONE
            tvMessage.text = getString(R.string.auto_resume_manual_return)
            btnAction.setImageResource(android.R.drawable.ic_menu_revert)
        }
    }

    private fun returnToHome() {
        val intent = Intent(this, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(homeButtonReceiver)
        countDownTimer?.cancel()
        overlayView?.let {
            if (it.isAttachedToWindow) {
                windowManager.removeView(it)
            }
        }
        overlayView = null
    }
}
