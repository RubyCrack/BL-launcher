package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import com.ruben.launcherruby.R
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.common.AlertUtils
import java.lang.ref.WeakReference

internal class SettingsOperationalNoticesController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val resolver: SettingsOperationalNoticeResolver = SettingsOperationalNoticeResolver()
) {
    private val dismissedIds = mutableSetOf<SettingsOperationalNotice.Id>()
    private var activeDialog: AlertDialog? = null
    private var boundButtonRef: WeakReference<TextView>? = null

    fun bind(button: TextView, diagnostics: LauncherDiagnostics.Snapshot) {
        boundButtonRef = WeakReference(button)
        updateButtonState(button, resolve(diagnostics))
        button.setOnClickListener { showList(diagnostics) }
    }

    private fun updateButtonState(button: TextView, notices: List<SettingsOperationalNotice>) {
        button.alpha = if (notices.isEmpty()) 0.55f else 1f
        button.text = if (notices.isEmpty()) {
            activity.getString(R.string.settings_advanced_status_no_alerts)
        } else {
            activity.getString(R.string.settings_advanced_status_show_alerts)
        }
    }

    fun dismissDialogs() {
        boundButtonRef = null
        try {
            activeDialog?.dismiss()
        } finally {
            activeDialog = null
        }
    }

    private fun showList(diagnostics: LauncherDiagnostics.Snapshot) {
        val notices = resolve(diagnostics)
        if (notices.isEmpty()) {
            showTrackedDialog(
                LauncherDialogBuilder(activity)
                    .setTitle("Avisos y estado")
                    .setMessage("Sin avisos activos")
                    .setPositiveButton("CERRAR", null)
            )
            return
        }

        showTrackedDialog(
            LauncherDialogBuilder(activity)
                .setTitle("Avisos y estado")
                .setItems(notices.map { "${it.title}\n${it.summary}" }.toTypedArray()) { _, index ->
                    showDetail(notices[index], diagnostics)
                }
                .setNegativeButton("CERRAR", null)
        )
    }

    private fun showDetail(
        notice: SettingsOperationalNotice,
        diagnostics: LauncherDiagnostics.Snapshot
    ) {
        val actionIntent = actionIntent(notice.action)
        val builder = LauncherDialogBuilder(activity)
            .setTitle(notice.title)
            .setMessage(notice.summary)
            .setNeutralButton("POR QUÉ") { _, _ -> showHelp(notice) }

        if (notice.dismissible) {
            builder.setNegativeButton("OCULTAR SESIÓN") { _, _ ->
                dismissedIds += notice.id
                boundButtonRef?.get()?.let { updateButtonState(it, resolve(diagnostics)) }
                showList(diagnostics)
            }
        } else {
            builder.setNegativeButton("CERRAR", null)
        }
        if (actionIntent != null) {
            builder.setPositiveButton(actionLabel(notice.action)) { _, _ -> openAction(actionIntent) }
        }
        showTrackedDialog(builder)
    }

    private fun showHelp(notice: SettingsOperationalNotice) {
        showTrackedDialog(
            LauncherDialogBuilder(activity)
                .setTitle(notice.title)
                .setMessage(notice.help)
                .setPositiveButton("ENTENDIDO", null)
        )
    }

    private fun openAction(intent: Intent) {
        val routes = if (intent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
            listOf(intent, Intent(Settings.ACTION_SETTINGS))
        } else listOf(intent)
        val available = routes.filter { it.resolveActivity(activity.packageManager) != null }
        if (SettingsUsageAccessRoutePolicy.launch(available, activity::startActivity) == null) {
            AlertUtils.show(activity, "Esta acción no está disponible en la radio")
        }
    }

    private fun actionIntent(action: SettingsOperationalNotice.Action?): Intent? = when (action) {
        SettingsOperationalNotice.Action.OPEN_CONNECTIVITY_SETTINGS -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
        SettingsOperationalNotice.Action.OPEN_APP_PERMISSIONS ->
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
        SettingsOperationalNotice.Action.OPEN_NOTIFICATION_LISTENER_SETTINGS ->
            Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
        SettingsOperationalNotice.Action.OPEN_TORQUE ->
            activity.packageManager.getLaunchIntentForPackage(TORQUE_PACKAGE)
        SettingsOperationalNotice.Action.OPEN_MAP -> mapIntent()
        null -> null
    }?.takeIf { action == SettingsOperationalNotice.Action.OPEN_APP_PERMISSIONS || it.resolveActivity(activity.packageManager) != null }

    private fun mapIntent(): Intent {
        val uri = Uri.parse("geo:${Prefs.Default.LAT_DEFAULT},${Prefs.Default.LON_DEFAULT}?z=15")
        val preferred = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
        }
        return if (preferred.resolveActivity(activity.packageManager) != null) {
            preferred
        } else {
            Intent(Intent.ACTION_VIEW, uri)
        }
    }

    private fun actionLabel(action: SettingsOperationalNotice.Action?): String = when (action) {
        SettingsOperationalNotice.Action.OPEN_CONNECTIVITY_SETTINGS -> "CONEXIÓN"
        SettingsOperationalNotice.Action.OPEN_APP_PERMISSIONS -> "PERMISOS"
        SettingsOperationalNotice.Action.OPEN_NOTIFICATION_LISTENER_SETTINGS -> "NOTIFICACIONES"
        SettingsOperationalNotice.Action.OPEN_TORQUE -> "ABRIR TORQUE"
        SettingsOperationalNotice.Action.OPEN_MAP -> "PROBAR MAPA"
        null -> ""
    }

    private fun resolve(diagnostics: LauncherDiagnostics.Snapshot): List<SettingsOperationalNotice> =
        resolver.resolve(
            SettingsOperationalNoticeInput(
                map = diagnostics.maps,
                torqueLaunchable = diagnostics.torqueLaunchable,
                obdEnabled = profilePrefs.getBoolean(Prefs.Key.OBD_ENABLED, Prefs.Default.OBD_ENABLED),
                telemetrySource = profilePrefs.getString(
                    Prefs.Key.TELEMETRY_SOURCE,
                    Prefs.Default.TELEMETRY_SOURCE
                ).lowercase(),
                locationPermissionGranted = diagnostics.permissionStates
                    .firstOrNull { it.first == LOCATION_PERMISSION_KEY }
                    ?.second ?: true,
                notificationListenerEnabled = diagnostics.notificationListenerEnabled,
                telemetryStatus = diagnostics.health.telemetryStatus,
                appStates = diagnostics.appStates,
                dismissedIds = dismissedIds
            )
        )

    private fun showTrackedDialog(builder: AlertDialog.Builder) {
        if (activity.isFinishing || activity.isDestroyed) return
        activeDialog?.dismiss()
        val dialog = builder.create()
        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }
        dialog.show()
    }

    private companion object {
        private const val LOCATION_PERMISSION_KEY = "location"
        private const val TORQUE_PACKAGE = "org.prowl.torque"
    }
}
