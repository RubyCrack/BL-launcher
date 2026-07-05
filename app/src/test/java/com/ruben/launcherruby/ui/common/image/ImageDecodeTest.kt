package com.ruben.launcherruby.ui.common.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Garantía del cálculo de inSampleSize: la regresión que pixelaba los avatares era
 * decodificar por DEBAJO del tamaño mostrado. El invariante clave: el lado mayor
 * decodificado debe quedar SIEMPRE >= reqPx (nunca upscaling) y ser una potencia de 2.
 */
class ImageDecodeTest {

    private fun decodedMax(srcMax: Int, reqPx: Int): Int {
        val sample = ImageDecode.calcularInSampleSize(srcMax, srcMax, reqPx)
        return srcMax / sample
    }

    @Test fun nuncaDecodificaPorDebajoDelTamanoPedido() {
        val fuentes = listOf(300, 500, 640, 800, 900, 1024, 1200, 2000, 3000, 4096)
        val objetivos = listOf(160, 180, 256, 320, 360, 480)
        for (src in fuentes) for (req in objetivos) {
            val decoded = decodedMax(src, req)
            // Si la fuente ya es menor que lo pedido, no se puede ampliar: sample=1 (sin tocar).
            if (src >= req) {
                assertTrue(
                    "src=$src req=$req decodificó a $decoded (< $req → pixelaría)",
                    decoded >= req
                )
            } else {
                assertEquals("Fuente $src < req $req: no debe submuestrear", src, decoded)
            }
        }
    }

    @Test fun inSampleSizeEsPotenciaDe2() {
        listOf(640, 800, 1024, 1500, 3000).forEach { src ->
            val sample = ImageDecode.calcularInSampleSize(src, src, 256)
            assertTrue("sample=$sample no es potencia de 2", sample > 0 && (sample and (sample - 1)) == 0)
        }
    }

    @Test fun fuentePequenaNoSeSubmuestrea() {
        // 200px de fuente para una vista de 360px: sample debe ser 1 (no encoger lo ya pequeño).
        assertEquals(1, ImageDecode.calcularInSampleSize(200, 200, 360))
    }

    @Test fun antiguoCalculo_pixelaba_nuevoNo() {
        // Caso real del bug: foto 1100px, avatar 180dp a densidad 2.0 → 360px de pantalla.
        // Antiguo: 1100/256 = 4 (redondeado a pot. de 2) → 275px < 360 → PIXELA.
        // Nuevo: garantiza >= 360.
        val req = 360
        val decoded = decodedMax(1100, req)
        assertTrue("nuevo cálculo decodificó $decoded (< $req)", decoded >= req)
    }
}
