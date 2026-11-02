package com.ruben.launcherruby.ui.legal

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.widget.Button
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs

/** Activity-scoped dialog; no window is retained after its owner is destroyed. */
class LegalNoticeController(private val activity: AppCompatActivity) {
    private var dialog: AlertDialog? = null

    fun shouldShowOnFirstInstall(prefs: SharedPreferences): Boolean {
        if (prefs.getBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, false)) return false
        if (prefs.getBoolean(Prefs.Key.LEGAL_NOTICE_UPGRADE_SKIPPED_V1, false)) return false
        val installInfo = try {
            activity.packageManager.getPackageInfo(activity.packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        val shouldShow = LegalNoticePolicy.shouldShow(
            acknowledged = false,
            firstInstallTime = installInfo.firstInstallTime,
            lastUpdateTime = installInfo.lastUpdateTime
        )
        if (!shouldShow && installInfo.lastUpdateTime > installInfo.firstInstallTime) {
            prefs.edit().putBoolean(Prefs.Key.LEGAL_NOTICE_UPGRADE_SKIPPED_V1, true).apply()
        }
        return shouldShow
    }

    fun show(prefs: SharedPreferences? = null) {
        if (dialog != null || activity.isFinishing || activity.isDestroyed) return
        val content = LayoutInflater.from(activity).inflate(R.layout.dialog_legal_notice, null)
        content.findViewById<android.widget.TextView>(R.id.txtTitle).text = "Antes de empezar"
        content.findViewById<android.widget.TextView>(R.id.txtSubtitle).apply {
            text = "Seguridad vial y privacidad"
            visibility = android.view.View.VISIBLE
        }
        content.findViewById<android.widget.ImageView>(R.id.imgIcon).setImageResource(R.drawable.ic_legal_shield)
        val current = LauncherDialogBuilder(activity)
            .setView(content)
            .create()
        current.setCancelable(prefs == null)
        dialog = current
        current.setOnDismissListener { if (dialog === current) dialog = null }
        content.findViewById<Button>(R.id.legalNoticeAction).apply {
            text = if (prefs == null) "Cerrar" else "Entendido"
            setOnClickListener {
                prefs?.edit()?.putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)?.commit()
                current.dismiss()
            }
        }
        current.show()
        val metrics = activity.resources.displayMetrics
        current.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (metrics.widthPixels * 0.88f).toInt().coerceAtMost((720 * metrics.density).toInt()),
                (metrics.heightPixels * 0.88f).toInt().coerceAtMost((600 * metrics.density).toInt())
            )
        }
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }
}
