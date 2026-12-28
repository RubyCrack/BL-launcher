package com.ruben.launcherruby.ui.settings

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabGeneralPermisosBinding
import com.ruben.launcherruby.core.notifications.NotificationReceiver

class SettingsPermissionsController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager
) {
    private val requestHistory = activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val controlStyler = SettingsControlStyler(activity, profilePrefs)

    fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray): Boolean {
        if (requestCode !in REQ_LOCATION..REQ_ALL) return false
        if (permissions.isNotEmpty() && permissions.size == results.size) {
            requestHistory.edit {
                permissions.forEachIndexed { index, permission ->
                    putBoolean("permission_denied_$permission", results[index] != PackageManager.PERMISSION_GRANTED)
                }
            }
        }
        return true
    }

    private fun requiresAndroidSettings(permissions: List<String>): Boolean = permissions.any {
        !isGranted(it) && requestHistory.getBoolean("permission_denied_$it", false) &&
            !activity.shouldShowRequestPermissionRationale(it)
    }

    private fun requestRuntimePermissions(permissions: List<String>, requestCode: Int) {
        val missing = permissions.filterNot(::isGranted)
        when {
            requiresAndroidSettings(missing) -> openNativeSettings()
            missing.isNotEmpty() -> activity.requestPermissions(missing.toTypedArray(), requestCode)
            else -> openNativeSettings()
        }
    }

    fun bind(binding: TabGeneralPermisosBinding) {
        val defaultHome = activity.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName == activity.packageName
        applyStatus(
            binding.estadoDefaultLauncher,
            defaultHome,
            if (defaultHome) R.string.settings_default_launcher_active else R.string.settings_default_launcher_inactive
        )
        val openHomeSettings = View.OnClickListener { openDefaultLauncherSettings() }
        binding.rowDefaultLauncher.setOnClickListener(openHomeSettings)
        binding.btnDefaultLauncher.setOnClickListener(openHomeSettings)

        configureSpecialPermissionRow(
            binding.rowUsageAccess,
            binding.estadoUsageAccess,
            binding.btnUsageAccess,
            ::hasUsageAccess,
            ::openUsageAccessSettings
        )
        configureRuntimePermissionRow(
            binding.rowUbicacion,
            binding.estadoUbicacion,
            binding.btnUbicacion,
            locationPermissions(),
            REQ_LOCATION
        )
        configureRuntimePermissionRow(
            binding.rowAudio,
            binding.estadoAudio,
            binding.btnAudio,
            listOf(Manifest.permission.RECORD_AUDIO),
            REQ_AUDIO
        )
        configureSpecialPermissionRow(
            binding.rowNotificaciones,
            binding.estadoNotificaciones,
            binding.btnNotificaciones,
            ::hasNotificationListenerPermission,
            ::openNotificationListenerSettings
        )
        configureRuntimePermissionRow(
            binding.rowImagenes,
            binding.estadoImagenes,
            binding.btnImagenes,
            imagePermissions(),
            REQ_IMAGES
        )
        configureRuntimePermissionRow(
            binding.rowBluetooth,
            binding.estadoBluetooth,
            binding.btnBluetooth,
            bluetoothPermissions(),
            REQ_BLUETOOTH
        )
        configureSpecialPermissionRow(
            binding.rowBattery,
            binding.estadoBattery,
            binding.btnBattery,
            ::isIgnoringBatteryOptimizations,
            ::openBatteryOptimizationSettings
        )
        configureSpecialPermissionRow(
            binding.rowOverlay,
            binding.estadoOverlay,
            binding.btnOverlay,
            ::hasOverlayPermission,
            ::openOverlaySettings
        )

        binding.btnGrantAllPermissions.setOnClickListener {
            requestMissingPermissions()
        }
        binding.btnOpenNativeSettings.setOnClickListener {
            openNativeSettings()
        }
    }

    private fun configureRuntimePermissionRow(
        row: View,
        status: TextView,
        button: TextView,
        permissions: List<String>,
        requestCode: Int
    ) {
        val granted = permissions.isEmpty() || permissions.all { isGranted(it) }
        val needsAndroid = requiresAndroidSettings(permissions)
        applyPermissionStatus(status, granted, needsAndroid)
        button.visibility = if (granted) View.GONE else View.VISIBLE
        button.setText(if (needsAndroid) R.string.settings_permission_open_android else R.string.settings_permission_activate)

        val action = View.OnClickListener {
            requestRuntimePermissions(permissions, requestCode)
        }
        
        row.setOnClickListener(action)
        button.setOnClickListener(action)
    }

    private fun configureSpecialPermissionRow(
        row: View,
        status: TextView,
        button: TextView,
        isGranted: () -> Boolean,
        openSettings: () -> Unit
    ) {
        val granted = isGranted()
        applyPermissionStatus(status, granted)
        button.visibility = if (granted) View.GONE else View.VISIBLE
        button.setText(R.string.settings_permission_open)

        val action = View.OnClickListener { openSettings() }
        row.setOnClickListener(action)
        button.setOnClickListener(action)
    }

    private fun applyPermissionStatus(status: TextView, granted: Boolean, needsAndroid: Boolean = false) {
        val label = when {
            granted -> R.string.settings_permission_granted
            needsAndroid -> R.string.settings_permission_android
            else -> R.string.settings_permission_pending
        }
        applyStatus(status, granted, label)
    }

    private fun applyStatus(status: TextView, active: Boolean, label: Int) {
        val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        status.tag = if (active) SETTINGS_PERMISSION_GRANTED_TAG else SETTINGS_PERMISSION_PENDING_TAG
        status.setText(label)
        val color = SettingsPalettePolicy.permissionStatusColor(themeName, active)
        status.setTextColor(color)
        controlStyler.applyPermissionStatusBackground(status, themeName, color)
        status.contentDescription = activity.getString(label)
    }

    private fun openDefaultLauncherSettings() {
        launchSettingsRoutes(
            listOf(
                Intent(Settings.ACTION_HOME_SETTINGS),
                Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
        )
    }

    private fun locationPermissions(): List<String> =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun requestMissingPermissions() {
        val missing = (locationPermissions() +
            Manifest.permission.RECORD_AUDIO +
            bluetoothPermissions() +
            imagePermissions())
            .filterNot(::isGranted)
        if (missing.isEmpty()) {
            AlertUtils.show(activity, "Permisos básicos ya concedidos")
            return
        }
        val promptable = missing.filterNot { requiresAndroidSettings(listOf(it)) }
        if (promptable.isNotEmpty()) {
            activity.requestPermissions(promptable.toTypedArray(), REQ_ALL)
        } else {
            openNativeSettings()
        }
    }

    private fun imagePermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            buildList {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }

    private fun bluetoothPermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyList()
        }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationListenerPermission(): Boolean =
        NotificationReceiver.isAccessGranted(activity)

    private fun openNotificationListenerSettings() {
        openPermissionSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun hasUsageAccess(): Boolean {
        val appOps = activity.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), activity.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), activity.packageName
                )
            }
        }.getOrDefault(AppOpsManager.MODE_ERRORED)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun openUsageAccessSettings() {
        val usageAccess = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${activity.packageName}")
        }
        val systemSettings = Intent(Settings.ACTION_SETTINGS)
        val route = SettingsUsageAccessRoutePolicy.select(
            usageAccessAvailable = canOpen(usageAccess),
            appDetailsAvailable = canOpen(appDetails)
        )
        val candidates = when (route) {
            SettingsUsageAccessRoute.USAGE_ACCESS -> SettingsUsageAccessRoute.entries
            SettingsUsageAccessRoute.APP_DETAILS -> listOf(
                SettingsUsageAccessRoute.APP_DETAILS,
                SettingsUsageAccessRoute.SYSTEM_SETTINGS
            )
            SettingsUsageAccessRoute.SYSTEM_SETTINGS -> listOf(SettingsUsageAccessRoute.SYSTEM_SETTINGS)
        }
        val launched = SettingsUsageAccessRoutePolicy.launch(candidates) { candidate ->
            activity.startActivity(
                when (candidate) {
                    SettingsUsageAccessRoute.USAGE_ACCESS -> usageAccess
                    SettingsUsageAccessRoute.APP_DETAILS -> appDetails
                    SettingsUsageAccessRoute.SYSTEM_SETTINGS -> systemSettings
                }
            )
        }
        if (launched == null) {
            AlertUtils.show(activity, activity.getString(R.string.settings_permission_screen_unavailable))
        }
    }

    private fun canOpen(intent: Intent): Boolean =
        activity.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null

    private fun isIgnoringBatteryOptimizations(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val powerManager = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching {
            powerManager.isIgnoringBatteryOptimizations(activity.packageName)
        }.getOrDefault(false)
    }

    private fun openBatteryOptimizationSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            openPermissionSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } else {
            openNativeSettings()
        }
    }

    private fun hasOverlayPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(activity)
        } else {
            true // En versiones antiguas no se requería explícitamente de esta forma
        }
    }

    private fun openOverlaySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${activity.packageName}")
            )
            openPermissionSettings(intent)
        }
    }

    private fun openNativeSettings() {
        openPermissionSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${activity.packageName}")
        })
    }

    private fun openPermissionSettings(primary: Intent) {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
        launchSettingsRoutes(listOf(primary, details, Intent(Settings.ACTION_SETTINGS)).distinctBy { it.action })
    }

    private fun launchSettingsRoutes(routes: List<Intent>) {
        if (SettingsUsageAccessRoutePolicy.launch(routes, activity::startActivity) == null) {
            AlertUtils.show(activity, activity.getString(R.string.settings_permission_screen_unavailable))
        }
    }

    private companion object {
        private const val REQ_LOCATION = 2001
        private const val REQ_AUDIO = 2002
        private const val REQ_IMAGES = 2003
        private const val REQ_BLUETOOTH = 2004
        private const val REQ_ALL = 2005
    }
}
