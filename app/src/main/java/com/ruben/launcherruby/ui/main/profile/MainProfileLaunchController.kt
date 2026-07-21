package com.ruben.launcherruby.ui.main.profile

import android.content.Intent
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.common.AlertUtils

internal class MainProfileLaunchController(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val profilePrefs: ProfilePrefsManager,
    private val sessionCoordinator: ProfileSessionCoordinator
) {
    fun launchProfile(
        profile: String,
        reuseHome: Boolean = false,
        activateSession: Boolean = false
    ) {
        profilePrefs.setActiveProfile(profile)
        if (activateSession) sessionCoordinator.activate(profile)

        val preferenceKey = MainProfileLaunchPolicy.packagePreferenceKey(profile)
        val configuredPackage = prefs.getString(preferenceKey, null)
        when (
            val target = MainProfileLaunchPolicy.resolveTarget(
                configuredPackage,
                activity.packageName
            )
        ) {
            MainProfileLaunchTarget.InternalHome -> launchHome(reuseHome)
            is MainProfileLaunchTarget.ExternalApp -> launchExternalOrRecover(
                preferenceKey,
                target.packageName
            )
        }
    }

    private fun launchExternalOrRecover(preferenceKey: String, packageName: String) {
        val launchIntent = activity.packageManager.getLaunchIntentForPackage(packageName)
        when (
            MainProfileLaunchRecoveryPolicy.resolve(launchIntentAvailable = launchIntent != null)
        ) {
            MainProfileLaunchRecoveryAction.LAUNCH_EXTERNAL -> {
                launchIntent ?: return
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                activity.startActivity(launchIntent)
                activity.finish()
            }
            MainProfileLaunchRecoveryAction.FALLBACK_INTERNAL_HOME -> {
                prefs.edit(commit = true) {
                    putString(preferenceKey, activity.packageName)
                }
                AlertUtils.show(
                    activity,
                    activity.getString(R.string.app_no_instalada_fallback, packageName)
                )
                launchHome()
            }
        }
    }

    private fun launchHome(reuseHome: Boolean = false) {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("startHome")
        var flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (reuseHome) flags = flags or Intent.FLAG_ACTIVITY_SINGLE_TOP
        activity.startActivity(Intent(activity, HomeActivity::class.java).addFlags(flags))
        activity.finish()
    }

}
