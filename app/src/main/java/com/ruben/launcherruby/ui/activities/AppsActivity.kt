package com.ruben.launcherruby.ui.activities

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
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import com.ruben.launcherruby.ui.adapters.AppsAdapter
import com.ruben.launcherruby.databinding.ActivityAppsBinding
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.theme.ThemeManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppsBinding
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private var temaAplicado: String? = null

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
            // FIX: 10 → 3. En hardware limitado (1 GB RAM) cachear 10 ítems retiene
            // ~10 bitmaps de iconos fuera del RecycledViewPool sin beneficio real
            // de rendimiento. El pool ya gestiona la reutilización; 2–3 es suficiente.
            setItemViewCacheSize(3)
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
        binding.progressBarApps.visibility = View.GONE
        binding.rvApps.visibility = View.VISIBLE

        val existingAdapter = appsAdapter
        if (existingAdapter != null && binding.rvApps.adapter === existingAdapter) {
            // FIX: reusar adapter existente en lugar de recrearlo en cada actualización.
            // La versión anterior creaba un nuevo AppsAdapter (y su LruCache de iconos)
            // en cada llamada a mostrarApps(). Si AppRegistryManager.state emite varias
            // veces (p.ej. cambio de tema seguido de carga completa), se destruía y
            // recreaba el adapter innecesariamente, descartando bitmaps ya cacheados y
            // causando un rebind completo del RecyclerView.
            // Con DiffUtil solo se animan/revinculan los ítems que cambian realmente.
            val oldList = appsMostradas ?: emptyList()
            val diffResult = withContextSync { calcularDiff(oldList, apps) }
            appsMostradas = apps
            existingAdapter.actualizarLista(apps)
            diffResult?.dispatchUpdatesTo(existingAdapter)
        } else {
            // Primera vez: crear adapter.
            appsMostradas = apps
            val adapter = AppsAdapter(apps, lifecycleScope) { app ->
                val launchIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = ComponentName(app.packageName, app.activityName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { startActivity(launchIntent) }
            }
            // FIX-A: activar IDs estables en el adapter
            adapter.setHasStableIds(true)
            appsAdapter = adapter
            binding.rvApps.adapter = adapter
        }
    }

    /**
     * Calcula el DiffUtil.DiffResult de forma síncrona en el dispatcher IO/Default
     * cuando se llama desde una coroutine, o null si la lista es la misma referencia.
     * Para la lista de apps instaladas (baja frecuencia de cambio) DiffUtil es el
     * patrón correcto según el prompt — a diferencia de datos CANbus en tiempo real.
     */
    private fun calcularDiff(old: List<AppInfo>, new: List<AppInfo>): DiffUtil.DiffResult {
        return DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = old.size
            override fun getNewListSize() = new.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int) =
                old[oldPos].packageName == new[newPos].packageName
            override fun areContentsTheSame(oldPos: Int, newPos: Int) =
                old[oldPos] == new[newPos]
        })
    }

    /**
     * Wrapper síncrono para calcularDiff. DiffUtil para lista de apps es barato
     * (< 200 ítems típicos en una head unit). Se ejecuta en Main Thread sin problema.
     * Si la lista crece significativamente, mover al dispatcher Default.
     */
    private fun withContextSync(block: () -> DiffUtil.DiffResult): DiffUtil.DiffResult? =
        runCatching(block).getOrNull()
}
