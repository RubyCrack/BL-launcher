package com.ruben.launcherruby.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
