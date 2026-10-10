package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.ui.common.AlertUtils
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
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.features.music.session.NativeRadioContinuityProcess
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AppsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppsBinding
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private var temaAplicado: String? = null

    private var appsAdapter: AppsAdapter? = null
    private var appsMostradas: List<AppInfo>? = null
    private var launchInProgress = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.ocultarBarrasSistema()

        binding.rvApps.apply {
            // 4 columnas (antes 5): en la pantalla táctil del coche cada celda es más ancha →
            // icono e área de toque más grandes, más fáciles de pulsar conduciendo.
            layoutManager = GridLayoutManager(this@AppsActivity, 4)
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
        launchInProgress = false
        window.ocultarBarrasSistema()
        val temaActual = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (temaActual != temaAplicado) {
            ThemeManager.applyTheme(temaActual, binding.animatedBackground)
            temaAplicado = temaActual
        }
        if (MotionSettingsManager.config(profilePrefs).ambient) {
            binding.animatedBackground.reanudarAnimador()
        } else {
            binding.animatedBackground.pausarAnimador()
        }
    }

    override fun onPause() {
        binding.animatedBackground.pausarAnimador()
        for (index in 0 until binding.rvApps.childCount) {
            binding.rvApps.getChildAt(index).apply {
                animate().cancel()
                scaleX = 1f
                scaleY = 1f
            }
        }
        super.onPause()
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
        binding.rvApps.adapter = null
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
            binding.txtAppsEmpty.visibility = View.GONE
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
        binding.rvApps.visibility = if (apps.isEmpty()) View.GONE else View.VISIBLE
        binding.txtAppsEmpty.visibility = if (apps.isEmpty()) View.VISIBLE else View.GONE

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
            diffResult?.dispatchUpdatesTo(existingAdapter) ?: existingAdapter.notifyDataSetChanged()
        } else {
            // Primera vez: crear adapter.
            appsMostradas = apps
            val adapter = AppsAdapter(apps, lifecycleScope) { app -> lanzarApp(app) }
            appsAdapter = adapter
            binding.rvApps.adapter = adapter
        }
    }

    /**
     * Lanza una app del cajón. Antes el fallo era SILENCIOSO (runCatching {} sin feedback): si la
     * activity oculta del OEM tenía un nombre distinto en este firmware, el usuario pulsaba y no
     * pasaba nada, sin rastro. Ahora: 1) intento por componente explícito (ya resuelto en el
     * catálogo); 2) fallback al launch intent genérico del paquete; 3) si ambos fallan, log + toast.
     */
    private fun lanzarApp(app: AppInfo) {
        if (launchInProgress || isFinishing || isDestroyed ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) return
        launchInProgress = true
        val explicito = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(app.packageName, app.activityName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val abierta = runCatching { startActivity(explicito); true }.getOrElse {
            runCatching {
                packageManager.getLaunchIntentForPackage(app.packageName)?.let { fallback ->
                    startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                } ?: false
            }.getOrDefault(false)
        }
        NativeRadioContinuityProcess.recordLaunch(
            packageName = app.packageName,
            launched = abierta,
            route = "app_drawer"
        )
        if (!abierta) {
            launchInProgress = false
            android.util.Log.w("AppsActivity", "No se pudo abrir ${app.packageName}/${app.activityName}")
            AlertUtils.show(this, "No se pudo abrir ${app.label}")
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
                old[oldPos].isSameComponent(new[newPos])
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
