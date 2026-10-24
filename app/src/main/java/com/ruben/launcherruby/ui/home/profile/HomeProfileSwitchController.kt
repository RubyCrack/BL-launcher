package com.ruben.launcherruby.ui.home.profile

import android.app.Activity
import android.graphics.Bitmap
import android.view.View
import android.widget.ImageView
import android.widget.Toast
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.BootSessionPolicy
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.ui.common.image.ImageDecode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Controller for the quick profile switch button located in the docks.
 * Handles loading active user avatar and 1-touch profile toggling between Perfil 1 and Rubén.
 */
internal class HomeProfileSwitchController(
    private val activity: Activity,
    private val profilePrefs: ProfilePrefsManager,
    private val scope: CoroutineScope
) {
    private var switchInProgress = false
    private var avatarJob: Job? = null
    private val drivingActionGuard = DrivingActionGuard(activity)

    fun bind(button: ImageView, tapTarget: View = button) {
        renderAvatar(button)
        tapTarget.setOnClickListener {
            toggleProfile()
        }
    }

    fun renderAvatar(button: ImageView) {
        avatarJob?.cancel()
        avatarJob = null
        val currentProfile = profilePrefs.activeProfile
        val papaPhoto = profilePrefs.getNullableString(Prefs.Key.FOTO_PAPA)
        val rubenPhoto = profilePrefs.getNullableString(Prefs.Key.FOTO_RUBEN)
        val photoPath = HomeProfileSwitchPolicy.photoPathForProfile(currentProfile, papaPhoto, rubenPhoto)

        if (photoPath.isNullOrBlank()) {
            setFallbackIcon(button)
            return
        }

        val targetPx = ImageDecode.anchoObjetivo(button, fallbackDp = 56)
        avatarJob = scope.launch(DispatcherProvider.main) {
            var decoded: Bitmap? = null
            try {
                withContext(DispatcherProvider.artwork) {
                    decoded = ImageDecode.decodeForDisplay(photoPath, targetPx)
                }
                if (activity.isFinishing || activity.isDestroyed) return@launch
                val bitmap = decoded
                if (bitmap != null) {
                    button.setPadding(0, 0, 0, 0)
                    button.scaleType = ImageView.ScaleType.CENTER_CROP
                    button.imageTintList = null
                    button.setImageBitmap(bitmap)
                    decoded = null
                } else {
                    setFallbackIcon(button)
                }
            } finally {
                decoded?.recycle()
            }
        }
    }

    private fun setFallbackIcon(button: ImageView) {
        val pad = (button.resources.displayMetrics.density * 14).toInt()
        button.setPadding(pad, pad, pad, pad)
        button.scaleType = ImageView.ScaleType.CENTER_INSIDE
        button.setImageResource(R.drawable.ic_sidebar_user)
    }

    fun toggleProfile() {
        drivingActionGuard.runWhenStationary("cambiar de perfil") {
            switchProfile()
        }
    }

    fun close() {
        avatarJob?.cancel()
        avatarJob = null
        drivingActionGuard.close()
    }

    private fun switchProfile() {
        if (switchInProgress) return
        switchInProgress = true
        scope.launch(DispatcherProvider.main) {
            try {
                val currentProfile = profilePrefs.activeProfile
                val nextProfile = HomeProfileSwitchPolicy.nextProfile(currentProfile)

                val papaName = profilePrefs.getNullableString(Prefs.Key.NOMBRE_PAPA)
                val rubenName = profilePrefs.getNullableString(Prefs.Key.NOMBRE_RUBEN)
                val defaultPapaName = activity.getString(R.string.nombre_papa_default)
                val defaultRubenName = activity.getString(R.string.nombre_ruben_default)
                val name = HomeProfileSwitchPolicy.profileName(
                    nextProfile,
                    papaName,
                    rubenName,
                    defaultPapaName,
                    defaultRubenName
                )

                val saved = withContext(DispatcherProvider.storage) {
                    profilePrefs.setActiveProfileAndSession(nextProfile, BootSessionPolicy.leerBootIdActual())
                }
                if (activity.isFinishing || activity.isDestroyed) return@launch
                if (!saved) {
                    AlertUtils.show(activity, activity.getString(R.string.error_guardar_perfil))
                    return@launch
                }

                AlertUtils.show(
                    activity,
                    activity.getString(R.string.perfil_cambiado, name)
                )

                activity.recreate()
            } finally {
                switchInProgress = false
            }
        }
    }
}
