package com.ruben.launcherruby.utils

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.util.Log
import android.view.View
import android.widget.ImageView
import com.ruben.launcherruby.views.AnimatedGradientView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object ThemeManager {

    data class ThemeColors(val primary: Int, val secondary: Int, val accent: Int)

    // FIX v2.1 — Scope de nivel de objeto para no crear un CoroutineScope
    // desechable en cada llamada a updatePhysicalButtonsColor().
    // Si en algún punto la app tiene un teardown global, llamar a ioScope.cancel().
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

    fun applyTheme(
        themeName: String?,
        animatedBg: AnimatedGradientView?,
        filterImg: ImageView? = null,
        accentViews: List<View>? = null
    ) {
        val colors = getThemeColors(themeName)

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
                // FIX v2.1 — accentTextColor() era código muerto (ambas ramas devolvían accent).
                // Implementación real: en tema Light, si el accent es muy claro usamos oscuro
                // para garantizar contraste mínimo sobre fondos claros.
                val textColor = if (themeName == "Light" && luminance(colors.accent) > 0.6) {
                    Color.BLACK
                } else {
                    colors.accent
                }
                view.setTextColor(textColor)
            }
        }
    }

    // FIX #15 + FIX v2.1: IO en scope de objeto (no nuevo scope desechable por llamada)
    fun updatePhysicalButtonsColor(context: android.content.Context, color: Int) {
        val hex = "%02x%02x%02x".format(Color.red(color), Color.green(color), Color.blue(color))

        ioScope.launch {
            var successMethod = -1

            runCatching {
                context.sendBroadcast(android.content.Intent("com.xyauto.canbus.ACTION_LAMP_COLOR").putExtra("color", hex))
                successMethod = 1
            }

            if (successMethod < 0) runCatching {
                context.sendBroadcast(android.content.Intent("com.jancar.ivi.ACTION_LED_COLOR").putExtra("color", hex))
                successMethod = 2
            }

            if (successMethod < 0) runCatching {
                android.provider.Settings.System.putString(context.contentResolver, "lamp_color", hex)
                successMethod = 3
            }

            if (successMethod > 0) Log.d("ThemeManager", "LED #$hex → método $successMethod")
            else Log.w("ThemeManager", "LED update fallido para #$hex")
        }
    }

    fun dimColor(color: Int, factor: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color)   * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color)  * factor).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    fun luminance(color: Int): Double =
        (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
}