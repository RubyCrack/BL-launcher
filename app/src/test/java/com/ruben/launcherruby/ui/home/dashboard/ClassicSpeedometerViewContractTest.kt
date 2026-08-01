package com.ruben.launcherruby.ui.home.dashboard

import java.io.File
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
}
