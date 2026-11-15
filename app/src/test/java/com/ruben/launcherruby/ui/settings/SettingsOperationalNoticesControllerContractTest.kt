package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.os.Looper
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.maps.MapDiagnostics
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsOperationalNoticesControllerContractTest {

    @Test
    fun emptySnapshotShowsNoAlertsDialogAndDismissDialogsClosesIt() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).create().get().apply {
            setTheme(R.style.Theme_LauncherRuby)
        }
        val controller = SettingsOperationalNoticesController(activity, ProfilePrefsManager(activity))
        val button = TextView(activity)
        val snapshot = snapshot(internetOk = true)

        controller.bind(button, snapshot)

        assertEquals(0.55f, button.alpha, 0.01f)
        assertEquals(activity.getString(R.string.settings_advanced_status_no_alerts), button.text.toString())

        button.performClick()
        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull(dialog)
        assertTrue(dialog!!.isShowing)
        assertEquals(
            "Sin avisos activos",
            dialog.findViewById<TextView>(android.R.id.message)?.text?.toString()
        )

        controller.dismissDialogs()
        assertFalse(dialog.isShowing)
    }

    @Test
    fun dismissibleNoticeShowsHelpCanHideForSessionAndReleasesDialogsOnDismiss() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).create().get().apply {
            setTheme(R.style.Theme_LauncherRuby)
        }
        val controller = SettingsOperationalNoticesController(activity, ProfilePrefsManager(activity))
        val button = TextView(activity)
        val snapshot = snapshot(internetOk = false)

        controller.bind(button, snapshot)

        assertEquals(1f, button.alpha, 0.01f)
        assertEquals(activity.getString(R.string.settings_advanced_status_show_alerts), button.text.toString())

        button.performClick()
        val listDialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(listDialog.isShowing)
        listDialog.listView.performItemClick(null, 0, 0)

        val detailDialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(detailDialog.isShowing)
        assertEquals("POR QUÉ", detailDialog.getButton(AlertDialog.BUTTON_NEUTRAL).text.toString())
        assertEquals("OCULTAR SESIÓN", detailDialog.getButton(AlertDialog.BUTTON_NEGATIVE).text.toString())

        detailDialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val helpDialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(helpDialog.isShowing)
        helpDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        button.performClick()
        (ShadowDialog.getLatestDialog() as AlertDialog).listView.performItemClick(null, 0, 0)
        val hideDetailDialog = ShadowDialog.getLatestDialog() as AlertDialog
        hideDetailDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val emptyAfterHide = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(emptyAfterHide.isShowing)
        assertEquals(
            "Sin avisos activos",
            emptyAfterHide.findViewById<TextView>(android.R.id.message)?.text?.toString()
        )

        controller.dismissDialogs()
        assertFalse(emptyAfterHide.isShowing)
    }

    private fun snapshot(internetOk: Boolean): LauncherDiagnostics.Snapshot = mockk(relaxed = true) {
        every { maps } returns MapDiagnostics.State(
            environment = MapDiagnostics.Environment(
                apiKeyPresent = true,
                playServicesOk = true,
                playServicesStatus = "OK",
                internetLikelyOk = internetOk
            ),
            lastMapReadyAgeMs = null,
            lastError = null
        )
        every { notificationListenerEnabled } returns true
        every { permissionStates } returns listOf("location" to true)
        every { torqueLaunchable } returns true
        every { appStates } returns emptyList()
        every { health } returns LauncherEventBus.HealthState()
    }
}
