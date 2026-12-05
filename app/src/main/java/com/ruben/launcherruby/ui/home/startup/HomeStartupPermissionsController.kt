package com.ruben.launcherruby.ui.home.startup

import android.Manifest
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

internal enum class StartupPermissionResult {
    GRANTED,
    DENIED,
    SKIPPED
}

internal class StartupPermissionFollowUpGate {
    private var audioPermissionPromptAllowed = false

    fun restoreFollowUpAllowed(allowed: Boolean) {
        audioPermissionPromptAllowed = allowed
    }

    fun onPermissionResult(result: StartupPermissionResult) {
        audioPermissionPromptAllowed = HomeStartupPermissionsController.allowsFollowUpPrompt(result)
    }

    fun canRequestAudioPermission(): Boolean = audioPermissionPromptAllowed
}

internal class HomeStartupPermissionsController(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val onRuntimePermissionsHandled: (StartupPermissionResult) -> Unit,
    private val onPromptStateChanged: () -> Unit = {}
) {

    // FIX-AUDIT-4: diálogo de arranque rastreado para cerrarlo en onDestroy (WindowLeaked).
    private var activeDialog: AlertDialog? = null
    private var awaitingRuntimeResult = false
    val isPending: Boolean get() = activeDialog != null || awaitingRuntimeResult

    /** Cierra el diálogo de permisos si está abierto. Llamar desde HomeActivity.onDestroy. */
    fun dismissDialogs() {
        awaitingRuntimeResult = false
        activeDialog?.dismiss()
        activeDialog = null
    }

    fun requestIfNeeded(): Boolean {
        if (isPending) return true
        if (prefs.getBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, false)) return false

        val missingPermissions = missingRuntimePermissions()
        if (missingPermissions.isEmpty()) {
            prefs.edit {
                putBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, true)
                putBoolean(KEY_STARTUP_FOLLOW_UP_ALLOWED, true)
                putBoolean(KEY_STARTUP_NOTIF_FOLLOW_UP_ALLOWED, true)
            }
            return false
        }

        val dialog = LauncherDialogBuilder(activity)
            .setTitle("Permisos iniciales")
            .setMessage(
                "BL-LAUNCHER necesita ubicación para mapa y velocidad, " +
                    "micrófono para el visualizador reactivo y almacenamiento en Android antiguo para logs."
            )
            .setPositiveButton("CONTINUAR") { _, _ ->
                // Persist prompted only after onRequestPermissionsResult so STR/LMK kills mid-dialog
                // do not swallow onboarding permanently.
                awaitingRuntimeResult = true
                onPromptStateChanged()
                activity.requestPermissions(missingPermissions.toTypedArray(), REQ_STARTUP_PERMISSIONS)
            }
            .setNegativeButton("AHORA NO") { _, _ ->
                prefs.edit {
                    putBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, true)
                    putBoolean(KEY_STARTUP_FOLLOW_UP_ALLOWED, false)
                    putBoolean(KEY_STARTUP_NOTIF_FOLLOW_UP_ALLOWED, false)
                }
                onRuntimePermissionsHandled(StartupPermissionResult.SKIPPED)
            }
            .setOnCancelListener {
                prefs.edit {
                    putBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, true)
                    putBoolean(KEY_STARTUP_FOLLOW_UP_ALLOWED, false)
                    putBoolean(KEY_STARTUP_NOTIF_FOLLOW_UP_ALLOWED, false)
                }
                onRuntimePermissionsHandled(StartupPermissionResult.SKIPPED)
            }
            .create()
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
            onPromptStateChanged()
        }
        activeDialog = dialog
        dialog.show()
        onPromptStateChanged()
        return true
    }

    fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray): Boolean {
        if (requestCode != REQ_STARTUP_PERMISSIONS) return false
        awaitingRuntimeResult = false
        if (grantResults.isEmpty()) {
            onRuntimePermissionsHandled(StartupPermissionResult.SKIPPED)
            onPromptStateChanged()
            return true
        }
        val result = fromGrantResults(grantResults)
        prefs.edit {
            putBoolean(KEY_STARTUP_PERMISSIONS_PROMPTED, true)
            putBoolean(KEY_STARTUP_FOLLOW_UP_ALLOWED, allowsFollowUpPrompt(result))
            putBoolean(KEY_STARTUP_NOTIF_FOLLOW_UP_ALLOWED, true)
        }
        onRuntimePermissionsHandled(result)
        onPromptStateChanged()
        return true
    }

    fun canContinueWithFollowUpPrompts(): Boolean =
        prefs.getBoolean(KEY_STARTUP_FOLLOW_UP_ALLOWED, missingRuntimePermissions().isEmpty())

    fun canPromptNotificationListener(): Boolean =
        prefs.getBoolean(KEY_STARTUP_NOTIF_FOLLOW_UP_ALLOWED, canContinueWithFollowUpPrompts())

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
        private const val KEY_STARTUP_FOLLOW_UP_ALLOWED = "startup_follow_up_allowed_v1"
        private const val KEY_STARTUP_NOTIF_FOLLOW_UP_ALLOWED = "startup_notif_follow_up_allowed_v1"

        fun fromGrantResults(grantResults: IntArray): StartupPermissionResult =
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                StartupPermissionResult.GRANTED
            } else {
                StartupPermissionResult.DENIED
            }

        fun allowsFollowUpPrompt(result: StartupPermissionResult): Boolean =
            result == StartupPermissionResult.GRANTED
    }
}
