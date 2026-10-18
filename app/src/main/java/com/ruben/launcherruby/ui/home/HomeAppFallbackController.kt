package com.ruben.launcherruby.ui.home

import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.ui.common.AppSelectionDialogStyler
import com.ruben.launcherruby.ui.common.onAppSelectionDismissed
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.session.NativeRadioContinuityProcess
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

    // FIX-AUDIT-4: diálogo modal rastreado para cerrarlo en onDestroy (WindowLeaked).
    private var activeDialog: AlertDialog? = null
    // Pulsaciones rápidas lanzaban una coroutine por toque y apilaban selectores (solo se
    // guardaba el último → WindowLeaked). Este guard ignora toques mientras hay uno en curso/abierto.
    private var selectorPending = false

    /** Cierra el selector si está abierto. Llamar desde HomeActivity.onDestroy. */
    fun dismissDialogs() {
        activeDialog?.dismiss()
        activeDialog = null
        selectorPending = false
    }

    fun launchOrSelect(
        title: String,
        currentPackage: String,
        saveSelection: (String) -> Unit,
        fallbackUrl: String? = null
    ) {
        if (launchTracked(currentPackage)) return
        if (selectorPending || activeDialog != null) return

        selectorPending = true
        lifecycleScope.launch {
            try {
                val apps = withContext(DispatcherProvider.io) { loadLauncherApps() }
                if (activity.isDestroyed || activity.isFinishing) return@launch

                showSelector(title, apps) { packageName ->
                    saveSelection(packageName)
                    if (!launchTracked(packageName) && fallbackUrl != null) {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(fallbackUrl)))
                    }
                }
            } finally {
                // El diálogo abierto sigue protegido por activeDialog != null; aquí solo se libera
                // el "en curso" para que un cierre/cancelación permita reintentar.
                selectorPending = false
            }
        }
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
        // Cerrar cualquier selector previo antes de abrir otro (defensa extra ante reentradas).
        activeDialog?.dismiss()
        val binding = DialogAppSelectionBinding.inflate(activity.layoutInflater)
        val dialog = AlertDialog.Builder(activity).setView(binding.root).create()
        AppSelectionDialogStyler.apply(binding, profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME))
        binding.txtDialogTitle.text = title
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
}
