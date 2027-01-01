package com.ruben.launcherruby.ui.common

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppSelectionDialogTest {

    @Test
    fun keepsTransparentWindowBackgroundAfterAsyncOnShowAndClearsAdapterOnDismiss() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.Theme_LauncherRuby) }
        controller.setup()
        var dismissed = false
        var dismissedDialog: androidx.appcompat.app.AlertDialog? = null
        val selections = mutableListOf<String>()
        try {
            val dialog = AppSelectionDialog.show(
                activity = activity,
                title = "Apps",
                options = listOf("Waze" to "com.waze"),
                freeformWidth = 360,
                onSelect = { _, pkg -> selections += pkg },
                onDismiss = {
                    dismissed = true
                    dismissedDialog = it
                }
            )
            assertNotNull(dialog)
            ShadowLooper.idleMainLooper()

            val background = dialog!!.window?.decorView?.background as? ColorDrawable
            assertEquals(Color.TRANSPARENT, background?.color)
            assertEquals(360, dialog.window?.attributes?.width)
            assertEquals(Gravity.END or Gravity.CENTER_VERTICAL, dialog.window?.attributes?.gravity)

            val list = dialog.findViewById<RecyclerView>(R.id.rvAppList)!!
            list.measure(
                View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY)
            )
            list.layout(0, 0, 360, 320)
            val row = list.findViewHolderForAdapterPosition(0)!!.itemView
            row.performClick()
            row.performClick()
            ShadowLooper.idleMainLooper()

            assertEquals(listOf("com.waze"), selections)
            assertTrue(dismissed)
            assertTrue(dismissedDialog === dialog)
            assertNull(list.adapter)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun returnsNullWhenActivityIsFinishing() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.Theme_LauncherRuby) }
        controller.setup()
        activity.finish()
        assertNull(
            AppSelectionDialog.show(
                activity = activity,
                title = "Apps",
                options = listOf("Waze" to "com.waze"),
                onSelect = { _, _ -> }
            )
        )
        controller.pause().stop().destroy()
    }
}
