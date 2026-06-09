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
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.ui.common.AppSelectionDialogStyler
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// FIX BUG 4: profilePrefs recibido por constructor en lugar de crear una instancia propia.
// Antes: ProfilePrefsManager(activity) aquí + en HomeMusicAppSelectorController + en HomeActivity
// = 3 instancias separadas cargando SharedPreferences independientemente en eMMC lento.
// Ahora: la única instancia vive en HomeActivity y se comparte.
class HomeAppFallbackController(
    private val activity: AppCompatActivity,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val profilePrefs: ProfilePrefsManager
) {

    fun launchOrSelect(
        title: String,
        currentPackage: String,
        saveSelection: (String) -> Unit,
        fallbackUrl: String? = null
    ) {
        if (JancarAppCatalog.launch(activity, currentPackage)) return

        lifecycleScope.launch {
            val apps = withContext(DispatcherProvider.io) { loadLauncherApps() }
            if (activity.isDestroyed || activity.isFinishing) return@launch

            showSelector(title, apps) { packageName ->
                saveSelection(packageName)
                if (!JancarAppCatalog.launch(activity, packageName) && fallbackUrl != null) {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(fallbackUrl)))
                }
            }
        }
    }

    private fun loadLauncherApps(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return activity.packageManager.queryIntentActivities(intent, 0)
            .map { it.loadLabel(activity.packageManager).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
    }

    private fun showSelector(
        title: String,
        apps: List<Pair<String, String>>,
        onSelect: (String) -> Unit
    ) {
        val binding = DialogAppSelectionBinding.inflate(activity.layoutInflater)
        val dialog = AlertDialog.Builder(activity).setView(binding.root).create()
        AppSelectionDialogStyler.apply(binding, profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME))
        binding.txtDialogTitle.text = title
        binding.rvAppList.layoutManager = LinearLayoutManager(activity)
        binding.rvAppList.adapter = AppSelectionAdapter(apps, activity.packageManager) { _, packageName ->
            onSelect(packageName)
            dialog.dismiss()
        }
        dialog.show()
        AppSelectionDialogStyler.prepareWindow(dialog.window)
    }
}