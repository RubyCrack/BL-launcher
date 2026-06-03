package com.ruben.launcherruby.activities

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import com.ruben.launcherruby.adapters.AppsAdapter
import com.ruben.launcherruby.databinding.ActivityAppsBinding
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.utils.AppRegistryManager
import com.ruben.launcherruby.utils.DispatcherProvider
import com.ruben.launcherruby.utils.Prefs
import com.ruben.launcherruby.utils.ProfilePrefsManager
import com.ruben.launcherruby.utils.ThemeManager
import com.ruben.launcherruby.utils.ocultarBarrasSistema
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AppsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppsBinding
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private var temaAplicado: String? = null

    // Referencia al adapter para poder llamar trimCache() en onTrimMemory
    private var appsAdapter: AppsAdapter? = null
    private var appsMostradas: List<AppInfo>? = null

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
        val temaActual = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (temaActual != temaAplicado) {
            ThemeManager.applyTheme(temaActual, binding.animatedBackground)
            temaAplicado = temaActual
        }
    }

    // FIX-C: liberar la caché de iconos cuando el sistema notifica presión de memoria.
    // En 1 GB de RAM el LowMemoryKiller mata procesos en background; si antes
    // pasa por TRIM_MEMORY_RUNNING_LOW, vaciamos la LruCache para darle margen.
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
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
        val cached = AppRegistryManager.getCachedApps()
        if (cached != null) {
            mostrarApps(cached)
        } else {
            binding.progressBarApps.visibility = View.VISIBLE
            binding.rvApps.visibility = View.GONE
        }

        lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppRegistryManager.state.collectLatest { apps ->
                    if (apps != null && apps != appsMostradas && !isFinishing && !isDestroyed) {
                        mostrarApps(apps)
                    }
                }
            }
        }

        lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            val apps = AppRegistryManager.loadApps(applicationContext)
            if (isFinishing || isDestroyed) return@launch
            if (apps == appsMostradas) return@launch
            mostrarApps(apps)
        }
    }

    private fun mostrarApps(apps: List<AppInfo>) {
        appsMostradas = apps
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
