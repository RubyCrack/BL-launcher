package com.ruben.launcherruby.utils

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import androidx.annotation.MainThread
import com.ruben.launcherruby.views.AnimatedGradientView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object ThemeManager {

    data class ThemeColors(val primary: Int, val secondary: Int, val accent: Int)

    private const val TAG = "ThemeManager"
    private const val DEFAULT_THEME = "Dark"

    // Scope de nivel de objeto — vive mientras vive el proceso del launcher.
    // SupervisorJob: un fallo en un broadcast de LED no cancela el scope entero.
    // Se usa DispatcherProvider.io para permitir sustitución en tests.
    private val ioScope = CoroutineScope(SupervisorJob() + DispatcherProvider.io)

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
        themes[themeName] ?: checkNotNull(themes[DEFAULT_THEME]) {
            "Tema por defecto no registrado: $DEFAULT_THEME"
        }

    /**
     * Aplica el tema visual a las vistas proporcionadas.
     *
     * DEBE llamarse desde el Main thread. Modifica vistas directamente.
     * En debug lanza IllegalStateException si se llama desde otro hilo,
     * evitando bugs silenciosos difíciles de reproducir en el AC8257.
     */
    @MainThread
    fun applyTheme(
        themeName: String?,
        animatedBg: AnimatedGradientView?,
        filterImg: ImageView? = null,
        accentViews: List<View>? = null
    ) {
        // Guardia de hilo: coste cero en producción si el check se elimina
        // por ProGuard/R8. En desarrollo evita bugs silenciosos de threading.
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "applyTheme() debe llamarse desde el Main thread"
        }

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

        // FIX: el cast check inline es la solución correcta para una lista
        // pequeña de vistas (2-5 elementos típicos). filterIsInstance crearía
        // una lista temporal en el heap — más coste, no menos.
        val accentTint = ColorStateList.valueOf(colors.accent)
        val accentTextColor = if (themeName == "Light" && luminance(colors.accent) > 0.6) {
            Color.BLACK
        } else {
            colors.accent
        }
        accentViews?.forEach { view ->
            when (view) {
                is ProgressBar -> view.progressTintList = accentTint
                else           -> view.backgroundTintList = accentTint
            }

            if (view is android.widget.TextView) {
                view.setTextColor(accentTextColor)
            }
        }
    }

    // Tabla de dígitos hex: evita toString(16) + padStart → cero Strings intermedios.
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    private fun colorToHexString(color: Int): String {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return buildString(6) {
            append(HEX_CHARS[r ushr 4]); append(HEX_CHARS[r and 0xF])
            append(HEX_CHARS[g ushr 4]); append(HEX_CHARS[g and 0xF])
            append(HEX_CHARS[b ushr 4]); append(HEX_CHARS[b and 0xF])
        }
    }

    private const val ACTION_XY_LAMP   = "com.xyauto.canbus.ACTION_LAMP_COLOR"
    private const val ACTION_JAN_LED   = "com.jancar.ivi.ACTION_LED_COLOR"
    private const val PERM_XY_CANBUS   = "com.xyauto.canbus.PERMISSION_LAMP_COLOR"
    private const val PERM_JAN_CANBUS  = "com.jancar.canbus.PERMISSION_LED_COLOR"

    /**
     * Actualiza el color de los LEDs físicos del head unit.
     *
     * Requiere applicationContext. Si se pasa una Activity, el Intent
     * captura su ContentResolver y el scope puede retenerla hasta que
     * la coroutine termine (hasta 1.5s por los tres timeouts encadenados).
     * Llamar siempre con requireContext().applicationContext o similar.
     *
     * Es seguro llamar desde cualquier hilo — la coroutine corre en ioScope.
     */
    fun updatePhysicalButtonsColor(context: android.content.Context, color: Int) {
        val appContext = context.applicationContext
        val hex = colorToHexString(color)

        // sendBroadcast() es fire-and-forget síncrono: retorna inmediatamente
        // sin importar si existe receptor. withTimeout() no servía de nada aquí
        // y bloqueaba la lógica de fallback: successMethod siempre se ponía a 1
        // aunque el hardware no respondiera, dejando los métodos 2 y 3 inaccesibles.
        //
        // Solución: enviar los tres métodos incondicionalmente.
        // El sistema descarta silenciosamente los broadcasts sin receptor.
        // El hardware que entienda cada acción responderá; los demás la ignorarán.
        ioScope.launch {
            runCatching {
                appContext.sendBroadcast(
                    android.content.Intent(ACTION_XY_LAMP).putExtra("color", hex),
                    PERM_XY_CANBUS
                )
            }
            runCatching {
                appContext.sendBroadcast(
                    android.content.Intent(ACTION_JAN_LED).putExtra("color", hex),
                    PERM_JAN_CANBUS
                )
            }
            runCatching {
                android.provider.Settings.System.putString(
                    appContext.contentResolver, "lamp_color", hex
                )
            }
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "LED color enviado: #$hex")
            }
        }
    }

    /**
     * Reduce la luminosidad de un color multiplicando RGB por [factor].
     * El canal alpha se preserva intacto.
     */
    fun dimColor(color: Int, factor: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color)   * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color)  * factor).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    /**
     * Luminancia percibida (0.0 oscuro – 1.0 claro) según coeficientes ITU-R BT.601.
     * Usado para garantizar contraste mínimo en tema Light.
     */
    fun luminance(color: Int): Double =
        (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
}
