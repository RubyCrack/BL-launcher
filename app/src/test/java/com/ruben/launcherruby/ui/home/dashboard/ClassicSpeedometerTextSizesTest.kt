package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.*
import org.junit.Test

class ClassicSpeedometerTextSizesTest {
    @Test fun minimumSpAndSpeedHierarchyHoldAtExplicitDensitiesAndFontScales() {
        for (density in listOf(1f, 1.5f, 2f)) for (fontScale in listOf(1f, 1.3f)) {
            for (radiusDp in listOf(70f, 100f, 160f, 240f)) {
                val scaledDensity = density * fontScale
                val sizes = ClassicSpeedometerTextSizes.resolve(radiusDp * density, density, scaledDensity)
                assertTrue(sizes.valuePx >= 40f * scaledDensity)
                assertTrue(sizes.valuePx <= 64f * scaledDensity)
                assertTrue(sizes.unitPx >= 12f * scaledDensity)
                assertTrue(sizes.scalePx >= 12f * scaledDensity)
                assertTrue(sizes.compassPx >= 12f * scaledDensity)
                assertTrue(sizes.northPx >= 14f * scaledDensity)
                assertTrue(sizes.valuePx >= 2f * maxOf(sizes.unitPx, sizes.scalePx, sizes.northPx))
            }
        }
    }

    @Test fun everyCanvasTextSizeRespectsSystemFontScale() {
        val normal = ClassicSpeedometerTextSizes.resolve(160f, 1f, 1f)
        val enlarged = ClassicSpeedometerTextSizes.resolve(160f, 1f, 1.3f)
        assertEquals(normal.valuePx * 1.3f, enlarged.valuePx, 0.001f)
        assertEquals(normal.unitPx * 1.3f, enlarged.unitPx, 0.001f)
        assertEquals(normal.scalePx * 1.3f, enlarged.scalePx, 0.001f)
        assertEquals(normal.compassPx * 1.3f, enlarged.compassPx, 0.001f)
        assertEquals(normal.northPx * 1.3f, enlarged.northPx, 0.001f)
    }
}
