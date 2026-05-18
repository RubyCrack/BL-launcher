package com.ruben.launcherruby.utils

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.ruben.launcherruby.R

object AlertUtils {

    fun show(context: Context?, message: String, iconRes: Int = android.R.drawable.ic_dialog_info) {
        if (context == null) return
        if (context is Activity && context.isFinishing) return

        Handler(Looper.getMainLooper()).post {
            try {
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
                    val inflater = LayoutInflater.from(context)
                    val layout = inflater.inflate(R.layout.layout_custom_toast, null)

                    layout.findViewById<TextView>(R.id.toastText).text = message
                    layout.findViewById<ImageView>(R.id.toastIcon).setImageResource(iconRes)

                    val toast = Toast(context.applicationContext)
                    toast.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 100)
                    toast.duration = Toast.LENGTH_SHORT
                    @Suppress("DEPRECATION")
                    toast.view = layout
                    toast.show()
                } else {
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
}