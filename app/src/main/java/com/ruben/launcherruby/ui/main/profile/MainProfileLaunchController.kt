package com.ruben.launcherruby.ui.main.profile

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.getSafeNullableString
import com.ruben.launcherruby.core.prefs.replaceStringsSync
import com.ruben.launcherruby.core.startup.BootSessionPolicy
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.common.AlertUtils
import java.io.IOException

internal class MainProfileLaunchController(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val profilePrefs: ProfilePrefsManager,
    private val onLaunchFailure: () -> Unit = {}
) {
    private var launchJob: Job? = null
    val isLaunchPending: Boolean get() = launchJob?.isActive == true

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) = cancelPendingLaunch()
            override fun onDestroy(owner: LifecycleOwner) = cancelPendingLaunch()
        })
    }

    fun cancelPendingLaunch() {
        launchJob?.cancel()
        launchJob = null
    }

    fun launchProfile(
        profile: String,
        reuseHome: Boolean = false,
        activateSession: Boolean = false
    ): Boolean {
        if (!MainProfileLaunchPolicy.isSupportedProfile(profile)) return false
        if (launchJob?.isCompleted == false) return true
        launchJob = activity.lifecycleScope.launch(DispatcherProvider.main) {
            try {
                val preferenceKey = MainProfileLaunchPolicy.packagePreferenceKey(profile)
                val configuredPackage = withContext(DispatcherProvider.storage) {
                    val saved = if (activateSession) {
                        profilePrefs.setActiveProfileAndSession(profile, BootSessionPolicy.leerBootIdActual())
                    } else profilePrefs.setActiveProfile(profile)
                    if (!saved) throw IOException("Cannot save profile selection")
                    prefs.getSafeNullableString(preferenceKey)
                }
                when (val target = MainProfileLaunchPolicy.resolveTarget(configuredPackage, activity.packageName)) {
                    MainProfileLaunchTarget.InternalHome -> launchHome(reuseHome)
                    is MainProfileLaunchTarget.ExternalApp -> launchExternalOrRecover(preferenceKey, target.packageName)
                }
            } catch (_: IOException) {
                onLaunchFailure()
                AlertUtils.show(activity, activity.getString(R.string.error_guardar_perfil))
            }
        }
        return true
    }

    private suspend fun launchExternalOrRecover(preferenceKey: String, packageName: String) {
        val launchIntent = activity.packageManager.getLaunchIntentForPackage(packageName)
            ?: return recoverInternalHome(preferenceKey, packageName)
        try {
            launchIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            activity.startActivity(launchIntent)
            activity.finish()
        } catch (_: ActivityNotFoundException) {
            recoverInternalHome(preferenceKey, packageName)
        } catch (_: SecurityException) {
            recoverInternalHome(preferenceKey, packageName)
        }
    }

    private suspend fun recoverInternalHome(preferenceKey: String, missingPackage: String) {
        withContext(DispatcherProvider.storage) {
            if (prefs.replaceStringsSync(mapOf(preferenceKey to activity.packageName)) == null) {
                throw IOException("Cannot save launcher package")
            }
        }
        AlertUtils.show(
            activity,
            activity.getString(R.string.app_no_instalada_fallback, missingPackage)
        )
        launchHome()
    }

    private fun launchHome(reuseHome: Boolean = false) {
        if (activity.isFinishing || activity.isDestroyed) return
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("startHome")
        var flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (reuseHome) flags = flags or Intent.FLAG_ACTIVITY_SINGLE_TOP
        activity.startActivity(Intent(activity, HomeActivity::class.java).addFlags(flags))
        activity.finish()
    }

}
