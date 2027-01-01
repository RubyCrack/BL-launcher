package com.ruben.launcherruby.core.updater

import android.app.Application
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaNotesFormatterTest {

    @Test
    fun nullAndBlankNotesReturnEmpty() {
        assertEquals("", OtaNotesFormatter.format(null).toString())
        assertEquals("", OtaNotesFormatter.format("").toString())
        assertEquals("", OtaNotesFormatter.format("   \n\n  ").toString())
    }

    @Test
    fun versionCodeMetadataIsStripped() {
        val raw = """
            versionCode: 59
            
            Novedades de la actualización.
        """.trimIndent()
        val formatted = OtaNotesFormatter.format(raw).toString()
        assertFalse(formatted.contains("versionCode", ignoreCase = true))
        assertTrue(formatted.contains("Novedades de la actualización."))
    }

    @Test
    fun headersAreStrippedOfHashesAndFormattedWithStyles() {
        val raw = """
            # Título Principal
            ## Sección Primera
            ### Subsección Detalle
        """.trimIndent()
        val result = OtaNotesFormatter.format(raw)
        val text = result.toString()

        assertFalse(text.contains("#"))
        assertTrue(text.contains("Título Principal"))
        assertTrue(text.contains("Sección Primera"))
        assertTrue(text.contains("Subsección Detalle"))

        val spanned = result as Spanned
        val styleSpans = spanned.getSpans(0, spanned.length, StyleSpan::class.java)
        assertTrue(styleSpans.any { it.style == Typeface.BOLD })
        val sizeSpans = spanned.getSpans(0, spanned.length, RelativeSizeSpan::class.java)
        assertTrue(sizeSpans.isNotEmpty())
    }

    @Test
    fun horizontalRulesAreCleanlyOmittedWithoutLeakingDashes() {
        val raw = """
            Cabecera
            ---
            Contenido
            ***
            Final
        """.trimIndent()
        val text = OtaNotesFormatter.format(raw).toString()
        assertFalse(text.contains("---"))
        assertFalse(text.contains("***"))
        assertTrue(text.contains("Cabecera"))
        assertTrue(text.contains("Contenido"))
        assertTrue(text.contains("Final"))
    }

    @Test
    fun bulletPointsAreReplacedWithCleanBulletSymbols() {
        val raw = """
            - **Robustez eMMC:** Reserva de 128 MiB.
            * **Conectividad:** Enlace OBD optimizado.
        """.trimIndent()
        val result = OtaNotesFormatter.format(raw)
        val text = result.toString()

        assertFalse(text.contains("**"))
        assertTrue(text.contains("• Robustez eMMC: Reserva de 128 MiB."))
        assertTrue(text.contains("• Conectividad: Enlace OBD optimizado."))

        val spanned = result as Spanned
        val boldSpans = spanned.getSpans(0, spanned.length, StyleSpan::class.java)
            .filter { it.style == Typeface.BOLD }
        assertTrue(boldSpans.isNotEmpty())
    }

    @Test
    fun githubAlertTagsAreSuppressedAndQuotesAreItalicized() {
        val raw = """
            > [!NOTE]
            > Canal Beta. Entrega preliminar.
        """.trimIndent()
        val result = OtaNotesFormatter.format(raw)
        val text = result.toString()

        assertFalse(text.contains("[!NOTE]"))
        assertFalse(text.contains(">"))
        assertTrue(text.contains("Canal Beta. Entrega preliminar."))

        val spanned = result as Spanned
        val italicSpans = spanned.getSpans(0, spanned.length, StyleSpan::class.java)
            .filter { it.style == Typeface.ITALIC }
        assertTrue(italicSpans.isNotEmpty())
    }

    @Test
    fun inlineCodeAndLinksAreCleanlyFormatted() {
        val raw = "Exporta a `canPerf` según [documentación](https://github.com/repo)."
        val result = OtaNotesFormatter.format(raw)
        val text = result.toString()

        assertFalse(text.contains("`"))
        assertFalse(text.contains("https://github.com/repo"))
        assertTrue(text.contains("Exporta a canPerf según documentación."))

        val spanned = result as Spanned
        val monospaceSpans = spanned.getSpans(0, spanned.length, TypefaceSpan::class.java)
        assertTrue(monospaceSpans.any { it.family == "monospace" })
        val boldSpans = spanned.getSpans(0, spanned.length, StyleSpan::class.java)
            .filter { it.style == Typeface.BOLD }
        assertTrue(boldSpans.isNotEmpty())
    }

    @Test
    fun snakeCaseInsideInlineCodeIsNotConvertedToItalics() {
        val raw = "Activa `OTA_PREPARE_ON_START` y *énfasis*."
        val formatted = OtaNotesFormatter.format(raw)
        val text = formatted.toString()
        assertTrue(text.contains("OTA_PREPARE_ON_START"))
        assertTrue(text.contains("énfasis"))
        val monospace = (formatted as Spanned).getSpans(0, formatted.length, TypefaceSpan::class.java)
        assertTrue(monospace.any { it.family == "monospace" })
    }

    @Test
    fun rawHtmlEntitiesAreSafelyEscaped() {
        val raw = "- Soporte para voltajes < 12V & adaptadores."
        val text = OtaNotesFormatter.format(raw).toString()

        assertTrue(text.contains("< 12V"))
        assertTrue(text.contains("& adaptadores"))
        assertFalse(text.contains("&lt;"))
        assertFalse(text.contains("&amp;"))
    }

    @Test
    fun singleLongLineDoesNotLeaveHalfAnEmojiAtTheDisplayLimit() {
        val prefix = "a".repeat(2399)
        val text = OtaNotesFormatter.format(prefix + "🚗 GPS").toString()
        assertEquals(prefix, text.substringBefore('\n'))
        assertTrue(text.endsWith("… (continúa en notas de versión)"))
    }

    @Test
    fun longNotesAreCleanlyTruncatedWithoutCuttingWords() {
        val item = "- **Característica:** Descripción detallada de la función.\n"
        val raw = item.repeat(80) // > 4000 chars
        val text = OtaNotesFormatter.format(raw).toString()

        assertTrue(text.length < 3000)
        assertTrue(text.endsWith("… (continúa en notas de versión)"))
        // Verifies truncation occurred at clean line boundary
        assertFalse(text.contains("Caract…"))
    }
}
