package com.ruben.launcherruby.ui.home.startup

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeStartupPermissionsControllerTest {

    @Test
    fun interruptedRequestCanBeShownAgainWithoutNotificationFollowUp() {
        val activity = Robolectric.buildActivity(TestHostActivity::class.java).setup().get()
        val prefs = activity.getSharedPreferences("startup_perms_interrupted", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val results = mutableListOf<StartupPermissionResult>()
        val controller = HomeStartupPermissionsController(activity, prefs, results::add)
        assertTrue(controller.requestIfNeeded())
        (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(controller.onRequestPermissionsResult(1010, intArrayOf()))
        assertFalse(prefs.getBoolean("startup_permissions_prompted_v1", false))
        assertFalse(controller.canPromptNotificationListener())
        assertEquals(listOf(StartupPermissionResult.SKIPPED), results)
        assertTrue(controller.requestIfNeeded())
        controller.dismissDialogs()
    }

    @Test
    fun allGrantedAllowsFollowUp() {
        val result = HomeStartupPermissionsController.fromGrantResults(intArrayOf(0, 0))

        assertEquals(StartupPermissionResult.GRANTED, result)
        assertTrue(HomeStartupPermissionsController.allowsFollowUpPrompt(result))
    }

    @Test
    fun partialOrEmptyResultIsDenied() {
        assertEquals(
            StartupPermissionResult.DENIED,
            HomeStartupPermissionsController.fromGrantResults(intArrayOf(0, -1))
        )
        assertEquals(
            StartupPermissionResult.DENIED,
            HomeStartupPermissionsController.fromGrantResults(intArrayOf())
        )
    }

    @Test
    fun deniedAndSkippedDoNotAllowFollowUp() {
        assertFalse(
            HomeStartupPermissionsController.allowsFollowUpPrompt(StartupPermissionResult.DENIED)
        )
        assertFalse(
            HomeStartupPermissionsController.allowsFollowUpPrompt(StartupPermissionResult.SKIPPED)
        )
    }

    @Test
    fun audioPromptGateSuppressesEveryCallerUntilStartupAllowsIt() {
        val gate = StartupPermissionFollowUpGate()

        assertFalse(gate.canRequestAudioPermission())
        gate.onPermissionResult(StartupPermissionResult.SKIPPED)
        assertFalse(gate.canRequestAudioPermission())
        gate.onPermissionResult(StartupPermissionResult.DENIED)
        assertFalse(gate.canRequestAudioPermission())
        gate.onPermissionResult(StartupPermissionResult.GRANTED)
        assertTrue(gate.canRequestAudioPermission())
    }

    @Test
    fun audioPromptGateRestoresPersistedDecisionAfterRecreation() {
        val gate = StartupPermissionFollowUpGate()

        gate.restoreFollowUpAllowed(false)
        assertFalse(gate.canRequestAudioPermission())
        gate.restoreFollowUpAllowed(true)

        assertTrue(gate.canRequestAudioPermission())
    }

    @Test
    fun positiveButtonDoesNotPersistPromptedBeforeRuntimePermissionResultArrives() {
        val activity = Robolectric.buildActivity(TestHostActivity::class.java).setup().get()
        val prefs = activity.getSharedPreferences("startup_perms_test_positive", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val results = mutableListOf<StartupPermissionResult>()
        val controller = HomeStartupPermissionsController(activity, prefs, results::add)

        assertTrue(controller.requestIfNeeded())
        val dialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(prefs.getBoolean("startup_permissions_prompted_v1", false))
        assertFalse(controller.canPromptNotificationListener())
        assertTrue(controller.isPending)

        // Optional RECORD_AUDIO denied while other permissions granted:
        // marks prompted complete, keeps audio follow-up disabled, and delivers DENIED (not SKIPPED).
        assertTrue(
            controller.onRequestPermissionsResult(
                1010,
                intArrayOf(PackageManager.PERMISSION_GRANTED, PackageManager.PERMISSION_DENIED)
            )
        )
        assertFalse(controller.isPending)
        assertTrue(prefs.getBoolean("startup_permissions_prompted_v1", false))
        assertTrue(controller.canPromptNotificationListener())
        assertFalse(controller.canContinueWithFollowUpPrompts())
        assertEquals(listOf(StartupPermissionResult.DENIED), results)
        controller.dismissDialogs()
    }

    @Test
    fun negativeButtonAndCancelPersistPromptedAndDeliverSkipped() {
        val activity = Robolectric.buildActivity(TestHostActivity::class.java).setup().get()
        val prefs = activity.getSharedPreferences("startup_perms_test_skip", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val results = mutableListOf<StartupPermissionResult>()
        val controller = HomeStartupPermissionsController(activity, prefs, results::add)

        assertTrue(controller.requestIfNeeded())
        val dialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(prefs.getBoolean("startup_permissions_prompted_v1", false))
        assertFalse(controller.canContinueWithFollowUpPrompts())
        assertFalse(controller.canPromptNotificationListener())
        assertEquals(listOf(StartupPermissionResult.SKIPPED), results)
        assertFalse(controller.requestIfNeeded())
        controller.dismissDialogs()

        // Also verify dialog cancellation persists prompted + SKIPPED.
        prefs.edit().clear().commit()
        results.clear()
        assertTrue(controller.requestIfNeeded())
        val cancelDialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
        cancelDialog.cancel()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(prefs.getBoolean("startup_permissions_prompted_v1", false))
        assertFalse(controller.canContinueWithFollowUpPrompts())
        assertFalse(controller.canPromptNotificationListener())
        assertEquals(listOf(StartupPermissionResult.SKIPPED), results)
        controller.dismissDialogs()
    }

    @Test
    fun grantingAllPermissionsEnablesAudioFollowUpGate() {
        val activity = Robolectric.buildActivity(TestHostActivity::class.java).setup().get()
        val prefs = activity.getSharedPreferences("startup_perms_test_granted", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        shadowOf(activity).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val results = mutableListOf<StartupPermissionResult>()
        val controller = HomeStartupPermissionsController(activity, prefs, results::add)

        assertTrue(controller.requestIfNeeded())
        val dialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(
            controller.onRequestPermissionsResult(
                1010,
                intArrayOf(PackageManager.PERMISSION_GRANTED, PackageManager.PERMISSION_GRANTED)
            )
        )
        assertTrue(controller.canPromptNotificationListener())
        assertTrue(controller.canContinueWithFollowUpPrompts())
        assertEquals(listOf(StartupPermissionResult.GRANTED), results)
        controller.dismissDialogs()
    }

    @Test
    fun notificationFollowUpInheritsLegacyDecisionWhenNewKeyIsAbsent() {
        val activity = Robolectric.buildActivity(TestHostActivity::class.java).setup().get()
        val prefs = activity.getSharedPreferences("startup_perms_legacy", Context.MODE_PRIVATE)
        val controller = HomeStartupPermissionsController(activity, prefs, onRuntimePermissionsHandled = {})
        prefs.edit().putBoolean("startup_permissions_prompted_v1", true)
            .putBoolean("startup_follow_up_allowed_v1", true).commit()
        assertFalse(controller.requestIfNeeded())
        assertTrue(controller.canPromptNotificationListener())
        prefs.edit().putBoolean("startup_follow_up_allowed_v1", false).commit()
        assertFalse(controller.canPromptNotificationListener())
    }

    class TestHostActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: android.os.Bundle?) {
            setTheme(R.style.Theme_LauncherRuby)
            super.onCreate(savedInstanceState)
        }
    }
}
