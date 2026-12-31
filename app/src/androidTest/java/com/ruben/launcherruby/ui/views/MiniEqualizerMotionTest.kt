package com.ruben.launcherruby.ui.views

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.home.music.HomeMusicUiController
import java.io.File
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.testing.MotionTestActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MiniEqualizerMotionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MotionTestActivity
    private lateinit var parent: FrameLayout
    private lateinit var view: MiniEqualizerView

    @Before fun openHost() {
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext,
            MotionTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MotionTestActivity
        instrumentation.runOnMainSync {
            parent = FrameLayout(activity)
            view = MiniEqualizerView(activity)
            parent.addView(view, FrameLayout.LayoutParams(120, 80))
            activity.setContentView(parent)
            view.setPlaying(true)
            view.setAnimationBudget(33L)
        }
        awaitScheduled()
    }

    @After fun closeHost() = instrumentation.runOnMainSync { activity.finish() }

    @Test fun blockedBudgetFreezesWithoutLosingPlaybackAndRecovers() {
        instrumentation.runOnMainSync {
            view.setAnimationBudget(null)
            assertFalse(field("frameScheduled") as Boolean)
            assertTrue(field("isPlaying") as Boolean)
        }
        assertStatic()
        instrumentation.runOnMainSync { view.setAnimationBudget(33L) }
        awaitScheduled()
    }

    @Test fun warmBudgetAndHotRecoveryKeepRequestedInterval() {
        instrumentation.runOnMainSync {
            view.setAnimationBudget(50L)
            assertEquals(50L, field("frameIntervalMs"))
        }
        awaitScheduled()
        instrumentation.runOnMainSync { view.setAnimationBudget(null) }
        assertStatic()
        instrumentation.runOnMainSync { view.setAnimationBudget(50L) }
        awaitScheduled()
    }

    @Test fun ancestorHideDetachAndReattachCancelAndRestoreSingleFrameOwner() {
        for (hidden in listOf(View.GONE, View.INVISIBLE)) {
            instrumentation.runOnMainSync {
                parent.visibility = hidden
                assertFalse(field("frameScheduled") as Boolean)
            }
            assertStatic()
            instrumentation.runOnMainSync { parent.visibility = View.VISIBLE }
            awaitScheduled()
        }
        instrumentation.runOnMainSync {
            parent.removeView(view)
            assertFalse(field("frameScheduled") as Boolean)
        }
        assertStatic()
        instrumentation.runOnMainSync { parent.addView(view, FrameLayout.LayoutParams(120, 80)) }
        awaitScheduled()
        instrumentation.runOnMainSync {
            view.setAnimationBudget(null)
            parent.visibility = View.GONE
            parent.visibility = View.VISIBLE
        }
        assertStatic()
    }

    @Test fun vinylPulsesRespectIndependentViewAndAncestorVisibility() = instrumentation.runOnMainSync {
        view.setAnimationBudget(50L, followVinyl = true)
        assertVinylPulseChangesDrawing(true)
        for (target in listOf(view, parent)) {
            for (hidden in listOf(View.GONE, View.INVISIBLE)) {
                target.visibility = hidden
                assertVinylPulseChangesDrawing(false)
                target.visibility = View.VISIBLE
                assertVinylPulseChangesDrawing(true)
            }
        }
        parent.removeView(view)
        assertVinylPulseChangesDrawing(false)
        parent.addView(view, FrameLayout.LayoutParams(120, 80))
        assertVinylPulseChangesDrawing(true)
    }

    @Test fun vinylPulsesStopWhenWindowIsCoveredAndResumeWhenUncovered() {
        instrumentation.runOnMainSync { view.setAnimationBudget(50L, followVinyl = true) }
        val coveringActivity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MotionTestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        )
        try {
            awaitWindowVisibility(visible = false)
            instrumentation.runOnMainSync { assertVinylPulseChangesDrawing(false) }
        } finally {
            instrumentation.runOnMainSync { coveringActivity.finish() }
        }
        awaitWindowVisibility(visible = true)
        instrumentation.runOnMainSync { assertVinylPulseChangesDrawing(true) }
    }

    @Test fun staticPlaybackAndPauseDifferWithoutChangingButtonAction() {
        instrumentation.runOnMainSync {
            view.setAnimationBudget(null)
            view.setPlaying(true)
            val playingHeights = (field("currentHeights") as FloatArray).clone()
            assertEquals(activity.getString(R.string.music_source_playing), view.contentDescription)
            view.setPlaying(false)
            val pausedHeights = field("currentHeights") as FloatArray
            for (i in pausedHeights.indices) assertTrue(playingHeights[i] > pausedHeights[i])
            assertFalse(field("frameScheduled") as Boolean)
            assertEquals(activity.getString(R.string.music_source_paused), view.contentDescription)
            var clicks = 0
            view.setOnClickListener { clicks++ }
            view.performClick()
            assertEquals(1, clicks)
        }
        assertStatic()
    }

    @Test fun themeAccentsAndPausedColorStayReadable() {
        instrumentation.runOnMainSync {
            view.setAnimationBudget(null)
            val surface = ContextCompat.getColor(activity, R.color.classic_card)
            val accents = allThemes.map { ThemeManager.getThemeColors(it).accent } + Color.BLACK
            for (accent in accents) {
                view.imageTintList = ColorStateList.valueOf(accent)
                view.setPlaying(true)
                val color = (field("barPaint") as Paint).color
                assertTrue(ColorUtils.calculateContrast(color, surface) >= 4.5)
                if (ColorUtils.calculateContrast(accent, surface) >= 4.5) assertEquals(accent, color)
                view.setPlaying(false)
                val pausedColor = (field("barPaint") as Paint).color
                assertEquals(ContextCompat.getColor(activity, R.color.classic_text_secondary), pausedColor)
                assertTrue(ColorUtils.calculateContrast(pausedColor, surface) >= 4.5)
            }
            saveStaticPreview(surface)
        }
    }

    @Test fun pauseTransitionStopsItsCallbacks() {
        instrumentation.runOnMainSync { view.setPlaying(false) }
        val deadline = SystemClock.uptimeMillis() + 5_000L
        var stopped = false
        while (!stopped && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync { stopped = !(field("frameScheduled") as Boolean) }
            SystemClock.sleep(20L)
        }
        assertTrue("Pause transition must finish", stopped)
        SystemClock.sleep(200L)
        assertStatic()
    }

    @Test fun radioUsesActualPlaybackStateWithoutSimulatedMotion() {
        instrumentation.runOnMainSync {
            val controller = HomeMusicUiController()
            controller.bindViews(HomeMusicUiController.MusicViews(
                musicProgress = null, musicProgressBlock = null, musicProgressRing = null,
                albumCard = null, txtTimeCurrent = null, txtTimeTotal = null, btnPlayPause = null,
                controlsLayout = null, btnPrev = null, btnNext = null, btnSelectorMusica = view
            ), isCardLayout = false)
            controller.updateControls(isRadio = true, isNativeRadioWithoutArtwork = true,
                usesSkip = false, style = "line", durationMs = 0L, playing = true, radioSeeking = false)
            assertTrue(field("isPlaying") as Boolean)
            assertFalse(field("frameScheduled") as Boolean)
            assertEquals(activity.getString(R.string.music_source_playing), view.contentDescription)
            controller.updateControls(isRadio = true, isNativeRadioWithoutArtwork = true,
                usesSkip = false, style = "line", durationMs = 0L, playing = false, radioSeeking = false)
            assertEquals(activity.getString(R.string.music_source_paused), view.contentDescription)
            controller.updateControls(isRadio = false, isNativeRadioWithoutArtwork = false,
                usesSkip = true, style = "line", durationMs = 10_000L, playing = true, radioSeeking = false)
        }
        awaitScheduled()
    }

    private val allThemes = listOf("Light", "Dark", "Sky Glass", "Rose Dusk", "Arctic Drive",
        "Emerald Night", "Midnight Drive", "Sport Red", "Cyber Purple")

    @Test fun localSurfaceKeepsContrastOnBrightDarkAndArtworkColoredBackgrounds() {
        instrumentation.runOnMainSync {
            view.setAnimationBudget(null)
            val size = (48 * view.resources.displayMetrics.density).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, size, size)
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val surface = ContextCompat.getColor(activity, R.color.classic_card)
            val backgrounds = listOf(Color.WHITE, Color.BLACK, Color.YELLOW, Color.CYAN,
                Color.MAGENTA, Color.RED, Color.GREEN, surface)
            for (theme in allThemes) {
                view.imageTintList = ColorStateList.valueOf(ThemeManager.getThemeColors(theme).accent)
                for (playing in listOf(true, false)) {
                    view.setPlaying(playing)
                    for (background in backgrounds) {
                        canvas.drawColor(background)
                        view.draw(canvas)
                        val actualSurface = bitmap.getPixel((size / 2f + 11f * view.resources.displayMetrics.density).toInt(), size / 2)
                        val barCenter = bitmap.getPixel(size / 2, size / 2)
                        assertEquals("Local surface must cover $theme/$playing/$background", surface, actualSurface)
                        assertEquals((field("barPaint") as Paint).color, barCenter)
                        assertTrue(ColorUtils.calculateContrast(barCenter, actualSurface) >= 4.5)
                    }
                }
            }
            bitmap.recycle()
        }
    }

    private fun saveStaticPreview(surface: Int) {
        val bitmap = Bitmap.createBitmap(760, 500, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(surface)
        val labels = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 22f }
        for ((row, theme) in listOf("Light", "Dark", "Sky Glass").withIndex()) {
            val top = row * 160f
            val surrounding = listOf(surface, Color.WHITE, 0xFF704B96.toInt())[row]
            val rowPaint = Paint().apply { color = surrounding }
            canvas.drawRect(0f, top, 760f, top + 160f, rowPaint)
            labels.color = if (row == 1) Color.BLACK else Color.WHITE
            canvas.drawText(theme, 18f, top + 65f, labels)
            view.imageTintList = ColorStateList.valueOf(ThemeManager.getThemeColors(theme).accent)
            for ((column, playing) in listOf(true, false).withIndex()) {
                view.setPlaying(playing)
                val size = (48 * view.resources.displayMetrics.density).toInt()
                view.measure(View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, size, size)
                canvas.save()
                canvas.translate(200f + column * 280f, top + 5f)
                canvas.scale(2f, 2f)
                view.draw(canvas)
                canvas.restore()
                canvas.drawText(if (playing) "Reproduciendo · OFF/HOT" else "En pausa",
                    180f + column * 280f, top + 145f, labels)
            }
        }
        File(activity.filesDir, "mini-equalizer-preview.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    private fun assertVinylPulseChangesDrawing(expected: Boolean) {
        fun capture() = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            .also { view.draw(Canvas(it)) }

        val before = capture()
        repeat(8) { view.advanceWithVinyl() }
        val after = capture()
        val changed = !before.sameAs(after)
        before.recycle()
        after.recycle()
        assertEquals("Visible vinyl pulses must animate the equalizer", expected, changed)
    }

    private fun awaitWindowVisibility(visible: Boolean) {
        val reached = CountDownLatch(1)
        val check = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if ((view.windowVisibility == View.VISIBLE) == visible) reached.countDown()
                else Choreographer.getInstance().postFrameCallback(this)
            }
        }
        instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(check) }
        try {
            assertTrue("Window did not reach visible=$visible", reached.await(5, TimeUnit.SECONDS))
        } finally {
            instrumentation.runOnMainSync { Choreographer.getInstance().removeFrameCallback(check) }
        }
    }

    private fun assertStatic() {
        var before = floatArrayOf()
        instrumentation.runOnMainSync { before = (field("currentHeights") as FloatArray).clone() }
        SystemClock.sleep(180L)
        instrumentation.runOnMainSync {
            assertFalse(field("frameScheduled") as Boolean)
            assertArrayEquals(before, field("currentHeights") as FloatArray, 0f)
        }
    }

    private fun awaitScheduled() {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var scheduled = false
            instrumentation.runOnMainSync { scheduled = field("frameScheduled") as Boolean }
            if (scheduled) return
            SystemClock.sleep(10L)
        }
        fail("No equalizer frame scheduled")
    }

    private fun field(name: String): Any? = view.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(view)
}
