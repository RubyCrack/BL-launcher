package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.ImageView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.activities.MainActivity
import com.ruben.launcherruby.databinding.TabUserProfileBinding
import com.ruben.launcherruby.core.startup.BootSessionPolicy
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import java.io.File
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

    init {
        lifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) { switchJob?.cancel() }
            override fun onDestroy(owner: LifecycleOwner) { switchJob?.cancel() }
        })
    }

    fun bind(tabBinding: TabUserProfileBinding) {
        val currentProfile = profilePrefs.activeProfile
        val targetProfile = if (currentProfile == ProfilePrefsManager.PROFILE_PAPA) {
            ProfilePrefsManager.PROFILE_RUBEN
        } else {
            ProfilePrefsManager.PROFILE_PAPA
        }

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

    private fun profileName(profileId: String): String =
        when (profileId) {
            ProfilePrefsManager.PROFILE_RUBEN ->
                prefs.getString(Prefs.Key.NOMBRE_RUBEN, context.getString(R.string.nombre_ruben_default))
            else ->
                prefs.getString(Prefs.Key.NOMBRE_PAPA, context.getString(R.string.nombre_papa_default))
        } ?: profileId

    private fun profilePhotoPath(profileId: String): String? =
        prefs.getString(
            if (profileId == ProfilePrefsManager.PROFILE_RUBEN) Prefs.Key.FOTO_RUBEN else Prefs.Key.FOTO_PAPA,
            null
        )

    private fun loadProfilePhoto(profileId: String, imageView: ImageView) {
        val path = profilePhotoPath(profileId)
        if (path != null && File(path).exists()) {
            imageView.imageTintList = null
            imageView.setPadding(0, 0, 0, 0)
            loadImage(path, imageView)
            return
        }

        imageView.setPadding(dp(28), dp(28), dp(28), dp(28))
        imageView.imageTintList = ColorStateList.valueOf(Color.WHITE)
        imageView.setImageResource(R.drawable.ic_sidebar_user)
    }

    private fun switchProfile(profileId: String?) {
        drivingActionGuard.runWhenStationary("cambiar de perfil") {
            if (!isResumed() || switchJob?.isCompleted == false) return@runWhenStationary
            switchJob = scope.launch(DispatcherProvider.main) {
                val saved = withContext(DispatcherProvider.io) {
                    val previousProfile = profilePrefs.activeProfile
                    val previousSession = prefs.getString(Prefs.Key.SESION_ACTIVA, null)
                    val previousConfirmation = prefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false)
                    val previousBoot = prefs.getString(Prefs.Key.SESION_BOOT_ID, null)
                    if (profileId != null && !profilePrefs.setActiveProfile(profileId)) return@withContext false
                    currentCoroutineContext().ensureActive()
                    val committed = writeSession(profileId, profileId != null,
                        if (profileId != null) BootSessionPolicy.leerBootIdActual() else null)
                    if (!committed) {
                        // A failed commit can still change memory; restore the previous selection.
                        writeSession(previousSession, previousConfirmation, previousBoot, previousProfile)
                    }
                    committed
                }
                if (!isResumed()) return@launch
                if (saved) openProfileSelection()
                else AlertUtils.show(context, context.getString(R.string.error_guardar_perfil))
            }
        }
    }

    private fun isResumed() = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    private fun writeSession(profileId: String?, confirmed: Boolean, bootId: String?, activeProfile: String? = null): Boolean =
        prefs.edit().apply {
            if (activeProfile != null) putString(Prefs.Key.PERFIL_ACTIVO, activeProfile)
            putString(Prefs.Key.SESION_ACTIVA, profileId)
            if (confirmed) putBoolean(Prefs.Key.SESION_CONFIRMADA, true)
            else remove(Prefs.Key.SESION_CONFIRMADA)
            putString(Prefs.Key.SESION_BOOT_ID, bootId)
        }.commit()

    private fun returnToProfileSelection() = switchProfile(null)

    private fun openProfileSelection() {
        context.startActivity(MainActivity.profileSelectorIntent(context).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
    }

    private fun openProfileAdmin() {
        onOpenProfileAdmin()
    }
}
