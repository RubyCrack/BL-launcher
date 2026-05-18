package com.ruben.launcherruby.utils

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.util.Log
import android.view.View
import android.widget.ImageView
import com.ruben.launcherruby.views.AnimatedGradientView

object ThemeManager {

    data class ThemeColors(val primary: Int, val secondary: Int, val accent: Int)

    private val themes = mapOf(
        "Light"          to ThemeColors(0xFFD4CFC9.toInt(), 0xFFEAE6E1.toInt(), 0xFF2C7BE5.toInt()),
        "Dark"           to ThemeColors(0xFF121212.toInt(), 0xFF050505.toInt(), 0xFF4CAF50.toInt()),
        "Sky Glass"      to ThemeColors(0xFF5D9CEC.toInt(), 0xFF4A89DC.toInt(), 0xFF2196F3.toInt()),
        "Rose Dusk"      to ThemeColors(0xFFAC92EC.toInt(), 0xFF967ADC.toInt(), 0xFFE91E63.toInt()),
        "Arctic Drive"   to ThemeColors(0xFF4FC1E9.toInt(), 0xFF3BAFDA.toInt(), 0xFF00BCD4.toInt()),
        "Emerald Night"  to ThemeColors(0xFF48CFAD.toInt(), 0xFF37BC9B.toInt(), 0xFF009688.toInt()),
        "Midnight Drive" to ThemeColors(0xFF2C3E50.toInt(), 0xFF1A252F.toInt(), 0xFF607D8B.toInt())
    )

    fun getThemeColors(themeName: String?): ThemeColors =
        themes[themeName] ?: themes["Dark"]!!

    // ── Aplicar tema a las vistas ─────────────────────────────────────────
    fun applyTheme(
        themeName: String?,
        animatedBg: AnimatedGradientView?,
        filterImg: ImageView? = null,
        accentViews: List<View>? = null
    ) {
        val colors = getThemeColors(themeName)

        // Suavizar el primario en temas vibrantes para que no aplaste el contenido
        val primarySoft = if (themeName != "Light" && themeName != "Dark") {
            dimColor(colors.primary, 0.5f)
        } else {
            colors.primary
        }

        animatedBg?.setColores(primarySoft, colors.secondary)

        filterImg?.apply {
            setColorFilter(colors.secondary, PorterDuff.Mode.MULTIPLY)
            alpha = when (themeName) {
                "Light"                  -> 0.02f
                "Dark"                   -> 0.25f
                "Rose Dusk", "Sky Glass" -> 0.12f
                else                     -> 0.15f
            }
        }

        accentViews?.forEach { view ->
            view.backgroundTintList = ColorStateList.valueOf(colors.accent)
            if (view is android.widget.TextView) {
                // El texto toma el propio color accent del tema para que cada
                // tema muestre su identidad visual en velocidad, temperatura, etc.
                // Excepción: "Light" usa blanco para que sea legible sobre fondo claro.
                val textColor = accentTextColor(themeName, colors.accent)
                view.setTextColor(textColor)
            }
        }
    }

    private fun accentTextColor(themeName: String?, accent: Int): Int =
        when (themeName) {
            // En Light el fondo es claro y el accent oscuro → texto oscuro, correcto.
            // Si prefieres blanco en Light, cambia a Color.WHITE.
            "Light" -> accent
            // En todos los demás el accent ya es un color vivo y legible sobre fondo oscuro.
            else    -> accent
        }

    // ── LEDs físicos (AC8257) ─────────────────────────────────────────────
    fun updatePhysicalButtonsColor(context: android.content.Context, color: Int) {
        val hex = "%02x%02x%02x".format(
            Color.red(color), Color.green(color), Color.blue(color)
        )
        var successMethod = -1

        // Método 1 — Broadcast estándar XYAuto AC8257
        runCatching {
            context.sendBroadcast(
                android.content.Intent("com.xyauto.canbus.ACTION_LAMP_COLOR")
                    .putExtra("color", hex)
            )
            successMethod = 1
        }

        // Método 2 — Broadcast variante Jancar / AC8257
        if (successMethod < 0) runCatching {
            context.sendBroadcast(
                android.content.Intent("com.jancar.ivi.ACTION_LED_COLOR")
                    .putExtra("color", hex)
            )
            successMethod = 2
        }

        // Método 3 — Settings.System fallback
        if (successMethod < 0) runCatching {
            android.provider.Settings.System.putString(
                context.contentResolver, "lamp_color", hex
            )
            successMethod = 3
        }

        if (successMethod > 0) Log.d("ThemeManager", "LED #$hex → método $successMethod")
        else Log.w("ThemeManager", "LED update fallido para #$hex")
    }

    // ── Utilidades de color ───────────────────────────────────────────────

    /** Oscurece un color multiplicando cada canal por [factor] (0..1). */
    fun dimColor(color: Int, factor: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color)   * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color)  * factor).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    /** Luminancia perceptiva relativa (0 = negro, 1 = blanco). */
    fun luminance(color: Int): Double =
        (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
}