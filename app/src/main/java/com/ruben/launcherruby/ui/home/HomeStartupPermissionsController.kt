package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.Manifest
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit

class HomeStartupPermissionsController(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val onRuntimePermissionsHandled: () -> Unit
) {

    fun requestIfNeeded(): Boolean {
        if (prefs.getBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, false)) return false

        val missingPermissions = missingRuntimePermissions()
        if (missingPermissions.isEmpty()) {
            prefs.edit { putBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, true) }
            return false
        }

        AlertDialog.Builder(activity)
            .setTitle("Permisos iniciales")
            .setMessage(
                "BL-LAUNCHER necesita ubicación para mapa y velocidad, " +
                    "micrófono para el visualizador reactivo y almacenamiento en Android antiguo para logs."
            )
            .setPositiveButton("CONTINUAR") { _, _ ->
                prefs.edit { putBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, true) }
                activity.requestPermissions(missingPermissions.toTypedArray(), REQ_STARTUP_PERMISSIONS)
            }
            .setNegativeButton("AHORA NO") { _, _ ->
                prefs.edit { putBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, true) }
                onRuntimePermissionsHandled()
            }
            .setOnCancelListener {
                prefs.edit { putBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, true) }
                onRuntimePermissionsHandled()
            }
            .show()
        return true
    }

    fun onRequestPermissionsResult(requestCode: Int): Boolean {
        if (requestCode != REQ_STARTUP_PERMISSIONS) return false
        onRuntimePermissionsHandled()
        return true
    }

    private fun missingRuntimePermissions(): List<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }.filter {
        ContextCompat.checkSelfPermission(activity, it) != PackageManager.PERMISSION_GRANTED
    }

    companion object {
        private const val REQ_STARTUP_PERMISSIONS = 1010
        private const val KEY_STARTUP_PERMISSIONS_PROMPTED = "startup_permissions_prompted_v1"
    }
}
