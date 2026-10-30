package com.ruben.launcherruby.ui.home.startup

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeCountdownController
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeOverlayPresentation
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AutoResumeOverlayPresentationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val themes = listOf("Light", "Dark", "Sky Glass", "Rose Dusk", "Arctic Drive", "Emerald Night", "Midnight Drive", "Sport Red", "Cyber Purple")

    @Test fun allThemesRemainReadableAndBothActionsFitNarrowAndRadioWidths() {
        instrumentation.runOnMainSync {
            for (fontScale in listOf(1f, 1.3f)) {
                val configuration = android.content.res.Configuration(instrumentation.targetContext.resources.configuration)
                configuration.fontScale = fontScale
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(configuration), R.style.Theme_LauncherRuby)
                for (theme in themes) for (widthDp in listOf(288, 460)) {
                    val view = LayoutInflater.from(context).inflate(R.layout.layout_auto_resume_overlay, null)
                    lateinit var controller: AutoResumeCountdownController
                    val renderer = AutoResumeOverlayPresentation(view, { controller.click() }, { controller.returnNow() })
                    val events = mutableListOf<AutoResumeOverlayReturnController.Event>()
                    controller = AutoResumeCountdownController(renderer::render, events::add)
                    renderer.applyTheme(theme)
                    controller.start()
                    layout(view, widthDp)
                    val surface = (view.background as GradientDrawable).color!!.defaultColor
                    val title = view.findViewById<TextView>(R.id.tvMessage)
                    val action = view.findViewById<TextView>(R.id.btnAction)
                    val counter = view.findViewById<TextView>(R.id.tvCountdown)
                    assertTrue("$theme title", ColorUtils.calculateContrast(title.currentTextColor, surface) >= 7)
                    assertTrue("$theme action", ColorUtils.calculateContrast(action.currentTextColor, surface) >= 4.5)
                    assertTrue("$theme counter", ColorUtils.calculateContrast(counter.currentTextColor,
                        (counter.background as GradientDrawable).color!!.defaultColor) >= 7)
                    val content = view.findViewById<View>(R.id.contentContainer)
                    assertTrue(content.height >= (64 * context.resources.displayMetrics.density).toInt())
                    content.performClick()
                    layout(view, widthDp)
                    assertEquals(AutoResumeCountdownController.Phase.MANUAL, controller.state.phase)
                    assertEquals(context.getString(R.string.auto_resume_paused), title.text.toString())
                    assertEquals(View.INVISIBLE, view.findViewById<ProgressBar>(R.id.progressBar).visibility)
                    for (text in listOf(title, action, counter)) {
                        assertTrue(text.width > 0)
                        assertTrue(text.height >= text.layout.height + text.compoundPaddingTop + text.compoundPaddingBottom)
                        for (line in 0 until text.lineCount) assertEquals(0, text.layout.getEllipsisCount(line))
                    }
                    content.performClick()
                    assertEquals(listOf(AutoResumeOverlayReturnController.Event.MANUAL, AutoResumeOverlayReturnController.Event.RETURN), events)
                }
            }
        }
    }

    @Test fun renderThemeGalleryForVisualInspection() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
            val cards = mutableListOf<Pair<String, Bitmap>>()
            for (theme in themes) for (manual in listOf(false, true)) {
                val view = LayoutInflater.from(context).inflate(R.layout.layout_auto_resume_overlay, null)
                val renderer = AutoResumeOverlayPresentation(view, {}, {})
                renderer.applyTheme(theme)
                renderer.render(AutoResumeCountdownController.State(if (manual) AutoResumeCountdownController.Phase.MANUAL else AutoResumeCountdownController.Phase.COUNTING))
                layout(view, 460)
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                cards += theme to bitmap
            }
            val width = cards.maxOf { it.second.width }
            val height = cards.maxOf { it.second.height }
            val gallery = Bitmap.createBitmap(width * 2 + 48, (height + 40) * themes.size + 16, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(gallery)
            canvas.drawColor(0xFF30343C.toInt())
            val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 16f }
            cards.forEachIndexed { index, (theme, bitmap) ->
                val x = 16f + (index % 2) * (width + 16)
                val y = 16f + (index / 2) * (height + 40)
                canvas.drawText(theme + if (index % 2 == 0) " · 5 s" else " · manual", x, y + 16, label)
                canvas.drawBitmap(bitmap, x, y + 24, null)
                bitmap.recycle()
            }
            File(context.cacheDir, "auto-resume-themes.png").outputStream().use { gallery.compress(Bitmap.CompressFormat.PNG, 100, it) }
            gallery.recycle()
        }
    }

    private fun layout(view: View, widthDp: Int) {
        val width = (widthDp * view.resources.displayMetrics.density).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }
}
