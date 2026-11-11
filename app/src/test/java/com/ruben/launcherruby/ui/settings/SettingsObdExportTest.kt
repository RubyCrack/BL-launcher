package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import com.ruben.launcherruby.ui.activities.SettingsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsObdExportTest {
    @Test fun unavailableUsbOpensDocumentPickerWithTheOriginalTrace() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val owner = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = owner.get()
        val trace = "ATZ\rELM327 v2.3\r>"
        try {
            DiagnosticLogStorage.setExportFolder(activity, Uri.parse("content://missing/tree/usb"))
            DrivingActionSignals.updateVehicle(0, SystemClock.elapsedRealtime())
            SettingsActivity::class.java.getDeclaredField("ioDispatcher").apply { isAccessible = true }.set(activity, dispatcher)
            SettingsActivity::class.java.getDeclaredMethod("exportObd", String::class.java)
                .apply { isAccessible = true }.invoke(activity, trace)
            runCurrent()
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, shadowOf(activity).nextStartedActivityForResult?.intent?.action)
            val pending = SettingsActivity::class.java.getDeclaredField("pendingObdTrace").apply { isAccessible = true }
            assertEquals(trace, pending.get(activity))
        } finally {
            DiagnosticLogStorage.useDefaultExportFolder(activity)
            owner.pause().stop().destroy()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
