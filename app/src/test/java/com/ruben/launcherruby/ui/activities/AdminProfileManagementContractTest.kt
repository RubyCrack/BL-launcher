package com.ruben.launcherruby.ui.activities

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminProfileManagementContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/AdminActivity.kt"
    ).readText()
    private val layout = File("src/main/res/layout/activity_admin.xml").readText()

    @Test
    fun adminUsesResourceTextInterAndAccessibleTouchTargets() {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/layout/activity_admin.xml"))
        val nodes = document.getElementsByTagName("*")
        val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/values/strings.xml")).getElementsByTagName("string")
        val names = (0 until strings.length).map { (strings.item(it) as Element).getAttribute("name") }.toSet()
        assertFalse(layout.contains("tools:ignore"))
        for (index in 0 until nodes.length) {
            val view = nodes.item(index) as Element
            for (name in listOf("text", "hint", "contentDescription")) {
                val value = view.getAttribute("android:$name")
                if (value.isBlank()) continue
                assertTrue("Literal $name: $value", value.startsWith("@string/"))
                assertTrue("Missing $value", value.removePrefix("@string/") in names)
            }
            if (view.tagName in listOf("TextView", "EditText", "RadioButton", "com.google.android.material.button.MaterialButton")) {
                assertEquals("@font/inter", view.getAttribute("android:fontFamily"))
                assertEquals("false", view.getAttribute("android:includeFontPadding"))
            }
        }
        for (id in listOf("btnGuardar", "btnVolver")) {
            assertTrue(openingTag(id).contains("android:layout_height=\"64dp\""))
        }
        for (id in listOf("radioPapaDefault", "radioRubenDefault", "radioNoneDefault")) {
            assertTrue(openingTag(id).contains("android:layout_height=\"48dp\""))
        }
        for (id in listOf("imgPapaAdmin", "imgRubenAdmin", "framePapaAdmin", "frameRubenAdmin")) {
            assertTrue(openingTag(id).contains("android:contentDescription=\"@string/"))
        }
        assertTrue(layout.indexOf("@+id/adminContrastScrim") > layout.indexOf("@+id/backgroundGradient"))
        assertTrue(layout.indexOf("@+id/adminContrastScrim") < layout.indexOf("@+id/txtAdminTitle"))
    }

    @Test
    fun glassLabelsAndSaveButtonHaveSafeContrastEvenOverWhiteWallpaper() {
        fun color(value: String) = value.removePrefix("#").toLong(16)
        fun blend(foreground: Long, background: Long): Long {
            val alpha = (foreground shr 24 and 255) / 255.0
            return listOf(16, 8, 0).fold(0xFF000000L) { result, shift ->
                val channel = ((foreground shr shift and 255) * alpha + (background shr shift and 255) * (1 - alpha)).toLong()
                result or (channel shl shift)
            }
        }
        fun luminance(value: Long): Double = listOf(16 to 0.2126, 8 to 0.7152, 0 to 0.0722).sumOf { (shift, weight) ->
            val channel = (value shr shift and 255) / 255.0
            weight * if (channel <= 0.04045) channel / 12.92 else Math.pow((channel + 0.055) / 1.055, 2.4)
        }
        fun contrast(text: Long, surface: Long): Double {
            val foreground = luminance(blend(text, surface))
            val background = luminance(surface)
            return (maxOf(foreground, background) + 0.05) / (minOf(foreground, background) + 0.05)
        }
        val scrim = Regex("android:background=\"(#[A-Fa-f0-9]+)\"").find(openingTag("adminContrastScrim"))!!.groupValues[1]
        val card = Regex("app:cardBackgroundColor=\"(#[A-Fa-f0-9]+)\"").find(layout)!!.groupValues[1]
        val surface = blend(color(card), blend(color(scrim), 0xFFFFFFFF))
        for (text in Regex("android:textColor(?:Hint)?=\"(#[A-Fa-f0-9]+)\"").findAll(layout)) {
            val hex = text.groupValues[1].let { if (it.length == 7) "#FF" + it.drop(1) else it }
            assertTrue("Insufficient contrast: $hex", contrast(color(hex), surface) >= 4.5)
        }
        val save = Regex("app:backgroundTint=\"(#[A-Fa-f0-9]+)\"").find(openingTag("btnGuardar"))!!.groupValues[1]
        assertTrue(contrast(0xFFFFFFFF, color("#FF" + save.drop(1))) >= 4.5)
        assertFalse(source.contains("setTextColor"))
    }

    @Test
    fun adminActivityDoesNotOwnLocationOrNetworkMachinery() {
        listOf(
            "editUbicacion",
            "ubicacion",
            "Ubicación",
            "TextWatcher",
            "Editable",
            "Geocoder",
            "Nominatim",
            "nominatim",
            "OkHttp",
            "Request",
            "JSONArray",
            "TimeUnit",
            "ArrayAdapter",
            "searchJob",
            "httpClient",
            "Uri",
            "resolverYGuardarCoordenadas",
            "resolverCoordenadas",
            "geocoderConTimeout",
            "obtenerDireccionGeocoder",
            "fallbackCoordenadasNominatim",
            "guardarLatLon",
            "ejecutarBusquedaRemota",
            "buscarSugerenciasUbicacion",
            "parsearResultadosUbicacion",
            "UBICACION_NOM",
            "LAT_DEFAULT",
            "LON_DEFAULT",
            "withTimeoutOrNull",
            "nominatim.openstreetmap.org"
        ).forEach { symbol ->
            assertFalse("AdminActivity must not reference $symbol", source.contains(symbol))
        }

        listOf("editUbicacion", "AutoCompleteTextView", "Ubicación").forEach { symbol ->
            assertFalse("activity_admin must not expose $symbol", layout.contains(symbol))
        }
        assertFalse(
            "activity_admin must not contain the former location-card id",
            Regex("@\\+id/layoutBottom(?:[\\\"'])").containsMatchIn(layout)
        )
    }

    @Test
    fun profileControlsAndSystemLauncherSelectorRemainAvailable() {
        listOf(
            "editNombrePapa",
            "editNombreRuben",
            "imgPapaAdmin",
            "imgRubenAdmin",
            "framePapaAdmin",
            "frameRubenAdmin",
            "radioPapaDefault",
            "radioRubenDefault",
            "radioNoneDefault",
            "btnSelectorManual",
            "btnGuardar",
            "btnVolver"
        ).forEach { viewId ->
            assertTrue("activity_admin must keep $viewId", layout.contains("@+id/$viewId"))
        }

        val manualButton = openingTag("btnSelectorManual")
        assertTrue(manualButton.contains("android:layout_height=\"54dp\""))
        assertTrue(
            "manual selector must remain below default-profile controls",
            layout.indexOf("@+id/btnSelectorManual") > layout.indexOf("@+id/radioNoneDefault")
        )

        listOf(
            "Prefs.Key.NOMBRE_PAPA",
            "Prefs.Key.NOMBRE_RUBEN",
            "Prefs.Key.FOTO_PAPA",
            "Prefs.Key.FOTO_RUBEN",
            "Prefs.Key.PERFIL_POR_DEFECTO",
            "Prefs.Key.PKG_PAPA",
            "Prefs.Key.PKG_RUBEN",
            "DispatcherProvider.telemetry",
            "DispatcherProvider.storage",
            "Intent.ACTION_MAIN",
            "Intent.CATEGORY_HOME",
            "Intent.createChooser"
        ).forEach { token ->
            assertTrue("AdminActivity must keep $token", source.contains(token))
        }
        assertTrue(source.contains("binding.btnSelectorManual.setOnClickListener"))
    }

    private fun openingTag(viewId: String): String =
        Regex("<[^>]*android:id=\"@\\+id/$viewId\"[^>]*>", RegexOption.DOT_MATCHES_ALL)
            .find(layout)
            ?.value
            .orEmpty()

}
