package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsShellIntegrationContractTest {
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt"
    ).readText()
    private val connectionsController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsConnectionsSectionController.kt"
    ).readText()

    @Test
    fun activityDelegatesSidebarAndConnectionsLifecycle() {
        val onCreate = kotlinBlock(activity, "override fun onCreate(")
        val onResume = kotlinBlock(activity, "override fun onResume()")
        val onPause = kotlinBlock(activity, "override fun onPause()")
        val onDestroy = kotlinBlock(activity, "override fun onDestroy()")

        assertTrue(onCreate.contains("sidebarController.bind("))
        assertOrdered(
            normalizeWhitespace(onResume),
            "settingsConnectionsSectionControllerDelegate.isInitialized()",
            "settingsConnectionsSectionController.onResume()"
        )
        assertOrdered(
            normalizeWhitespace(onPause),
            "settingsConnectionsSectionControllerDelegate.isInitialized()",
            "settingsConnectionsSectionController.onPause()",
            "super.onPause()"
        )
        assertOrdered(
            normalizeWhitespace(onDestroy),
            "settingsGeneralControllerDelegate.isInitialized()",
            "settingsGeneralControllerDelegate.value.dismissDialogs()",
            "settingsConnectionsSectionControllerDelegate.isInitialized()",
            "settingsConnectionsSectionController.clear()",
            "settingsWifiControllerDelegate.isInitialized()",
            "settingsWifiControllerDelegate.value.destroy()",
            "sidebarControllerDelegate.isInitialized()",
            "sidebarController.clear()"
        )
    }

    @Test
    fun onSaveInstanceState_keepsAllFourSavedStateKeys() {
        val onSaveInstanceState = normalizeWhitespace(
            kotlinBlock(activity, "override fun onSaveInstanceState(")
        )

        listOf("seccion", "tab", "nested_tab", "permission_action").forEach { key ->
            assertTrue("Missing saved-state key $key", onSaveInstanceState.contains("\"$key\""))
        }
    }

    @Test
    fun onDestroy_runsSettingsTeardownBeforeSuper() {
        val onDestroy = normalizeWhitespace(kotlinBlock(activity, "override fun onDestroy()"))

        assertTrue(onDestroy.contains("settingsTeardownCoordinator.run("))
        assertOrdered(
            onDestroy,
            "dialogoActivo?.dismiss()",
            "dialogoActivo = null",
            "settingsGeneralControllerDelegate.isInitialized()",
            "settingsMusicControllerDelegate.isInitialized()",
            "settingsAppSelectorControllerDelegate.isInitialized()",
            "settingsConnectionsSectionControllerDelegate.isInitialized()",
            "settingsWifiControllerDelegate.isInitialized()",
            "sidebarControllerDelegate.isInitialized()",
            "tabHostController.clear()",
            "super.onDestroy()"
        )
        assertTrue(
            "super.onDestroy() must remain the final Activity statement",
            onDestroy.endsWith("super.onDestroy()")
        )
    }

    @Test
    fun activityCompositionUsesControllerApisWithoutForwardingHelpers() {
        assertEquals(
            2,
            KotlinSourceContract.occurrences(activity, "settingsImageController::loadImageAsync")
        )
        assertEquals(
            1,
            KotlinSourceContract.occurrences(activity, "settingsUiStyler::dp")
        )
        assertEquals(
            4,
            KotlinSourceContract.occurrences(activity, "settingsUiStyler::applySectionTabState")
        )

        val executable = KotlinSourceContract.code(activity)
        listOf(
            "actualizarTabDisplay",
            "dpSettings",
            "cargarImagenAsync",
            "nombreImagenPerfil",
            "procesarImagenSeleccionada",
            "aplicarBrilloGuardado"
        ).forEach { method ->
            assertFalse(
                "SettingsActivity must not declare forwarding helper $method",
                Regex("\\bfun\\s+${Regex.escape(method)}\\s*\\(").containsMatchIn(executable)
            )
        }
        assertTrue(Regex("\\bfun\\s+aplicarBrillo\\s*\\(").containsMatchIn(executable))
    }

    @Test
    fun imageResultsPreserveProfileNamingKeysAndProcessingFlags() {
        val wallpaper = KotlinSourceContract.rawLambdaBodyAfter(
            activity,
            "private val pickWallpaper = registerForActivityResult"
        )
        val splash = KotlinSourceContract.rawLambdaBodyAfter(
            activity,
            "private val pickSplash = registerForActivityResult"
        )

        StylingSourceContractAssertions.assertTokensOnce(
            wallpaper,
            "settingsImageController.profileImageName(\"wallpaper_custom.jpg\")"
        )
        StylingSourceContractAssertions.assertTokensOnce(
            wallpaper,
            "settingsImageController.processSelectedImage(" +
                "it, settingsImageController.profileImageName(\"wallpaper_custom.jpg\"), " +
                "Prefs.Key.WALLPAPER_PATH, true)"
        )
        StylingSourceContractAssertions.assertTokensOnce(
            splash,
            "settingsImageController.profileImageName(\"splash_custom.jpg\")"
        )
        StylingSourceContractAssertions.assertTokensOnce(
            splash,
            "settingsImageController.processSelectedImage(" +
                "it, settingsImageController.profileImageName(\"splash_custom.jpg\"), " +
                "Prefs.Key.SPLASH_PATH, false)"
        )
    }

    @Test
    fun activityRetainsFrameworkLaunchersRoutesAndPermissionCallback() {
        assertEquals(
            2,
            KotlinSourceContract.occurrences(
                activity,
                "registerForActivityResult(ActivityResultContracts.OpenDocument())"
            )
        )
        assertEquals(
            1,
            KotlinSourceContract.occurrences(
                activity,
                "registerForActivityResult(ActivityResultContracts.OpenDocumentTree())"
            )
        )
        assertTrue(KotlinSourceContract.code(activity).contains("override fun onRequestPermissionsResult("))

        val onCreate = KotlinSourceContract.methodBody(activity, "onCreate")
        StylingSourceContractAssertions.assertOrdered(
            onCreate,
            "SettingsNavigationPolicy.restore(",
            "SettingsNestedNavigationPolicy.restore(",
            "mostrarRuta(route, nestedTab)"
        )
    }

    @Test
    fun onResumeAppliesStoredBrightnessThroughDisplayFacade() {
        val onResume = KotlinSourceContract.methodBody(activity, "onResume")

        assertEquals(
            1,
            KotlinSourceContract.occurrences(
                onResume,
                "settingsDisplayController.applyStoredBrightness()"
            )
        )
        assertFalse(onResume.contains("Prefs.Key.BRILLO_MODO"))
        assertFalse(onResume.contains("Prefs.Key.BRILLO_VALOR"))
    }

    @Test
    fun cachedWifiTabRebindsOnEveryShow() {
        val showWifi = normalizeWhitespace(
            kotlinBlock(connectionsController, "private fun showWifi(")
        )

        assertOrdered(
            showWifi,
            "onShow = { view ->",
            "wifiController.bind(TabConnectionsWifiBinding.bind(view))",
            "null",
            "init = { }"
        )
    }

    private fun assertOrdered(source: String, vararg markers: String) {
        var previous = -1
        markers.forEach { marker ->
            val index = source.indexOf(marker)
            assertTrue("Missing or out-of-order marker: $marker", index > previous)
            previous = index
        }
    }

    private fun normalizeWhitespace(source: String): String =
        source.replace(Regex("\\s+"), " ").trim()

    private fun kotlinBlock(source: String, marker: String): String {
        val markerIndex = source.indexOf(marker)
        require(markerIndex >= 0) { "Missing Kotlin block $marker" }
        val openingBrace = source.indexOf('{', markerIndex)
        require(openingBrace >= 0) { "Missing opening brace for $marker" }
        var depth = 0
        var index = openingBrace
        while (index < source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(openingBrace + 1, index)
                }
            }
            index++
        }
        error("Unclosed Kotlin block $marker")
    }
}
