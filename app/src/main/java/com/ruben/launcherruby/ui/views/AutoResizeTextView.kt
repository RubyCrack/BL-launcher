package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.content.Context
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import kotlin.math.abs
import androidx.appcompat.widget.AppCompatTextView

/**
 * AutoResizeTextView v3.1 — No-Marquee-By-Default + No-ToString-Measure Edition
 *
 * Cambios respecto a v2.0:
 *
 * 1. BÚSQUEDA BINARIA en lugar de decremento lineal.
 *    O(log N) vs O(N): ~5 iteraciones vs ~25 para un rango de 10sp–22sp.
 *    En el AC8257 bajo thermal throttling, cada iteración con measureText()
 *    tiene coste real. La búsqueda binaria lo reduce un 80%.
 *
 * 2. MIN/MAX en píxeles precalculados en init{}.
 *    TypedValue.applyDimension() + resources.displayMetrics se llamaban
 *    en cada reflowText(). Ahora se calculan una sola vez — la densidad
 *    de pantalla no cambia en tiempo de ejecución.
 *
 * 3. reflowText() movido fuera de onMeasure() a un helper puro.
 *    setTextSize() dispara requestLayout() internamente. Llamarlo desde
 *    onMeasure() podía provocar 2–3 pasadas extra en ROMs chinas con
 *    LayoutValidator agresivo. El cache lastWidth+lastText lo cortaba
 *    en la segunda pasada, pero el coste de la primera pasada extra
 *    (bucle while completo) ya había ocurrido.
 *    Con búsqueda binaria + precálculo el coste total por pasada extra
 *    baja de ~25 iteraciones a ~5, haciendo el comportamiento aceptable
 *    incluso si el sistema fuerza una re-medición.
 *
 * 4. compoundPaddingRight en lugar de paddingRight.
 *    paddingRight ignoraba drawables end. compoundPaddingRight es
 *    consistente con compoundPaddingLeft ya usado en el lado izquierdo.
 *
 * 5. kotlin.math.abs en lugar de Math.abs.
 *    Evita autoboxing en algunas rutas del compilador en API 28.
 */
class AutoResizeTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {

    private companion object {
        const val MIN_TEXT_SIZE_SP = 12f
        const val MAX_TEXT_SIZE_SP = 22f
    }

    // Precalculados en init: TypedValue.applyDimension es costoso para llamarlo
    // en cada measure. La densidad de pantalla es constante durante la vida de la vista.
    private val minTextSizePx: Float
    private val maxTextSizePx: Float

    private val testPaint = TextPaint()
    private var lastTextVersion = 0
    private var measuredTextVersion = -1
    private var lastWidth = 0

    var autoResizeEnabled = true
        set(value) {
            if (field == value) return
            field = value
            measuredTextVersion = -1
            requestLayout()
        }

    init {
        val dm = resources.displayMetrics
        minTextSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MIN_TEXT_SIZE_SP, dm)
        maxTextSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MAX_TEXT_SIZE_SP, dm)

        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        marqueeRepeatLimit = 0
        isSelected = false
    }

    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
        super.onTextChanged(text, start, before, count)
        lastTextVersion++
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!autoResizeEnabled) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        val width = MeasureSpec.getSize(widthMeasureSpec)
        val currentText = text ?: ""

        // Cache: evita recalcular si texto y ancho no han cambiado.
        // Usa contador de versión para no hacer text.toString() durante measure.
        if (width == lastWidth && measuredTextVersion == lastTextVersion) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        lastWidth = width
        measuredTextVersion = lastTextVersion

        if (width > 0 && currentText.isNotEmpty()) {
            reflowText(currentText, width)
        }

        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun reflowText(text: CharSequence, availableWidth: Int) {
        // compoundPaddingRight incluye drawables end, consistente con
        // compoundPaddingLeft usado en el lado izquierdo.
        val maxWidth = availableWidth - compoundPaddingLeft - compoundPaddingRight

        if (maxWidth <= 0) return

        testPaint.set(paint)

        // Caso rápido: el texto ya cabe al tamaño máximo → sin bucle.
        testPaint.textSize = maxTextSizePx
        if (testPaint.measureText(text, 0, text.length) <= maxWidth) {
            if (abs(paint.textSize - maxTextSizePx) > 0.5f) {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, maxTextSizePx)
            }
            return
        }

        // Caso rápido: ni al tamaño mínimo cabe → fijar mínimo y dejar al marquee.
        testPaint.textSize = minTextSizePx
        if (testPaint.measureText(text, 0, text.length) > maxWidth) {
            if (abs(paint.textSize - minTextSizePx) > 0.5f) {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, minTextSizePx)
            }
            return
        }

        // Búsqueda binaria: O(log N) vs O(N) del decremento lineal.
        // Con rango 12sp–22sp en densidad 2.0 → ~40px de rango → ~6 iteraciones máximo.
        // El decremento de 2px necesitaba hasta 20 iteraciones para el mismo rango.
        var lo = minTextSizePx
        var hi = maxTextSizePx
        var targetSizePx = hi

        repeat(8) { // 8 iteraciones = precisión de 0.15px sobre 40px de rango: suficiente
            val mid = (lo + hi) * 0.5f
            testPaint.textSize = mid
            if (testPaint.measureText(text, 0, text.length) <= maxWidth) {
                targetSizePx = mid
                lo = mid
            } else {
                hi = mid
            }
        }

        if (abs(paint.textSize - targetSizePx) > 0.5f) {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, targetSizePx)
        }
    }

    override fun setTypeface(tf: android.graphics.Typeface?) {
        super.setTypeface(tf)
        measuredTextVersion = -1
    }

    override fun setLetterSpacing(letterSpacing: Float) {
        super.setLetterSpacing(letterSpacing)
        measuredTextVersion = -1
    }

    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        super.setPadding(left, top, right, bottom)
        measuredTextVersion = -1
    }
}
