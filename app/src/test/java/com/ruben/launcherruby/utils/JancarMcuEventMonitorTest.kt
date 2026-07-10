package com.ruben.launcherruby.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JancarMcuEventMonitorTest {

    @Test fun quickBootDiagnosticName_soloClasificaEventosAutochipsConocidos() {
        assertEquals(
            "QUICKBOOT_POWER_OFF",
            JancarMcuEventMonitor.quickBootDiagnosticName("autochips.intent.action.QB_POWEROFF")
        )
        assertEquals(
            "QUICKBOOT_RESUME_APPS",
            JancarMcuEventMonitor.quickBootDiagnosticName("autochips.intent.action.RESUME_APPS")
        )
        assertNull(JancarMcuEventMonitor.quickBootDiagnosticName("android.intent.action.MAIN"))
    }

    @Test fun compactExtras_limitaValoresYNumeroDeEntradas() {
        val extras = linkedMapOf(
            "a" to "x".repeat(100),
            "b" to "2",
            "c" to "3",
            "d" to "4",
            "e" to "5",
            "f" to "6",
            "g" to "7",
            "h" to "8",
            "i" to "9"
        )

        val dump = McuBroadcastPolicy.compactExtras(extras)

        assertTrue(dump.contains("a=" + "x".repeat(McuBroadcastPolicy.MAX_EXTRA_VALUE_CHARS) + "..."))
        assertTrue(dump.contains("+1_more"))
        assertFalse(dump.contains("i=9"))
    }

    @Test fun registrationState_soloSeMarcaTrasRegistrarConExito() {
        assertFalse(McuBroadcastPolicy.shouldMarkRegistered(false))
        assertTrue(McuBroadcastPolicy.shouldMarkRegistered(true))
    }
}
