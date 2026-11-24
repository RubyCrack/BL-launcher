package com.ruben.launcherruby.core.diagnostics

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DisplayDiagnosticsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun aspectUsesLocaleUsAndDerivedMetricsAreConsistent() {
        val prev = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("es-ES"))
        try {
            val info = DisplayDiagnostics.DisplayInfo(
                realWidth = 1280,
                realHeight = 720,
                densityDpi = 160,
                density = 1.0f,
                xdpi = 160f,
                ydpi = 140f,
                fb0Modes = null,
                fb0VirtualSize = null,
                drmModes = null
            )
            assertEquals("1.778", info.aspect)
            assertTrue(info.pixelesNoCuadrados)
            assertEquals(538, info.albumArtTargetPx)

            val square = info.copy(realHeight = 0, ydpi = 160f)
            assertEquals("--", square.aspect)
            assertFalse(square.pixelesNoCuadrados)
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun inspectUsesDisplayManagerAndFirstNonBlankDrmConnector() {
        val sysRoot = tmp.newFolder("sys")
        val fb0Modes = File(sysRoot, "fb0_modes").apply { writeText("U:1280x720p-60\n") }
        val fb0Virtual = File(sysRoot, "fb0_virtual").apply { writeText("1280,720\n") }
        val drmDir = File(sysRoot, "drm").apply { mkdirs() }
        // First connector has no modes file, second has blank modes, third has valid modes.
        File(drmDir, "card0").mkdirs()
        File(drmDir, "card0-HDMI-A-1").apply {
            mkdirs()
            File(this, "modes").writeText("   \n")
        }
        File(drmDir, "card0-DSI-1").apply {
            mkdirs()
            File(this, "modes").writeText("1280x720\n1024x600\n")
        }

        val info = DisplayDiagnostics.inspect(
            context = RuntimeEnvironment.getApplication(),
            fb0ModesFile = fb0Modes,
            fb0VirtualSizeFile = fb0Virtual,
            drmDir = drmDir
        )

        assertTrue(info.realWidth > 0)
        assertTrue(info.realHeight > 0)
        assertEquals("U:1280x720p-60", info.fb0Modes)
        assertEquals("1280,720", info.fb0VirtualSize)
        assertEquals("card0-DSI-1: 1280x720 1024x600", info.drmModes)
    }
}
