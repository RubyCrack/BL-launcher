package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.testing.MotionTestActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeVinylVisibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MotionTestActivity
    private lateinit var parent: FrameLayout
    private lateinit var card: AlbumArtCardView
    private lateinit var artwork: ImageView
    private var vinylEnabled = true
    private lateinit var controller: HomeVinylController

    @Before fun openHost() {
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MotionTestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as MotionTestActivity
        instrumentation.runOnMainSync {
            parent = FrameLayout(activity)
            card = AlbumArtCardView(ContextThemeWrapper(activity,
                com.google.android.material.R.style.Theme_MaterialComponents))
            artwork = ImageView(activity)
            card.addView(artwork, FrameLayout.LayoutParams(200, 200))
            parent.addView(card, FrameLayout.LayoutParams(200, 200))
            activity.setContentView(parent)
            controller = HomeVinylController(
                port = AndroidHomeVinylPort({ card }, { artwork }),
                vinylEnabled = { vinylEnabled },
                stateProvider = { MusicManager.MusicState(reproduciendo = true) },
                isHostAvailable = { !activity.isFinishing }
            )
        }
        await { card.isAttachedToWindow && card.isShown }
        instrumentation.runOnMainSync {
            controller.onNewAlbumArt(hasBitmap = true, isNewTrack = false)
            controller.onResume()
        }
        assertRotationAdvances()
    }

    @After fun closeHost() = instrumentation.runOnMainSync {
        controller.onDestroy()
        activity.finish()
    }

    @Test fun ancestorGoneAndInvisibleStopAndShowingRestartsWithoutMusicEvent() {
        for (hidden in listOf(View.GONE, View.INVISIBLE)) {
            instrumentation.runOnMainSync { parent.visibility = hidden }
            assertSpinStopped()
            assertRotationStaysStill()
            instrumentation.runOnMainSync { parent.visibility = View.VISIBLE }
            assertRotationAdvances()
        }
    }

    @Test fun globalMotionOffAndLowStopVinylAndMediumRestartsWithoutMusicEvent() {
        lateinit var cache: HomePrefsCache
        instrumentation.runOnMainSync {
            controller.onDestroy()
            cache = HomePrefsCache(ProfilePrefsManager(activity), activity.getSharedPreferences(Prefs.FILE, 0))
            cache.javaClass.getDeclaredField("vinylEffect").apply { isAccessible = true }.setBoolean(cache, true)
            controller = HomeVinylController(
                prefsCache = cache, cardProvider = { card }, artworkProvider = { artwork },
                stateProvider = { MusicManager.MusicState(reproduciendo = true) },
                isActivityDestroyed = { false }
            )
            controller.onNewAlbumArt(hasBitmap = true, isNewTrack = false)
            controller.onResume()
        }
        for (mode in listOf(MotionSettingsManager.MODE_OFF, MotionSettingsManager.MODE_LOW)) {
            instrumentation.runOnMainSync {
                cache.javaClass.getDeclaredField("motion").apply { isAccessible = true }
                    .set(cache, MotionSettingsManager.presetConfig(mode))
                controller.onMotionPolicyChanged()
                assertSpinStopped()
                assertTrue("The saved vinyl style must remain enabled", cache.vinylEffect)
            }
            assertRotationStaysStill()
            instrumentation.runOnMainSync {
                cache.javaClass.getDeclaredField("motion").apply { isAccessible = true }
                    .set(cache, MotionSettingsManager.presetConfig(MotionSettingsManager.MODE_MEDIUM))
                controller.onMotionPolicyChanged()
            }
            assertRotationAdvances()
        }
    }

    @Test fun targetHideAndDetachStopAndReattachRestarts() {
        instrumentation.runOnMainSync { card.visibility = View.GONE }
        assertSpinStopped()
        assertRotationStaysStill()
        instrumentation.runOnMainSync { card.visibility = View.VISIBLE }
        assertRotationAdvances()
        instrumentation.runOnMainSync {
            parent.removeView(card)
            assertSpinStopped()
        }
        assertRotationStaysStill()
        instrumentation.runOnMainSync { parent.addView(card, FrameLayout.LayoutParams(200, 200)) }
        assertRotationAdvances()
    }

    @Test fun hiddenFrameBeforeTraversalCannotLoseVisibleRestart() {
        instrumentation.runOnMainSync {
            parent.visibility = View.INVISIBLE
            assertSpinStopped()
            parent.visibility = View.VISIBLE
        }
        assertRotationAdvances()
    }

    @Test fun opaqueWindowStopsSpinAndReturningRestartsWithoutMusicEvent() {
        val coveringActivity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MotionTestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        )
        try {
            await { card.windowVisibility != View.VISIBLE && !controller.isSpinning }
            assertRotationStaysStill()
        } finally {
            instrumentation.runOnMainSync { coveringActivity.finish() }
        }
        assertRotationAdvances()
    }

    @Test fun pauseAndDestroyRemoveObserversAndCannotRestartFromViewEvents() {
        lateinit var pausedObserver: Any
        instrumentation.runOnMainSync {
            pausedObserver = visibilityWork()!!
            controller.onPause()
            assertNull(visibilityWork())
            assertObserverRemoved(pausedObserver)
            assertSpinStopped()
            parent.visibility = View.GONE
            parent.visibility = View.VISIBLE
        }
        assertRotationStaysStill()
        instrumentation.runOnMainSync { controller.onResume() }
        assertRotationAdvances()
        instrumentation.runOnMainSync {
            val destroyedObserver = visibilityWork()!!
            controller.onDestroy()
            assertNull(visibilityWork())
            assertObserverRemoved(destroyedObserver)
            parent.removeView(card)
            parent.addView(card)
            controller.onResume()
            assertSpinStopped()
        }
        assertRotationStaysStill()
    }

    @Test fun rotatingArtworkDoesNotPollVisibilityOnWindowDraws() {
        var callbacks = 0
        lateinit var delegate: (Boolean) -> Unit
        instrumentation.runOnMainSync {
            delegate = card.onRenderingVisibilityChanged!!
            card.onRenderingVisibilityChanged = { visible -> callbacks++; delegate(visible) }
        }
        try {
            assertRotationAdvances()
            instrumentation.runOnMainSync { assertEquals(0, callbacks) }
        } finally {
            instrumentation.runOnMainSync { card.onRenderingVisibilityChanged = delegate }
        }
    }

    @Test fun onlyTheExplicitArtworkRotatesAndDisablingVinylResetsIt() {
        instrumentation.runOnMainSync {
            assertEquals(0f, card.rotation, 0f)
            assertEquals(View.LAYER_TYPE_NONE, card.layerType)
            assertEquals(View.LAYER_TYPE_NONE, artwork.layerType)
            vinylEnabled = false
            controller.onPreferenceChanged()
            assertSpinStopped()
            assertEquals(0f, artwork.rotation, 0f)
            assertEquals(4f * card.resources.displayMetrics.density, card.radius, 0.001f)
        }
        assertRotationStaysStill()
    }

    @Test fun missingArtworkNeverFallsBackToRotatingTheCard() {
        instrumentation.runOnMainSync {
            val port = AndroidHomeVinylPort({ card }, { null })
            assertNull(port.card())
        }
    }

    @Test fun replacingArtworkOnTheSameCardUpdatesTheRotationTarget() {
        instrumentation.runOnMainSync {
            var target = artwork
            val port = AndroidHomeVinylPort({ card }, { target })
            port.card()!!.rotation = 30f
            target = ImageView(activity)
            card.addView(target)
            port.card()!!.rotation = 70f
            assertEquals(30f, artwork.rotation, 0f)
            assertEquals(70f, target.rotation, 0f)
            assertEquals(0f, card.rotation, 0f)
        }
    }

    @Test fun cancellingBeforeTheNextDisplayFrameLeavesNoPendingSpin() {
        var frames = 0
        var finishes = 0
        instrumentation.runOnMainSync {
            controller.onPause()
            val port = AndroidHomeVinylPort({ card }, { artwork })
            val work = port.startSpin({ frames++; 50L }, { finishes++ })
            work.cancel()
        }
        assertRotationStaysStill()
        instrumentation.runOnMainSync {
            assertEquals(0, frames)
            assertEquals(1, finishes)
        }
    }

    @Test fun naturalStopDoesNotCancelTheScopeOrLeaveADisplayCallback() {
        var frames = 0
        var finishes = 0
        instrumentation.runOnMainSync {
            controller.onPause()
            AndroidHomeVinylPort({ card }, { artwork })
                .startSpin({ frames++; null }, { finishes++ })
        }
        await { finishes == 1 }
        instrumentation.runOnMainSync { controller.onResume() }
        assertRotationAdvances()
        instrumentation.runOnMainSync {
            assertEquals(1, frames)
            assertEquals(1, finishes)
        }
    }

    private fun assertSpinStopped() {
        assertNull(field(controller, "activeSpinGeneration"))
    }

    private fun visibilityWork(): Any? = field(controller, "visibilityWork")

    private fun assertObserverRemoved(observer: Any) {
        assertEquals(true, field(observer, "canceled"))
        assertNull(card.onRenderingVisibilityChanged)
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun rotation(): Float {
        var result = 0f
        instrumentation.runOnMainSync { result = artwork.rotation }
        return result
    }

    private fun assertRotationStaysStill() {
        val before = rotation()
        SystemClock.sleep(150L)
        assertEquals(before, rotation(), 0f)
    }

    private fun assertRotationAdvances() {
        val before = rotation()
        await { artwork.rotation != before }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(25L)
        }
        var state = ""
        instrumentation.runOnMainSync {
            val observer = visibilityWork()
            state = "attached=${card.isAttachedToWindow} shown=${card.isShown} " +
                "window=${card.windowVisibility} layer=${card.layerType} " +
                "controllerVisible=${field(controller, "renderingVisible")} " +
                "observerActive=${observer != null}"
        }
        fail("Vinyl visibility did not reach expected state: $state")
    }
}
