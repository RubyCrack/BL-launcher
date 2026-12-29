package com.ruben.launcherruby.utils

import android.app.Application
import android.content.Intent
import android.os.BadParcelableException
import android.os.Bundle
import java.io.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class JancarMcuEventMonitorTest {

    @Test fun sleepRetiresThePowerSessionOnceAndWakePreservesItsRevision() {
        val awake = McuState()
        val sleeping = JancarMcuEventMonitor.applyPowerSignal(awake, false)
        assertFalse(sleeping.powerAwake)
        assertEquals(1L, sleeping.powerRevision)
        assertEquals(sleeping, JancarMcuEventMonitor.applyPowerSignal(sleeping, false))
        val resumed = JancarMcuEventMonitor.applyPowerSignal(sleeping, true)
        assertTrue(resumed.powerAwake)
        assertEquals(1L, resumed.powerRevision)
        assertEquals(resumed, JancarMcuEventMonitor.applyPowerSignal(resumed, true))
        assertEquals(2L, JancarMcuEventMonitor.applyPowerSignal(resumed, false).powerRevision)
    }

    @Test fun powerSessionDoesNotRewriteRawAccOrReverseTelemetry() {
        val original = McuState(accActive = true, reverseActive = true, brakeActive = true)
        val sleeping = JancarMcuEventMonitor.applyPowerSignal(original, false)
        assertTrue(sleeping.accActive)
        assertTrue(sleeping.reverseActive)
        assertTrue(sleeping.brakeActive)
    }

    @Test fun incompleteOrInvalidAccBroadcastKeepsTheLastPowerState() {
        val action = "com.jancar.services.action.acc"
        val awake = McuState()
        val asleep = JancarMcuEventMonitor.applyPowerSignal(awake.copy(accActive = false), false)
        val invalid = listOf(
            Intent(action),
            Intent(action).putExtra("acc", "1"),
            Intent(action).putExtra("acc", object : Serializable {
                override fun equals(other: Any?) = other === this || other == 1
                override fun hashCode() = 1
            }),
            Intent(action).putExtra("acc", -1),
            Intent(action).putExtra("acc", 2),
            Intent(action).putExtra("acc", null as String?)
        ) + listOf(BadParcelableException("Invalid ACC extras"), RuntimeException("Unknown parcel type")).map { failure ->
            object : Intent(action) {
                override fun getExtras(): Bundle = throw failure
            }
        }

        for (current in listOf(awake, asleep)) {
            for (intent in invalid) {
                assertEquals(McuIntentUpdate(current), JancarMcuEventMonitor.reduceMcuIntent(current, intent))
            }
        }
    }

    @Test fun validBooleanAndIntegerAccExtrasHaveTheSameMeaning() {
        val action = "com.jancar.services.action.acc"
        for (active in listOf(false, true)) {
            val current = McuState(accActive = !active)
            val boolean = JancarMcuEventMonitor.reduceMcuIntent(current, Intent(action).putExtra("acc", active))
            val integer = JancarMcuEventMonitor.reduceMcuIntent(current, Intent(action).putExtra("acc", if (active) 1 else 0))
            assertEquals(integer, boolean)
            assertEquals(active, boolean.state.powerAwake)
        }
    }

    @Test fun quickBootDiagnosticName_soloClasificaEventosAutochipsConocidos() {
        assertEquals(
            "QUICKBOOT_POWER_OFF",
            JancarMcuEventMonitor.quickBootDiagnosticName("autochips.intent.action.QB_POWEROFF")
        )
        assertEquals(
            "QUICKBOOT_RESUME_APPS",
            JancarMcuEventMonitor.quickBootDiagnosticName("autochips.intent.action.RESUME_APPS")
        )
        assertEquals(
            "QUICKBOOT_SCREEN_OFF",
            JancarMcuEventMonitor.quickBootDiagnosticName(Intent.ACTION_SCREEN_OFF)
        )
        assertEquals(
            "QUICKBOOT_SCREEN_OFF",
            JancarMcuEventMonitor.quickBootDiagnosticName("autochips.intent.action.SCREEN_OFF")
        )
        assertNull(JancarMcuEventMonitor.quickBootDiagnosticName("android.intent.action.MAIN"))
    }

    @Test fun compactExtras_redactaValoresYLimitaNumeroDeEntradas() {
        val extras = linkedMapOf(
            "a" to "secret-payload-value",
            "b" to "2",
            "c" to "",
            "d" to "4",
            "e" to "5",
            "f" to "6",
            "g" to "7",
            "h" to "8",
            "i" to "9"
        )

        val dump = JancarMcuEventMonitor.compactExtras(extras)

        assertTrue(dump.contains("a=<redacted:20>"))
        assertTrue(dump.contains("c=empty"))
        assertFalse(dump.contains("secret-payload-value"))
        assertTrue(dump.contains("+1_more"))
        assertFalse(dump.contains("i="))
    }

    @Test fun reduceMcuIntent_unificaEstadoYDiagnosticoSinReflexion() {
        val initial = McuState()

        val accOff = JancarMcuEventMonitor.reduceMcuIntent(
            initial,
            Intent("com.jancar.services.action.acc").putExtra("acc", 0)
        )
        assertFalse(accOff.state.accActive)
        assertFalse(accOff.state.powerAwake)
        assertEquals(1L, accOff.state.powerRevision)
        assertEquals("MCU_ACC active=false", accOff.diagnosticEvent)

        val reverseOn = JancarMcuEventMonitor.reduceMcuIntent(
            accOff.state,
            Intent("android.backcar.action.STARTED")
        )
        assertTrue(reverseOn.state.reverseActive)
        assertEquals("MCU_REVERSE active=true", reverseOn.diagnosticEvent)

        val keyPrimary = JancarMcuEventMonitor.reduceMcuIntent(
            reverseOn.state,
            Intent("com.jancar.services.action.key.event")
                .putExtra("key_event_type", 1)
                .putExtra("keycode", 24)
        )
        assertEquals(1, keyPrimary.state.lastKeyEventType)
        assertEquals(24, keyPrimary.state.lastKeyEventCode)
        assertTrue(keyPrimary.diagnosticEvent!!.startsWith("MCU_KEY type=1 code=24 name="))

        val keyFallback = JancarMcuEventMonitor.reduceMcuIntent(
            keyPrimary.state,
            Intent("com.jancar.services.action.key.event")
                .putExtra("keytype", 2)
                .putExtra("key_event_id", 85)
        )
        assertEquals(2, keyFallback.state.lastKeyEventType)
        assertEquals(85, keyFallback.state.lastKeyEventCode)
        assertTrue(keyFallback.diagnosticEvent!!.startsWith("MCU_KEY type=2 code=85 name="))

        val autochips = JancarMcuEventMonitor.reduceMcuIntent(
            keyFallback.state,
            Intent("com.percherry.roundadas.LOOK_AROUND_360_CAN")
                .putExtra("power", "on")
                .putExtra("speed", "42")
        )
        assertEquals(keyFallback.state, autochips.state)
        assertEquals("CEM_CAN power=on gearBox=-- light=-- speed=42 steering=--", autochips.diagnosticEvent)

        val screenOff = JancarMcuEventMonitor.reduceMcuIntent(
            McuState(powerAwake = true),
            Intent(Intent.ACTION_SCREEN_OFF)
        )
        assertTrue(screenOff.state.powerAwake)
        assertEquals("QUICKBOOT_SCREEN_OFF", screenOff.state.lastQuickBootAction)
        assertEquals("QUICKBOOT_SCREEN_OFF", screenOff.diagnosticEvent)
    }

    @Test fun startPermiteActualizarCallbackYStopLimpiaRegistro() {
        val context = RuntimeEnvironment.getApplication()
        val firstCalls = mutableListOf<Boolean>()
        val secondCalls = mutableListOf<Boolean>()
        JancarMcuEventMonitor.stop(context)
        try {
            JancarMcuEventMonitor.start(context) { firstCalls += it }
            JancarMcuEventMonitor.start(context) { secondCalls += it }

            val callbackField = JancarMcuEventMonitor::class.java.getDeclaredField("onPowerChanged")
                .apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val activeCallback = callbackField.get(JancarMcuEventMonitor) as (Boolean) -> Unit
            activeCallback(false)

            assertTrue(firstCalls.isEmpty())
            assertEquals(listOf(false), secondCalls)

            JancarMcuEventMonitor.stop(context)
            val initializedField = JancarMcuEventMonitor::class.java.getDeclaredField("initialized")
                .apply { isAccessible = true }
            assertFalse(initializedField.getBoolean(JancarMcuEventMonitor))
        } finally {
            JancarMcuEventMonitor.stop(context)
        }
    }

    @Test fun invalidBrakeAndMalformedOtherBroadcastsKeepCurrentStateWithoutCrashing() {
        val brakeAction = "com.jancar.services.action.brake"
        val off = McuState(brakeActive = false, lastKeyEventCode = 7)
        val on = McuState(brakeActive = true, lastKeyEventCode = 7)
        val invalidBrake = listOf(
            Intent(brakeAction),
            Intent(brakeAction).putExtra("brake", "1"),
            Intent(brakeAction).putExtra("brake", -1),
            Intent(brakeAction).putExtra("brake", 2),
            Intent(brakeAction).putExtra("brake", null as String?)
        ) + listOf(BadParcelableException("bad brake"), RuntimeException("bad parcel")).map { failure ->
            object : Intent(brakeAction) { override fun getExtras(): Bundle = throw failure }
        }
        for (current in listOf(off, on)) {
            for (intent in invalidBrake) {
                assertEquals(McuIntentUpdate(current), JancarMcuEventMonitor.reduceMcuIntent(current, intent))
            }
            val expected = current.copy(brakeActive = !current.brakeActive)
            assertEquals(expected, JancarMcuEventMonitor.reduceMcuIntent(current, Intent(brakeAction).putExtra("brake", !current.brakeActive)).state)
            assertEquals(expected, JancarMcuEventMonitor.reduceMcuIntent(current, Intent(brakeAction).putExtra("brake", if (!current.brakeActive) 1 else 0)).state)
        }
        for (action in listOf("com.jancar.services.action.key.event", "com.percherry.roundadas.LOOK_AROUND_360_CAN")) {
            val bad = object : Intent(action) { override fun getExtras(): Bundle = throw BadParcelableException("bad") }
            assertEquals(McuIntentUpdate(on), JancarMcuEventMonitor.reduceMcuIntent(on, bad))
        }
    }

    @Test fun autochipsCanExtrasAreControlCharStrippedAndLengthCapped() {
        val malicious = "ok\r\nFAKE_LINE\t" + "X".repeat(200)
        val update = JancarMcuEventMonitor.reduceMcuIntent(
            McuState(),
            Intent("com.percherry.roundadas.LOOK_AROUND_360_CAN").putExtra("power", malicious)
        )
        val event = update.diagnosticEvent!!
        assertFalse(event.contains('\r'))
        assertFalse(event.contains('\n'))
        assertFalse(event.contains('\t'))
        assertTrue(event.length < 100)
        assertFalse(event.contains("X".repeat(40)))
    }
}
