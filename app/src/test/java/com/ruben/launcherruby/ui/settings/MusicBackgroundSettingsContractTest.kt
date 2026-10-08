package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBackgroundSettingsContractTest {
    private val layout = File("src/main/res/layout/tab_features_music.xml").readText()
    private val backgroundController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicBackgroundController.kt"
    ).readText()
    private val musicController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt"
    ).readText()
    private val appearanceSection = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsAppearanceSectionController.kt"
    ).readText()
    private val functionsSection = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsFunctionsSectionController.kt"
    ).readText()

    @Test
    fun widgetBackgroundSelectorUsesTheSharedSegmentStyle() {
        assertTrue(layout.contains("android:id=\"@+id/rowMusicBackgroundStyle\""))
        listOf("btnMusicBackgroundPalette", "btnMusicBackgroundGradient", "btnMusicBackgroundArtwork").forEach { id ->
            assertTrue(openingTag(id).contains("style=\"@style/Widget.BL.Settings.SegmentOption\""))
        }
    }

    @Test
    fun backgroundReadsEveryProfiledKeyWithItsExistingDefault() {
        assertAllReadsUseDefault(
            "profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE",
            "profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE)",
            6
        )
        assertAllReadsUseDefault(
            "profilePrefs.getString(Prefs.Key.MUSIC_BACKGROUND_STYLE",
            "profilePrefs.getString(Prefs.Key.MUSIC_BACKGROUND_STYLE, Prefs.Default.MUSIC_BACKGROUND_STYLE)",
            2
        )
        assertAllReadsUseDefault(
            "profilePrefs.getBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND",
            "profilePrefs.getBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, Prefs.Default.MUSIC_CANVAS_BACKGROUND)",
            4
        )
        assertAllReadsUseDefault(
            "profilePrefs.getString(Prefs.Key.MUSIC_CANVAS_INTENSITY",
            "profilePrefs.getString(Prefs.Key.MUSIC_CANVAS_INTENSITY, Prefs.Default.MUSIC_CANVAS_INTENSITY)",
            1
        )
        assertDirectMethodContainsOnce("configureDynamicAlbumBackground", "profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE)")
        assertDirectMethodContainsOnce("configureMusicBackgroundStyle", "profilePrefs.getString(Prefs.Key.MUSIC_BACKGROUND_STYLE, Prefs.Default.MUSIC_BACKGROUND_STYLE)")
        assertDirectMethodContainsOnce("configureCanvasBackground", "profilePrefs.getBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, Prefs.Default.MUSIC_CANVAS_BACKGROUND)")
        assertDirectMethodContainsOnce("configureCanvasIntensity", "profilePrefs.getString(Prefs.Key.MUSIC_CANVAS_INTENSITY, Prefs.Default.MUSIC_CANVAS_INTENSITY)")
    }

    @Test
    fun backgroundClicksPersistTheirExactExistingValues() {
        assertListenerWrites("configureDynamicAlbumBackground", "binding.btnBgOff.setOnClickListener", "profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.BG_MODE_OFF)")
        assertListenerWrites("configureDynamicAlbumBackground", "binding.btnBgTheme.setOnClickListener", "profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.BG_MODE_THEME)")
        assertNestedListenerWrites("configureDynamicAlbumBackground", "binding.btnBgMusic.setOnClickListener", "onAccept =", "profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.BG_MODE_MUSIC)")
        assertListenerWrites("configureMusicBackgroundStyle", "binding.btnMusicBackgroundGradient.setOnClickListener", "profilePrefs.putString(Prefs.Key.MUSIC_BACKGROUND_STYLE, MusicBackgroundStylePolicy.GRADIENT)")
        assertListenerWrites("configureMusicBackgroundStyle", "binding.btnMusicBackgroundArtwork.setOnClickListener", "profilePrefs.putString(Prefs.Key.MUSIC_BACKGROUND_STYLE, MusicBackgroundStylePolicy.ARTWORK)")
        assertListenerWrites("configureCanvasBackground", "binding.btnMusicCanvasOff.setOnClickListener", "profilePrefs.putBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, false)")
        assertNestedListenerWrites("configureCanvasBackground", "binding.btnMusicCanvasOn.setOnClickListener", "onAccept =", "profilePrefs.putBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, true)")
        assertListenerWrites("configureCanvasIntensity", "binding.btnCanvasSoft.setOnClickListener", "profilePrefs.putString(Prefs.Key.MUSIC_CANVAS_INTENSITY, CANVAS_SOFT)")
        assertListenerWrites("configureCanvasIntensity", "binding.btnCanvasMedium.setOnClickListener", "profilePrefs.putString(Prefs.Key.MUSIC_CANVAS_INTENSITY, CANVAS_MEDIUM)")
        assertListenerWrites("configureCanvasIntensity", "binding.btnCanvasHigh.setOnClickListener", "profilePrefs.putString(Prefs.Key.MUSIC_CANVAS_INTENSITY, CANVAS_HIGH)")

        assertEquals(3, KotlinSourceContract.occurrences(backgroundController, "profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE"))
        assertEquals(3, KotlinSourceContract.occurrences(backgroundController, "profilePrefs.putString(Prefs.Key.MUSIC_BACKGROUND_STYLE"))
        assertEquals(2, KotlinSourceContract.occurrences(backgroundController, "profilePrefs.putBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND"))
        assertEquals(3, KotlinSourceContract.occurrences(backgroundController, "profilePrefs.putString(Prefs.Key.MUSIC_CANVAS_INTENSITY"))
    }

    @Test
    fun changingWidgetStyleDoesNotOverwriteCanvasPreference() {
        assertFalse(methodBody("configureMusicBackgroundStyle").contains("MUSIC_CANVAS_BACKGROUND"))
    }

    @Test
    fun changingDynamicBackgroundModeDoesNotOverwriteCanvasPreference() {
        assertFalse(methodBody("configureDynamicAlbumBackground").contains("MUSIC_CANVAS_BACKGROUND"))
    }

    @Test
    fun canvasInitializationKeepsTheStoredSelectionWithoutPersisting() {
        val initialization = KotlinSourceContract.directMethodStatements(backgroundController, "configureCanvasBackground")

        assertEquals(0, KotlinSourceContract.occurrences(initialization, "profilePrefs.putBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND"))
        assertContainsOnce(initialization, "updateCanvasBackgroundSelection(binding, storedCanvasOn)")
    }

    @Test
    fun canvasAndIntensityAvailabilityKeepTheirDependencyRules() {
        val canvasAvailable = methodBody("isCanvasAvailable")
        assertContainsOnce(canvasAvailable, "profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE) == Prefs.BG_MODE_MUSIC")
        assertContainsOnce(canvasAvailable, "musicBackgroundStyle() == MusicBackgroundStylePolicy.GRADIENT")

        val availability = KotlinSourceContract.directMethodStatements(backgroundController, "updateCanvasAvailability")
        assertContainsOnce(availability, "val canvasEnabled = profilePrefs.getBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, Prefs.Default.MUSIC_CANVAS_BACKGROUND)")
        assertContainsOnce(availability, "val intensityAvailable = MusicBackgroundStylePolicy.areCanvasControlsEnabled(profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE), musicBackgroundStyle(), canvasEnabled)")
        assertContainsOnce(availability, "setEnabledRecursive(binding.rowMusicCanvasBackground, canvasAvailable)")
        assertContainsOnce(availability, "setEnabledRecursive(binding.rowMusicCanvasIntensity, intensityAvailable)")
    }

    @Test
    fun cachedVisualMusicTabExplainsWhenStoredCanvasCannotAnimate() {
        assertTrue(layout.contains("android:id=\"@+id/txtMusicCanvasStatus\""))
        assertTrue(backgroundController.contains("MotionSettingsManager.config(profilePrefs).canvas"))
        assertTrue(backgroundController.contains("MusicCanvasStatusPolicy.pausedReason("))
        assertTrue(backgroundController.contains(") && motionEnabled"))

        val visualBind = KotlinSourceContract.methodBody(musicController, "bindVisual")
        assertContainsOnce(visualBind, "backgroundController.bind(binding)")
        assertContainsOnce(visualBind, "presentationController.bindVisual(binding)")
        assertContainsOnce(visualBind, "waveController.bind(binding)")
        assertContainsOnce(
            KotlinSourceContract.methodBody(musicController, "onShowVisual"),
            "backgroundController.refreshCanvasPresentation(binding)"
        )

        val appearanceMusic = KotlinSourceContract.methodBody(appearanceSection, "showMusic")
        assertContainsOnce(appearanceMusic, "R.layout.tab_features_music")
        assertContainsOnce(
            appearanceMusic,
            "musicController.onShowVisual(TabFeaturesMusicBinding.bind(view))"
        )
        assertContainsOnce(
            appearanceMusic,
            "musicController.bindVisual(TabFeaturesMusicBinding.bind(view))"
        )

        val playbackBind = KotlinSourceContract.methodBody(musicController, "bindPlayback")
        assertContainsOnce(playbackBind, "presentationController.bindPlayback(binding)")
        val functionsMusic = KotlinSourceContract.methodBody(functionsSection, "showMusic")
        assertContainsOnce(functionsMusic, "R.layout.tab_functions_music_playback")
        assertContainsOnce(
            functionsMusic,
            "musicController.onShowPlayback(TabFunctionsMusicPlaybackBinding.bind(view))"
        )
        assertContainsOnce(
            functionsMusic,
            "musicController.bindPlayback(TabFunctionsMusicPlaybackBinding.bind(view))"
        )
    }

    @Test
    fun canvasIntensityNormalizesSoftHighAndFallbackMedium() {
        val normalization = methodBody("normalizeCanvasIntensity")

        assertContainsOnce(normalization, "CANVAS_SOFT -> CANVAS_SOFT")
        assertContainsOnce(normalization, "CANVAS_HIGH -> CANVAS_HIGH")
        assertContainsOnce(normalization, "else -> CANVAS_MEDIUM")
    }

    @Test
    fun backgroundDialogsShareOneReplacingAndClearedOwner() {
        assertEquals(1, KotlinSourceContract.occurrences(backgroundController, "private var activeDialog: AlertDialog? = null"))
        assertContainsOnce(methodBody("showDynamicAlbumPopup"), "replaceActiveDialog(dialog)")
        assertContainsOnce(methodBody("showMusicCanvasPopup"), "replaceActiveDialog(dialog)")

        val replacement = KotlinSourceContract.directMethodStatements(backgroundController, "replaceActiveDialog")
        assertOrdered(replacement, "activeDialog?.dismiss()", "activeDialog = dialog", "dialog.setOnDismissListener")
        val dismissListener = KotlinSourceContract.lambdaBodyAfter(methodBody("replaceActiveDialog"), "dialog.setOnDismissListener")
        assertContainsOnce(dismissListener, "if (activeDialog === dialog) activeDialog = null")

        val teardown = KotlinSourceContract.methodBody(backgroundController, "dismissDialogs")
        assertOrdered(teardown, "activeDialog?.dismiss()", "activeDialog = null")
    }

    @Test
    fun backgroundDelegateRejectsPresentationWaveAndToggleKeys() {
        listOf(
            "Prefs.Key.AUTO_RESUME",
            "Prefs.Key.SHOW_MUSIC_WIDGET",
            "Prefs.Key.VINYL_EFFECT",
            "Prefs.Key.WAVE_MODE",
            "Prefs.Key.MUSIC_PROGRESS_STYLE"
        ).forEach { key -> assertFalse(KotlinSourceContract.code(backgroundController).contains(key)) }
    }

    private fun assertAllReadsUseDefault(readPrefix: String, expectedRead: String, expectedCount: Int) {
        assertEquals(expectedCount, KotlinSourceContract.occurrences(backgroundController, readPrefix))
        assertEquals(expectedCount, KotlinSourceContract.occurrences(backgroundController, expectedRead))
    }

    private fun assertDirectMethodContainsOnce(methodName: String, expected: String) {
        assertContainsOnce(KotlinSourceContract.directMethodStatements(backgroundController, methodName), expected)
    }

    private fun assertListenerWrites(methodName: String, listener: String, expectedWrite: String) {
        val listenerBody = KotlinSourceContract.lambdaBodyAfter(methodBody(methodName), listener)
        assertContainsOnce(KotlinSourceContract.directStatements(listenerBody), expectedWrite)
    }

    private fun assertNestedListenerWrites(methodName: String, listener: String, nestedLambda: String, expectedWrite: String) {
        val listenerBody = KotlinSourceContract.lambdaBodyAfter(methodBody(methodName), listener)
        val nestedBody = KotlinSourceContract.lambdaBodyAfter(listenerBody, nestedLambda)
        assertContainsOnce(KotlinSourceContract.directStatements(nestedBody), expectedWrite)
    }

    private fun assertContainsOnce(source: String, expected: String) {
        assertEquals("Expected exactly one executable occurrence of $expected", 1, KotlinSourceContract.occurrences(source, expected))
    }

    private fun assertOrdered(source: String, vararg expected: String) {
        val normalizedSource = KotlinSourceContract.normalize(source)
        var previousIndex = -1
        expected.forEach { statement ->
            val index = normalizedSource.indexOf(KotlinSourceContract.normalize(statement))
            assertTrue("Missing statement: $statement", index >= 0)
            assertTrue("Statement is out of order: $statement", index > previousIndex)
            previousIndex = index
        }
    }

    private fun openingTag(id: String): String {
        val marker = "android:id=\"@+id/$id\""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        return layout.substring(layout.lastIndexOf('<', markerIndex), layout.indexOf('>', markerIndex) + 1)
    }

    private fun methodBody(name: String): String = KotlinSourceContract.methodBody(backgroundController, name)
}
