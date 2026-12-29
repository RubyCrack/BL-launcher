package com.ruben.launcherruby.ui.legal

import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.view.LayoutInflater
import android.widget.Button
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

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
        val shouldShow = shouldShow(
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
        content.findViewById<android.widget.TextView>(R.id.txtTitle).text =
            activity.getString(R.string.legal_notice_title)
        content.findViewById<android.widget.TextView>(R.id.txtSubtitle).apply {
            text = activity.getString(R.string.legal_notice_subtitle)
            visibility = android.view.View.VISIBLE
        }
        content.findViewById<android.widget.ImageView>(R.id.imgIcon).setImageResource(R.drawable.ic_legal_shield)
        val current = LauncherDialogBuilder(activity, transparentWindow = true) { shown ->
            val metrics = activity.resources.displayMetrics
            shown.window?.setLayout(
                (metrics.widthPixels * 0.88f).toInt().coerceAtMost((720 * metrics.density).toInt()),
                (metrics.heightPixels * 0.88f).toInt().coerceAtMost((600 * metrics.density).toInt())
            )
        }
            .setView(content)
            .create()
        current.setCancelable(prefs == null)
        dialog = current
        current.setOnDismissListener { if (dialog === current) dialog = null }
        content.findViewById<Button>(R.id.legalNoticeAction).apply {
            text = activity.getString(
                if (prefs == null) R.string.legal_notice_close else R.string.legal_notice_acknowledge
            )
            setOnClickListener {
                prefs?.edit()?.putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)?.apply()
                current.dismiss()
            }
        }
        try {
            current.show()
        } catch (_: android.view.WindowManager.BadTokenException) {
            if (dialog === current) dialog = null
        }
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    internal companion object {
        /** A pre-existing installation must not gain a startup dialog when this feature arrives. */
        internal fun shouldShow(
            acknowledged: Boolean,
            firstInstallTime: Long,
            lastUpdateTime: Long
        ): Boolean = !acknowledged && firstInstallTime > 0L && lastUpdateTime <= firstInstallTime
    }
}
