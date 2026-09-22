package com.ruben.launcherruby.ui.home.dashboard

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicSpeedometerViewContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt"
    ).readText()

    @Test
    fun drawPathReusesAllocatedObjects() {
        val onDraw = source.substringAfter("override fun onDraw")
            .substringBefore("override fun onSizeChanged")

        listOf("Paint(", "Path(", "RectF(", "String.format(").forEach {
            assertFalse("onDraw allocates $it", onDraw.contains(it))
        }

        assertTrue(source.contains("class ClassicSpeedometerView"))
        assertTrue(source.contains("fun setSpeed(speedKmh: Int?)"))
        assertFalse(source.contains("ValueAnimator.INFINITE"))
    }

    @Test
    fun accentColorUpdateIsPublicAndDirtyChecked() {
        val setter = source.substringAfter("fun setAccentColor(color: Int)")
            .substringBefore("override fun onDraw")

        assertTrue(source.contains("fun setAccentColor(color: Int)"))
        assertTrue(setter.contains("if (color == accentColor) return"))
        assertTrue(setter.contains("needlePaint.color = color"))
        assertTrue(setter.contains("invalidate()"))
    }

    @Test
    fun speedChangesRefreshAccessibilityDescription() {
        val setter = source.substringAfter("fun setSpeed(speedKmh: Int?)")
            .substringBefore("fun setAccentColor")

        assertTrue(setter.contains("updateAccessibilityDescription(next)"))
        assertTrue(source.contains("R.string.classic_speedometer_no_data"))
        assertTrue(source.contains("R.string.classic_speedometer_value"))
    }

    @Test
    fun needleAnimationKeepsAuthoritativeStateImmediateAndRetargetsRenderedFraction() {
        val setter = source.substringAfter("fun setSpeed(speedKmh: Int?)")
            .substringBefore("fun setAccentColor")
        val animator = source.substringAfter("private fun animateNeedleTo")
            .substringBefore("fun setBearing")
        val onDraw = source.substringAfter("override fun onDraw")
            .substringBefore("override fun onSizeChanged")
        val detach = source.substringAfter("override fun onDetachedFromWindow()")
            .substringBefore("private companion object")

        assertTrue(source.contains("private var renderedNeedleFraction = state.needleFraction"))
        assertTrue(source.contains("private var speedAnimator: ValueAnimator? = null"))
        assertTrue(onDraw.contains("ARC_SWEEP_DEGREES * renderedNeedleFraction"))
        assertFalse(onDraw.contains("ARC_SWEEP_DEGREES * state.needleFraction"))

        val stateUpdate = setter.indexOf("state = next")
        val displayUpdate = setter.indexOf("displayText = next.displayText")
        val accessibilityUpdate = setter.indexOf("updateAccessibilityDescription(next)")
        val animationRetarget = setter.indexOf("animateNeedleTo(")
        val invalidation = setter.indexOf("invalidate()")
        assertTrue(stateUpdate >= 0)
        assertTrue(displayUpdate > stateUpdate)
        assertTrue(accessibilityUpdate > displayUpdate)
        assertTrue(animationRetarget > accessibilityUpdate)
        assertTrue(invalidation > animationRetarget)

        assertTrue(animator.contains("currentFraction = renderedNeedleFraction"))
        assertTrue(animator.contains("if (!hasData)"))
        assertTrue(animator.contains("renderedNeedleFraction = 0f"))
        assertTrue(animator.contains("ValueAnimator.ofFloat("))
        assertTrue(animator.contains("decision.fromFraction"))
        assertTrue(animator.contains("decision.toFraction"))
        assertTrue(animator.contains("renderedNeedleFraction = animator.animatedValue as Float"))
        assertEquals(1, Regex("ValueAnimator\\.ofFloat\\(").findAll(animator).count())
        assertFalse(animator.contains("ValueAnimator.INFINITE"))

        assertTrue(detach.contains("speedAnimator?.cancel()"))
        assertTrue(detach.contains("speedAnimator = null"))
        assertTrue(detach.contains("bearingAnimator?.cancel()"))
        assertTrue(detach.contains("bearingAnimator = null"))
    }

    @Test
    fun detachingMidAnimationKeepsStableSpeedAlignedAfterReattach() {
        val setter = source.substringAfter("fun setSpeed(speedKmh: Int?)")
            .substringBefore("fun setAccentColor")
        val detach = source.substringAfter("override fun onDetachedFromWindow()")
            .substringBefore("private companion object")

        val sameStateGuard = setter.indexOf("if (next == state) return")
        val detachCancel = detach.indexOf("speedAnimator?.cancel()")
        val detachSnap = detach.indexOf("renderedNeedleFraction = state.needleFraction")
        assertTrue(sameStateGuard >= 0)
        assertTrue(detachCancel >= 0)
        assertTrue("detach must snap the partial needle to authoritative speed", detachSnap > detachCancel)

        val detachedSpeedPath = setter.indexOf("if (!isAttachedToWindow)")
        assertTrue(sameStateGuard < detachedSpeedPath)
        assertTrue("speed updates while detached must not start an animator", detachedSpeedPath >= 0)
        val detachedBranch = setter.substringAfter("if (!isAttachedToWindow)")
            .substringBefore("} else {")
        assertTrue(detachedBranch.contains("renderedNeedleFraction = next.needleFraction"))
        assertTrue(detachedBranch.contains("speedAnimator?.cancel()"))
        assertTrue(detachedBranch.contains("speedAnimator = null"))
        assertFalse(detachedBranch.contains("animateNeedleTo("))
    }

    @Test
    fun dialUsesLowerCenterForAVisibleUpperSemicircle() {
        val sizeChanged = source.substringAfter("override fun onSizeChanged")
            .substringBefore("private fun drawNeedle")

        assertTrue(source.contains("private const val ARC_START_DEGREES = 180f"))
        assertTrue(source.contains("private const val ARC_SWEEP_DEGREES = 180f"))
        assertTrue(source.contains("private const val TICK_COUNT = 19"))
        assertTrue(sizeChanged.contains("centerY = paddingTop + contentHeight -"))
        assertTrue(sizeChanged.contains("DIAL_BOTTOM_INSET_FRACTION"))
        assertFalse(sizeChanged.contains("DIAL_TOP_INSET_FRACTION"))
        assertTrue(source.contains("VALUE_CENTER_FRACTION = -"))
        assertTrue(source.contains("UNIT_CENTER_FRACTION = -"))
    }
}
