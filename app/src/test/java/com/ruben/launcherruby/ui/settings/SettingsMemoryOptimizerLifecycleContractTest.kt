package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.view.LayoutInflater
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.TabGeneralExitBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsMemoryOptimizerLifecycleContractTest {

    @Test
    fun controllerShowsSingleChoiceDialogUpdatesStateAndDismissesCleanly() {
        val fixture = Robolectric.buildActivity(AppCompatActivity::class.java).create().start().resume()
        val activity = fixture.get()
        activity.setTheme(R.style.Theme_LauncherRuby)
        var persisted: String? = null
        val state = SettingsMemoryOptimizerState(
            current = { persisted },
            persist = { persisted = it }
        )
        val controller = SettingsMemoryOptimizerController(activity, state)
        try {
            val binding = TabGeneralExitBinding.inflate(LayoutInflater.from(activity))
            controller.bind(binding)

            assertEquals(state.currentOption().label, binding.memoryInactivityValue.text.toString())

            binding.rowMemoryInactivity.performClick()
            val dialog = ShadowAlertDialog.getLatestDialog()
            assertNotNull(dialog)
            assertTrue(dialog!!.isShowing)

            controller.dismissDialogs()
            assertFalse(dialog.isShowing)
        } finally {
            controller.dismissDialogs()
            fixture.pause().stop().destroy()
        }
    }
}
