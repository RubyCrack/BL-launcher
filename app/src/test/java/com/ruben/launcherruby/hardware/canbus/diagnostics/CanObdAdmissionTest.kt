package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.app.Application
import android.content.Context
import com.ruben.launcherruby.core.prefs.Prefs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CanObdAdmissionTest {
    @Test fun obdEventsNeedBothExplicitEnablementAndAnAcceptingCanSession() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        CanBusDiagnosticLogger::class.java.getDeclaredField("initializationScheduled")
            .apply { isAccessible = true }.setBoolean(CanBusDiagnosticLogger, false)
        CanBusDiagnosticLogger.initialize(context)
        val admission = CanBusDiagnosticLogger::class.java.getDeclaredField("sessionAdmission")
            .apply { isAccessible = true }.get(CanBusDiagnosticLogger) as DiagnosticSessionAdmission
        // Admit without opening a file or touching hardware; exercise the real public log gate.
        val first = admission.start {}!!
        try {
            prefs.edit().remove(Prefs.Key.OBD_ENABLED).commit()
            CanBusDiagnosticLogger.logObd("disabled-by-default")
            assertEquals(0L, admission.stats(first)!!.admitted)
            prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, true).commit()
            CanBusDiagnosticLogger.logObd("enabled")
            assertEquals(1L, admission.stats(first)!!.admitted)
            prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, false).commit()
            CanBusDiagnosticLogger.logObd("disabled-again")
            assertEquals(1L, admission.stats(first)!!.admitted)
            admission.stop {}
            prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, true).commit()
            CanBusDiagnosticLogger.logObd("no-can-session")
            val second = admission.start {}!!
            CanBusDiagnosticLogger.logObd("late-fap-reply", first)
            assertEquals(0L, admission.stats(second)!!.admitted)
            CanBusDiagnosticLogger.logObd("current-fap-reply", second)
            assertEquals(1L, admission.stats(second)!!.admitted)
        } finally {
            admission.stop {}
            prefs.edit().remove(Prefs.Key.OBD_ENABLED).commit()
        }
    }
}
