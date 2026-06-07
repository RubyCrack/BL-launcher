package com.ruben.launcherruby.ui.settings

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
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.databinding.TabFeaturesAutomationBinding
import com.ruben.launcherruby.databinding.TabFeautresGeneralBinding
import com.ruben.launcherruby.ui.common.AppSelectionDialogStyler
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsAppSelectorController(
    private val activity: Activity,
    private val profilePrefs: ProfilePrefsManager,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val ioDispatcher: CoroutineDispatcher
) {

    fun bindFeatureGeneralApps(binding: TabFeautresGeneralBinding) {
        lifecycleScope.launch {
            val apps = withContext(ioDispatcher) { loadLauncherApps() }
            if (!activity.isDestroyed) {
                configureAppSelector(
                    AppSelectorConfig(
                        views = AppSelectorViews(
                            text = binding.txtNavAppSeleccionada,
                            button = binding.btnSeleccionarNavApp,
                            image = binding.imgNavApp
                        ),
                        key = Prefs.Key.PKG_NAV,
                        apps = apps,
                        defaultValue = Prefs.Default.PKG_NAV
                    )
                )
                configureAppSelector(
                    AppSelectorConfig(
                        AppSelectorViews(binding.txtPhoneAppSeleccionada, binding.btnSeleccionarPhoneApp, binding.imgPhoneApp),
                        Prefs.Key.PKG_PHONE,
                        apps
                    )
                )
                configureAppSelector(
                    AppSelectorConfig(
                        AppSelectorViews(binding.txtSearchAppSeleccionada, binding.btnSeleccionarSearchApp, binding.imgSearchApp),
                        Prefs.Key.PKG_SEARCH,
                        apps
                    )
                )
            }
        }
    }

    fun bindAutomationApps(binding: TabFeaturesAutomationBinding) {
        lifecycleScope.launch {
            val apps = withContext(ioDispatcher) { loadLauncherApps() }
            if (activity.isDestroyed) return@launch

            configureAppSelector(
                AppSelectorConfig(
                    views = AppSelectorViews(
                        text = binding.txtAutoLaunch1,
                        button = binding.btnSelectAutoLaunch1,
                        image = binding.imgAutoLaunch1
                    ),
                    key = Prefs.Key.AUTO_LAUNCH_APP_1,
                    apps = apps,
                    defaultValue = Prefs.Default.AUTO_LAUNCH_APP_1,
                    allowEmpty = true
                )
            )
            configureAppSelector(
                AppSelectorConfig(
                    views = AppSelectorViews(
                        text = binding.txtAutoLaunch2,
                        button = binding.btnSelectAutoLaunch2,
                        image = binding.imgAutoLaunch2
                    ),
                    key = Prefs.Key.AUTO_LAUNCH_APP_2,
                    apps = apps,
                    defaultValue = Prefs.Default.AUTO_LAUNCH_APP_2,
                    allowEmpty = true
                )
            )
        }
    }

    private fun loadLauncherApps(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return activity.packageManager.queryIntentActivities(intent, 0)
            .map { it.loadLabel(activity.packageManager).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
            .toList()
    }

    private fun configureAppSelector(config: AppSelectorConfig) {
        val selectedPackage = profilePrefs.getString(config.key, config.defaultValue)

        fun updateView(packageName: String) {
            if (config.allowEmpty && packageName.isBlank()) {
                config.views.text.text = STR_NO_SELECTION
                config.views.image.setImageResource(android.R.drawable.sym_def_app_icon)
                config.views.image.alpha = EMPTY_APP_ICON_ALPHA
                return
            }

            config.views.image.alpha = 1f
            val app = config.apps.find { it.second == packageName } ?: config.apps.firstOrNull()
            config.views.text.text = app?.first ?: STR_NOT_FOUND
            app?.let {
                runCatching {
                    config.views.image.setImageDrawable(activity.packageManager.getApplicationIcon(it.second))
                }.onFailure { e ->
                    android.util.Log.e("Settings", "Icon fail: ${e.message}")
                }
            }
        }

        updateView(selectedPackage)
        config.views.button.setOnClickListener {
            showAppSelectionMenu("App", config.apps, config.allowEmpty) { _, packageName ->
                profilePrefs.putString(config.key, packageName)
                updateView(packageName)
            }
        }
    }

    private fun showAppSelectionMenu(
        title: String,
        apps: List<Pair<String, String>>,
        includeEmpty: Boolean = false,
        onSelect: (String, String) -> Unit
    ) {
        val dialogBinding = DialogAppSelectionBinding.inflate(activity.layoutInflater)
        val dialog = AlertDialog.Builder(activity).setView(dialogBinding.root).create()
        val options = if (includeEmpty) listOf(STR_NO_SELECTION to "") + apps else apps
        AppSelectionDialogStyler.apply(
            dialogBinding,
            profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        )
        dialogBinding.txtDialogTitle.text = title
        dialogBinding.rvAppList.layoutManager = LinearLayoutManager(activity)
        dialogBinding.rvAppList.adapter = AppSelectionAdapter(options, activity.packageManager) { label, packageName ->
            onSelect(label, packageName)
            dialog.dismiss()
        }
        dialog.show()
        AppSelectionDialogStyler.prepareWindow(dialog.window)
    }

    private data class AppSelectorViews(
        val text: TextView,
        val button: View,
        val image: ImageView
    )

    private data class AppSelectorConfig(
        val views: AppSelectorViews,
        val key: String,
        val apps: List<Pair<String, String>>,
        val defaultValue: String = "",
        val allowEmpty: Boolean = false
    )

    private companion object {
        private const val STR_NOT_FOUND = "No encontrada"
        private const val STR_NO_SELECTION = "Sin seleccionar"
        private const val EMPTY_APP_ICON_ALPHA = 0.35f
    }
}
