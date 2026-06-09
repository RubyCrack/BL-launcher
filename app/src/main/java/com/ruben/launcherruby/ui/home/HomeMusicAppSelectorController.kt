package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.app.Activity
import android.content.Intent
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.ui.common.AppSelectionDialogStyler
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// FIX BUG 4: profilePrefs recibido por constructor en lugar de crear una instancia propia.
// La instancia única vive en HomeActivity y se comparte con todos los controllers.
class HomeMusicAppSelectorController(
    private val activity: Activity,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val musicManager: MusicManager,
    private val profilePrefs: ProfilePrefsManager
) {
    private var musicAppsCache: List<Pair<String, String>>? = null
    private var selectorDialog: AlertDialog? = null
    private var selectorRequestId = 0

    fun openActiveOrSelector(anchor: View) {
        val packageName = musicManager.getPaqueteActivo()
        if (packageName == null || !JancarAppCatalog.launch(activity, packageName)) {
            showSelector(anchor)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun showSelector(anchor: View) {
        selectorDialog?.dismiss()
        val requestId = ++selectorRequestId
        lifecycleScope.launch {
            val apps = withContext(DispatcherProvider.io) { getMusicApps() }
            if (activity.isFinishing || activity.isDestroyed || requestId != selectorRequestId) return@launch
            showDialog(apps)
        }
    }

    fun dismiss() {
        selectorRequestId++
        selectorDialog?.dismiss()
        selectorDialog = null
    }

    private fun showDialog(apps: List<Pair<String, String>>) {
        val binding = DialogAppSelectionBinding.inflate(activity.layoutInflater)
        val dialog = AlertDialog.Builder(activity).setView(binding.root).create()
        selectorDialog = dialog
        AppSelectionDialogStyler.apply(binding, profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME))
        binding.txtDialogTitle.text = "Seleccionar música"
        binding.rvAppList.layoutManager = LinearLayoutManager(activity)
        binding.rvAppList.adapter = AppSelectionAdapter(apps, activity.packageManager) { _, packageName ->
            musicManager.seleccionarApp(packageName)
            dialog.dismiss()
        }
        dialog.setOnDismissListener {
            if (selectorDialog === dialog) selectorDialog = null
        }
        dialog.show()
        AppSelectionDialogStyler.prepareWindow(dialog.window)
    }

    private fun getMusicApps(): List<Pair<String, String>> {
        val activePackage = musicManager.getPaqueteActivo()
        musicAppsCache?.takeIf { activePackage == null || it.any { app -> app.second == activePackage } }?.let {
            return it
        }

        val packages = mutableSetOf<String>()
        activity.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC), 0)
            .forEach { packages.add(it.activityInfo.packageName) }
        activity.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
            .forEach { packages.add(it.activityInfo.packageName) }
        activePackage?.let { packages.add(it) }

        MUSIC_APP_FALLBACKS.forEach { pkg ->
            runCatching {
                activity.packageManager.getPackageInfo(pkg, 0)
                packages.add(pkg)
            }
        }

        return packages.asSequence()
            .filter { it != activity.packageName }
            .mapNotNull { pkg ->
                runCatching {
                    val info = activity.packageManager.getApplicationInfo(pkg, 0)
                    activity.packageManager.getApplicationLabel(info).toString() to pkg
                }.getOrNull()
            }
            .sortedBy { it.first.lowercase(Locale.getDefault()) }
            .toList()
            .also { musicAppsCache = it }
    }

    private companion object {
        private val MUSIC_APP_FALLBACKS = listOf(
            "com.spotify.music", "deezer.android.app", "fm.rockfm.radio", "com.google.android.music",
            "com.android.car.radio", "com.ivoox.app.android", "es.cope.android", "com.onda.android",
            "es.cadenaser.android", "com.mytuner.radio", "com.radio.fmradio", "com.jancar.radio", "com.jancar.radio_v2",
            "com.xyauto.radio", "com.android.fmradio", "com.jancar.bluetooth", "com.jancar.music"
        )
    }
}