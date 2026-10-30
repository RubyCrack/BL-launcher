package com.ruben.launcherruby.ui.home.startup

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeCountdownController
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeOverlayPresentation
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AutoResumeOverlayImmediateReturnTest {
    @Test fun separateHomeButtonReturnsDuringCountdownAndFitsTheOverlay() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        for (theme in listOf("Light", "Dark")) {
            val root = LayoutInflater.from(context).inflate(R.layout.layout_auto_resume_overlay, null)
            val events = mutableListOf<AutoResumeOverlayReturnController.Event>()
            lateinit var countdown: AutoResumeCountdownController
            val presentation = AutoResumeOverlayPresentation(root, { countdown.click() }, { countdown.returnNow() })
            countdown = AutoResumeCountdownController(presentation::render, events::add)
            presentation.applyTheme(theme)
            val session = countdown.start(30_000L)
            val width = (600 * context.resources.displayMetrics.density).toInt()
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            val home = root.findViewById<TextView>(R.id.btnReturnHome)
            assertTrue(home.height >= 64 * context.resources.displayMetrics.density)
            assertTrue(home.right <= root.width)
            assertTrue(home.isEnabled)
            val image = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                root.draw(android.graphics.Canvas(image))
                val file = java.io.File("build/outputs/car-overlay-$theme.png")
                file.parentFile?.mkdirs()
                file.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            } finally { image.recycle() }
            home.performClick()
            countdown.finish(session)
            assertEquals(listOf(AutoResumeOverlayReturnController.Event.MANUAL, AutoResumeOverlayReturnController.Event.RETURN), events)
            assertFalse(home.isEnabled)
        }
    }
}
