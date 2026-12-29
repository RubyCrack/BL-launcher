package com.ruben.launcherruby.ui.home.dashboard

import android.content.Intent
import android.os.SystemClock
import android.os.Handler
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.testing.MotionTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.ui.home.theme.AndroidHomeThemeMotionPort
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClassicRuntimeRegressionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun repeatedPresentationKeepsDrawablesAndDoesNotRequestLayout() = instrumentation.runOnMainSync {
        val fixture = Fixture()
        try {
            val b = fixture.binding
            fun apply(quality: String = "enhanced", accent: Int = 0xFF168A9A.toInt()) {
                fixture.controller.applyThemeColors(0xFF101020.toInt(), 0xFF000000.toInt(), accent)
                HomeGraphicsQualityStyler.apply(b.root, "classic", quality, accent, allowEntryFeedback = false)
            }
            apply()
            b.root.measure(android.view.View.MeasureSpec.makeMeasureSpec(1280, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(720, android.view.View.MeasureSpec.EXACTLY))
            b.root.layout(0, 0, 1280, 720)
            val surface = b.classicMainSurface.background
            val dial = b.classicSpeedThemeBackground.background
            repeat(20) { apply() }
            assertSame(surface, b.classicMainSurface.background)
            assertSame(dial, b.classicSpeedThemeBackground.background)
            assertFalse(b.root.isLayoutRequested)
            apply(accent = 0xFFFF7744.toInt())
            assertNotSame(surface, b.classicMainSurface.background)
            assertNotSame(dial, b.classicSpeedThemeBackground.background)
            val enhanced = b.classicMainSurface.background
            apply(quality = "standard", accent = 0xFFFF7744.toInt())
            assertNotSame(enhanced, b.classicMainSurface.background)
        } finally { fixture.close() }
    }

    @Test fun unchangedWarmThemePreservesPaletteButExplicitThemeAndChangedPreferencesStillRender() = instrumentation.runOnMainSync {
        val fixture = Fixture()
        val prefs = ProfilePrefsManager(instrumentation.targetContext)
        val original = prefs.getNullableString(Prefs.Key.MUSIC_BACKGROUND_STYLE)
        try {
            var themeApplications = 0
            val port = AndroidHomeThemeMotionPort(
                fixture.owner.lifecycleScope, fixture.views, prefs, { listOf(fixture.binding.txtClockMap) },
                { fixture.controller }, {}, { themeApplications++ }, { true }, {}, {}, {}, {}, {}, {}
            )
            fun render(onlyIfChanged: Boolean, reason: HomeThemeApplyReason = HomeThemeApplyReason.REGULAR) =
                port.renderTheme("Dark", reason, true, onlyIfChanged)
            assertTrue(render(false))
            fixture.binding.txtClockMap.setTextColor(0xFF12AB34.toInt())
            repeat(20) { assertFalse(render(true)) }
            assertEquals(1, themeApplications)
            assertEquals(0xFF12AB34.toInt(), fixture.binding.txtClockMap.currentTextColor)
            assertTrue(render(false))
            assertEquals(2, themeApplications)
            assertNotEquals(0xFF12AB34.toInt(), fixture.binding.txtClockMap.currentTextColor)
            prefs.putString(Prefs.Key.MUSIC_BACKGROUND_STYLE, if (original == "artwork") "gradient" else "artwork")
            assertTrue(render(true))
            assertFalse(render(true))
            assertTrue(render(true, HomeThemeApplyReason.COLD_SHELL))
            assertTrue(render(true, HomeThemeApplyReason.COLD_DECORATIVE))
        } finally {
            if (original == null) prefs.remove(Prefs.Key.MUSIC_BACKGROUND_STYLE)
            else prefs.putString(Prefs.Key.MUSIC_BACKGROUND_STYLE, original)
            fixture.close()
        }
    }

    @Test fun repeatedVolumeStartDoesNotQueryOrRewriteUntilRestarted() {
        lateinit var fixture: Fixture
        lateinit var volume: HomeMediaVolumeController
        instrumentation.runOnMainSync {
            fixture = Fixture()
            val b = fixture.binding
            volume = HomeMediaVolumeController(b.root.context, b.classicVolumeCard.classicVolumeSeek, b.classicVolumeCard.btnVolumeDown, b.classicVolumeCard.btnVolumeUp)
        }
        fun drainVolume() {
            val completed = CountDownLatch(1)
            val handler = field(volume, "workerHandler") as Handler
            assertTrue(handler.post { completed.countDown() })
            assertTrue(completed.await(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
        }
        try {
            instrumentation.runOnMainSync { volume.start() }
            drainVolume()
            var actual = 0
            var edited = 0
            instrumentation.runOnMainSync {
                val seek = fixture.binding.classicVolumeCard.classicVolumeSeek
                actual = seek.progress
                assertTrue(seek.max > 0)
                edited = (actual + 1) % (seek.max + 1)
                seek.progress = edited
                repeat(20) { volume.start() }
            }
            drainVolume()
            instrumentation.runOnMainSync {
                assertEquals(edited, fixture.binding.classicVolumeCard.classicVolumeSeek.progress)
                volume.stop()
                volume.start()
            }
            drainVolume()
            instrumentation.runOnMainSync { assertEquals(actual, fixture.binding.classicVolumeCard.classicVolumeSeek.progress) }
        } finally {
            instrumentation.runOnMainSync { volume.release(); fixture.close() }
        }
    }

    @Test fun hotInstrumentStillRedrawsFreshValuesAndResumesAnimationAfterCooling() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MotionTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MotionTestActivity
        lateinit var fixture: Fixture
        var fixtureReady = false
        try {
            instrumentation.runOnMainSync {
                fixture = Fixture()
                fixtureReady = true
                activity.setContentView(fixture.binding.root)
            }
            instrumentation.waitForIdleSync()
            val view = fixture.binding.classicSpeedometer
            var draws = 0
            instrumentation.runOnMainSync {
                assertTrue(view.isAttachedToWindow && view.isShown)
                view.setThermalLevel(ThermalLevel.WARM)
                assertEquals(50L, field(view, "frameIntervalMs"))
                view.setSpeed(42)
                view.setBearing(90f)
                assertEquals(true, field(view, "speedAnimActive"))
                view.setThermalLevel(ThermalLevel.HOT)
                assertEquals(false, field(view, "speedAnimActive"))
                assertEquals(false, field(view, "bearingAnimActive"))
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                view.viewTreeObserver.addOnDrawListener { draws++ }
                view.setSpeed(80)
                view.setBearing(145f)
                val state = field(view, "state") as ClassicSpeedometerState
                assertEquals("80", state.displayText)
                assertEquals(state.needleFraction, field(view, "renderedNeedleFraction") as Float, 0f)
                assertEquals(145f, field(view, "renderedBearing") as Float, 0f)
            }
            val deadline = SystemClock.uptimeMillis() + 3_000L
            var redrawn = false
            while (!redrawn && SystemClock.uptimeMillis() < deadline) {
                instrumentation.runOnMainSync { redrawn = draws > 0 }
                if (!redrawn) SystemClock.sleep(20)
            }
            assertTrue("HOT must redraw new values without an animator", redrawn)
            instrumentation.runOnMainSync {
                view.setThermalLevel(ThermalLevel.NORMAL)
                assertEquals(33L, field(view, "frameIntervalMs"))
                view.setSpeed(100)
                assertEquals(true, field(view, "speedAnimActive"))
                fixture.controller.pause()
                assertEquals(false, field(view, "speedAnimActive"))
            }
        } finally {
            instrumentation.runOnMainSync {
                if (fixtureReady) fixture.close()
                activity.finish()
            }
        }
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)

    private class Fixture {
        val context = ContextThemeWrapper(InstrumentationRegistry.getInstrumentation().targetContext, R.style.Theme_LauncherRuby)
        val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
        val owner = Owner()
        val views = HomeViews()
        val controller = HomeClassicDashboardController(context, owner.lifecycleScope, binding, views) {}
        init { controller.bindShell() }
        fun close() { controller.destroy(); owner.lifecycleScope.cancel() }
    }

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    }
}
