package com.ruben.launcherruby.ui.legal

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LegalNoticeControllerTest {
    @Test fun freshInstallWithoutAcknowledgementShowsNotice() {
        assertTrue(LegalNoticeController.shouldShow(false, 100L, 100L))
    }

    @Test fun acknowledgementSurvivesLaterLaunches() {
        assertFalse(LegalNoticeController.shouldShow(true, 100L, 100L))
    }

    @Test fun existingInstallDoesNotAcquireDialogAfterUpgrade() {
        assertFalse(LegalNoticeController.shouldShow(false, 100L, 200L))
    }

    @Test fun unknownInstallHistoryDoesNotInterruptStartup() {
        assertFalse(LegalNoticeController.shouldShow(false, 0L, 0L))
    }

    @Test fun showKeepsTransparentWindowBackgroundAfterAsyncOnShowListener() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.Theme_LauncherRuby) }
        controller.setup()
        val legal = LegalNoticeController(activity)
        try {
            legal.show()
            ShadowLooper.idleMainLooper()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val bg = dialog.window?.decorView?.background as? ColorDrawable
            assertEquals(Color.TRANSPARENT, bg?.color)
        } finally {
            legal.dismiss()
            controller.pause().stop().destroy()
        }
    }
}
