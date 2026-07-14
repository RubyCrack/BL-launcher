package com.ruben.launcherruby.ui.main.profile

import android.content.Intent
import android.content.SharedPreferences
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.recyclerview.widget.LinearLayoutManager
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.AppSelectionDialogStyler
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class MainProfileLaunchController(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val profilePrefs: ProfilePrefsManager,
    private val sessionCoordinator: ProfileSessionCoordinator,
    private val scope: CoroutineScope,
    private val ensureSelectorUi: () -> Unit
) {
    private var selectorDialog: AlertDialog? = null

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

    fun release() {
        selectorDialog?.takeIf { it.isShowing }?.dismiss()
        selectorDialog = null
    }

    private fun launchExternalOrRecover(preferenceKey: String, packageName: String) {
        val launchIntent = activity.packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            sessionCoordinator.clear()
            ensureSelectorUi()
            showAppSelector(preferenceKey, packageName)
            return
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        activity.startActivity(launchIntent)
        activity.finish()
    }

    private fun launchHome(reuseHome: Boolean = false) {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("startHome")
        var flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (reuseHome) flags = flags or Intent.FLAG_ACTIVITY_SINGLE_TOP
        activity.startActivity(Intent(activity, HomeActivity::class.java).addFlags(flags))
        activity.finish()
    }

    private fun showAppSelector(preferenceKey: String, missingPackage: String) {
        scope.launch {
            val apps = withContext(DispatcherProvider.io) { queryLauncherApps() }
            if (activity.isFinishing || activity.isDestroyed) return@launch

            val binding = DialogAppSelectionBinding.inflate(activity.layoutInflater)
            val dialog = AlertDialog.Builder(activity)
                .setView(binding.root)
                .setOnCancelListener {
                    prefs.edit { putString(preferenceKey, activity.packageName) }
                    AlertUtils.show(
                        activity,
                        activity.getString(R.string.app_no_instalada_fallback, missingPackage)
                    )
                    launchHome()
                }
                .create()
            selectorDialog = dialog
            dialog.setOnDismissListener { selectorDialog = null }

            AppSelectionDialogStyler.apply(
                binding,
                profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
            )
            binding.txtDialogTitle.text = "App de perfil no encontrada"
            binding.rvAppList.layoutManager = LinearLayoutManager(activity)
            binding.rvAppList.adapter = AppSelectionAdapter(apps, activity.packageManager) {
                    _, selectedPackage ->
                onAppSelected(preferenceKey, selectedPackage, dialog)
            }
            dialog.show()
            AppSelectionDialogStyler.prepareWindow(dialog.window)
        }
    }

    private fun onAppSelected(
        preferenceKey: String,
        selectedPackage: String,
        dialog: AlertDialog
    ) {
        prefs.edit { putString(preferenceKey, selectedPackage) }
        dialog.dismiss()
        if (selectedPackage == activity.packageName) {
            launchHome()
            return
        }
        val launchIntent = activity.packageManager.getLaunchIntentForPackage(selectedPackage)
        if (launchIntent == null) {
            launchHome()
            return
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        activity.startActivity(launchIntent)
        activity.finish()
    }

    private fun queryLauncherApps(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = activity.packageManager.queryIntentActivities(intent, 0)
            .map { it.loadLabel(activity.packageManager).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .filterNot { it.second == activity.packageName }
            .sortedBy { it.first.lowercase(Locale.getDefault()) }
        return listOf("BlackBird Home" to activity.packageName) + apps
    }
}
