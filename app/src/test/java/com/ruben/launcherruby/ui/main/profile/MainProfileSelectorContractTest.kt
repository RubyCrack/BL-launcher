package com.ruben.launcherruby.ui.main.profile

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainProfileSelectorContractTest {
    private val main = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt"
    ).readText()
    private val layout = File("src/main/res/layout/activity_main.xml").readText()

    @Test
    fun selectorDoesNotOwnMusicWeatherOrSpeedMachinery() {
        listOf(
            "MusicManager",
            "WeatherManager",
            "MainSpeedController",
            "AndroidSpeedLocationSource",
            "ACCESS_FINE_LOCATION",
            "musicManager",
            "weatherManager",
            "speedController",
            "iconJob",
            "collectLatest",
            "repeatOnLifecycle",
            "iniciarGPSSiTienePermiso",
            "detenerGPS",
            "txtTiempo",
            "txtVelocidad",
            "iconoMusica",
            "txtCancion",
            "txtArtista",
            "btnMusicaAnterior",
            "btnMusicaSiguiente"
        ).forEach { symbol ->
            assertFalse("MainActivity must not reference $symbol", main.contains(symbol))
        }
    }

    @Test
    fun layoutDoesNotExposeMusicWeatherOrSpeedViews() {
        listOf(
            "txtTiempo",
            "txtVelocidad",
            "iconoMusica",
            "txtCancion",
            "txtArtista",
            "btnMusicaAnterior",
            "btnMusicaSiguiente",
            "widgetMusica"
        ).forEach { viewId ->
            assertFalse("activity_main must not contain $viewId", layout.contains(viewId))
        }
    }

    @Test
    fun selectorKeepsProfilesAndAdminSettingsControls() {
        listOf(
            "btnPapa",
            "btnRuben",
            "imgPerfilPapa",
            "imgPerfilRuben",
            "adminPerfiles",
            "btnConfiguracion",
            "contenedorAcciones"
        ).forEach { viewId ->
            assertTrue("activity_main must keep $viewId", layout.contains("@+id/$viewId"))
        }
        assertTrue(openingTag("adminPerfiles").contains("android:layout_height=\"54dp\""))
        assertTrue(openingTag("btnConfiguracion").contains("android:layout_height=\"54dp\""))
        assertTrue(openingTag("btnConfiguracion").contains("android:contentDescription=\"@string/settings_title\""))
        assertTrue(openingTag("fecha").contains("android:textColor=\"#DDFFFFFF\""))
        assertTrue(openingTag("txtAutoLaunchCountdown").contains("android:textColor=\"#DDFFFFFF\""))
        assertTrue(main.contains("AdminActivity::class.java"))
        assertTrue(main.contains("SettingsActivity::class.java"))
    }

    private fun openingTag(viewId: String): String =
        Regex("""<[^>]*android:id="@\+id/$viewId"[^>]*>""", RegexOption.DOT_MATCHES_ALL)
            .find(layout)
            ?.value
            .orEmpty()
}
