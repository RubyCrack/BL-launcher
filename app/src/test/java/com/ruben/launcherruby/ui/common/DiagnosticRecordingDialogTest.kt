package com.ruben.launcherruby.ui.common

import android.app.Application
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingStatus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DiagnosticRecordingDialogTest {

    @Before
    fun setUp() {
        mockkObject(DiagnosticRecordingState, CombinedDiagnosticRecording)
        every { DiagnosticRecordingState.current() } returns DiagnosticRecordingStatus()
        every { CombinedDiagnosticRecording.obdAvailable(any()) } returns false
    }

    @After
    fun tearDown() {
        ShadowDialog.getLatestDialog()?.dismiss()
        unmockkObject(DiagnosticRecordingState, CombinedDiagnosticRecording)
    }

    @Test
    fun pickerAppliesThemeAccentAndEnablesContinueOnlyForValidSelection() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.Theme_LauncherRuby) }
        controller.setup()
        try {
            ProfilePrefsManager(activity).putString(Prefs.Key.UI_THEME, "Sky Glass")

            DiagnosticRecordingDialog.show(activity) {}
            ShadowLooper.idleMainLooper()

            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val skyAccent = ThemeManager.getThemeColors("Sky Glass").accent
            val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val icon = dialog.findViewById<ImageView>(R.id.imgIcon)
            val optionCan = dialog.findViewById<View>(R.id.optionCan)!!
            val optionObd = dialog.findViewById<View>(R.id.optionObd)!!

            assertFalse(positive.isEnabled)
            assertFalse(optionObd.isEnabled)
            assertEquals(View.GONE, optionObd.findViewById<View>(R.id.imgOptionCheck).visibility)
            assertEquals(skyAccent, icon?.imageTintList?.defaultColor)
            assertEquals(0xFF111111.toInt(), positive.currentTextColor)

            optionObd.performClick()
            assertFalse(positive.isEnabled)

            optionCan.performClick()
            assertTrue(optionCan.isSelected)
            val accessibility = AccessibilityNodeInfo.obtain()
            optionCan.onInitializeAccessibilityNodeInfo(accessibility)
            assertTrue(accessibility.isCheckable)
            assertTrue(accessibility.isChecked)
            optionCan.performClick()
            optionCan.onInitializeAccessibilityNodeInfo(accessibility)
            assertFalse(accessibility.isChecked)
            optionCan.performClick()
            assertTrue(positive.isEnabled)
            assertEquals(0xFF111111.toInt(), optionCan.findViewById<ImageView>(R.id.imgOptionCheck).imageTintList?.defaultColor)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun pickerSupportsLightThemeWithDarkReadableForeground() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.Theme_LauncherRuby) }
        controller.setup()
        try {
            ProfilePrefsManager(activity).putString(Prefs.Key.UI_THEME, "Light")
            every { CombinedDiagnosticRecording.obdAvailable(any()) } returns true

            DiagnosticRecordingDialog.show(activity) {}
            ShadowLooper.idleMainLooper()

            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val title = dialog.findViewById<TextView>(R.id.txtTitle)!!
            val optionObd = dialog.findViewById<View>(R.id.optionObd)!!

            assertEquals(0xFF14181F.toInt(), title.currentTextColor)
            assertTrue(optionObd.isEnabled)
            assertEquals(View.VISIBLE, optionObd.findViewById<View>(R.id.imgOptionCheck).visibility)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun badTokenExceptionOnShowDoesNotCrashOrLeakLifecycleObserver() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.Theme_LauncherRuby) }
        controller.setup()
        var observerPaused = false
        try {
            val badDialog = io.mockk.mockk<AlertDialog>(relaxed = true) {
                every { show() } throws android.view.WindowManager.BadTokenException("detached")
            }
            val observer = object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onPause(owner: androidx.lifecycle.LifecycleOwner) {
                    observerPaused = true
                }
            }
            val shown = DiagnosticRecordingDialog.showCreatedDialog(badDialog, activity, observer)
            assertEquals(null, shown)
            controller.pause()
            assertFalse("Observer must not be added when dialog.show() throws BadTokenException", observerPaused)
        } finally {
            controller.stop().destroy()
        }
    }
}
