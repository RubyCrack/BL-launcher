package com.ruben.launcherruby.ui.legal

import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.view.LayoutInflater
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
        val current = AlertDialog.Builder(activity)
            .setView(content)
            .setPositiveButton(if (prefs == null) "CERRAR" else "ENTENDIDO") { _, _ ->
                prefs?.edit()?.putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)?.commit()
            }
            .create()
        current.setCancelable(prefs == null)
        dialog = current
        current.setOnDismissListener { if (dialog === current) dialog = null }
        current.show()
        val button = current.getButton(AlertDialog.BUTTON_POSITIVE)
        button.minHeight = (48 * activity.resources.displayMetrics.density).toInt()
        button.isAllCaps = true
        button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
        button.typeface = activity.resources.getFont(R.font.montserrat)
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }
}
