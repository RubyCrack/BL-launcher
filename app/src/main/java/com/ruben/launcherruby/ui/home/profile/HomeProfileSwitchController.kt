package com.ruben.launcherruby.ui.home.profile

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.view.View
import android.widget.ImageView
import java.lang.ref.WeakReference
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
    private val scope: CoroutineScope,
    private val onProfileSwitched: () -> Unit = { activity.recreate() }
) {
    private var switchInProgress = false
    private var closed = false
    private var switchJob: Job? = null
    private var avatarJob: Job? = null
    private var currentButtonRef: WeakReference<ImageView>? = null
    private var fallbackScaleType = ImageView.ScaleType.CENTER_INSIDE
    private var defaultImageTintList: ColorStateList? = null
    private val drivingActionGuard = DrivingActionGuard(activity)

    fun bind(button: ImageView, tapTarget: View = button, fillFallbackBounds: Boolean = false) {
        fallbackScaleType = if (fillFallbackBounds) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_INSIDE
        renderAvatar(button)
        tapTarget.setOnClickListener {
            toggleProfile()
        }
    }

    fun renderAvatar(button: ImageView) {
        if (closed) return
        avatarJob?.cancel()
        avatarJob = null
        currentButtonRef = WeakReference(button)
        ensureDefaultTintSaved(button)
        val wasAttached = button.isAttachedToWindow
        val photoPath = activePhotoPath()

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
                if (currentButtonRef?.get() !== button) return@launch
                if (wasAttached && !button.isAttachedToWindow) return@launch
                if (photoPath != activePhotoPath()) {
                    renderAvatar(button)
                    return@launch
                }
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

    private fun activePhotoPath() = HomeProfileSwitchPolicy.photoPathForProfile(
        profilePrefs.activeProfile,
        profilePrefs.getNullableString(Prefs.Key.FOTO_PAPA),
        profilePrefs.getNullableString(Prefs.Key.FOTO_RUBEN)
    )

    private fun ensureDefaultTintSaved(button: ImageView) {
        if (button.imageTintList != null) {
            defaultImageTintList = button.imageTintList
        }
    }

    private fun setFallbackIcon(button: ImageView) {
        ensureDefaultTintSaved(button)
        val pad = (button.resources.displayMetrics.density * 14).toInt()
        button.setPadding(pad, pad, pad, pad)
        button.scaleType = fallbackScaleType
        button.imageTintList = defaultImageTintList
        button.setImageResource(R.drawable.ic_sidebar_user)
    }

    fun toggleProfile() {
        drivingActionGuard.runWhenStationary {
            switchProfile()
        }
    }

    fun close() {
        closed = true
        switchJob?.cancel()
        switchJob = null
        avatarJob?.cancel()
        avatarJob = null
        currentButtonRef = null
        defaultImageTintList = null
        drivingActionGuard.close()
    }

    private fun switchProfile() {
        if (closed || switchInProgress) return
        switchInProgress = true
        switchJob = scope.launch(DispatcherProvider.main) {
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
                if (closed || activity.isFinishing || activity.isDestroyed) return@launch
                if (!saved) {
                    AlertUtils.show(activity, activity.getString(R.string.error_guardar_perfil))
                    return@launch
                }

                AlertUtils.show(
                    activity.applicationContext,
                    activity.getString(R.string.perfil_cambiado, name)
                )

                onProfileSwitched()
            } finally {
                switchJob = null
                switchInProgress = false
            }
        }
    }
}
