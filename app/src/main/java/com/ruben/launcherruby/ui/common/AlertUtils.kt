package com.ruben.launcherruby.ui.common

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.ruben.launcherruby.core.safety.DrivingActionSignals

object AlertUtils {

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Shows an in-app HUD when a screen is visible, otherwise keeps the native safe fallback. */
    fun show(
        context: Context?,
        message: String,
        iconRes: Int = 0,
        priority: InAppAlertPriority = InAppAlertPriority.INFO
    ) = show(context, message, iconRes, priority) { true }

    internal fun showWhenStationary(context: Context, message: String, isCurrent: () -> Boolean) =
        show(context, message, 0, InAppAlertPriority.INFO) {
            DrivingActionSignals.isStationary() && isCurrent()
        }

    private fun show(context: Context?, message: String, iconRes: Int,
                     priority: InAppAlertPriority, allowed: () -> Boolean) {
        if (context == null) return

        val appCtx = context.applicationContext

        mainHandler.post {
            if (!allowed()) return@post
            if (context is Activity && (context.isFinishing || context.isDestroyed)) return@post

            try {
                if (!InAppAlertManager.show(message, iconRes, priority)) {
                    Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                // Silencioso
            }
        }
    }
}
