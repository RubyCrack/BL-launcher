package com.ruben.launcherruby.ui.common

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

object AlertUtils {

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Muestra un aviso nativo seguro desde cualquier hilo o contexto.
     */
    fun show(context: Context?, message: String, iconRes: Int = 0) {
        if (context == null) return

        val appCtx = context.applicationContext

        mainHandler.post {
            if (context is Activity && (context.isFinishing || context.isDestroyed)) return@post

            try {
                Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                // Silencioso
            }
        }
    }
}
