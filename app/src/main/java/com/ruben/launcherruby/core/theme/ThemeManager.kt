package com.ruben.launcherruby.core.theme

import com.ruben.launcherruby.core.events.DispatcherProvider
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import androidx.annotation.MainThread
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import java.util.Calendar

object ThemeManager {

    data class ThemeColors(val primary: Int, val secondary: Int, val accent: Int) {
        val accentStateList: ColorStateList = ColorStateList.valueOf(accent)
    }

    private const val TAG = "ThemeManager"
    private const val DEFAULT_THEME = "Dark"

    private const val LUMINANCE_THRESHOLD_LIGHT = 0.6
    // Factores de oscurecimiento del accent para el fondo de temas claros (ver buildHomeBackground)
    private const val ACCENT_BG_TOP_DIM = 0.30f
    private const val ACCENT_BG_BOTTOM_DIM = 0.10f
    private const val HEX_STRING_CAPACITY = 6
    private const val HEX_SHIFT = 4
    private const val HEX_MASK = 0xF
    private const val COLOR_MIN = 0
    private const val COLOR_MAX = 255

    // Scope de nivel de objeto — vive mientras vive el proceso del launcher.
    // SupervisorJob: un fallo en un broadcast de LED no cancela el scope entero.
    private val ioScope = CoroutineScope(SupervisorJob() + DispatcherProvider.telemetry)

    private val themes = mapOf(
        "Light"          to ThemeColors(0xFFE0E5EC.toInt(), 0xFFFFFFFF.toInt(), 0xFF2962FF.toInt()),
        "Dark"           to ThemeColors(0xFF0A0A0A.toInt(), 0xFF000000.toInt(), 0xFFFF3366.toInt()),
        "Sky Glass"      to ThemeColors(0xFF0A192F.toInt(), 0xFF020C1B.toInt(), 0xFF00E5FF.toInt()),
        "Rose Dusk"      to ThemeColors(0xFF2A0A18.toInt(), 0xFF1A050F.toInt(), 0xFFFF2A75.toInt()),
        "Arctic Drive"   to ThemeColors(0xFF15232D.toInt(), 0xFF0B131A.toInt(), 0xFF33B5E5.toInt()),
        "Emerald Night"  to ThemeColors(0xFF05201A.toInt(), 0xFF01100C.toInt(), 0xFF00E676.toInt()),
        "Midnight Drive" to ThemeColors(0xFF1E2124.toInt(), 0xFF171A1D.toInt(), 0xFFFFAB00.toInt()),
        "Sport Red"      to ThemeColors(0xFF240808.toInt(), 0xFF120303.toInt(), 0xFFFF3B30.toInt()),
        "Cyber Purple"   to ThemeColors(0xFF1A0C2E.toInt(), 0xFF0E051B.toInt(), 0xFFAF52DE.toInt())
    )

    fun getThemeColors(themeName: String?): ThemeColors =
        themes[themeName] ?: checkNotNull(themes[DEFAULT_THEME]) {
            "Tema por defecto no registrado: $DEFAULT_THEME"
        }

    val themeNames: Set<String> get() = themes.keys

