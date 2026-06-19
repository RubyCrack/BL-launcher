package com.ruben.launcherruby.core.diagnostics

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Datos de pantalla para el diagnóstico, pensados para destapar el típico engaño de las
 * head-units chinas: "Full HD" que en realidad es un framebuffer 1280×720 (o un panel
 * 1024×600 estirado).
 *
 * Tres capas distintas, que NO tienen por qué coincidir:
 *  - real*: lo que Android renderiza (framebuffer, vía getRealMetrics). Es lo que ve CPU-Z.
 *  - xdpi/ydpi: densidad física que reporta el driver. Si difieren entre sí, los píxeles no
 *    son cuadrados → la imagen está estirada en un eje.
 *  - fb0Modes / fb0VirtualSize: lo que el kernel cree del panel (`/sys/class/graphics/fb0`).
 *    Si el modo del kernel ≠ framebuffer de Android, hay un escalador por medio.
 *
 * La verdad del panel FÍSICO no es medible por software de forma fiable en estas ROMs; para
 * eso hace falta regla + test visual (ver notas del diagnóstico).
 */
object DisplayDiagnostics {

    data class DisplayInfo(
        val realWidth: Int,
        val realHeight: Int,
        val densityDpi: Int,
        val density: Float,
        val xdpi: Float,
        val ydpi: Float,
        val fb0Modes: String?,
        val fb0VirtualSize: String?,
        val drmModes: String?
    ) {
        val aspect: String
            get() = if (realHeight > 0) String.format("%.3f", realWidth.toFloat() / realHeight) else "--"

        /** Píxeles no cuadrados (xdpi vs ydpi >5%) → estiramiento anamórfico probable. */
        val pixelesNoCuadrados: Boolean
            get() = xdpi > 0f && ydpi > 0f && abs(xdpi - ydpi) / maxOf(xdpi, ydpi) > 0.05f

        /** Lado de carátula que la pantalla pide (cardAlbum ≈ 42% del ancho real). */
        val albumArtTargetPx: Int
            get() = (realWidth * 0.42f).roundToInt()
    }

    @Suppress("DEPRECATION")
    fun inspect(context: Context): DisplayInfo {
        val metrics = DisplayMetrics()
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.defaultDisplay.getRealMetrics(metrics)
        }
        return DisplayInfo(
            realWidth = metrics.widthPixels,
            realHeight = metrics.heightPixels,
            densityDpi = metrics.densityDpi,
            density = metrics.density,
            xdpi = metrics.xdpi,
            ydpi = metrics.ydpi,
            fb0Modes = readSys("/sys/class/graphics/fb0/modes"),
            fb0VirtualSize = readSys("/sys/class/graphics/fb0/virtual_size"),
            drmModes = readFirstDrmModes()
        )
    }

    private fun readSys(path: String): String? =
        runCatching { File(path).readText().trim().replace("\n", " ") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

    /** Primer conector DRM con modos (panel embebido). Puede no existir/no ser legible. */
    private fun readFirstDrmModes(): String? = runCatching {
        File("/sys/class/drm").listFiles()
            ?.firstOrNull { File(it, "modes").let { m -> m.exists() && m.readText().isNotBlank() } }
            ?.let { "${it.name}: ${File(it, "modes").readText().trim().replace("\n", " ")}" }
    }.getOrNull()

    /** Build.MODEL/PRODUCT — a veces delata el panel real del fabricante. */
    fun buildTag(): String = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.PRODUCT})"
}
