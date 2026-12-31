package com.ruben.launcherruby.ui.home.music

import java.io.File
import com.ruben.launcherruby.ui.home.JavapBytecode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBackdropIntegrationContractTest {
    @Test fun thumbnailStartAndSettlementReadTheCompleteTransitionPermission() {
        val className = "com.ruben.launcherruby.ui.home.music.HomeAlbumArtController"
        val start = JavapBytecode.methodContainingInvocation(
            className, "renderRealArtwork(", JavapBytecode.invocation("Function0.invoke")
        )
        val settle = JavapBytecode.method(className, "public final void reevaluateBackdropTransition();")
        assertTrue(start.contains("Field backdropTransitionAllowed:"))
        assertTrue(settle.contains("Field backdropTransitionAllowed:"))
        assertTrue(settle.contains("HomeAlbumArtTransitionCompletion.settle:"))
    }

    private val albumController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt"
    ).readText()
    private val backdropHostObserver = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropHostObserver.kt"
    ).readText()
    private val paletteController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeArtworkPaletteController.kt"
    ).readText()
    private val homeActivity = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt"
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
        assertTrue(albumController.contains("if (presentationLifecycle.allowsDecorativeWork) backdropController.onArtwork(bitmap)"))
        assertTrue(albumController.countMatches("backdropController.onArtwork(bitmap)") == 2)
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
        val host = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
        val thermalBudget = kotlinBlock(host, "internal fun createTelemetryThermalBudget()")
        val calmDecorations = kotlinBlock(thermalBudget, "calmarDecoraciones =")
        val reverse = kotlinBlock(homeActivity, "internal fun aplicarEstadoMarchaAtras(")

        assertTrue(albumController.contains("fun reevaluateBackdropTransition()"))
        assertTrue(albumController.contains("backdropController.onTransitionPolicyChanged()"))
        assertTrue(motion.contains("port.reevaluateBackdropTransition()"))
        assertTrue(calmDecorations.contains("albumArtController.reevaluateBackdropTransition()"))
        assertTrue(reverse.contains("output?.reevaluateBackdrop?.invoke()"))
        assertTrue(host.contains("reevaluateBackdrop = { mediaCoordinator.albumArtController.reevaluateBackdropTransition() }"))
        assertTrue(homeActivity.contains("HomeTransitionMotionPolicy.allowsTransition("))
    }

    @Test
    fun hiddenHostsCancelAndGlobalLayoutRestoresChangedForegroundGeometry() {
        assertTrue(backdropHostObserver.contains("ViewTreeObserver.OnGlobalLayoutListener"))
        assertTrue(backdropHostObserver.contains("View.OnAttachStateChangeListener"))
        assertTrue(backdropHostObserver.contains("val wasShown = lastHostShown"))
        assertTrue(backdropHostObserver.contains("removeOnGlobalLayoutListener(globalLayoutListener)"))
        assertTrue(backdropHostObserver.contains("if (wasShown) onPresentationChange(false)"))
        val destroy = kotlinBlock(albumController, "fun onDestroy()")
        assertTrue(destroy.contains("backdropHostObserver.onDestroy()"))
        val refresh = kotlinBlock(albumController, "private fun refreshBackdropForHostPresentationChange(")
        assertTrue(refresh.contains("if (!isShown)"))
        assertTrue(refresh.contains("backdropController.onHostHidden()"))
        assertTrue(refresh.contains("if (presentationLifecycle.allowsDecorativeWork)"))
        assertTrue(refresh.contains("currentRealArtwork()?.let(backdropController::onArtwork)"))
        val cruise = File(
            "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeCruisePanelController.kt"
        ).readText()
        assertTrue(cruise.contains("if (musicVisibilityChanged) onMusicStripVisibilityChanged?.invoke()"))
        assertTrue(homeActivity.contains("output?.onBackdropVisibilityChanged?.invoke()"))
        assertTrue(File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText().contains("onBackdropVisibilityChanged = { mediaCoordinator.albumArtController.onBackdropHostVisibilityChanged() }"))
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
        val palette = kotlinBlock(paletteController, "fun apply(")
        val resumePresentation = kotlinBlock(albumController, "fun reaplicarFondoMusicalActual()")
        val themeCompletion = kotlinBlock(albumController, "fun clearDynamicPalette()")

        assertInOrder(
            palette,
            "globalAnimatedBackground?.visibility",
            "globalAnimatedBackground?.setColores",
            "reapplyBackdrop()"
        )
        assertFalse(palette.contains("musicAnimatedBackground?.visibility ="))
        assertTrue(palette.contains("musicAnimatedBackground?.setColores(result.vibrant, result.dimmed)"))
        assertInOrder(
            resumePresentation,
            "val currentArtwork = currentRealArtwork()",
            "backdropController.reapplyPresentation()"
        )
        assertInOrder(
            themeCompletion,
            "paletteController.resetDynamicPalette()",
            "backdropController.reapplyPresentation()"
        )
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
    fun memoryPressureKeepsManualThemeSuppressionUntilArtworkChanges() {
        assertFalse(kotlinBlock(albumController, "fun onTrimMemory()").contains("suppressedArtworkAccentIdentity = null"))
        assertFalse(kotlinBlock(albumController, "fun onLowMemory()").contains("suppressedArtworkAccentIdentity = null"))
        assertTrue(albumController.contains("suppressedArtworkAccentIdentity != incomingArtworkIdentity"))
    }

    @Test
    fun memoryPressureCancelsPresentationWorkThroughResourceOwner() {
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
        assertFalse(albumController.contains("cancelAuraWork ="))
        assertFalse(albumController.contains("cancelPaletteWork ="))
        assertFalse(blurResourceOwner.contains("\n    constructor("))
        assertFalse(blurResourceOwner.contains("cancelAuraWork"))
        assertFalse(blurResourceOwner.contains("cancelPaletteWork"))
        assertFalse(albumController.contains("HomeMusicBackdropResourceRelease"))
        assertFalse(homeActivity.contains("BlurUtils.release"))
    }

    @Test
    fun activityKeepsBackdropStateInsideAlbumControllerAndPerformancePanelLocal() {
        val initViews = kotlinBlock(homeActivity, "internal fun initViews()")

        assertFalse(Regex("private var .*Backdrop.*Bitmap").containsMatchIn(homeActivity))
        assertFalse(Regex("private var .*backdrop.*Job", RegexOption.IGNORE_CASE).containsMatchIn(homeActivity))
        val performanceController = File(
            "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomePerformanceDashboardController.kt"
        ).readText()
        assertTrue(initViews.contains("requireNotNull(activeDashboard).bindShell()"))
        assertTrue(initViews.contains("perfDashboard?.let"))
        val performanceShell = kotlinBlock(performanceController, "fun bindShell()")
        assertTrue(performanceShell.contains("views.musicAlbumBackdrop = binding.musicAlbumBackdropPerf"))
        assertTrue(performanceShell.contains("views.musicBackdropHost = binding.cruiseMusicStripPerf"))
        assertTrue(performanceShell.contains("views.animatedBackground = binding.animatedBackground"))
        assertTrue(performanceShell.contains("views.musicAnimatedBackground = binding.musicAnimatedBackgroundPerf"))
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