    /** Publishes the scheduled result through the same key used by all theme consumers. */
    fun syncAutomaticTheme(profilePrefs: ProfilePrefsManager, hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): Boolean {
        if (profilePrefs.getNullableString(Prefs.Key.MODO_OSCURO) != "auto") return false
        val night = NightModePolicy.isScheduledNight(hour,
            profilePrefs.getInt(Prefs.Key.NOCHE_HORA_INI, 21), profilePrefs.getInt(Prefs.Key.NOCHE_HORA_FIN, 7))
        val theme = if (night) "Dark" else "Light"
        if (profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) == theme) return false
        profilePrefs.putString(Prefs.Key.UI_THEME, theme)
        return true
    }

    /**
     * Aplica el tema visual a las vistas proporcionadas.
     *
     * DEBE llamarse desde el Main thread.
     *
     * FIX-CHECK-GUARD: el guard de hilo anterior usaba check() incondicionalmente.
     * check() lanza IllegalStateException en producción igual que en debug — R8
     * no la elimina a menos que esté configurado con -assumenosideeffects, lo cual
     * no es el default. En un head unit automotriz un crash en producción por una
     * violación de threading es peor que la violación en sí: prefiero detectar en
     * debug y loggear en producción. El guard ahora usa Log.isLoggable para seguir
     * el patrón canónico del proyecto (mismo mecanismo que RadarOverlayManager y
     * ThemeManager), activable en campo con:
     * adb shell setprop log.tag.ThemeManager D
     */
    @MainThread
    fun applyTheme(
        themeName: String?,
        animatedBg: AnimatedGradientView?,
        filterImg: ImageView? = null,
        accentViews: List<View>? = null
    ) {
        // FIX-CHECK-GUARD: en debug (Log.isLoggable activo) lanza AssertionError
        // para detectar violaciones de threading durante el desarrollo.
        // En producción logea un warning sin crashear.
        if (Looper.myLooper() != Looper.getMainLooper()) {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                error("applyTheme() debe llamarse desde el Main thread")
            }
            Log.w(TAG, "applyTheme() llamado fuera de Main thread — ignorado")
            return
        }

        val colors = getThemeColors(themeName)

        val primarySoft = colors.primary

        animatedBg?.setColores(primarySoft, colors.secondary)

        // El fondo del Home se construye desde la paleta del tema en vez de tintar una
        // base teal fija con MULTIPLY (que solo oscurecía y hacía que todos los temas se
        // vieran casi negros). Ahora cada tema "tiñe" los huecos entre widgets y las cards
        // transparentes (RPM/Clima) con su propio color. setImageDrawable solo corre en
        // cambio de tema, nunca por frame.
        filterImg?.apply {
            clearColorFilter()
            setImageDrawable(buildHomeBackground(colors))
            alpha = 1f
        }

        val accentTextColor = getSafeAccentTextColor(themeName, colors.accent)
        applyAccentColor(accentViews, colors.accent, accentTextColor, colors.accentStateList)
    }

    /**
     * Determines a safe text color derived from the accent color, ensuring contrast on light backgrounds.
     */
    fun getSafeAccentTextColor(themeName: String?, accentColor: Int): Int {
        return if (themeName == "Light" && luminance(accentColor) > LUMINANCE_THRESHOLD_LIGHT) {
            Color.BLACK
        } else {
            accentColor
        }
    }

    /** Applies the same accent treatment used by [applyTheme] to one safe view. */
    @MainThread
    fun applyAccentToView(view: View?, accentColor: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                error("applyAccentToView() debe llamarse desde el Main thread")
            }
            Log.w(TAG, "applyAccentToView() llamado fuera de Main thread — ignorado")
            return
        }
        val accentTint = ColorStateList.valueOf(accentColor)
        applyAccentToView(view, accentColor, accentTint, accentColor)
    }

    @MainThread
    fun applyAccentColor(
        accentViews: List<View>?,
        accentColor: Int,
        accentTextColor: Int = accentColor,
        accentTint: ColorStateList = ColorStateList.valueOf(accentColor)
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                error("applyAccentColor() debe llamarse desde el Main thread")
            }
            Log.w(TAG, "applyAccentColor() llamado fuera de Main thread — ignorado")
            return
        }
        accentViews?.forEach { view ->
            applyAccentToView(view, accentColor, accentTint, accentTextColor)
        }
    }

    private fun applyAccentToView(
        view: View?,
        accentColor: Int,
        accentTint: ColorStateList,
        accentTextColor: Int
    ) {
        view ?: return
        when (view) {
            is com.google.android.material.progressindicator.BaseProgressIndicator<*> -> view.setIndicatorColor(accentColor)
            is com.ruben.launcherruby.ui.views.HorizontalFillProgressView -> view.setProgressColor(accentColor)
            is com.ruben.launcherruby.ui.views.PillProgressView -> view.setProgressColor(accentColor)
            is ProgressBar -> view.progressTintList = accentTint
            else -> view.backgroundTintList = accentTint
        }
        if (view is android.widget.TextView) view.setTextColor(accentTextColor)
    }

    /**
     * Construye el degradado de fondo del Home a partir de la paleta del tema.
     *
     * Las cards de la derecha (RPM/Clima) son transparentes y su texto es blanco fijo,
     * así que el fondo debe quedar siempre oscuro para conservar contraste. Para temas
     * oscuros/coloreados (Dark, Rose Dusk, Sky Glass…) primary→secondary ya cumple y
     * aporta el tinte del tema. Para temas claros (p. ej. "Light"), cuya paleta es
     * brillante, derivamos un fondo oscuro tintado con el accent: mantiene el "toque"
     * del color elegido sin volver ilegible el texto blanco.
     */
    private fun buildHomeBackground(colors: ThemeColors): GradientDrawable {
        val light = luminance(colors.primary) > LUMINANCE_THRESHOLD_LIGHT
        val top = if (light) dimColor(colors.accent, ACCENT_BG_TOP_DIM) else colors.primary
        val bottom = if (light) dimColor(colors.accent, ACCENT_BG_BOTTOM_DIM) else colors.secondary
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(top, bottom)
        )
    }

    // Tabla de dígitos hex: evita toString(16) + padStart → cero Strings intermedios.
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    private fun colorToHexString(color: Int): String {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return buildString(HEX_STRING_CAPACITY) {
            append(HEX_CHARS[r ushr HEX_SHIFT]); append(HEX_CHARS[r and HEX_MASK])
            append(HEX_CHARS[g ushr HEX_SHIFT]); append(HEX_CHARS[g and HEX_MASK])
            append(HEX_CHARS[b ushr HEX_SHIFT]); append(HEX_CHARS[b and HEX_MASK])
        }
    }

    private const val ACTION_XY_LAMP   = "com.xyauto.canbus.ACTION_LAMP_COLOR"
    private const val ACTION_JAN_LED   = "com.jancar.ivi.ACTION_LED_COLOR"
    private const val PERM_XY_CANBUS   = "com.xyauto.canbus.PERMISSION_LAMP_COLOR"
    private const val PERM_JAN_CANBUS  = "com.jancar.canbus.PERMISSION_LED_COLOR"

    /**
     * Actualiza el color de los LEDs físicos del head unit.
     *
     * Requiere applicationContext para evitar retener Activity.
     * Es seguro llamar desde cualquier hilo — la coroutine corre en ioScope.
     */
    fun updatePhysicalButtonsColor(context: android.content.Context, color: Int) {
        val appContext = context.applicationContext
        val hex = colorToHexString(color)

        // sendBroadcast() es fire-and-forget síncrono: retorna inmediatamente.
        // Los tres métodos se envían incondicionalmente — el sistema descarta
        // broadcasts sin receptor. El hardware que entienda cada acción responde;
        // los demás la ignoran.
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
                // Solo escribir en Settings.System si tenemos WRITE_SETTINGS: sin el guard,
                // putString lanza SecurityException (la traga runCatching, pero es ruido).
                // (Incorporado desde feature/health-diagnostics-batch para que esa rama no
                // conflicte con los cambios de hoy en ThemeManager.)
                if (android.provider.Settings.System.canWrite(appContext)) {
                    android.provider.Settings.System.putString(
                        appContext.contentResolver, "lamp_color", hex
                    )
                }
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
        val r = (Color.red(color)   * factor).toInt().coerceIn(COLOR_MIN, COLOR_MAX)
        val g = (Color.green(color) * factor).toInt().coerceIn(COLOR_MIN, COLOR_MAX)
        val b = (Color.blue(color)  * factor).toInt().coerceIn(COLOR_MIN, COLOR_MAX)
        return Color.argb(a, r, g, b)
    }

    // Coeficientes ITU-R BT.601 para luminancia
    private const val LUMINANCE_RED_WEIGHT = 0.299
    private const val LUMINANCE_GREEN_WEIGHT = 0.587
    private const val LUMINANCE_BLUE_WEIGHT = 0.114
    private const val COLOR_MAX_DOUBLE = 255.0

    /**
     * Luminancia percibida (0.0 oscuro – 1.0 claro) según coeficientes ITU-R BT.601.
     */
    fun luminance(color: Int): Double =
        (LUMINANCE_RED_WEIGHT * Color.red(color) + LUMINANCE_GREEN_WEIGHT * Color.green(color) + LUMINANCE_BLUE_WEIGHT * Color.blue(color)) / COLOR_MAX_DOUBLE

    /**
     * Aclara un color hasta que alcance una luminancia mínima, útil para asegurar contraste
     * sobre fondos oscuros.
     */
    fun ensureMinimumLuminance(color: Int, minLuminance: Double): Int {
        var current = color
        while (luminance(current) < minLuminance) {
            val a = Color.alpha(current)
            val r = (Color.red(current) + 15).coerceAtMost(255)
            val g = (Color.green(current) + 15).coerceAtMost(255)
            val b = (Color.blue(current) + 15).coerceAtMost(255)
            current = Color.argb(a, r, g, b)
            if (r == 255 && g == 255 && b == 255) break
        }
        return current
    }
}
