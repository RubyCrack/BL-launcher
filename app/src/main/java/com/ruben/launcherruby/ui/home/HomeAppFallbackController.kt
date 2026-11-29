package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import android.content.ActivityNotFoundException
import android.content.Intent
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.ruben.launcherruby.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.AppSelectionDialogStyler
import com.ruben.launcherruby.ui.common.onAppSelectionDismissed
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.session.NativeRadioContinuityProcess
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// FIX BUG 4: profilePrefs recibido por constructor en lugar de crear una instancia propia.
// Antes: ProfilePrefsManager(activity) aquí + en HomeMusicAppSelectorController + en HomeActivity
// = 3 instancias separadas cargando SharedPreferences independientemente en eMMC lento.
// Ahora: la única instancia vive en HomeActivity y se comparte.
class HomeAppFallbackController(
    private val activity: AppCompatActivity,
    private val lifecycleScope: CoroutineScope,
    private val profilePrefs: ProfilePrefsManager,
    private val freeformSelectorWidth: () -> Int? = { null }
) {

    // FIX-AUDIT-4: diálogo modal rastreado para cerrarlo en onDestroy (WindowLeaked).
    private var activeDialog: AlertDialog? = null
    private var selectionJob: Job? = null

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) = dismissDialogs()
        })
    }

    /** Cierra el selector si está abierto. Llamar desde HomeActivity.onDestroy. */
    fun dismissDialogs() {
        selectionJob?.cancel()
        selectionJob = null
        activeDialog?.dismiss()
        activeDialog = null
    }

    fun launchOrSelect(
        title: String,
        currentPackage: String,
        saveSelection: (String) -> Unit,
        fallbackUrl: String? = null
    ) {
        if (launchTracked(currentPackage)) return
        if (selectionJob?.isActive == true || activeDialog != null) return

        selectionJob = lifecycleScope.launch {
            try {
                val apps = try {
                    withContext(DispatcherProvider.telemetry) { loadLauncherApps() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "No se pudieron cargar las aplicaciones", e)
                    if (!activity.isDestroyed && !activity.isFinishing) {
                        AlertUtils.show(activity, activity.getString(R.string.settings_apps_failed))
                    }
                    return@launch
                }
                if (activity.isDestroyed || activity.isFinishing) return@launch

                showSelector(title, apps) { packageName ->
                    saveSelection(packageName)
                    if (!launchTracked(packageName) && fallbackUrl != null) {
                        try {
                            activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(fallbackUrl)))
                        } catch (_: ActivityNotFoundException) {
                            AlertUtils.show(activity, "No se pudo abrir el buscador")
                        } catch (_: SecurityException) {
                            AlertUtils.show(activity, "No se pudo abrir el buscador")
                        }
                    }
                }
            } finally {
                if (selectionJob === coroutineContext[Job]) selectionJob = null
            }
        }.takeUnless { it.isCompleted }
    }

    private fun launchTracked(packageName: String): Boolean {
        val launched = JancarAppCatalog.launch(activity, packageName)
        NativeRadioContinuityProcess.recordLaunch(
            packageName = packageName,
            launched = launched,
            route = "home_fallback"
        )
        return launched
    }

    private suspend fun loadLauncherApps(): List<Pair<String, String>> =
        AppRegistryManager.loadPackageApps(activity.applicationContext)

    private fun showSelector(
        title: String,
        apps: List<Pair<String, String>>,
        onSelect: (String) -> Unit
    ) {
        // Cerrar cualquier selector previo antes de abrir otro (defensa extra ante reentradas).
        activeDialog?.dismiss()
        val binding = DialogAppSelectionBinding.inflate(activity.layoutInflater)
        val dialog = LauncherDialogBuilder(activity) { shown ->
            freeformSelectorWidth()?.let { width ->
                shown.window?.apply {
                    setGravity(Gravity.END or Gravity.CENTER_VERTICAL)
                    setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            }
        }.setView(binding.root).create()
        AppSelectionDialogStyler.apply(binding)
        binding.dialogHeader.txtTitle.text = title
        binding.rvAppList.layoutManager = LinearLayoutManager(activity)
        binding.rvAppList.adapter = AppSelectionAdapter(apps) { _, packageName ->
            onSelect(packageName)
            dialog.dismiss()
        }
        dialog.onAppSelectionDismissed(binding) { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
        AppSelectionDialogStyler.prepareWindow(dialog.window)
    }

    private companion object {
        private const val TAG = "HomeAppFallback"
    }
}
