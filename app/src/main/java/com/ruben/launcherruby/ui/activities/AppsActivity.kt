package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ScreenBrightnessPolicy
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.ui.common.AlertUtils
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import com.ruben.launcherruby.ui.adapters.AppsAdapter
import com.ruben.launcherruby.databinding.ActivityAppsBinding
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.dashboardStyle
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.features.music.session.NativeRadioContinuityProcess
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class AppsActivity : AppCompatActivity() {

    private data class ThemeSignature(val profile: String, val theme: String, val style: String)

    private lateinit var binding: ActivityAppsBinding
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private var appliedSignature: ThemeSignature? = null
    private var currentTileStyle: AppsAdapter.TileStyle? = null

    private var appsAdapter: AppsAdapter? = null
    private var lastLaunchElapsedMs = NO_LAUNCH_ELAPSED_MS
    private var touchMotionEnabled = true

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

        syncPresentation()
        cargarApps()
    }

    override fun onResume() {
        super.onResume()
        ScreenBrightnessPolicy.apply(window, profilePrefs)
        touchMotionEnabled = MotionSettingsManager.config(profilePrefs).touch
        lastLaunchElapsedMs = NO_LAUNCH_ELAPSED_MS
        window.ocultarBarrasSistema()
        val (isLight, styleActual) = syncPresentation()
        binding.backgroundGradient.visibility = View.GONE
        if (!isLight && styleActual != "minimal" && MotionSettingsManager.config(profilePrefs).ambient) {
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

    override fun onStop() {
        binding.animatedBackground.pausarAnimador()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    // FIX-C: liberar la caché de iconos cuando el sistema notifica presión de memoria.
    // En 1 GB de RAM el LowMemoryKiller mata procesos en background; si antes
    // pasa por TRIM_MEMORY_RUNNING_LOW, vaciamos la LruCache para darle margen.
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW && level != TRIM_MEMORY_UI_HIDDEN) {
            AppIconCache.trim()
        }
    }

    override fun onDestroy() {
        binding.btnCerrarApps.setOnClickListener(null)
        binding.rvApps.adapter = null
        appsAdapter = null
        super.onDestroy()
    }

    private fun cargarApps() {
        binding.btnAppsRetry.setOnClickListener { cargarAppsOnce() }
        val cached = AppRegistryManager.getCachedApps()
        if (cached != null) {
            mostrarApps(cached)
        } else {
            binding.progressBarApps.visibility = View.VISIBLE
            binding.rvApps.visibility = View.GONE
            binding.txtAppsEmpty.visibility = View.GONE
            binding.btnAppsRetry.visibility = View.GONE
        }

        lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppRegistryManager.state.collect { apps ->
                    if (apps != null && !isFinishing && !isDestroyed) {
                        mostrarApps(apps)
                    }
                }
            }
        }

        cargarAppsOnce()
    }

    private fun cargarAppsOnce() {
        if (AppRegistryManager.getCachedApps() == null) {
            binding.progressBarApps.visibility = View.VISIBLE
            binding.rvApps.visibility = View.GONE
            binding.txtAppsEmpty.visibility = View.GONE
            binding.btnAppsRetry.visibility = View.GONE
        }
        lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            runCatching { AppRegistryManager.loadApps(applicationContext) }
                .onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    android.util.Log.w("AppsActivity", "No se pudieron cargar las aplicaciones", error)
                    if (AppRegistryManager.getCachedApps() == null && !isFinishing && !isDestroyed) {
                        binding.progressBarApps.visibility = View.GONE
                        binding.rvApps.visibility = View.GONE
                        binding.txtAppsEmpty.setText(R.string.settings_apps_failed)
                        binding.txtAppsEmpty.visibility = View.VISIBLE
                        binding.btnAppsRetry.visibility = View.VISIBLE
                    }
                }
        }
    }

    private fun mostrarApps(apps: List<AppInfo>) {
        binding.progressBarApps.visibility = View.GONE
        binding.rvApps.visibility = if (apps.isEmpty()) View.GONE else View.VISIBLE
        binding.txtAppsEmpty.setText(R.string.apps_drawer_empty)
        binding.txtAppsEmpty.visibility = if (apps.isEmpty()) View.VISIBLE else View.GONE
        binding.btnAppsRetry.visibility = View.GONE

        val existingAdapter = appsAdapter
        if (existingAdapter != null) {
            existingAdapter.submitList(apps)
        } else {
            val adapter = AppsAdapter(
                apps = apps,
                scope = lifecycleScope,
                animationsEnabled = { touchMotionEnabled },
                onAppLongClick = ::abrirInfoApp,
                initialStyle = currentTileStyle
            ) { app -> lanzarApp(app) }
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
        val now = SystemClock.elapsedRealtime()
        if (isFinishing || isDestroyed ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            (lastLaunchElapsedMs >= 0L && now - lastLaunchElapsedMs < LAUNCH_GUARD_MS)
        ) return
        lastLaunchElapsedMs = now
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
            lastLaunchElapsedMs = NO_LAUNCH_ELAPSED_MS
            android.util.Log.w("AppsActivity", "No se pudo abrir ${app.packageName}/${app.activityName}")
            AlertUtils.show(this, getString(R.string.apps_drawer_launch_error, app.label))
        }
    }

    private fun abrirInfoApp(app: AppInfo) {
        if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", app.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }.onFailure { error ->
            android.util.Log.w("AppsActivity", "No se pudo abrir info de ${app.packageName}", error)
            AlertUtils.show(this, getString(R.string.apps_drawer_launch_error, app.label))
        }
    }

    private data class AppsPresentationPalette(
        val topBarBackground: Int,
        val dividerColor: Int,
        val foreground: Int,
        val closeFill: Int,
        val closeStroke: Int,
        val tileStyle: AppsAdapter.TileStyle
    )

    private fun syncPresentation(): Pair<Boolean, String> {
        ThemeManager.syncAutomaticTheme(profilePrefs)
        val temaActual = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val styleActual = profilePrefs.dashboardStyle(profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO))
        val signature = ThemeSignature(profilePrefs.activeProfile, temaActual, styleActual)
        val isLight = ThemeManager.isLightTheme(temaActual)
        if (signature != appliedSignature) {
            applyPresentation(temaActual, styleActual, isLight)
            appliedSignature = signature
        }
        return isLight to styleActual
    }

    private fun applyPresentation(themeName: String, style: String, isLight: Boolean) {
        val colors = ThemeManager.getThemeColors(themeName)
        val density = resources.displayMetrics.density
        val strokePx = (density + 0.5f).toInt().coerceAtLeast(1)
        val palette = if (isLight) {
            binding.animatedBackground.setColores(0xFFD0D7E0.toInt(), 0xFFBEC8D3.toInt())
            val foreground = 0xFF1B2130.toInt()
            AppsPresentationPalette(
                topBarBackground = 0xFFE6EBF1.toInt(),
                dividerColor = 0x1F000000,
                foreground = foreground,
                closeFill = 0xFFD4DCE6.toInt(),
                closeStroke = 0x22000000,
                tileStyle = AppsAdapter.TileStyle(
                    textColor = foreground,
                    tileFill = 0xFFEEF2F6.toInt(),
                    tileStroke = if (style == "enhanced") ColorUtils.setAlphaComponent(colors.accent, 0x55) else 0x1A000000
                )
            )
        } else {
            ThemeManager.applyTheme(themeName, binding.animatedBackground, null)
            AppsPresentationPalette(
                topBarBackground = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(0xFF0E1218.toInt(), colors.primary, 0.25f),
                    0xE6
                ),
                dividerColor = if (style == "enhanced") ColorUtils.setAlphaComponent(colors.accent, 0x45) else 0x1FFFFFFF,
                foreground = Color.WHITE,
                closeFill = ColorUtils.blendARGB(0xFF1A202B.toInt(), colors.primary, 0.20f),
                closeStroke = 0x26FFFFFF,
                tileStyle = AppsAdapter.TileStyle(
                    textColor = 0xEBFFFFFF.toInt(),
                    tileFill = when (style) {
                        "minimal" -> ColorUtils.blendARGB(0xFF141820.toInt(), colors.primary, 0.14f)
                        "enhanced" -> ColorUtils.blendARGB(0xFF1A202B.toInt(), colors.primary, 0.22f)
                        else -> ColorUtils.blendARGB(0xFF171C24.toInt(), colors.primary, 0.16f)
                    },
                    tileStroke = when (style) {
                        "minimal" -> 0x16FFFFFF
                        "enhanced" -> ColorUtils.setAlphaComponent(ColorUtils.blendARGB(Color.WHITE, colors.accent, 0.45f), 0x48)
                        else -> 0x22FFFFFF
                    }
                )
            )
        }
        binding.topBarApps.setBackgroundColor(palette.topBarBackground)
        binding.topBarAppsDivider.setBackgroundColor(palette.dividerColor)
        binding.txtAppsTitle.setTextColor(palette.foreground)
        binding.txtAppsEmpty.setTextColor(palette.foreground)
        binding.progressBarApps.indeterminateTintList = ColorStateList.valueOf(palette.foreground)
        binding.btnCerrarApps.background = GradientDrawable().apply {
            setColor(palette.closeFill)
            cornerRadius = 16f * density
            setStroke(strokePx, palette.closeStroke)
        }
        ImageViewCompat.setImageTintList(binding.btnCerrarApps, ColorStateList.valueOf(palette.foreground))
        currentTileStyle = palette.tileStyle
        appsAdapter?.updateStyle(palette.tileStyle)
    }

    private companion object {
        private const val LAUNCH_GUARD_MS = 2_000L
        private const val NO_LAUNCH_ELAPSED_MS = -1L
    }

}
