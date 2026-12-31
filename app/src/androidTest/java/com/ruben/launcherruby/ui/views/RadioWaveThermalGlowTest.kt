package com.ruben.launcherruby.ui.views

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RadioWaveThermalGlowTest {
    @Test
    fun thermalRecoveryRespectsTheCurrentPresentationPreference() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val wave = RadioWaveView(instrumentation.targetContext)
            wave.layout(0, 0, 240, 100)
            wave.setColor(Color.BLUE)

            fun barColor(): Int {
                val bitmap = Bitmap.createBitmap(240, 100, Bitmap.Config.ARGB_8888)
                return try {
                    wave.draw(Canvas(bitmap))
                    bitmap.getPixel(3, 50)
                } finally {
                    bitmap.recycle()
                }
            }

            val glow = barColor()
            wave.setThermalGlowAllowedByTemperature(false)
            val plain = barColor()
            assertNotEquals(glow, plain)

            wave.setThermalGlow(false)
            wave.setThermalGlowAllowedByTemperature(true)
            assertEquals(plain, barColor())
            wave.setThermalGlow(true)
            assertEquals(glow, barColor())

            wave.setThermalGlowAllowedByTemperature(false)
            wave.setThermalGlow(false)
            wave.setThermalGlow(true)
            assertEquals(plain, barColor())
            wave.setThermalGlowAllowedByTemperature(true)
            assertEquals(glow, barColor())
        }
    }
}
