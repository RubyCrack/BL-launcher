package com.ruben.launcherruby.ui.home.startup.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        showOverlay()
        startCountdown()
    }

    private fun showOverlay() {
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

        overlayView = LayoutInflater.from(this).inflate(R.layout.layout_auto_resume_overlay, null)
        
        overlayView?.let { view ->
            val btnAction = view.findViewById<ImageView>(R.id.btnAction)
            
            btnAction.setOnClickListener {
                if (!isManualMode) {
                    switchToManualMode()
                } else {
                    returnToHome()
                }
            }

            windowManager.addView(view, layoutParams)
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
                tvMessage?.text = "Volviendo al inicio en ${seconds}s"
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
            tvMessage.text = "Volver al Launcher"
            btnAction.setImageResource(android.R.drawable.ic_menu_revert) // using standard icon as fallback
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
        countDownTimer?.cancel()
        overlayView?.let {
            if (it.isAttachedToWindow) {
                windowManager.removeView(it)
            }
        }
        overlayView = null
    }
}
