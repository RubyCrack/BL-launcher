package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBackdropProcessingContractTest {
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropController.kt"
    ).readTextOrEmpty()
    private val blurUtils = File(
        "src/main/java/com/ruben/launcherruby/ui/views/BlurUtils.kt"
    ).readText()

    @Test
    fun controllerProcessesOffMainAndChecksTokenAndLifecycleBeforePresenting() {
        assertTrue(controller.contains("BlurUtils.operationDispatcher.submit("))
        assertTrue(controller.contains("BlurUtils.createMusicBackdrop(appContext, bitmap)"))
        assertTrue(controller.contains("withContext(DispatcherProvider.mainImmediate)"))
        assertTrue(controller.contains("!backdropState.isPending(token)"))
        assertTrue(controller.contains("isActivityDestroyed()"))
    }

    @Test
    fun cancelledOrStaleProcessingReleasesTheUnpublishedPrivateBackdrop() {
        assertTrue(controller.contains("processed.recycle()"))
    }

    @Test
    fun controllerDoesNotInstallRuntimeBlurOrPerFrameBlurWork() {
        assertFalse(controller.contains("RenderEffect"))
        assertFalse(controller.contains("setRenderEffect"))
        assertFalse(Regex("\\bonDraw\\s*\\(").containsMatchIn(controller))
    }

    @Test
    fun musicBackdropIsCopiedAndDarkenedInsideTheBlurLock() {
        val musicBackdrop = extractKotlinBlock(blurUtils, "fun createMusicBackdrop(")

        assertTrue(musicBackdrop.contains("synchronized(lock)"))
        assertTrue(musicBackdrop.contains("Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)"))
        assertTrue(musicBackdrop.contains("ColorMatrixColorFilter"))
        assertTrue(musicBackdrop.contains("setSaturation(0.85f)"))
        assertTrue(musicBackdrop.contains("canvas.drawColor(0x66000000)"))
        assertTrue(musicBackdrop.contains("copy(Bitmap.Config.ARGB_8888, false)"))
    }

    @Test
    fun musicBackdropDoesNotRotateOrExposeAuraOutputBuffers() {
        val musicBackdrop = extractKotlinBlock(blurUtils, "fun createMusicBackdrop(")

        assertFalse(musicBackdrop.contains("outputBitmaps"))
        assertFalse(musicBackdrop.contains("currentOutput"))
        assertTrue(musicBackdrop.contains("copyTo(blurredPrivate)"))
    }

    @Test
    fun partialRenderScriptInitializationDestroysEveryLocalResource() {
        assertTrue(blurUtils.contains("var newRenderScript: RenderScript? = null"))
        assertTrue(blurUtils.contains("var newBlur: ScriptIntrinsicBlur? = null"))
        assertTrue(blurUtils.contains("var newInput: Allocation? = null"))
        assertTrue(blurUtils.contains("var newOutput: Allocation? = null"))
        assertTrue(blurUtils.contains("runCatching { newOutput?.destroy() }"))
        assertTrue(blurUtils.contains("runCatching { newInput?.destroy() }"))
        assertTrue(blurUtils.contains("runCatching { newBlur?.destroy() }"))
        assertTrue(blurUtils.contains("runCatching { newRenderScript?.destroy() }"))
    }

    @Test
    fun failedProcessingClearsStateBeforeRestoringTheGradient() {
        val failureBranch = extractKotlinBlock(controller, "if (processed == null)")

        assertTrue(failureBranch.contains("backdropState.clear()"))
        assertTrue(failureBranch.contains("showFallback()"))
    }

    @Test
    fun crossfadeCollapsesAndDestroyClearsItsPendingCallbackAndDrawable() {
        assertTrue(controller.contains("backdropView.postDelayed("))
        assertTrue(controller.contains("backdropView.removeCallbacks("))
        assertTrue(controller.contains("BitmapDrawable(backdropView.resources, backdrop)"))

        val onDestroy = extractKotlinBlock(controller, "fun onDestroy()")
        assertTrue(onDestroy.contains("cancelBackdropTransition()"))
        assertTrue(onDestroy.contains("setImageDrawable(null)"))
        assertTrue(onDestroy.contains("visibility = View.GONE"))
    }

    @Test
    fun pauseAndTrimPreserveDisplayedBackdropWhileCancellingPendingWork() {
        val onPause = extractKotlinBlock(controller, "fun onPause()")
        val onTrim = extractKotlinBlock(controller, "fun onTrimMemory()")

        assertTrue(onPause.contains("backdropState.pause()"))
        assertTrue(onPause.contains("collapseBackdropTransition()"))
        assertTrue(onTrim.contains("backdropState.trimMemory()"))
        assertTrue(onTrim.contains("collapseBackdropTransition()"))
        assertFalse(onTrim.contains("onFallback()"))
        assertFalse(onTrim.contains("BlurUtils.release()"))
    }

    @Test
    fun controllerRequiresExplicitResumeBeforeArtworkCanStartAgain() {
        assertTrue(controller.contains("HomeMusicBackdropState(initiallyActive = false)"))
        val onResume = extractKotlinBlock(controller, "fun onResume()")

        assertTrue(onResume.contains("backdropState.resume()"))
        assertTrue(onResume.contains("reapplyPresentation()"))
    }

    @Test
    fun blurReleaseUsesProcessLifetimeDefaultDispatcherAndExistingLock() {
        val visualEffects = File(
            "src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsController.kt"
        ).readText()

        assertTrue(blurUtils.contains("BlurOperationDispatcher("))
        assertTrue(blurUtils.contains("dispatcher = DispatcherProvider.default"))
        assertTrue(blurUtils.contains("fun releaseAsync()"))
        assertTrue(blurUtils.contains("operationDispatcher.requestRelease()"))
        assertTrue(blurUtils.contains("synchronized(lock)"))
        assertTrue(controller.contains("BlurUtils.operationDispatcher.submit("))
        assertTrue(visualEffects.contains("blurOperations.submit("))
        assertTrue(visualEffects.contains("BlurUtils.operationDispatcher"))
    }

    private fun File.readTextOrEmpty(): String = if (exists()) readText() else ""

    private fun extractKotlinBlock(source: String, marker: String): String {
        val markerIndex = source.indexOf(marker)
        if (markerIndex < 0) return ""
        val openingBrace = source.indexOf('{', markerIndex)
        if (openingBrace < 0) return ""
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
        return ""
    }
}
