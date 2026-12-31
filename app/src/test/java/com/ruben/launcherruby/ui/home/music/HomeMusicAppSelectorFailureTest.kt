package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.MusicManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMusicAppSelectorFailureTest {

    class FailingPmActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_LauncherRuby)
            super.onCreate(savedInstanceState)
        }

        override fun getPackageManager(): android.content.pm.PackageManager =
            mockk(relaxed = true) {
                every { queryIntentActivities(any<Intent>(), any<Int>()) } throws RuntimeException("PM dead")
            }
    }

    @Test
    fun deadPackageManagerDoesNotCrashAndClearsSelectionJob() {
        val host = Robolectric.buildActivity(FailingPmActivity::class.java).setup()
        val activity = host.get()
        val prefs = ProfilePrefsManager(activity)
        val musicManager = mockk<MusicManager>(relaxed = true) {
            every { getPaqueteActivo() } returns null
        }
        val controller = HomeMusicAppSelectorController(
            activity,
            activity.lifecycleScope,
            musicManager,
            prefs,
            Dispatchers.Unconfined
        )
        val uncaught = mutableListOf<Throwable>()
        val mainThread = Thread.currentThread()
        val previousHandler = mainThread.uncaughtExceptionHandler
        mainThread.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, error ->
            uncaught += error
        }
        try {
            controller.showSelector(View(activity))
            shadowOf(Looper.getMainLooper()).idle()
            val jobField = HomeMusicAppSelectorController::class.java.getDeclaredField("selectionJob")
                .apply { isAccessible = true }
            assertNull(jobField.get(controller) as Job?)
            assertTrue(uncaught.isEmpty())
            assertFalse(activity.isFinishing)
        } finally {
            mainThread.uncaughtExceptionHandler = previousHandler
            controller.dismiss()
            host.pause().stop().destroy()
        }
    }

    @Test
    fun startedFreeformAcceptsOnlyAnAttachedVisibleAnchor() {
        val host = Robolectric.buildActivity(FailingPmActivity::class.java).setup()
        val activity = host.get()
        val anchor = View(activity)
        activity.setContentView(anchor)
        var freeformWidth: Int? = 250
        val controller = HomeMusicAppSelectorController(
            activity, activity.lifecycleScope, mockk(relaxed = true), ProfilePrefsManager(activity),
            Dispatchers.Unconfined, freeformSelectorWidth = { freeformWidth }
        )
        try {
            host.pause()
            assertTrue(controller.canShowSelector(anchor))
            assertFalse(controller.canShowSelector(View(activity)))
            anchor.visibility = View.INVISIBLE
            assertFalse(controller.canShowSelector(anchor))
            anchor.visibility = View.VISIBLE
            freeformWidth = null
            assertFalse(controller.canShowSelector(anchor))
            freeformWidth = 250
            host.stop()
            assertFalse(controller.canShowSelector(anchor))
        } finally {
            controller.destroy()
            host.destroy()
        }
    }

    @Test
    fun destroyRemovesLifecycleObserverFromActivity() {
        val host = Robolectric.buildActivity(FailingPmActivity::class.java).setup()
        val activity = host.get()
        val lifecycle = activity.lifecycle as androidx.lifecycle.LifecycleRegistry
        val scope = activity.lifecycleScope
        val before = lifecycle.observerCount
        val controller = HomeMusicAppSelectorController(
            activity,
            scope,
            mockk(relaxed = true),
            ProfilePrefsManager(activity),
            Dispatchers.Unconfined
        )
        org.junit.Assert.assertEquals(before + 1, lifecycle.observerCount)
        controller.destroy()
        org.junit.Assert.assertEquals(before, lifecycle.observerCount)
        host.pause().stop().destroy()
    }
}
