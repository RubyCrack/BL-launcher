package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.ui.common.FrameIntervalGate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class AnimatedGradientFrameBudgetTest(private val configuredInterval: Long) {
    @Test fun everyCanvasCalibrationPreservesAStrictThirtyFrameBudget() {
        val interval = AnimatedGradientAnimationPolicy.frameIntervalMs(true, configuredInterval)
        assertTrue("Unsafe interval $interval", interval >= 34L)
        assertEquals(maxOf(34L, configuredInterval), interval)
        val gate = FrameIntervalGate(interval)
        val frames = (0L until 3_000L).filter { gate.shouldRun(it) }
        for (start in frames) assertTrue(frames.count { it >= start && it < start + 1_000L } <= 30)
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "canvasInterval={0}ms")
        fun intervals() = listOf(-1L, 0L, 1L, 16L, 33L, 34L, 50L, 66L, 90L, 100L, Long.MAX_VALUE)
            .map { arrayOf(it) }
    }
}
