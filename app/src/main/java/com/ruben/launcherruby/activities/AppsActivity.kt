package com.ruben.launcherruby.activities

import android.content.ComponentCallbacks2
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

    // Referencia al adapter para poder llamar trimCache() en onTrimMemory
    private var appsAdapter: AppsAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.ocultarBarrasSistema()

        binding.rvApps.apply {
            layoutManager = GridLayoutManager(this@AppsActivity, 5)
            setHasFixedSize(true)
            setItemViewCacheSize(10)
            // FIX-A: IDs estables para que el RecyclerView no anime inserciones
            // ni haga rebind innecesario al cambiar el dataset.
            // Requiere que el adapter implemente getItemId() — ver AppsAdapter.
            // FIX-B: ItemAnimator desactivado. El cajón de apps no necesita
            // animaciones de cambio de ítem; desactivarlo elimina el DefaultItemAnimator
            // (que hace fade+translate) y reduce trabajo del RenderThread.
            itemAnimator = null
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

    // FIX-C: liberar la caché de iconos cuando el sistema notifica presión de memoria.
    // En 1 GB de RAM el LowMemoryKiller mata procesos en background; si antes
    // pasa por TRIM_MEMORY_RUNNING_LOW, vaciamos la LruCache para darle margen.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            appsAdapter?.trimCache()
        }
    }

    override fun onDestroy() {
        // Limpiar referencia al adapter para no retener el LruCache de iconos
        // si la Activity se destruye pero el proceso sigue vivo
        appsAdapter = null
        super.onDestroy()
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

                val adapter = AppsAdapter(apps, lifecycleScope) { app ->
                    // FIX-D: FLAG_ACTIVITY_NEW_TASK necesario cuando se lanza desde
                    // un contexto que puede no tener task propia (head unit con
                    // múltiples stacks). Sin él, algunas apps de radio/navegación
                    // lanzadas desde el cajón no aparecen en primer plano.
                    packageManager.getLaunchIntentForPackage(app.packageName)
                        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ?.let { startActivity(it) }
                }
                // FIX-A: activar IDs estables en el adapter
                adapter.setHasStableIds(true)

                appsAdapter = adapter
                binding.rvApps.adapter = adapter
            }
        }
    }

    private fun obtenerAppsInstaladas(): List<AppInfo> {
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        // FIX-E: .toList() sobre queryIntentActivities es redundante en API 28
        // porque ya devuelve una MutableList. Se elimina para evitar la copia.
        val apps = packageManager.queryIntentActivities(intent, 0)

        return apps.mapNotNull { resolveInfo ->
            val pkg = resolveInfo.activityInfo.packageName
            if (pkg == packageName) return@mapNotNull null
            val label = resolveInfo.loadLabel(packageManager).toString()
            AppInfo(label, pkg)
        }.sortedBy { it.label.lowercase() }
    }
}