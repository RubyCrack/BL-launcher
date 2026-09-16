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
    private val systemController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsSystemSectionController.kt"
    ).readText()
    private val connectionsController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsConnectionsSectionController.kt"
    ).readText()
    private val appearanceController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsAppearanceSectionController.kt"
    ).readText()
    private val themeController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeController.kt"
    ).readText()
    private val imageController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsImageController.kt"
    ).readText()
    private val userController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsUserController.kt"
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
            "settingsHealthActionsControllerDelegate.isInitialized()",
            "settingsConnectionsSectionControllerDelegate.isInitialized()",
            "settingsWifiControllerDelegate.isInitialized()",
            "sidebarControllerDelegate.isInitialized()",
            "tabHostController.clear()",
            "super.onDestroy()"
        )
        assertTrue(
            "super.onDestroy() must remain the final statement inside finally",
            onDestroy.endsWith("finally { super.onDestroy() }")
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
    fun imageResultUsesWallpaperSpecificProcessing() {
        val wallpaper = KotlinSourceContract.rawLambdaBodyAfter(
            activity,
            "private val pickWallpaper = registerForActivityResult"
        )

        StylingSourceContractAssertions.assertTokensOnce(
            wallpaper,
            "settingsImageController.processSelectedWallpaper(" +
                "it, settingsImageController.profileImageName(\"wallpaper_custom.jpg\"))"
        )
        assertFalse(activity.contains("pickSplash"))
        assertFalse(activity.contains("Prefs.Key.SPLASH_PATH"))
        listOf(appearanceController, themeController, imageController).forEach { controller ->
            listOf("Splash", "splash", "isWallpaper").forEach { obsoleteToken ->
                assertFalse("Settings background controllers must not contain $obsoleteToken", controller.contains(obsoleteToken))
            }
        }
    }

    @Test
    fun activityRetainsFrameworkLaunchersRoutesAndPermissionCallback() {
        assertEquals(
            1,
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
    fun profileAdminResultRefreshesActiveUserTabAndUsesControllerCallback() {
        val profileAdminLauncher =
            "registerForActivityResult(ActivityResultContracts.StartActivityForResult())"
        assertEquals(
            "SettingsActivity must register a profile-admin result launcher",
            1,
            KotlinSourceContract.occurrences(activity, profileAdminLauncher)
        )

        val resultCallback = KotlinSourceContract.rawLambdaBodyAfter(
            activity,
            profileAdminLauncher
        )
        assertOrdered(
            normalizeWhitespace(resultCallback),
            "tabHostController.invalidate(\"user_profile\")",
            "ultimaSeccion == SettingsSection.USER.key",
            "mostrarSeccionUser()"
        )

        assertFalse(
            "SettingsUserController must not construct or import AdminActivity",
            userController.contains("AdminActivity")
        )
        val callbackNames = Regex(
            "private val (\\w+):\\s*\\(\\)\\s*->\\s*Unit"
        ).findAll(userController).map { it.groupValues[1] }.toList()
        assertTrue(
            "SettingsUserController must accept a zero-argument admin callback",
            callbackNames.isNotEmpty()
        )
        val openProfileAdmin = KotlinSourceContract.rawMethodBody(
            userController,
            "openProfileAdmin"
        )
        assertFalse(
            "openProfileAdmin must delegate instead of starting an Activity",
            openProfileAdmin.contains("context.startActivity")
        )
        assertTrue(
            "openProfileAdmin must invoke its admin callback",
            callbackNames.any { openProfileAdmin.contains("$it()") }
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
    fun activityInvalidatesGeneralErrorRequestsBeforePauseAndSectionJobs() {
        val onPause = normalizeWhitespace(kotlinBlock(activity, "override fun onPause()"))
        assertOrdered(
            onPause,
            "enPrimerPlano = false",
            "settingsGeneralControllerDelegate.isInitialized()",
            "settingsGeneralControllerDelegate.value.cancelErrorRequests()",
            "settingsConnectionsSectionControllerDelegate.isInitialized()",
            "settingsConnectionsSectionController.onPause()",
            "super.onPause()"
        )

        val sectionCleanup = KotlinSourceContract.methodBody(
            activity,
            "limpiarRecursosSeccionActual"
        )
        assertOrdered(
            sectionCleanup,
            "settingsGeneralControllerDelegate.isInitialized()",
            "settingsGeneralControllerDelegate.value.onErrorViewerHidden()",
            "tabHostController.cancelActiveJob()"
        )
    }

    @Test
    fun cachedAboutActivatesViewerOnShowAndBindsOnlyDuringInit() {
        val showSystem = KotlinSourceContract.methodBody(systemController, "showSystem")
        val select = KotlinSourceContract.lambdaBodyAfter(showSystem, "fun select(key: String)")
        assertOrdered(
            select,
            "generalController.onErrorViewerHidden()",
            "val resolved",
            "showAbout(section.systemContent)"
        )

        val showAbout = KotlinSourceContract.methodBody(systemController, "showAbout")
        assertOrdered(
            showAbout,
            "onShow = {",
            "generalController.onErrorViewerShown()",
            "null",
            "init = { view ->",
            "generalController.bindAbout(TabGeneralAboutBinding.bind(view))"
        )
        assertEquals(1, KotlinSourceContract.occurrences(showAbout, "generalController.bindAbout("))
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
