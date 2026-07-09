package com.ruben.launcherruby.ui.settings

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFeaturesDashboardBinding
import com.ruben.launcherruby.databinding.TabFeaturesSplashBinding
import com.ruben.launcherruby.databinding.TabFeaturesWallpaperBinding
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.settings.SettingsUiStyler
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
    private val pickSplash: ActivityResultLauncher<Array<String>>
) {

    fun bindDashboard(binding: TabFeaturesDashboardBinding) {
        configurarThemesList(binding.themeContainer)
        configurarDashboardCards(binding)
        configurarPerformanceTachoMode(binding)
        configurarModularSlots(binding)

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

        configurarGlobalDynamic(binding)
    }

    private fun configurarGlobalDynamic(binding: TabFeaturesDashboardBinding) {
        val buttonOff = binding.btnGlobalDynamicOff
        val buttonOn = binding.btnGlobalDynamicOn

        fun update(on: Boolean) {
            buttonOff.alpha = if (!on) 1f else 0.4f
            buttonOff.setBackgroundResource(if (!on) com.ruben.launcherruby.R.drawable.bg_toggle_selected else android.R.color.transparent)
            buttonOff.setTextColor(if (!on) Color.BLACK else Color.WHITE)
            
            buttonOn.alpha = if (on) 1f else 0.4f
            buttonOn.setBackgroundResource(if (on) com.ruben.launcherruby.R.drawable.bg_toggle_selected else android.R.color.transparent)
            buttonOn.setTextColor(if (on) Color.BLACK else Color.WHITE)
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
            "Midnight Drive" to "Ruta nocturna"
        )
        val temaActual = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)

        container.removeAllViews()
        temas.forEach { (tema, etiqueta) ->
            val btn = TextView(activity).apply {
                text = etiqueta
                tag = tema
                setTextColor(settingsUiStyler.themeChipTextColor(tema == temaActual))
                textSize = 14f
                setPadding(32, 16, 32, 16)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 24, 0) }
                background = settingsUiStyler.createThemeBackground(tema == temaActual)
                setOnClickListener { aplicarCambioTema(tema, container) }
            }
            container.addView(btn)
        }
    }

    private fun aplicarCambioTema(tema: String, container: android.widget.LinearLayout) {
        profilePrefs.putString(Prefs.Key.UI_THEME, tema)
        AlertUtils.show(activity, "Tema $tema aplicado")
        ThemeManager.applyTheme(tema, animatedBackgroundView)
        val temaClaro = tema == "Light"
        container.children.forEach { child ->
            if (child is TextView) {
                settingsUiStyler.updateThemeChip(child, tema, temaClaro)
            }
        }
        if (temaClaro) {
            onThemeApplied()
        } else {
            activity.recreate()
        }
    }

    private fun configurarDashboardCards(binding: TabFeaturesDashboardBinding) {
        fun actualizarDots(tipo: String) {
            binding.dotClassic.visibility = if (tipo == "classic") View.VISIBLE else View.GONE
            binding.dotCard.visibility    = if (tipo == "card")    View.VISIBLE else View.GONE
            binding.dotPerformance.visibility = if (tipo == "performance") View.VISIBLE else View.GONE
        }

        actualizarDots(profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO))

        binding.cardClassicDashboard.setOnClickListener {
            profilePrefs.putString(Prefs.Key.DASHBOARD_TIPO, "classic")
            actualizarDots("classic")
        }
        binding.cardCardDashboard.setOnClickListener {
            profilePrefs.putString(Prefs.Key.DASHBOARD_TIPO, "card")
            actualizarDots("card")
        }
        binding.cardPerformanceDashboard.setOnClickListener {
            profilePrefs.putString(Prefs.Key.DASHBOARD_TIPO, "performance")
            actualizarDots("performance")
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

    private fun configurarModularSlots(binding: TabFeaturesDashboardBinding) {
        val mapA = mapOf(
            binding.optSlotASiguiente to "shuffle_repeat",
            binding.optSlotAClima to "clima",
            binding.optSlotAVacio to "vacio"
        )
        val mapB = mapOf(
            binding.optSlotBSiguiente to "shuffle_repeat",
            binding.optSlotBClima to "clima",
            binding.optSlotBVacio to "vacio"
        )

        actualizarVisualSlot(Prefs.Key.SLOT_CARD_A, mapA)
        actualizarVisualSlot(Prefs.Key.SLOT_CARD_B, mapB)

        mapA.forEach { (view, valor) -> view.setOnClickListener { guardarSlot(Prefs.Key.SLOT_CARD_A, valor, mapA) } }
        mapB.forEach { (view, valor) -> view.setOnClickListener { guardarSlot(Prefs.Key.SLOT_CARD_B, valor, mapB) } }
    }

    private fun guardarSlot(key: String, valor: String, map: Map<TextView, String>) {
        profilePrefs.putString(key, valor)
        actualizarVisualSlot(key, map)
        AlertUtils.show(activity, "Slot: $valor")
    }

    private fun actualizarVisualSlot(prefKey: String, opcIdMap: Map<TextView, String>) {
        val actual = profilePrefs.getString(prefKey, "")
        actualizarVisualOpcion(actual, opcIdMap)
    }

    private fun actualizarVisualOpcion(actual: String, opcIdMap: Map<TextView, String>) {
        opcIdMap.forEach { (tv, valor) ->
            val sel = valor == actual
            settingsUiStyler.applySegmentOptionState(tv, sel, styleBackground = true)
        }
    }

    fun bindWallpaper(binding: TabFeaturesWallpaperBinding) {
        profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH)?.let {
            if (File(it).exists()) cargarImagenAsync(it, binding.imgWallpaperPreview)
        }
        actualizarPuntosWallpaper(binding)
        binding.cardWallpaperDefault.setOnClickListener {
            profilePrefs.remove(Prefs.Key.WALLPAPER_PATH)
            binding.imgWallpaperPreview.setImageDrawable(null)
            actualizarPuntosWallpaper(binding)
        }
        binding.btnBrowseWallpaper.setOnClickListener { pickWallpaper.launch(arrayOf("image/*")) }
    }

    private fun actualizarPuntosWallpaper(binding: TabFeaturesWallpaperBinding) {
        val hasCustom = profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH) != null
        binding.dotWallpaperDefault.visibility = if (hasCustom) View.GONE else View.VISIBLE
        binding.dotWallpaperCustom.visibility  = if (hasCustom) View.VISIBLE else View.GONE
    }

    fun bindSplash(binding: TabFeaturesSplashBinding) {
        profilePrefs.getNullableString(Prefs.Key.SPLASH_PATH)?.let {
            if (File(it).exists()) cargarImagenAsync(it, binding.imgSplashPreview)
        }
        binding.btnBrowseSplash.setOnClickListener { pickSplash.launch(arrayOf("image/*")) }
    }
}
