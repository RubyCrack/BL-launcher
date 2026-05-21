package com.ruben.launcherruby.utils

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.ruben.launcherruby.R
import java.lang.ref.WeakReference

object AlertUtils {

    // FIX v2.1 — Handler singleton: evita alocar un nuevo Handler en cada llamada a show().
    // Handler(Looper.getMainLooper()) es barato pero no gratuito en Android 9;
    // con este patrón la instancia se crea una sola vez junto al objeto.
    private val mainHandler = Handler(Looper.getMainLooper())

    // FIX #16: WeakReference para no retener el context en el Handler
    fun show(context: Context?, message: String, iconRes: Int = android.R.drawable.ic_dialog_info) {
        if (context == null) return

        val weakCtx = WeakReference(context)

        mainHandler.post {
            val ctx = weakCtx.get() ?: return@post

            // Checkeo en el momento exacto de ejecución
            if (ctx is Activity && (ctx.isFinishing || ctx.isDestroyed)) return@post

            try {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    val layout = LayoutInflater.from(ctx)
                        .inflate(R.layout.layout_custom_toast, null)

                    layout.findViewById<TextView>(R.id.toastText).text = message
                    layout.findViewById<ImageView>(R.id.toastIcon).setImageResource(iconRes)

                    val toast = Toast(ctx.applicationContext)
                    toast.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 100)
                    toast.duration = Toast.LENGTH_SHORT
                    @Suppress("DEPRECATION") toast.view = layout
                    toast.show()
                } else {
                    Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
}