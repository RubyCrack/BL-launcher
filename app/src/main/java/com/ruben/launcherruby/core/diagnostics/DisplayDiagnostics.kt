package com.ruben.launcherruby.core.diagnostics

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import java.io.File
import java.util.Locale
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
    private const val DRM_PATH = "/sys/class/drm"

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
            get() = if (realHeight > 0) String.format(Locale.US, "%.3f", realWidth.toFloat() / realHeight) else "--"

        /** Píxeles no cuadrados (xdpi vs ydpi >5%) → estiramiento anamórfico probable. */
        val pixelesNoCuadrados: Boolean
            get() = xdpi > 0f && ydpi > 0f && abs(xdpi - ydpi) / maxOf(xdpi, ydpi) > 0.05f

        /** Lado de carátula que la pantalla pide (cardAlbum ≈ 42% del ancho real). */
        val albumArtTargetPx: Int
            get() = (realWidth * 0.42f).roundToInt()
    }

    fun inspect(context: Context): DisplayInfo = inspect(
        context = context,
        fb0ModesFile = File("/sys/class/graphics/fb0/modes"),
        fb0VirtualSizeFile = File("/sys/class/graphics/fb0/virtual_size"),
        drmDir = File(DRM_PATH)
    )

    @Suppress("DEPRECATION")
    internal fun inspect(
        context: Context,
        fb0ModesFile: File = File("/sys/class/graphics/fb0/modes"),
        fb0VirtualSizeFile: File = File("/sys/class/graphics/fb0/virtual_size"),
        drmDir: File = File(DRM_PATH)
    ): DisplayInfo {
        val metrics = DisplayMetrics()
        runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealMetrics(metrics)
        }
        return DisplayInfo(
            realWidth = metrics.widthPixels,
            realHeight = metrics.heightPixels,
            densityDpi = metrics.densityDpi,
            density = metrics.density,
            xdpi = metrics.xdpi,
            ydpi = metrics.ydpi,
            fb0Modes = readSys(fb0ModesFile),
            fb0VirtualSize = readSys(fb0VirtualSizeFile),
            drmModes = readFirstDrmModes(drmDir)
        )
    }

    private fun readSys(file: File): String? =
        runCatching { file.readText().trim().replace("\n", " ") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

    /** Primer conector DRM con modos (panel embebido). Puede no existir/no ser legible. */
    internal fun readFirstDrmModes(drmDir: File = File(DRM_PATH)): String? =
        runCatching { drmDir.listFiles() }.getOrNull()
            ?.firstNotNullOfOrNull { connector ->
                readSys(File(connector, "modes"))?.let { "${connector.name}: $it" }
            }

    /** Build.MODEL/PRODUCT — a veces delata el panel real del fabricante. */
    fun buildTag(): String = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.PRODUCT})"
}
