package com.ruben.launcherruby.hardware.canbus.client

import android.app.Application
import android.content.res.Resources
import android.os.Parcel
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanCallbackCounter
import io.mockk.every
import io.mockk.mockk
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class JancarCanAlarmDecoderTest {

    private fun alarmParcel(resourceId: Int, literal: String? = null, includeGroup: Boolean = true): Parcel {
        val parcel = Parcel.obtain()
        if (!includeGroup) {
            parcel.writeInt(0)
        } else {
            parcel.writeInt(1)
            parcel.writeInt(1)
            parcel.writeInt(0) // warnings
            parcel.writeInt(2)
            parcel.writeString("Entry")
            parcel.writeInt(0) // title
            parcel.writeInt(0)
            parcel.writeString("Avisos")
            parcel.writeString("Entry")
            parcel.writeInt(1) // item
            parcel.writeInt(resourceId)
            parcel.writeString(literal)
        }
        parcel.setDataPosition(0)
        return parcel
    }

    @Test
    fun localeChangeInvalidatesCachedAlarmStrings() {
        val original = Locale.getDefault()
        val alerts = mutableListOf<String>()
        var loadCount = 0
        val esRes = mockk<Resources> { every { getString(42) } returns "Fallo motor" }
        val enRes = mockk<Resources> { every { getString(42) } returns "Engine fault" }
        val decoder = JancarCanAlarmDecoder(
            loadResources = { if (loadCount++ == 0) esRes else enRes },
            emitAlert = { alerts += it }
        )
        val app = RuntimeEnvironment.getApplication()
        try {
            Locale.setDefault(Locale.forLanguageTag("es-ES"))
            alarmParcel(42).let { p ->
                try { decoder.decodeAndLog(p, CanCallbackCounter(), { app }, { true }, { _, _ -> }) } finally { p.recycle() }
            }
            // Same locale reuses cache and deduplicates identical diagnostic.
            alarmParcel(42).let { p ->
                try { decoder.decodeAndLog(p, CanCallbackCounter(), { app }, { true }, { _, _ -> }) } finally { p.recycle() }
            }
            assertEquals(1, loadCount)
            assertEquals(listOf("PSA_ALERTS group=warnings title=Avisos items=Fallo_motor"), alerts)

            // Locale swap invalidates cached resources and emits localized string.
            Locale.setDefault(Locale.US)
            alarmParcel(42).let { p ->
                try { decoder.decodeAndLog(p, CanCallbackCounter(), { app }, { true }, { _, _ -> }) } finally { p.recycle() }
            }
            assertEquals(2, loadCount)
            assertEquals("PSA_ALERTS group=warnings title=Avisos items=Engine_fault", alerts.last())
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun staleCallbackDoesNotEmitOrUpdateLastDiagnosticAndClearEmitsStateClear() {
        val alerts = mutableListOf<String>()
        val decoder = JancarCanAlarmDecoder(emitAlert = { alerts += it })
        alarmParcel(0, literal = "Aviso stale").let { p ->
            try { decoder.decodeAndLog(p, CanCallbackCounter(), { null }, { false }, { _, _ -> }) } finally { p.recycle() }
        }
        assertTrue(alerts.isEmpty())

        alarmParcel(0, literal = "Aviso vivo").let { p ->
            try { decoder.decodeAndLog(p, CanCallbackCounter(), { null }, { true }, { _, _ -> }) } finally { p.recycle() }
        }
        alarmParcel(0, literal = "Aviso vivo").let { p ->
            try { decoder.decodeAndLog(p, CanCallbackCounter(), { null }, { true }, { _, _ -> }) } finally { p.recycle() }
        }
        alarmParcel(0, includeGroup = false).let { p ->
            try { decoder.decodeAndLog(p, CanCallbackCounter(), { null }, { true }, { _, _ -> }) } finally { p.recycle() }
        }
        assertEquals(
            listOf(
                "PSA_ALERTS group=warnings title=Avisos items=Aviso_vivo",
                "PSA_ALERTS state=clear"
            ),
            alerts
        )
    }
}
