package com.ruben.launcherruby.ui.common

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

object AlertUtils {

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Shows an in-app HUD when a screen is visible, otherwise keeps the native safe fallback. */
    fun show(
        context: Context?,
        message: String,
        iconRes: Int = 0,
        priority: InAppAlertPriority = InAppAlertPriority.INFO
    ) {
        if (context == null) return

        val appCtx = context.applicationContext

        mainHandler.post {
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
