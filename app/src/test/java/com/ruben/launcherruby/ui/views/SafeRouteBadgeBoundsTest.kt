package com.ruben.launcherruby.ui.views

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Geometría pura del hit-test del badge LOG del SafeRouteView. Extraída para poder
 * validar sin framework Android: define qué toques caen sobre el badge (toggle de
 * registro) y cuáles deben pasar al resto del panel (play/pause de música).
 */
class SafeRouteBadgeBoundsTest {

    private val safeRouteSource = File(
        "src/main/java/com/ruben/launcherruby/ui/views/SafeRouteView.kt"
    ).readText()

    // Panel compacto típico del cruise panel: 300x150 px lógicos, densidad 1.0.
    private val width = 300f
    private val height = 150f
    private val density = 1f

    @Test
    fun `compact badge center is a hit`() {
        val bounds = SafeRouteBadgeBounds.resolve(width, height, density, compact = true)
        // Centro compacto: x = w*0.80, y = h*0.56 - 2.
        assertTrue(bounds.contains(width * 0.80f, height * 0.56f - 2f))
    }

    @Test
    fun `point far left of the badge is not a hit`() {
        val bounds = SafeRouteBadgeBounds.resolve(width, height, density, compact = true)
        // Zona del bloque de radar (izquierda) — debe liberar el toque para la música.
        assertFalse(bounds.contains(width * 0.20f, height * 0.56f))
    }

    @Test
    fun `touch padding widens the hit region beyond the drawn badge`() {
        val drawn = SafeRouteBadgeBounds.resolve(width, height, density, compact = true)
        val padded = SafeRouteBadgeBounds.resolve(width, height, density, compact = true, touchPadding = 12f)
        // Un punto justo fuera del badge dibujado, dentro del padding táctil.
        val justOutsideY = drawn.centerY + drawn.halfHeight + 6f
        assertFalse(drawn.contains(drawn.centerX, justOutsideY))
        assertTrue(padded.contains(drawn.centerX, justOutsideY))
    }

    @Test
    fun `large badge sits near the bottom center across dashboard sizes`() {
        // Classic Dashboard (h = 180f)
        val boundsClassic = SafeRouteBadgeBounds.resolve(260f, 180f, density, compact = false)
        assertTrue(boundsClassic.contains(260f * 0.5f, boundsClassic.centerY))
        assertFalse(boundsClassic.contains(260f * 0.5f, 20f))

        // Card / BHome Dashboard (h = 220f)
        val boundsCard = SafeRouteBadgeBounds.resolve(380f, 220f, density, compact = false)
        assertTrue(boundsCard.contains(380f * 0.5f, boundsCard.centerY))
        assertFalse(boundsCard.contains(380f * 0.5f, 20f))
    }

    @Test
    fun `compact radar text avoids the drawn badge at 300 by 110 dp`() {
        val text = SafeRouteCompactTextLayout.resolve(300f, 110f, density)
        val badge = SafeRouteBadgeBounds.resolve(300f, 110f, density, compact = true)

        assertTrue(text.right < badge.centerX - badge.halfWidth)
        assertFalse(text.intersects(badge))
        assertEquals(8f, badge.centerX - badge.halfWidth - text.right, 0.001f)
    }

    @Test
    fun radarAvailabilityIsResolvedBeforeDrawingAndTruncatedBeforeTheFrame() {
        val drawSource = sourceBlock("override fun onDraw") +
            sourceBlock("private fun drawCompact") +
            sourceBlock("private fun drawLarge")
        val updateTextSource = sourceBlock("private fun updateRadarText")
        val setDataSource = sourceBlock("internal fun setData")
        val accessibilitySource = sourceBlock("private fun updateContentDescription")

        assertFalse(drawSource.contains("SafeRouteRadarPresentation.resolve"))
        assertFalse(drawSource.contains("ellipsize("))
        assertTrue(updateTextSource.contains("ellipsize("))
        assertTrue(setDataSource.contains("SafeRouteRadarPresentation.resolve"))
        assertTrue(accessibilitySource.contains("radarPresentation.contentDescription"))
        assertFalse(safeRouteSource.contains("canvas.drawText(\"VÍA LIBRE\""))
    }

    private fun sourceBlock(signature: String): String {
        val signatureStart = safeRouteSource.indexOf(signature)
        assertTrue("Missing source signature: $signature", signatureStart >= 0)
        val bodyStart = safeRouteSource.indexOf('{', signatureStart)
        assertTrue("Missing source body: $signature", bodyStart >= 0)

        var depth = 0
        for (index in bodyStart until safeRouteSource.length) {
            when (safeRouteSource[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return safeRouteSource.substring(signatureStart, index + 1)
                }
            }
        }
        throw AssertionError("Unclosed source body: $signature")
    }
}
