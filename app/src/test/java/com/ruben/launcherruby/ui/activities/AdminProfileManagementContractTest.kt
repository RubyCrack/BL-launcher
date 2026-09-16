package com.ruben.launcherruby.ui.activities

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminProfileManagementContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/AdminActivity.kt"
    ).readText()
    private val layout = File("src/main/res/layout/activity_admin.xml").readText()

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
    fun saveValidatesAndPersistsProfileFieldsSynchronously() {
        val save = methodBody("guardarCambios")

        assertTrue(save.contains("editNombrePapa.text.toString().trim()"))
        assertTrue(save.contains("editNombreRuben.text.toString().trim()"))
        assertTrue(save.contains("nP.isEmpty() || nR.isEmpty()"))
        listOf(
            "Prefs.Key.NOMBRE_PAPA",
            "Prefs.Key.NOMBRE_RUBEN",
            "Prefs.Key.PERFIL_POR_DEFECTO",
            "Prefs.Key.PKG_PAPA",
            "Prefs.Key.PKG_RUBEN",
            "AlertUtils.show(this, getString(R.string.toast_guardados))",
            "finish()"
        ).forEach { statement ->
            assertTrue("guardarCambios must keep $statement", save.contains(statement))
        }
        assertFalse("guardarCambios must not launch asynchronous work", save.contains("lifecycleScope.launch"))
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
            "DispatcherProvider.io",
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

    private fun methodBody(name: String): String {
        val start = source.indexOf("private fun $name(")
        require(start >= 0) { "Missing method $name" }
        val openingBrace = source.indexOf('{', start)
        require(openingBrace >= 0) { "Missing body for $name" }

        var depth = 0
        for (index in openingBrace until source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(openingBrace, index + 1)
                }
            }
        }
        error("Unclosed body for $name")
    }
}
