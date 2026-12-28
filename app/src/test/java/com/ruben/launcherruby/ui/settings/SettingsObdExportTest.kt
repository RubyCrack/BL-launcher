package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import com.ruben.launcherruby.hardware.obd.ObdTrace
import com.ruben.launcherruby.ui.activities.SettingsActivity
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsObdExportTest {
    @Test fun unavailableUsbOpensDocumentPickerWithTheOriginalTrace() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.storage } returns dispatcher
        every { DispatcherProvider.io } returns dispatcher
        val intent = Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java)
            .putExtra("settings_section", "connections").putExtra("settings_tab", "obd")
        val owner = Robolectric.buildActivity(SettingsActivity::class.java, intent).setup()
        val activity = owner.get()
        try {
            DiagnosticLogStorage.setExportFolder(activity, Uri.parse("content://missing/tree/usb"))
            DrivingActionSignals.updateVehicle(0, SystemClock.elapsedRealtime())
            assertTrue(activity.findViewById<View>(R.id.btnObdExport).performClick())
            runCurrent()
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, shadowOf(activity).nextStartedActivityForResult?.intent?.action)
            val saved = Bundle()
            owner.saveInstanceState(saved)
            assertEquals(ObdTrace().snapshot(), saved.getString("obd_export"))
        } finally {
            DiagnosticLogStorage.useDefaultExportFolder(activity)
            owner.pause().stop().destroy()
            runCurrent()
            unmockkObject(DispatcherProvider)
            Dispatchers.resetMain()
        }
    }
}
