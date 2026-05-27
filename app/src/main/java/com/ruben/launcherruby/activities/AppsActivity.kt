package com.ruben.launcherruby.activities

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import com.ruben.launcherruby.databinding.ActivityAppsBinding
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.utils.DispatcherProvider
import com.ruben.launcherruby.utils.Prefs
import com.ruben.launcherruby.utils.ThemeManager
import com.ruben.launcherruby.utils.ocultarBarrasSistema
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppsBinding
    private val prefs by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private var temaAplicado: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.ocultarBarrasSistema()

        binding.rvApps.apply {
            layoutManager = GridLayoutManager(this@AppsActivity, 5)
            setHasFixedSize(true)
            setItemViewCacheSize(10)
        }

        binding.btnCerrarApps.setOnClickListener { finish() }

        cargarApps()
    }

    override fun onResume() {
        super.onResume()
        window.ocultarBarrasSistema()
        val temaActual = prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (temaActual != temaAplicado) {
            ThemeManager.applyTheme(temaActual, binding.animatedBackground)
            temaAplicado = temaActual
        }
    }

    private fun cargarApps() {
        binding.progressBarApps.visibility = View.VISIBLE
        binding.rvApps.visibility = View.GONE

        lifecycleScope.launch(DispatcherProvider.io) {
            val apps = obtenerAppsInstaladas()

            withContext(DispatcherProvider.main) {
                if (isFinishing || isDestroyed) return@withContext
                binding.progressBarApps.visibility = View.GONE
                binding.rvApps.visibility = View.VISIBLE

                // FIX: Inyectar el lifecycleScope al adaptador
                binding.rvApps.adapter = AppsAdapter(apps, lifecycleScope) { app ->
                    packageManager.getLaunchIntentForPackage(app.packageName)
                        ?.let { startActivity(it) }
                }
            }
        }
    }

    private fun obtenerAppsInstaladas(): List<AppInfo> {
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(intent, 0).toList()

        return apps.mapNotNull { resolveInfo ->
            val pkg = resolveInfo.activityInfo.packageName
            // Excluir el propio launcher del cajón
            if (pkg == packageName) return@mapNotNull null

            val label = resolveInfo.loadLabel(packageManager).toString()

            // FIX: Ya no cargamos el icono aquí. Solo guardamos label y paquete.
            AppInfo(label, pkg)
            // FIX: Removido el .toList() final para evitar doble allocation en RAM
        }.sortedBy { it.label.lowercase() }
    }
}