package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import androidx.core.graphics.toColorInt
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.withResumed
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.activities.MainActivity
import com.ruben.launcherruby.databinding.TabUserProfileBinding
import com.ruben.launcherruby.core.startup.BootSessionPolicy
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.getSafeNullableString
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsUserController(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val profilePrefs: ProfilePrefsManager,
    private val loadImage: (String, ImageView) -> Unit,
    private val dp: (Int) -> Int,
    private val scope: CoroutineScope,
    private val lifecycleOwner: LifecycleOwner,
    private val drivingActionGuard: DrivingActionGuard,
    private val onOpenProfileAdmin: () -> Unit
) {

    private var switchJob: Job? = null
    private var pendingPhotoView: WeakReference<ImageView>? = null
    private var pendingPhotoListener: View.OnAttachStateChangeListener? = null
    private var boundRoot: WeakReference<View>? = null

    init {
        lifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                switchJob?.cancel()
                clearPendingPhotoLoad()
                boundRoot = null
            }
        })
    }

    fun bind(tabBinding: TabUserProfileBinding) {
        boundRoot = WeakReference(tabBinding.root)
        val currentProfile = profilePrefs.activeProfile
        val targetProfile = if (currentProfile == ProfilePrefsManager.PROFILE_PAPA) {
            ProfilePrefsManager.PROFILE_RUBEN
        } else {
            ProfilePrefsManager.PROFILE_PAPA
        }
        refreshTheme(tabBinding)

        tabBinding.txtUserProfileName.text = profileName(currentProfile).uppercase()
        tabBinding.txtUserProfileStatus.text = context.getString(R.string.user_active_profile)
        tabBinding.btnSwitchProfile.text = context.getString(
            R.string.user_switch_profile,
            profileName(targetProfile).uppercase()
        )
        loadProfilePhoto(currentProfile, tabBinding.imgUserPhoto)

        tabBinding.btnSwitchProfile.setOnClickListener {
            switchProfile(targetProfile)
        }
        tabBinding.btnChooseProfile.setOnClickListener {
            returnToProfileSelection()
        }
        tabBinding.btnManageProfiles.setOnClickListener {
            openProfileAdmin()
        }
    }

    fun refreshTheme() {
        val tabBinding = boundRoot?.get()?.let(TabUserProfileBinding::bind) ?: return
        refreshTheme(tabBinding)
    }

    private fun refreshTheme(tabBinding: TabUserProfileBinding) {
        val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val palette = SettingsPalettePolicy.forTheme(themeName)
        tabBinding.cardUserPhoto.strokeColor = palette?.cardStroke ?: DEFAULT_AVATAR_STROKE
        tabBinding.cardUserPhoto.setCardBackgroundColor(palette?.cardSurface ?: 0xFF202631.toInt())
        if (tabBinding.imgUserPhoto.getTag(R.id.settings_image_request) == null) {
            tabBinding.imgUserPhoto.imageTintList =
                ColorStateList.valueOf(palette?.textSecondary ?: Color.WHITE)
        }
    }

    private fun profileName(profileId: String): String =
        when (profileId) {
            ProfilePrefsManager.PROFILE_RUBEN -> {
                val defaultName = context.getString(R.string.nombre_ruben_default)
                prefs.getSafeString(Prefs.Key.NOMBRE_RUBEN, defaultName).ifBlank { defaultName }
            }
            else -> {
                val defaultName = context.getString(R.string.nombre_papa_default)
                prefs.getSafeString(Prefs.Key.NOMBRE_PAPA, defaultName).ifBlank { defaultName }
            }
        }

    private fun profilePhotoPath(profileId: String): String? =
        prefs.getSafeNullableString(
            if (profileId == ProfilePrefsManager.PROFILE_RUBEN) Prefs.Key.FOTO_RUBEN else Prefs.Key.FOTO_PAPA
        )

    private fun loadProfilePhoto(profileId: String, imageView: ImageView) {
        clearPendingPhotoLoad()
        applyFallbackIcon(imageView)
        val path = profilePhotoPath(profileId)
        if (path.isNullOrBlank()) return
        if (imageView.isAttachedToWindow) {
            loadImage(path, imageView)
        } else {
            // Defer decoding until attached so SettingsImageController does not discard it pre-attach.
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    if (pendingPhotoListener === this) {
                        pendingPhotoListener = null
                        pendingPhotoView = null
                    }
                    loadImage(path, imageView)
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            }
            pendingPhotoView = WeakReference(imageView)
            pendingPhotoListener = listener
            imageView.addOnAttachStateChangeListener(listener)
        }
    }

    private fun clearPendingPhotoLoad() {
        val listener = pendingPhotoListener ?: return
        pendingPhotoView?.get()?.removeOnAttachStateChangeListener(listener)
        pendingPhotoListener = null
        pendingPhotoView = null
    }

    private fun applyFallbackIcon(imageView: ImageView) {
        val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val tint = SettingsPalettePolicy.forTheme(themeName)?.textSecondary ?: Color.WHITE
        imageView.setTag(R.id.settings_image_request, null)
        imageView.setPadding(dp(28), dp(28), dp(28), dp(28))
        imageView.imageTintList = ColorStateList.valueOf(tint)
        imageView.setImageResource(R.drawable.ic_sidebar_user)
    }

    private fun switchProfile(profileId: String?) {
        drivingActionGuard.runWhenStationary {
            if (!isResumed() || switchJob?.isCompleted == false) return@runWhenStationary
            switchJob = scope.launch(DispatcherProvider.main) {
                val saved = withContext(DispatcherProvider.storage) {
                    profilePrefs.setActiveProfileAndSession(profileId,
                        if (profileId != null) BootSessionPolicy.leerBootIdActual() else null)
                }
                lifecycleOwner.lifecycle.withResumed {
                    if (saved) openProfileSelection()
                    else AlertUtils.show(context, context.getString(R.string.error_guardar_perfil))
                }
            }
        }
    }

    private fun isResumed() = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    private fun returnToProfileSelection() = switchProfile(null)

    private fun openProfileSelection() {
        context.startActivity(MainActivity.profileSelectorIntent(context).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
    }

    private fun openProfileAdmin() {
        onOpenProfileAdmin()
    }

    private companion object {
        private val DEFAULT_AVATAR_STROKE = "#44FFFFFF".toColorInt()
    }
}
