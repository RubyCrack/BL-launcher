package com.ruben.launcherruby.ui.common

import android.app.Application
import android.content.DialogInterface
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LauncherDialogBuilderTest {
    private fun withActivity(test: (AppCompatActivity) -> Unit) {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        host.get().setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        try { test(host.get()) } finally { host.pause().stop().destroy() }
    }

    @Test fun afterShowCanOverrideSharedWindowWidth() = withActivity { activity ->
        val dialog = LauncherDialogBuilder(activity) { shown ->
            shown.window!!.setLayout(321, 400)
        }.setMessage("Selector").create()
        dialog.show()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(321, dialog.window!!.attributes.width)
        assertEquals(400, dialog.window!!.attributes.height)
        dialog.dismiss()
    }

    @Test fun sharedHeaderKeepsConfirmationAndDismissCallbacks() = withActivity { activity ->
        var accepted = false
        var dismissed = false
        val dialog = LauncherDialogBuilder(activity)
            .setTitle(R.string.trip_reset_title)
            .setMessage("Message")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Reiniciar") { _, which ->
                assertEquals(DialogInterface.BUTTON_POSITIVE, which)
                accepted = true
            }.create()
        dialog.setOnDismissListener { dismissed = true }
        dialog.show()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(activity.getString(R.string.trip_reset_title), dialog.findViewById<TextView>(R.id.txtTitle)!!.text)
        assertNotNull(dialog.findViewById<View>(R.id.imgIcon))
        assertFalse(accepted)
        assertTrue(dialog.getButton(DialogInterface.BUTTON_POSITIVE).minHeight >= 56 * activity.resources.displayMetrics.density)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(accepted)
        assertTrue(dismissed)
        assertFalse(dialog.isShowing)
    }

    @Test fun choicesAndNegativeActionKeepTheirOriginalBehavior() = withActivity { activity ->
        var selected = -1
        var cancelled = false
        val dialog = LauncherDialogBuilder(activity).setTitle("Options")
            .setSingleChoiceItems(arrayOf("First", "Second"), 1) { _, index -> selected = index }
            .setNegativeButton("Cancelar") { _, _ -> cancelled = true }.create()
        dialog.show()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, dialog.listView.checkedItemPosition)
        dialog.listView.performItemClick(null, 0, 0)
        assertEquals(0, selected)
        assertTrue(dialog.isShowing)
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(cancelled)
        assertFalse(dialog.isShowing)
    }

    @Test fun customWarningRetainsItsButtonsAndCannotBeDismissedWithBackWhenLocked() = withActivity { activity ->
        val content = activity.layoutInflater.inflate(R.layout.dialog_warning, null)
        content.findViewById<TextView>(R.id.txtTitle).text = "Custom warning"
        var accepted = false
        val dialog = LauncherDialogBuilder(activity).setView(content).setCancelable(false).create()
        content.findViewById<Button>(R.id.btnAccept).setOnClickListener { accepted = true; dialog.dismiss() }
        dialog.show()
        dialog.window!!.setLayout(500, 400)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(400, dialog.window!!.attributes.height)
        dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        assertTrue(dialog.isShowing)
        assertFalse(accepted)
        content.findViewById<Button>(R.id.btnAccept).performClick()
        assertTrue(accepted)
        assertFalse(dialog.isShowing)
    }
}
