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
    private val blurResourceOwner = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBlurResourceOwner.kt"
    ).readText()
    private val themeMotionController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/theme/HomeThemeMotionController.kt"
    ).readText()

    @Test
    fun albumControllerOwnsBackdropWithTaskInterfaces() {
        assertTrue(albumController.contains("private val backdropController = HomeMusicBackdropController("))
        assertTrue(albumController.contains("lifecycleScope = lifecycleScope"))
        assertTrue(albumController.contains("views = views"))
        assertTrue(albumController.contains("animatedBackgroundMode = { prefsCache.animatedBgMode }"))
        assertTrue(albumController.contains("backgroundStyle = { prefsCache.musicBackgroundStyle }"))
        assertTrue(albumController.contains("isActivityDestroyed = isActivityDestroyed"))
        assertTrue(albumController.contains("transitionAllowed = backdropTransitionAllowed"))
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
        val resume = kotlinBlock(albumController, "fun onResume()")
        val reapply = kotlinBlock(albumController, "fun reaplicarFondoMusicalActual()")

        assertTrue(publication.contains("publication.artwork != null || usesRadioIcon"))
        assertTrue(publication.indexOf("publication.artwork?.let") < publication.indexOf("programarFallbackCaratula"))
        assertTrue(resume.contains("refreshBackdropPresentation()"))
        assertFalse(reapply.contains("onStyleOrProfileChanged"))
    }

    @Test
    fun radioPlaceholderAndVisibleClearUseBackdropFallback() {
        assertTrue(kotlinBlock(albumController, "private fun renderRadioIcon(")
            .contains("backdropController.onFallback()"))
        assertTrue(kotlinBlock(albumController, "private fun aplicarPlaceholderMusica()")
            .contains("backdropController.onFallback()"))
        val clear = kotlinBlock(albumController, "private fun clearVisibleArtwork(")
        assertTrue(clear.contains("if (clearBackdrop)"))
        assertTrue(clear.contains("backdropController.onFallback()"))
        assertTrue(clear.contains("backdropController.reapplyPresentation()"))
    }

    @Test
    fun profileAndLifecycleCallbacksDelegateToBackdrop() {
        assertTrue(kotlinBlock(albumController, "fun onActiveProfileChanged()")
            .contains("refreshBackdropPresentation()"))
        assertTrue(kotlinBlock(albumController, "fun onResume()")
            .contains("backdropController.onResume()"))
        assertTrue(kotlinBlock(albumController, "fun onPause()")
            .contains("backdropController.onPause()"))
        assertTrue(kotlinBlock(albumController, "fun onDestroy()")
            .contains("backdropController.onDestroy()"))
        assertTrue(kotlinBlock(albumController, "fun onTrimMemory()")
            .contains("blurResourceOwner.onUiHidden()"))
        assertTrue(kotlinBlock(albumController, "fun onLowMemory()")
            .contains("blurResourceOwner.onLowMemory()"))
    }

    @Test
    fun centralMotionReevaluationCollapsesBackdropCrossfadesWhenAnyGateCloses() {
        val motion = kotlinBlock(
            themeMotionController,
            "private fun applyMotionPreference(snapshot: Environment)"
        )
        val thermalBudget = kotlinBlock(homeActivity, "private val thermalBudgetController by lazy")
        val calmDecorations = kotlinBlock(thermalBudget, "calmarDecoraciones =")
        val reverse = kotlinBlock(homeActivity, "private fun aplicarEstadoMarchaAtras(")

        assertTrue(albumController.contains("fun reevaluateBackdropTransition()"))
        assertTrue(albumController.contains("backdropController.onTransitionPolicyChanged()"))
        assertTrue(motion.contains("port.reevaluateBackdropTransition()"))
        assertTrue(calmDecorations.contains("albumArtController.reevaluateBackdropTransition()"))
        assertTrue(reverse.contains("albumArtController.reevaluateBackdropTransition()"))
        assertTrue(homeActivity.contains("HomeMusicBackdropTransitionPolicy.allowsCrossfade("))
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
            "backdropController.reapplyPresentation()"
        )
        assertInOrder(
            themeCompletion,
            "dynamicMusicPaletteApplied = false",
            "backdropController.reapplyPresentation()"
        )
    }

    @Test
    fun pendingProfileRefreshRunsOnlyFromResumeAfterPreferencesAndTheme() {
        val warmResume = kotlinBlock(homeActivity, "private fun applyWarmResumeState()")
        val onResume = kotlinBlock(homeActivity, "override fun onResume()")
        val route = kotlinBlock(homeActivity, "private fun routeSystemEntry(")

        assertInOrder(
            warmResume,
            "restoreStartupEssentialsState()",
            "themeMotionController.applyTheme(prefsCache.uiTheme)"
        )
        assertInOrder(
            onResume,
            "val resumeMode = HomeStartupResumePolicy.resolve(",
            "when (resumeMode)",
            "consumePendingProfileRefresh(resumeMode)",
            "albumArtController.onResume()",
            "albumArtController.reaplicarFondoMusicalActual()"
        )
        assertTrue(route.contains("pendingProfileRefresh.markPending()"))
        assertFalse(route.contains("refreshFunctionalHomeState()"))
        assertFalse(route.contains("themeMotionController.applyTheme("))
        assertFalse(route.contains("albumArtController.onActiveProfileChanged()"))
    }

    @Test
    fun pausedPublicationsCannotStartDecorativeJobs() {
        val process = kotlinBlock(albumController, "private fun processArtwork(")
        val pause = kotlinBlock(albumController, "fun onPause()")
        val resume = kotlinBlock(albumController, "fun onResume()")
        val fallback = kotlinBlock(albumController, "private fun programarFallbackCaratula(")

        assertTrue(process.contains("presentationLifecycle.allowsDecorativeWork"))
        assertInOrder(
            pause,
            "presentationLifecycle.pause()",
            "fallbackLifecycle.pause()",
            "visualEffectsController.onPause()",
            "backdropController.onPause()"
        )
        assertInOrder(
            resume,
            "visualEffectsController.onResume()",
            "onMusicPublication(musicManager.artworkPublicationFlow.value)"
        )
        assertTrue(resume.contains("fallbackLifecycle.resume()"))
        assertTrue(resume.contains("fallbackLifecycle.shouldRearmOnResume("))
        assertTrue(resume.contains("programarFallbackCaratula(restartDeadline = false)"))
        assertTrue(fallback.contains("fallbackLifecycle.nextDelay("))
        assertTrue(fallback.contains("fallbackLifecycle.canDeliver"))
    }

    @Test
    fun blurReleaseLifecycleWiringDelegatesThroughResourceOwner() {
        val trim = kotlinBlock(albumController, "fun onTrimMemory()")
        val lowMemory = kotlinBlock(albumController, "fun onLowMemory()")
        val destroy = kotlinBlock(albumController, "fun onDestroy()")

        assertTrue(albumController.contains("private val blurResourceOwner = HomeMusicBlurResourceOwner("))
        assertTrue(trim.contains("blurResourceOwner.onUiHidden()"))
        assertTrue(lowMemory.contains("blurResourceOwner.onLowMemory()"))
        assertTrue(destroy.contains("blurResourceOwner.onDestroy()"))
        assertTrue(albumController.contains(
            "onVisualEffectsUiHidden = visualEffectsController::onMemoryPressure"
        ))
        assertTrue(albumController.contains(
            "onVisualEffectsLowMemory = visualEffectsController::onMemoryPressure"
        ))
        assertTrue(albumController.contains(
            "onVisualEffectsDestroy = visualEffectsController::onDestroy"
        ))
        assertTrue(albumController.contains("requestBlurRelease = BlurUtils::releaseAsync"))
        assertTrue(kotlinBlock(blurResourceOwner, "fun onUiHidden()")
            .contains("requestBlurRelease()"))
        assertTrue(kotlinBlock(blurResourceOwner, "fun onLowMemory()")
            .contains("requestBlurRelease()"))
        assertTrue(kotlinBlock(blurResourceOwner, "fun onDestroy()")
            .contains("requestBlurRelease()"))
        assertTrue(albumController.countMatches("BlurUtils::releaseAsync") == 1)
        assertFalse(albumController.contains("BlurUtils.releaseAsync()"))
        assertFalse(albumController.contains("cancelAuraWork ="))
        assertFalse(albumController.contains("cancelPaletteWork ="))
        assertFalse(blurResourceOwner.contains("\n    constructor("))
        assertFalse(blurResourceOwner.contains("cancelAuraWork"))
        assertFalse(blurResourceOwner.contains("cancelPaletteWork"))
        assertFalse(albumController.contains("HomeMusicBackdropResourceRelease"))
        assertFalse(homeActivity.contains("BlurUtils.release"))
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
