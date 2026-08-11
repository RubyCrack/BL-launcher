package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBackdropIntegrationContractTest {
    private val albumController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt"
    ).readText()
    private val homeActivity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    @Test
    fun albumControllerOwnsBackdropWithTaskInterfaces() {
        assertTrue(albumController.contains("private val backdropController = HomeMusicBackdropController("))
        assertTrue(albumController.contains("lifecycleScope = lifecycleScope"))
        assertTrue(albumController.contains("views = views"))
        assertTrue(albumController.contains("animatedBackgroundMode = { prefsCache.animatedBgMode }"))
        assertTrue(albumController.contains("backgroundStyle = { prefsCache.musicBackgroundStyle }"))
        assertTrue(albumController.contains("isActivityDestroyed = isActivityDestroyed"))
        assertTrue(albumController.contains("motionAllowed = decorativeEffectsAllowed"))
    }

    @Test
    fun onlyAcceptedRealArtworkStartsBackdropProcessing() {
        val replay = kotlinBlock(albumController, "if (transition.isReplay)")
        val realArtwork = kotlinBlock(albumController, "if (isRealArtwork)")
        val snapshotLoad = kotlinBlock(albumController, "private fun loadSnapshot(")

        assertFalse(replay.contains("backdropController.onArtwork"))
        assertTrue(realArtwork.contains("backdropController.onArtwork(bitmap)"))
        assertFalse(snapshotLoad.contains("backdropController.onArtwork"))
        assertTrue(albumController.countMatches("backdropController.onArtwork(bitmap)") == 1)
    }

    @Test
    fun pendingReplacementWithoutArtworkKeepsCurrentBackdropUntilExplicitFallback() {
        val publication = kotlinBlock(albumController, "fun onMusicPublication(")

        assertTrue(publication.contains("publication.artwork != null || usesRadioIcon"))
        assertTrue(publication.indexOf("publication.artwork?.let") < publication.indexOf("programarFallbackCaratula"))
    }

    @Test
    fun radioPlaceholderAndVisibleClearUseBackdropFallback() {
        assertTrue(kotlinBlock(albumController, "private fun renderRadioIcon(")
            .contains("backdropController.onFallback()"))
        assertTrue(kotlinBlock(albumController, "private fun aplicarPlaceholderMusica()")
            .contains("backdropController.onFallback()"))
        assertTrue(kotlinBlock(albumController, "private fun clearVisibleArtwork()")
            .contains("backdropController.onFallback()"))
    }

    @Test
    fun profileAndLifecycleCallbacksDelegateToBackdrop() {
        assertTrue(kotlinBlock(albumController, "fun onActiveProfileChanged()")
            .contains("backdropController.onStyleOrProfileChanged(currentRealArtwork())"))
        assertTrue(kotlinBlock(albumController, "fun onPause()")
            .contains("backdropController.onPause()"))
        assertTrue(kotlinBlock(albumController, "fun onDestroy()")
            .contains("backdropController.onDestroy()"))
        assertTrue(kotlinBlock(albumController, "fun onTrimMemory()")
            .contains("backdropController.onTrimMemory()"))
    }

    @Test
    fun canvasRequiresNormalizedGradientStyle() {
        val canvas = kotlinExpression(albumController, "fun isMusicCanvasActivo(): Boolean =")

        assertTrue(canvas.contains("MusicBackgroundStylePolicy.areCanvasControlsEnabled("))
        assertTrue(canvas.contains("style = prefsCache.musicBackgroundStyle"))
        assertTrue(canvas.contains("canvasEnabled = prefsCache.musicCanvasBackground"))
    }

    @Test
    fun paletteAndThemeWritesReapplyBackdropPresentationLast() {
        val palette = kotlinBlock(albumController, "private fun aplicarPaletteResult(")
        val resumePresentation = kotlinBlock(albumController, "fun reaplicarFondoMusicalActual()")
        val themeCompletion = kotlinBlock(albumController, "fun clearDynamicPalette()")

        assertInOrder(
            palette,
            "views.animatedBackground?.visibility",
            "views.animatedBackground?.setColores",
            "backdropController.reapplyPresentation()"
        )
        assertInOrder(
            resumePresentation,
            "val currentArtwork = currentRealArtwork()",
            "backdropController.onStyleOrProfileChanged(currentArtwork)",
            "backdropController.reapplyPresentation()"
        )
        assertInOrder(
            themeCompletion,
            "dynamicMusicPaletteApplied = false",
            "backdropController.reapplyPresentation()"
        )
    }

    @Test
    fun warmResumeRefreshesProfileAfterPreferencesAndTheme() {
        val warmResume = kotlinBlock(homeActivity, "private fun applyWarmResumeState()")
        val onResume = kotlinBlock(homeActivity, "override fun onResume()")

        assertInOrder(
            warmResume,
            "restoreStartupEssentialsState()",
            "aplicarTemaSeleccionado()",
            "albumArtController.onActiveProfileChanged()",
            "albumArtController.reaplicarFondoMusicalActual()"
        )
        assertInOrder(
            onResume,
            "val resumeMode = HomeStartupResumePolicy.resolve(",
            "when (resumeMode)",
            "if (resumeMode != HomeStartupResumeMode.WARM)",
            "albumArtController.onActiveProfileChanged()"
        )
    }

    @Test
    fun activityKeepsBackdropStateInsideAlbumControllerAndPerformanceNullable() {
        val initViews = kotlinBlock(homeActivity, "private fun initViews()")

        assertFalse(Regex("private var .*Backdrop.*Bitmap").containsMatchIn(homeActivity))
        assertFalse(Regex("private var .*backdrop.*Job", RegexOption.IGNORE_CASE).containsMatchIn(homeActivity))
        assertTrue(kotlinBlock(initViews, "is Binding.Performance ->")
            .contains("views.musicAlbumBackdrop = null"))
    }

    private fun assertInOrder(source: String, vararg markers: String) {
        var previous = -1
        markers.forEach { marker ->
            val index = source.indexOf(marker)
            assertTrue("Missing or out-of-order marker: $marker", index > previous)
            previous = index
        }
    }

    private fun kotlinExpression(source: String, marker: String): String {
        val start = source.indexOf(marker)
        require(start >= 0) { "Missing Kotlin expression $marker" }
        val end = source.indexOf("\n\n", start).takeIf { it >= 0 } ?: source.length
        return source.substring(start, end)
    }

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

    private fun String.countMatches(value: String): Int =
        windowed(value.length).count { it == value }
}
