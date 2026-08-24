package com.ruben.launcherruby.ui.common

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.ruben.launcherruby.R

object AlertUtils {

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Muestra un aviso con estilo dark glassmorphism acorde a la estética del Launcher.
     * Seguro para llamar desde cualquier hilo o contexto.
     */
    fun show(context: Context?, message: String, iconRes: Int = 0) {
        if (context == null) return

        val appCtx = context.applicationContext

        mainHandler.post {
            if (context is Activity && (context.isFinishing || context.isDestroyed)) return@post

            try {
                val inflater = LayoutInflater.from(context)
                val layout = inflater.inflate(R.layout.layout_custom_toast, null)
                val txtMessage = layout.findViewById<TextView>(R.id.txtToastMessage)
                val imgIcon = layout.findViewById<ImageView>(R.id.imgToastIcon)

                txtMessage.text = message
                if (iconRes != 0) {
                    imgIcon.setImageResource(iconRes)
                    imgIcon.visibility = View.VISIBLE
                } else {
                    imgIcon.visibility = View.GONE
                }

                @Suppress("DEPRECATION")
                val toast = Toast(appCtx).apply {
                    duration = Toast.LENGTH_SHORT
                    view = layout
                    setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 100)
                }
                toast.show()
            } catch (_: Exception) {
                try {
                    Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                    // Silencioso
                }
            }
        }
    }
}