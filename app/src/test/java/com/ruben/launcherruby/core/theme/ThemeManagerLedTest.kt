package com.ruben.launcherruby.core.theme

import android.app.Application
import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Color
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ThemeManagerLedTest {

    @Test
    fun encodeJancarLedLightPacksModeAndStripsAlpha() {
        val color = Color.argb(0xAA, 255, 0, 128)
        assertEquals(0x02FF0080, ThemeManager.encodeJancarLedLight(color))
    }

    @Test
    fun writeJancarPanelLightUpdatesExistingRowWithoutInsert() {
        val resolver = mockk<ContentResolver>()
        val valuesSlot = slot<ContentValues>()
        every {
            resolver.update(
                ThemeManager.JANCAR_SETTINGS_URI,
                capture(valuesSlot),
                "name=?",
                arrayOf(ThemeManager.JANCAR_LED_KEY)
            )
        } returns 1

        val written = ThemeManager.writeJancarPanelLight(resolver, Color.rgb(255, 0, 128))

        assertTrue(written)
        assertEquals("global_ledlight", valuesSlot.captured.getAsString("name"))
        assertEquals("50266240", valuesSlot.captured.getAsString("value"))
        verify(exactly = 0) { resolver.insert(any(), any()) }
    }

    @Test
    fun writeJancarPanelLightInsertsThenUpdatesToNotifyContentObserver() {
        val resolver = mockk<ContentResolver>()
        val insertedUri = Uri.withAppendedPath(ThemeManager.JANCAR_SETTINGS_URI, "7")
        every {
            resolver.update(
                ThemeManager.JANCAR_SETTINGS_URI,
                any(),
                "name=?",
                arrayOf(ThemeManager.JANCAR_LED_KEY)
            )
        } returnsMany listOf(0, 1)
        every { resolver.insert(ThemeManager.JANCAR_SETTINGS_URI, any()) } returns insertedUri

        val written = ThemeManager.writeJancarPanelLight(resolver, Color.rgb(255, 0, 128))

        assertTrue(written)
        verify(exactly = 1) { resolver.insert(ThemeManager.JANCAR_SETTINGS_URI, any()) }
        verify(exactly = 2) {
            resolver.update(
                ThemeManager.JANCAR_SETTINGS_URI,
                any(),
                "name=?",
                arrayOf(ThemeManager.JANCAR_LED_KEY)
            )
        }
    }
}
