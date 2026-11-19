package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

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
import kotlinx.coroutines.CancellationException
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
    private var restoreLoadingSelection: (() -> Unit)? = null
    private val iconJobs = mutableMapOf<Int, Job>()

    fun bindFeatureGeneralApps(binding: TabFeaturesGeneralBinding): Job {
        cancelIconJobs(binding.imgNavApp.id, binding.imgPhoneApp.id, binding.imgSearchApp.id)
        selectionJob?.cancel()
        selectionJob = null
        restoreLoadingSelection = null
        return lifecycleScope.launch {
            val views = listOf(binding.txtNavAppSeleccionada, binding.txtPhoneAppSeleccionada, binding.txtSearchAppSeleccionada)
            views.forEach { it.setText(R.string.settings_apps_loading) }
            val apps = withContext(ioDispatcher) { loadLauncherApps() }
            if (!activity.isDestroyed && !activity.isFinishing) {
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
    }

    fun bindAutomationApps(binding: TabFeaturesAutomationBinding): Job {
        cancelIconJobs(binding.imgAutoLaunch1.id, binding.imgAutoLaunch2.id)
        selectionJob?.cancel()
        selectionJob = null
        restoreLoadingSelection = null
        return lifecycleScope.launch {
            var availableApps: List<Pair<String, String>>? = null
            fun updateSummary() {
                val enabled = profilePrefs.getBoolean(Prefs.Key.AUTO_LAUNCH_APPS, Prefs.Default.AUTO_LAUNCH_APPS)
                val apps = availableApps
                binding.txtAutoStartSummary.text = when {
                    !enabled -> activity.getString(R.string.settings_auto_start_disabled)
                    apps == null -> activity.getString(R.string.settings_auto_start_unchecked)
                    else -> {
                        val selected = listOf(
                            profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_1, Prefs.Default.AUTO_LAUNCH_APP_1),
                            profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_2, Prefs.Default.AUTO_LAUNCH_APP_2)
                        ).distinct().mapNotNull { pkg -> apps.find { it.second == pkg }?.first }
                        if (selected.isEmpty()) activity.getString(R.string.settings_auto_start_empty)
                        else activity.getString(R.string.settings_auto_start_sequence, selected.joinToString(" → "))
                    }
                }
            }
            binding.switchAutoLaunchApps.setOnCheckedChangeListener(null)
            binding.switchAutoLaunchApps.isChecked = profilePrefs.getBoolean(Prefs.Key.AUTO_LAUNCH_APPS, Prefs.Default.AUTO_LAUNCH_APPS)
            binding.switchAutoLaunchApps.setOnCheckedChangeListener { _, enabled ->
                profilePrefs.putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, enabled)
                updateSummary()
            }
            updateSummary()
            binding.txtAutoLaunch1.setText(R.string.settings_apps_loading)
            binding.txtAutoLaunch2.setText(R.string.settings_apps_loading)
            val apps = withContext(ioDispatcher) { loadLauncherApps() }
            if (activity.isDestroyed || activity.isFinishing) return@launch
            availableApps = apps
            updateSummary()
            val onAppsChanged: (List<Pair<String, String>>?) -> Unit = {
                availableApps = it
                updateSummary()
            }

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
                    allowEmpty = true,
                    onAppsChanged = onAppsChanged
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
                    allowEmpty = true,
                    onAppsChanged = onAppsChanged
                )
            )
        }
    }

    private suspend fun loadLauncherApps(): List<Pair<String, String>>? = try {
        AppRegistryManager.loadPackageApps(activity.applicationContext)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        android.util.Log.w("Settings", "No se pudo consultar las aplicaciones", error)
        null
    }

    private fun configureAppSelector(config: AppSelectorConfig) {
        val selectedPackage = profilePrefs.getString(config.key, config.defaultValue)
        var apps = config.apps

        fun updateView(packageName: String) {
            val imageId = config.views.image.id
            iconJobs.remove(imageId)?.cancel()
            val currentApps = apps
            config.views.button.setText(when {
                currentApps == null -> R.string.settings_apps_retry
                config.allowEmpty -> R.string.btn_elegir
                else -> R.string.settings_change_app
            })
            if (currentApps == null) {
                config.views.text.setText(R.string.settings_apps_failed)
                config.views.image.setImageResource(android.R.drawable.sym_def_app_icon)
                config.views.image.alpha = EMPTY_APP_ICON_ALPHA
                return
            }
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
            if (currentApps.isEmpty() && !config.allowEmpty) {
                config.views.text.setText(R.string.settings_apps_empty)
                config.views.image.setImageResource(android.R.drawable.sym_def_app_icon)
                config.views.image.alpha = EMPTY_APP_ICON_ALPHA
                return
            }
            val app = currentApps.find { it.second == packageName }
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
            var launchedJob: Job? = null
            launchedJob = lifecycleScope.launch {
                try {
                    val drawable = withContext(ioDispatcher) {
                        AppIconCache.load(activity.applicationContext, packageName)
                    }
                    if (!activity.isDestroyed && !activity.isFinishing &&
                        profilePrefs.getString(config.key, config.defaultValue) == packageName
                    ) {
                        drawable?.let(image::setImageDrawable)
                    }
                } finally {
                    if (iconJobs[imageId] === launchedJob) {
                        iconJobs.remove(imageId)
                    }
                }
            }
            iconJobs[imageId] = launchedJob
        }

        updateView(selectedPackage)
        config.views.button.setOnClickListener {
            selectionJob?.cancel()
            restoreLoadingSelection?.invoke()
            restoreLoadingSelection = { updateView(profilePrefs.getString(config.key, config.defaultValue)) }
            selectionJob = lifecycleScope.launch {
                config.views.text.setText(R.string.settings_apps_loading)
                val latestApps = withContext(ioDispatcher) { loadLauncherApps() }
                if (activity.isFinishing || activity.isDestroyed) {
                    restoreLoadingSelection = null
                    return@launch
                }
                if (!config.views.button.isShown ||
                    !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) {
                    restoreLoadingSelection?.invoke()
                    restoreLoadingSelection = null
                    return@launch
                }
                apps = latestApps
                updateView(profilePrefs.getString(config.key, config.defaultValue))
                restoreLoadingSelection = null
                config.onAppsChanged(latestApps)
                if (latestApps == null) return@launch
                if (latestApps.isEmpty() && !config.allowEmpty) {
                    config.views.text.setText(R.string.settings_apps_empty)
                    return@launch
                }
                showAppSelectionMenu(activity.getString(config.titleRes), latestApps, config.allowEmpty) { _, packageName ->
                    profilePrefs.putString(config.key, packageName)
                    updateView(packageName)
                    config.onAppsChanged(latestApps)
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
        val dialog = LauncherDialogBuilder(activity).setView(dialogBinding.root).create()
        val options = if (includeEmpty) listOf(STR_NO_SELECTION to "") + apps else apps
        AppSelectionDialogStyler.apply(dialogBinding)
        dialogBinding.dialogHeader.txtTitle.text = title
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

    private fun cancelIconJobs(vararg viewIds: Int) {
        for (id in viewIds) {
            iconJobs.remove(id)?.cancel()
        }
    }

    /** Cierra cualquier diálogo abierto. Llamar desde la Activity en onDestroy. */
    fun dismissDialogs() {
        iconJobs.values.forEach { it.cancel() }
        iconJobs.clear()
        selectionJob?.cancel()
        selectionJob = null
        restoreLoadingSelection?.invoke()
        restoreLoadingSelection = null
        activeDialog?.dismiss()
        activeDialog = null
    }

    private data class AppSelectorViews(
        val text: TextView,
        val button: TextView,
        val image: ImageView
    )

    private data class AppSelectorConfig(
        val views: AppSelectorViews,
        val key: String,
        val apps: List<Pair<String, String>>?,
        val defaultValue: String = "",
        val allowEmpty: Boolean = false,
        val onAppsChanged: (List<Pair<String, String>>?) -> Unit = {},
        @StringRes val titleRes: Int
    )

    private companion object {
        private const val STR_NOT_FOUND = "No encontrada"
        private const val STR_NO_SELECTION = "Sin seleccionar"
        private const val EMPTY_APP_ICON_ALPHA = 0.35f
    }
}
