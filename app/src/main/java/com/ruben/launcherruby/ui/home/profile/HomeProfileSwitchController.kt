package com.ruben.launcherruby.ui.home.profile

import android.app.Activity
import android.view.View
import android.widget.ImageView
import android.widget.Toast
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.ui.common.image.ImageDecode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Controller for the quick profile switch button located in the docks.
 * Handles loading active user avatar and 1-touch profile toggling between Perfil 1 and Rubén.
 */
internal class HomeProfileSwitchController(
    private val activity: Activity,
    private val profilePrefs: ProfilePrefsManager,
    private val sessionCoordinator: ProfileSessionCoordinator,
    private val scope: CoroutineScope
) {
    private var switchInProgress = false
    private val drivingActionGuard = DrivingActionGuard(activity)

    fun bind(button: ImageView, tapTarget: View = button) {
        renderAvatar(button)
        tapTarget.setOnClickListener {
            toggleProfile()
        }
    }

    fun renderAvatar(button: ImageView) {
        val currentProfile = profilePrefs.activeProfile
        val papaPhoto = profilePrefs.getNullableString(Prefs.Key.FOTO_PAPA)
        val rubenPhoto = profilePrefs.getNullableString(Prefs.Key.FOTO_RUBEN)
        val photoPath = HomeProfileSwitchPolicy.photoPathForProfile(currentProfile, papaPhoto, rubenPhoto)

        if (photoPath.isNullOrBlank()) {
            setFallbackIcon(button)
            return
        }

        val targetPx = ImageDecode.anchoObjetivo(button, fallbackDp = 56)
        scope.launch(DispatcherProvider.main) {
            val bitmap = withContext(DispatcherProvider.io) {
                ImageDecode.decodeForDisplay(photoPath, targetPx)
            }
            if (bitmap != null && !activity.isFinishing && !activity.isDestroyed) {
                button.setPadding(0, 0, 0, 0)
                button.scaleType = ImageView.ScaleType.CENTER_CROP
                button.imageTintList = null
                button.setImageBitmap(bitmap)
            } else {
                setFallbackIcon(button)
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

    fun close() = drivingActionGuard.close()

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

                val saved = withContext(DispatcherProvider.io) {
                    if (!profilePrefs.setActiveProfile(nextProfile)) return@withContext false
                    currentCoroutineContext().ensureActive()
                    sessionCoordinator.activate(nextProfile)
                    true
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
