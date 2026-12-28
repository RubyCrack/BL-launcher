package com.ruben.launcherruby.ui.settings

import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import androidx.core.animation.doOnEnd
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.ruben.launcherruby.databinding.TabDisplayDarkmodeBinding
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.dashboardStyle
import com.ruben.launcherruby.databinding.TabFeaturesDashboardBinding
import com.ruben.launcherruby.databinding.TabAppearanceThemeChoicesBinding
import com.ruben.launcherruby.databinding.TabAppearanceDashboardEffectsBinding
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.views.AnimatedGradientView

class SettingsThemeController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val settingsUiStyler: SettingsUiStyler,
    private val animatedBackgroundView: AnimatedGradientView?,
    private val onThemeApplied: () -> Unit,
    private val onDashboardAppearanceChanged: () -> Unit = {}
) : DefaultLifecycleObserver {
    private val previews = SettingsDashboardPreviews(activity, profilePrefs)
    private var themeFade: ValueAnimator? = null
    private var appliedThemeSignature: Pair<String, String>? = null
    private var autoThemeJob: Job? = null

    init {
        activity.lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) { syncAutoThemePolling() }

    override fun onPause(owner: LifecycleOwner) {
        autoThemeJob?.cancel()
        autoThemeJob = null
    }

    override fun onStop(owner: LifecycleOwner) { themeFade?.end() }

    override fun onDestroy(owner: LifecycleOwner) {
        autoThemeJob?.cancel()
        autoThemeJob = null
        themeFade?.end()
    }

    private fun syncAutoThemePolling() {
        val isAuto = profilePrefs.getNullableString(Prefs.Key.MODO_OSCURO) == "auto"
        if (!isAuto) {
            autoThemeJob?.cancel()
            autoThemeJob = null
            return
        }
        if (autoThemeJob?.isActive == true || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        autoThemeJob = activity.lifecycleScope.launch {
            while (isActive) {
                delay(30_000)
                refreshAutomaticTheme()
            }
        }
    }

    fun applyStoredTheme() {
        syncAutoThemePolling()
        val previous = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        ThemeManager.syncAutomaticTheme(profilePrefs)
        val current = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val signature = profilePrefs.activeProfile to current
        if (appliedThemeSignature == signature) return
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

    fun refreshThemeChoices(binding: TabAppearanceThemeChoicesBinding) {
        actualizarThemeChips(binding.themeContainer)
        updateGlobalDynamicState(
            binding,
            profilePrefs.getBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, Prefs.Default.GLOBAL_DYNAMIC_BACKGROUND)
        )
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
        val style = profilePrefs.dashboardStyle(dashboard)
        val minimal = style == "minimal"
        val enhanced = style == GRAPHICS_ENHANCED
        val previewAvailable = dashboard == "classic" || dashboard == "card" || dashboard == "performance"
        binding.btnGraphicsQualityMinimal.visibility = if (previewAvailable) View.VISIBLE else View.GONE
        binding.imgDashboardStylePreview.visibility = if (previewAvailable) View.VISIBLE else View.GONE
        binding.txtDashboardPreviewNote.visibility = if (previewAvailable) View.VISIBLE else View.GONE
        settingsUiStyler.applySegmentOptionState(binding.btnGraphicsQualityMinimal, minimal)
        settingsUiStyler.applySegmentOptionState(binding.btnGraphicsQualityStandard, !minimal && !enhanced)
        settingsUiStyler.applySegmentOptionState(binding.btnGraphicsQualityEnhanced, !minimal && enhanced)
        val glowsAvailable = !minimal
        binding.switchNeonGlow.isEnabled = glowsAvailable
        binding.switchMetalGlow.isEnabled = glowsAvailable
        binding.switchThermalGlow.isEnabled = glowsAvailable
        binding.rowNeonGlow.alpha = if (glowsAvailable) 1f else 0.45f
        binding.rowMetalGlow.alpha = if (glowsAvailable) 1f else 0.45f
        binding.rowThermalGlow.alpha = if (glowsAvailable) 1f else 0.45f
        binding.rowNeonGlow.visibility = if (dashboard == "card") View.VISIBLE else View.GONE
        binding.rowMetalGlow.visibility = if (dashboard == "performance") View.VISIBLE else View.GONE
        binding.rowThermalGlow.visibility = if (dashboard == "performance") View.GONE else View.VISIBLE
    }

    private fun configurarGraphicsQuality(binding: TabAppearanceDashboardEffectsBinding) {
        fun choose(value: String) {
            if (value != "minimal") profilePrefs.putString(Prefs.Key.GRAPHICS_QUALITY, value)
            when (profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)) {
                "classic" -> profilePrefs.putBoolean(Prefs.Key.CLASSIC_MINIMAL, value == "minimal")
                "card" -> profilePrefs.putBoolean(Prefs.Key.CARD_MINIMAL, value == "minimal")
                "performance" -> profilePrefs.putBoolean(Prefs.Key.PERFORMANCE_MINIMAL, value == "minimal")
            }
            refreshDashboardEffectsVisibility(binding)
            onDashboardAppearanceChanged()
            previews.refresh()
        }
        binding.btnGraphicsQualityStandard.setOnClickListener { choose(GRAPHICS_STANDARD) }
        binding.btnGraphicsQualityEnhanced.setOnClickListener { choose(GRAPHICS_ENHANCED) }
        binding.btnGraphicsQualityMinimal.setOnClickListener { choose("minimal") }
        refreshDashboardEffectsVisibility(binding)
    }

    private fun updateGlobalDynamicState(binding: TabAppearanceThemeChoicesBinding, on: Boolean) {
        settingsUiStyler.applySegmentOptionState(binding.btnGlobalDynamicOff, !on)
        settingsUiStyler.applySegmentOptionState(binding.btnGlobalDynamicOn, on)
    }

    private fun configurarGlobalDynamic(binding: TabAppearanceThemeChoicesBinding) {
        val buttonOff = binding.btnGlobalDynamicOff
        val buttonOn = binding.btnGlobalDynamicOn

        updateGlobalDynamicState(
            binding,
            profilePrefs.getBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, Prefs.Default.GLOBAL_DYNAMIC_BACKGROUND)
        )

        buttonOff.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, false)
            updateGlobalDynamicState(binding, false)
        }

        buttonOn.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, true)
            updateGlobalDynamicState(binding, true)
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
        val interFont = androidx.core.content.res.ResourcesCompat.getFont(activity, R.font.inter)

        container.removeAllViews()
        temas.forEach { (tema, etiqueta) ->
            val btn = TextView(activity).apply {
                text = etiqueta
                tag = tema
                typeface = interFont
                textSize = 16f
                includeFontPadding = false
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
                    syncAutoThemePolling()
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
            binding.txtCustomThemeStatus.visibility = if (mode == null) View.VISIBLE else View.GONE
        }
        buttons.forEach { (mode, button) -> button.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MODO_OSCURO, mode)
            syncAutoThemePolling()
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
        appliedThemeSignature = profilePrefs.activeProfile to theme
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
                onDashboardAppearanceChanged()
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

    private companion object {
        const val GRAPHICS_STANDARD = "standard"
        const val GRAPHICS_ENHANCED = "enhanced"
    }
}
