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

    @Test
    fun updatePhysicalButtonsColorSerializesAndCoalescesToLatestColor() {
        val resolver = mockk<ContentResolver>()
        val context = mockk<android.content.Context> {
            every { applicationContext } returns this
            every { contentResolver } returns resolver
        }
        val firstEntered = java.util.concurrent.CountDownLatch(1)
        val releaseFirst = java.util.concurrent.CountDownLatch(1)
        val inFlight = java.util.concurrent.atomic.AtomicInteger(0)
        val maxConcurrent = java.util.concurrent.atomic.AtomicInteger(0)
        val writtenValues = java.util.Collections.synchronizedList(mutableListOf<String>())
        val done = java.util.concurrent.CountDownLatch(1)

        every {
            resolver.update(
                ThemeManager.JANCAR_SETTINGS_URI,
                any(),
                "name=?",
                arrayOf(ThemeManager.JANCAR_LED_KEY)
            )
        } answers {
            val current = inFlight.incrementAndGet()
            maxConcurrent.updateAndGet { maxOf(it, current) }
            try {
                val values = secondArg<ContentValues>()
                val v = values.getAsString("value")
                writtenValues += v
                if (writtenValues.size == 1) {
                    firstEntered.countDown()
                    check(releaseFirst.await(5, java.util.concurrent.TimeUnit.SECONDS))
                } else if (v == ThemeManager.encodeJancarLedLight(Color.BLUE).toString()) {
                    done.countDown()
                }
                1
            } finally {
                inFlight.decrementAndGet()
            }
        }

        ThemeManager.updatePhysicalButtonsColor(context, Color.RED)
        assertTrue(firstEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        ThemeManager.updatePhysicalButtonsColor(context, Color.GREEN)
        ThemeManager.updatePhysicalButtonsColor(context, Color.BLUE)
        releaseFirst.countDown()

        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, maxConcurrent.get())
        assertEquals(ThemeManager.encodeJancarLedLight(Color.BLUE).toString(), writtenValues.last())
        assertTrue("Intermediate GREEN should be coalesced away", writtenValues.size <= 2)
    }
}
