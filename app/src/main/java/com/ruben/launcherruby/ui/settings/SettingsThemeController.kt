package com.ruben.launcherruby.ui.settings

import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import androidx.core.animation.doOnEnd
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.ruben.launcherruby.databinding.TabDisplayDarkmodeBinding
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFeaturesDashboardBinding
import com.ruben.launcherruby.databinding.TabAppearanceThemeChoicesBinding
import com.ruben.launcherruby.databinding.TabAppearanceDashboardEffectsBinding
import com.ruben.launcherruby.databinding.TabFeaturesWallpaperBinding
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import java.io.File

class SettingsThemeController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val settingsUiStyler: SettingsUiStyler,
    private val animatedBackgroundView: AnimatedGradientView?,
    private val onThemeApplied: () -> Unit,
    private val cargarImagenAsync: (String, ImageView) -> Unit,
    private val pickWallpaper: ActivityResultLauncher<Array<String>>,
    private val restoreDefaultWallpaper: () -> Unit
) : DefaultLifecycleObserver {
    private val previews = SettingsDashboardPreviews(activity, profilePrefs)
    private var themeFade: ValueAnimator? = null

    init {
        activity.lifecycle.addObserver(this)
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                refreshAutomaticTheme()
                while (isActive) {
                    delay(30_000)
                    refreshAutomaticTheme()
                }
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) { themeFade?.end() }

    fun applyStoredTheme() {
        val previous = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        ThemeManager.syncAutomaticTheme(profilePrefs)
        renderTheme(previous)
    }

    fun bindDashboard(binding: TabFeaturesDashboardBinding) {
        configurarDashboardCards(binding)
        configurarPerformanceTachoMode(binding)
        previews.bind(binding.root, mapOf(binding.imgClassicDashboardPreview to "classic",
            binding.imgCardDashboardPreview to "card", binding.imgPerformanceDashboardPreview to "performance"))
    }

    fun bindThemeChoices(binding: TabAppearanceThemeChoicesBinding) {
        configurarThemesList(binding.themeContainer)
        configurarGlobalDynamic(binding)
    }

    fun bindDashboardEffects(binding: TabAppearanceDashboardEffectsBinding) {
        binding.switchNeonGlow.isChecked = profilePrefs.getBoolean(Prefs.Key.NEON_GLOW_ON, Prefs.Default.NEON_GLOW_ON)
        binding.switchNeonGlow.setOnCheckedChangeListener { _, isChecked ->
            profilePrefs.putBoolean(Prefs.Key.NEON_GLOW_ON, isChecked)
        }

        binding.switchMetalGlow.isChecked = profilePrefs.getBoolean(Prefs.Key.METAL_GLOW_ON, Prefs.Default.METAL_GLOW_ON)
        binding.switchMetalGlow.setOnCheckedChangeListener { _, isChecked ->
            profilePrefs.putBoolean(Prefs.Key.METAL_GLOW_ON, isChecked)
        }

        binding.switchThermalGlow.isChecked = profilePrefs.getBoolean(Prefs.Key.THERMAL_GLOW_ON, Prefs.Default.THERMAL_GLOW_ON)
        binding.switchThermalGlow.setOnCheckedChangeListener { _, isChecked ->
            profilePrefs.putBoolean(Prefs.Key.THERMAL_GLOW_ON, isChecked)
        }

        configurarGraphicsQuality(binding)
        previews.bind(binding.root, mapOf(binding.imgDashboardStylePreview to null))
        refreshDashboardEffectsVisibility(binding)
    }

    /** Visibility never rewrites the profile's stored choices. */
    fun refreshDashboardEffectsVisibility(binding: TabAppearanceDashboardEffectsBinding) {
        val dashboard = profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        val glowsAvailable = profilePrefs.getString(Prefs.Key.GRAPHICS_QUALITY, Prefs.Default.GRAPHICS_QUALITY) != GRAPHICS_ENHANCED
        binding.switchNeonGlow.isEnabled = glowsAvailable
        binding.switchMetalGlow.isEnabled = glowsAvailable
        binding.rowNeonGlow.visibility = if (dashboard == "card") View.VISIBLE else View.GONE
        binding.rowMetalGlow.visibility = if (dashboard == "performance") View.VISIBLE else View.GONE
        binding.rowThermalGlow.visibility = if (dashboard == "performance") View.GONE else View.VISIBLE
    }

    private fun configurarGraphicsQuality(binding: TabAppearanceDashboardEffectsBinding) {
        val standard = binding.btnGraphicsQualityStandard
        val enhanced = binding.btnGraphicsQualityEnhanced

        fun update(value: String) {
            settingsUiStyler.applySegmentOptionState(standard, value == GRAPHICS_STANDARD)
            settingsUiStyler.applySegmentOptionState(enhanced, value == GRAPHICS_ENHANCED)
            refreshDashboardEffectsVisibility(binding)
        }

        val stored = profilePrefs.getString(Prefs.Key.GRAPHICS_QUALITY, Prefs.Default.GRAPHICS_QUALITY)
        update(if (stored == GRAPHICS_ENHANCED) GRAPHICS_ENHANCED else GRAPHICS_STANDARD)

        standard.setOnClickListener {
            profilePrefs.putString(Prefs.Key.GRAPHICS_QUALITY, GRAPHICS_STANDARD)
            update(GRAPHICS_STANDARD)
            previews.refresh()
        }
        enhanced.setOnClickListener {
            profilePrefs.putString(Prefs.Key.GRAPHICS_QUALITY, GRAPHICS_ENHANCED)
            update(GRAPHICS_ENHANCED)
            previews.refresh()
        }
    }

    private fun configurarGlobalDynamic(binding: TabAppearanceThemeChoicesBinding) {
        val buttonOff = binding.btnGlobalDynamicOff
        val buttonOn = binding.btnGlobalDynamicOn

        fun update(on: Boolean) {
            settingsUiStyler.applySegmentOptionState(buttonOff, !on)
            settingsUiStyler.applySegmentOptionState(buttonOn, on)
        }

        update(profilePrefs.getBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, Prefs.Default.GLOBAL_DYNAMIC_BACKGROUND))

        buttonOff.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, false)
            update(false)
        }

        buttonOn.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, true)
            update(true)
            AlertUtils.show(activity, "El fondo global usará el color de la música")
        }
        
        binding.btnGlobalDynamicInfo.setOnClickListener {
            AlertUtils.show(activity, "Controla si toda la pantalla se tiñe con la carátula o si respeta siempre el Tema Visual")
        }
    }

    private fun configurarThemesList(container: android.widget.LinearLayout) {
        val temas = listOf(
            "Light" to "Claro",
            "Dark" to "Oscuro",
            "Sky Glass" to "Cristal celeste",
            "Rose Dusk" to "Atardecer rosa",
            "Arctic Drive" to "Ruta ártica",
            "Emerald Night" to "Noche esmeralda",
            "Midnight Drive" to "Ruta nocturna",
            "Sport Red" to "Rojo deportivo",
            "Cyber Purple" to "Púrpura cibernético"
        )
        val temaActual = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)

        container.removeAllViews()
        temas.forEach { (tema, etiqueta) ->
            val btn = TextView(activity).apply {
                text = etiqueta
                tag = tema
                typeface = androidx.core.content.res.ResourcesCompat.getFont(activity, R.font.inter)
                textSize = 16f
                maxLines = 1
                isFocusable = true
                minHeight = settingsUiStyler.dp(64)
                gravity = android.view.Gravity.CENTER
                setPadding(settingsUiStyler.dp(16), settingsUiStyler.dp(12),
                    settingsUiStyler.dp(16), settingsUiStyler.dp(12))
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = settingsUiStyler.dp(12) }
                settingsUiStyler.applyThemeSample(this, tema, tema == temaActual)
                setOnClickListener {
                    profilePrefs.putString(Prefs.Key.MODO_OSCURO, if (tema == "Light") "light" else "dark")
                    aplicarCambioTema(tema)
                    actualizarThemeChips(container)
                }
            }
            container.addView(btn)
        }
    }

    private fun actualizarThemeChips(container: android.widget.LinearLayout) {
        val current = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        container.children.filterIsInstance<TextView>().forEach {
            val selected = it.tag == current
            settingsUiStyler.applyThemeSample(it, it.tag as String, selected)
        }
    }

    fun bindDarkMode(binding: TabDisplayDarkmodeBinding) {
        val buttons = mapOf("light" to binding.btnLight, "dark" to binding.btnDark, "auto" to binding.btnAuto)
        fun render() {
            val mode = if (profilePrefs.getNullableString(Prefs.Key.MODO_OSCURO) == "auto") "auto"
                else when (profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)) {
                    "Light" -> "light"
                    "Dark" -> "dark"
                    else -> null
                }
            buttons.forEach { (key, button) -> settingsUiStyler.applySegmentOptionState(button, key == mode) }
        }
        buttons.forEach { (mode, button) -> button.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MODO_OSCURO, mode)
            if (mode == "auto") refreshAutomaticTheme() else aplicarCambioTema(if (mode == "light") "Light" else "Dark")
            render()
        } }
        render()
    }

    fun refreshAutomaticTheme() {
        val previous = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (ThemeManager.syncAutomaticTheme(profilePrefs)) {
            renderTheme(previous)
        }
    }

    private fun aplicarCambioTema(theme: String) {
        val previous = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (theme == previous) return
        profilePrefs.putString(Prefs.Key.UI_THEME, theme)
        renderTheme(previous)
    }

    private fun renderTheme(previous: String) {
        themeFade?.end()
        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        ThemeManager.applyTheme(theme, animatedBackgroundView)
        onThemeApplied()
        activity.findViewById<android.widget.LinearLayout>(R.id.themeContainer)?.let(::actualizarThemeChips)
        previews.refresh()
        val view = animatedBackgroundView ?: return
        if (theme == previous || !themeTransitionsEnabled(profilePrefs) || !view.isAttachedToWindow || view.width == 0) return
        val colors = ThemeManager.getThemeColors(previous)
        val palette = SettingsPalettePolicy.forTheme(previous)
        val overlay = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(palette?.backgroundPrimary ?: colors.primary, palette?.backgroundSecondary ?: colors.secondary))
        overlay.setBounds(0, 0, view.width, view.height)
        view.overlay.add(overlay)
        themeFade = ValueAnimator.ofInt(255, 0).apply {
            duration = THEME_FADE_DURATION_MS.toLong()
            addUpdateListener { overlay.alpha = it.animatedValue as Int }
            doOnEnd {
                view.overlay.remove(overlay)
                if (themeFade === it) themeFade = null
            }
            start()
        }
    }

    private fun configurarDashboardCards(binding: TabFeaturesDashboardBinding) {
        val choices = listOf(
            Triple(binding.cardClassicDashboard, binding.dotClassic, "classic"),
            Triple(binding.cardCardDashboard, binding.dotCard, "card"),
            Triple(binding.cardPerformanceDashboard, binding.dotPerformance, "performance")
        )
        fun actualizarSeleccion(tipo: String) {
            choices.forEach { (card, indicator, dashboard) ->
                val selected = tipo == dashboard
                settingsUiStyler.applyChoiceCardState(card, selected)
                indicator.visibility = if (selected) View.VISIBLE else View.INVISIBLE
            }
        }

        actualizarSeleccion(profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO))

        choices.forEach { (card, _, dashboard) ->
            card.setOnClickListener {
                profilePrefs.putString(Prefs.Key.DASHBOARD_TIPO, dashboard)
                actualizarSeleccion(dashboard)
                previews.refresh()
            }
        }
    }

    private fun configurarPerformanceTachoMode(binding: TabFeaturesDashboardBinding) {
        val opciones = mapOf(
            binding.optPerformanceTacho to "tacho",
            binding.optPerformanceSafety to "safety"
        )
        actualizarVisualOpcion(
            profilePrefs.getString(Prefs.Key.PERFORMANCE_TACHO_WIDGET, Prefs.Default.PERFORMANCE_TACHO_WIDGET),
            opciones
        )
        opciones.forEach { (view, valor) ->
            view.setOnClickListener {
                profilePrefs.putString(Prefs.Key.PERFORMANCE_TACHO_WIDGET, valor)
                actualizarVisualOpcion(valor, opciones)
                AlertUtils.show(activity, if (valor == "safety") "Ruta segura activada" else "Tacómetro activado")
            }
        }
    }

    private fun actualizarVisualOpcion(actual: String, opcIdMap: Map<TextView, String>) {
        opcIdMap.forEach { (tv, valor) ->
            val sel = valor == actual
            settingsUiStyler.applySegmentOptionState(tv, sel)
        }
    }

    fun bindWallpaper(binding: TabFeaturesWallpaperBinding) {
        binding.imgWallpaperPreview.setTag(R.id.settings_image_request, null)
        binding.imgWallpaperPreview.setImageDrawable(null)
        profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH)?.let {
            if (File(it).exists()) cargarImagenAsync(it, binding.imgWallpaperPreview)
        }
        actualizarSeleccionWallpaper(binding)
        binding.cardWallpaperDefault.setOnClickListener {
            binding.imgWallpaperPreview.setTag(R.id.settings_image_request, null)
            restoreDefaultWallpaper()
        }
        binding.cardWallpaperCustom.setOnClickListener { pickWallpaper.launch(arrayOf("image/*")) }
        binding.btnBrowseWallpaper.setOnClickListener { binding.cardWallpaperCustom.performClick() }
    }

    private fun actualizarSeleccionWallpaper(binding: TabFeaturesWallpaperBinding) {
        val hasCustom = profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH) != null
        settingsUiStyler.applyChoiceCardState(binding.cardWallpaperDefault, !hasCustom)
        settingsUiStyler.applyChoiceCardState(binding.cardWallpaperCustom, hasCustom)
        binding.dotWallpaperDefault.visibility = if (hasCustom) View.INVISIBLE else View.VISIBLE
        binding.dotWallpaperCustom.visibility = if (hasCustom) View.VISIBLE else View.INVISIBLE
    }

    private companion object {
        const val GRAPHICS_STANDARD = "standard"
        const val GRAPHICS_ENHANCED = "enhanced"
    }
}
