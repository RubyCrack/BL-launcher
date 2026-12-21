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

    private fun decode(
        decoder: JancarCanAlarmDecoder,
        parcel: Parcel,
        counter: CanCallbackCounter = CanCallbackCounter(),
        appContext: android.content.Context? = null,
        isStillCurrent: () -> Boolean = { true },
        logDecodeError: (Throwable) -> Unit = {},
        sessionToken: Long? = null
    ) {
        try {
            decoder.decodeAndLog(
                parcel = parcel,
                counter = counter,
                appContext = appContext,
                isStillCurrent = isStillCurrent,
                logDecodeError = logDecodeError,
                sessionToken = sessionToken
            )
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun localeChangeInvalidatesCachedAlarmStrings() {
        val original = Locale.getDefault()
        val alerts = mutableListOf<String>()
        val tokens = mutableListOf<Long?>()
        var loadCount = 0
        val esRes = mockk<Resources> { every { getString(42) } returns "Fallo motor" }
        val enRes = mockk<Resources> { every { getString(42) } returns "Engine fault" }
        val decoder = JancarCanAlarmDecoder(
            loadResources = { if (loadCount++ == 0) esRes else enRes },
            emitAlert = { event, token -> alerts += event; tokens.add(token) }
        )
        val app = RuntimeEnvironment.getApplication()
        try {
            Locale.setDefault(Locale.forLanguageTag("es-ES"))
            decode(decoder, alarmParcel(42), appContext = app, sessionToken = 7L)
            // Same locale reuses cache and deduplicates identical diagnostic.
            decode(decoder, alarmParcel(42), appContext = app, sessionToken = 7L)
            assertEquals(1, loadCount)
            assertEquals(listOf("PSA_ALERTS group=warnings title=Avisos items=Fallo_motor"), alerts)
            assertEquals(listOf(7L), tokens)

            // Locale swap invalidates cached resources and emits localized string.
            Locale.setDefault(Locale.US)
            decode(decoder, alarmParcel(42), appContext = app, sessionToken = 8L)
            assertEquals(2, loadCount)
            assertEquals("PSA_ALERTS group=warnings title=Avisos items=Engine_fault", alerts.last())
            assertEquals(8L, tokens.last())
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun identicalAlarmIsLoggedOncePerRecordingToken() {
        val tokens = mutableListOf<Long?>()
        val decoder = JancarCanAlarmDecoder(emitAlert = { _, token -> tokens.add(token) })
        for (token in listOf(7L, 7L, 8L, 8L)) {
            decode(decoder, alarmParcel(0, literal = "Aviso"), sessionToken = token)
        }
        assertEquals(listOf(7L, 8L), tokens)
    }

    @Test
    fun rejectedAlarmCanBeLoggedWhenTheQueueHasCapacity() {
        var submissions = 0
        val decoder = JancarCanAlarmDecoder(emitAlert = { _, _ -> ++submissions > 1 })
        repeat(3) { decode(decoder, alarmParcel(0, literal = "Aviso"), sessionToken = 7L) }
        assertEquals(2, submissions)
    }

    @Test
    fun staleCallbackCountsOutcomesWithoutEmittingAndClearEmitsStateClear() {
        val alerts = mutableListOf<String>()
        val errors = mutableListOf<Throwable>()
        val counter = CanCallbackCounter()
        val decoder = JancarCanAlarmDecoder(emitAlert = { event, _ -> alerts.add(event) })

        decode(decoder, alarmParcel(0, literal = "Aviso stale"), counter = counter, isStillCurrent = { false }, logDecodeError = { errors += it })
        assertTrue(alerts.isEmpty())
        assertEquals(1, counter.snapshot().decoded)

        val invalidParcel = Parcel.obtain().apply { writeInt(999); setDataPosition(0) }
        decode(decoder, invalidParcel, counter = counter, isStillCurrent = { false }, logDecodeError = { errors += it })
        assertTrue(errors.isEmpty())
        assertEquals(1, counter.snapshot().invalid)

        decode(decoder, alarmParcel(0, literal = "Aviso vivo"), counter = counter)
        decode(decoder, alarmParcel(0, literal = "Aviso vivo"), counter = counter)
        decode(decoder, alarmParcel(0, includeGroup = false), counter = counter)
        assertEquals(
            listOf(
                "PSA_ALERTS group=warnings title=Avisos items=Aviso_vivo",
                "PSA_ALERTS state=clear"
            ),
            alerts
        )
        assertEquals(4, counter.snapshot().decoded)
        assertEquals(1, counter.snapshot().invalid)
    }

    @Test
    fun zeroResourceWithBlankLiteralFormatsAsDoubleDash() {
        val alerts = mutableListOf<String>()
        val decoder = JancarCanAlarmDecoder(emitAlert = { event, _ -> alerts.add(event) })
        decode(decoder, alarmParcel(0, literal = "   "))
        assertEquals(listOf("PSA_ALERTS group=warnings title=Avisos items=--"), alerts)
    }

    @Test
    fun loadResourcesFailureFallsBackToHexResourceId() {
        val alerts = mutableListOf<String>()
        val decoder = JancarCanAlarmDecoder(
            loadResources = { error("package missing") },
            emitAlert = { event, _ -> alerts.add(event) }
        )
        decode(decoder, alarmParcel(0x2A), appContext = RuntimeEnvironment.getApplication())
        assertEquals(listOf("PSA_ALERTS group=warnings title=Avisos items=0x2a"), alerts)
    }

    @Test
    fun truncatedStringParcelIncrementsInvalidAndLogsDecodeError() {
        val errors = mutableListOf<Throwable>()
        val counter = CanCallbackCounter()
        val parcel = Parcel.obtain().apply {
            writeInt(1)
            writeInt(1)
            writeInt(0)
            writeInt(1)
            writeString("Entry")
            writeInt(1)
            writeInt(0)
            setDataPosition(0)
        }
        val decoder = JancarCanAlarmDecoder(emitAlert = { _, _ -> true })
        decode(decoder, parcel, counter = counter, logDecodeError = { errors += it })
        assertEquals(1, counter.snapshot().invalid)
        assertEquals(0, counter.snapshot().decoded)
        assertEquals(1, errors.size)
        assertTrue(errors.single() is IllegalArgumentException)
    }

    @Test
    fun nullParcelableEntryIsSkippedWithoutDroppingValidEntries() {
        val alerts = mutableListOf<String>()
        val counter = CanCallbackCounter()
        val parcel = Parcel.obtain().apply {
            writeInt(1)
            writeInt(1)
            writeInt(0)
            writeInt(3)
            writeString(null)
            writeString("Entry")
            writeInt(0)
            writeInt(0)
            writeString("Avisos")
            writeString("Entry")
            writeInt(1)
            writeInt(0)
            writeString("Fallo FAP")
            setDataPosition(0)
        }
        val decoder = JancarCanAlarmDecoder(emitAlert = { event, _ -> alerts.add(event) })
        decode(decoder, parcel, counter = counter)
        assertEquals(1, counter.snapshot().decoded)
        assertEquals(0, counter.snapshot().invalid)
        assertEquals(listOf("PSA_ALERTS group=warnings title=Avisos items=Fallo_FAP"), alerts)
    }
}
