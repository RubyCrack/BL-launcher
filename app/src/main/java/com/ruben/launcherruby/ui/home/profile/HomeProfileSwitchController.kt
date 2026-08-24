package com.ruben.launcherruby.ui.home.profile

import android.app.Activity
import android.content.Intent
import android.widget.ImageView
import android.widget.Toast
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.common.image.ImageDecode
import kotlinx.coroutines.CoroutineScope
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

    fun bind(button: ImageView) {
        renderAvatar(button)
        button.setOnClickListener {
            toggleProfile()
        }
    }

    fun renderAvatar(button: ImageView) {
        val currentProfile = profilePrefs.activeProfile
        val papaPhoto = profilePrefs.getNullableString(Prefs.Key.FOTO_PAPA)
        val rubenPhoto = profilePrefs.getNullableString(Prefs.Key.FOTO_RUBEN)
        val photoPath = HomeProfileSwitchPolicy.photoPathForProfile(currentProfile, papaPhoto, rubenPhoto)

        if (photoPath.isNullOrBlank()) {
            button.setImageResource(R.drawable.ic_sidebar_user)
            return
        }

        val targetPx = ImageDecode.anchoObjetivo(button, fallbackDp = 56)
        scope.launch(DispatcherProvider.main) {
            val bitmap = withContext(DispatcherProvider.io) {
                ImageDecode.decodeForDisplay(photoPath, targetPx)
            }
            if (bitmap != null && !activity.isFinishing && !activity.isDestroyed) {
                button.imageTintList = null
                button.setImageBitmap(bitmap)
            } else {
                button.setImageResource(R.drawable.ic_sidebar_user)
            }
        }
    }

    fun toggleProfile() {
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

        profilePrefs.setActiveProfile(nextProfile)
        sessionCoordinator.activate(nextProfile)

        Toast.makeText(
            activity,
            activity.getString(R.string.perfil_cambiado, name),
            Toast.LENGTH_SHORT
        ).show()

        val intent = Intent(activity, HomeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        activity.startActivity(intent)
        activity.finish()
    }
}
