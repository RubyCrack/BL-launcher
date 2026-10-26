package com.ruben.launcherruby.ui.settings

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.StringRes
import com.ruben.launcherruby.R
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.databinding.TabFeaturesAutomationBinding
import com.ruben.launcherruby.databinding.TabFeaturesGeneralBinding
import com.ruben.launcherruby.ui.common.AppSelectionDialogStyler
import com.ruben.launcherruby.ui.common.onAppSelectionDismissed
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsAppSelectorController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val ioDispatcher: CoroutineDispatcher
) {

    private var activeDialog: AlertDialog? = null
    private var selectionJob: Job? = null

    fun bindFeatureGeneralApps(binding: TabFeaturesGeneralBinding): Job =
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
                        titleRes = R.string.settings_picker_nav,
                        defaultValue = Prefs.Default.PKG_NAV
                    )
                )
                configureAppSelector(
                    AppSelectorConfig(
                        AppSelectorViews(binding.txtPhoneAppSeleccionada, binding.btnSeleccionarPhoneApp, binding.imgPhoneApp),
                        Prefs.Key.PKG_PHONE,
                        apps,
                        titleRes = R.string.settings_picker_phone
                    )
                )
                configureAppSelector(
                    AppSelectorConfig(
                        AppSelectorViews(binding.txtSearchAppSeleccionada, binding.btnSeleccionarSearchApp, binding.imgSearchApp),
                        Prefs.Key.PKG_SEARCH,
                        apps,
                        titleRes = R.string.settings_picker_search
                    )
                )
            }
        }

    fun bindAutomationApps(binding: TabFeaturesAutomationBinding): Job =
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
                    titleRes = R.string.settings_auto_app_1,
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
                    titleRes = R.string.settings_auto_app_2,
                    defaultValue = Prefs.Default.AUTO_LAUNCH_APP_2,
                    allowEmpty = true
                )
            )
        }

    private suspend fun loadLauncherApps(): List<Pair<String, String>> =
        AppRegistryManager.loadPackageApps(activity.applicationContext)

    private fun configureAppSelector(config: AppSelectorConfig) {
        val selectedPackage = profilePrefs.getString(config.key, config.defaultValue)
        var apps = config.apps
        var iconJob: Job? = null

        fun updateView(packageName: String) {
            iconJob?.cancel()
            iconJob = null
            if (config.allowEmpty && packageName.isBlank()) {
                config.views.text.text = STR_NO_SELECTION
                config.views.image.setImageResource(android.R.drawable.sym_def_app_icon)
                config.views.image.alpha = EMPTY_APP_ICON_ALPHA
                return
            }

            // FIX-AUDIT-3: si el paquete guardado no está instalado, NO caer a la
            // primera app de la lista (mostraba otra app como si fuese la elegida).
            // Mostrar "No encontrada" con icono genérico tenue y conservar el valor
            // guardado intacto hasta que el usuario elija otra app.
            val app = apps.find { it.second == packageName }
            if (app == null) {
                config.views.text.text = STR_NOT_FOUND
                config.views.image.setImageResource(android.R.drawable.sym_def_app_icon)
                config.views.image.alpha = EMPTY_APP_ICON_ALPHA
                return
            }

            config.views.image.alpha = 1f
            config.views.text.text = app.first
            val image = config.views.image
            val cached = AppIconCache[packageName]
            if (cached != null) {
                image.setImageDrawable(cached)
                return
            }
            image.setImageResource(android.R.drawable.sym_def_app_icon)
            iconJob = lifecycleScope.launch {
                val drawable = withContext(ioDispatcher) {
                    AppIconCache.load(activity.applicationContext, packageName)
                }
                if (!activity.isDestroyed && !activity.isFinishing &&
                    profilePrefs.getString(config.key, config.defaultValue) == packageName
                ) {
                    drawable?.let(image::setImageDrawable)
                }
            }
        }

        updateView(selectedPackage)
        config.views.button.setOnClickListener {
            selectionJob?.cancel()
            selectionJob = lifecycleScope.launch {
                val latestApps = withContext(ioDispatcher) { loadLauncherApps() }
                if (activity.isFinishing || activity.isDestroyed ||
                    !config.views.button.isShown ||
                    !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) return@launch
                apps = latestApps
                updateView(profilePrefs.getString(config.key, config.defaultValue))
                showAppSelectionMenu(activity.getString(config.titleRes), apps, config.allowEmpty) { _, packageName ->
                    profilePrefs.putString(config.key, packageName)
                    updateView(packageName)
                }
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
        activeDialog?.dismiss()
        val dialog = AlertDialog.Builder(activity).setView(dialogBinding.root).create()
        val options = if (includeEmpty) listOf(STR_NO_SELECTION to "") + apps else apps
        AppSelectionDialogStyler.apply(
            dialogBinding,
            profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        )
        dialogBinding.txtDialogTitle.text = title
        dialogBinding.rvAppList.layoutManager = LinearLayoutManager(activity)
        dialogBinding.rvAppList.adapter = AppSelectionAdapter(options) { label, packageName ->
            onSelect(label, packageName)
            dialog.dismiss()
        }
        // FIX-AUDIT-4: rastrear el diálogo modal para cerrarlo en onDestroy
        // (evita WindowLeaked si la Activity muere/recrea con el selector abierto).
        dialog.onAppSelectionDismissed(dialogBinding) { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
        AppSelectionDialogStyler.prepareWindow(dialog.window)
    }

    /** Cierra cualquier diálogo abierto. Llamar desde la Activity en onDestroy. */
    fun dismissDialogs() {
        selectionJob?.cancel()
        selectionJob = null
        activeDialog?.dismiss()
        activeDialog = null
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
        val allowEmpty: Boolean = false,
        @StringRes val titleRes: Int
    )

    private companion object {
        private const val STR_NOT_FOUND = "No encontrada"
        private const val STR_NO_SELECTION = "Sin seleccionar"
        private const val EMPTY_APP_ICON_ALPHA = 0.35f
    }
}
