package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.TransitionDrawable
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsDashboardPreviewsTest {
    @Before fun resetCacheBefore() { SettingsDashboardPreviews.clearCache() }
    @After fun resetCacheAfter() { SettingsDashboardPreviews.clearCache() }
    @Test fun changingSelectionSettlesTheUnchangedThumbnails() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.artwork } returns dispatcher
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = host.get()
        activity.setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        try {
            val root = LinearLayout(activity)
            val thumbnails = listOf("classic", "card", "performance").associateBy { ImageView(activity) }
            thumbnails.keys.forEach(root::addView)
            val prefs = ProfilePrefsManager(activity).apply {
                putString(Prefs.Key.UI_THEME, "Dark")
                putString(Prefs.Key.DASHBOARD_TIPO, "classic")
                putString(Prefs.Key.MOTION_MODE, "high")
            }
            val previews = SettingsDashboardPreviews(activity, prefs)
            activity.setContentView(root)
            previews.bind(root, thumbnails)
            runCurrent()
            assertTrue(thumbnails.keys.all { it.drawable is BitmapDrawable })

            prefs.putString(Prefs.Key.UI_THEME, "Light")
            previews.refresh()
            runCurrent()
            assertTrue(thumbnails.keys.all { it.drawable is TransitionDrawable })
            prefs.putBoolean(Prefs.Key.CARD_MAP_ENABLED, false)
            previews.refresh()
            runCurrent()
            val list = thumbnails.keys.toList()
            assertTrue(list[0].drawable is BitmapDrawable)
            assertTrue(list[2].drawable is BitmapDrawable)
            advanceUntilIdle()

            assertTrue(thumbnails.keys.all { it.drawable is BitmapDrawable })
        } finally {
            host.pause().stop().destroy()
            runCurrent()
            unmockkObject(DispatcherProvider)
            Dispatchers.resetMain()
        }
    }

    @Test fun rebindingNewInstanceReusesCachedBitmaps() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.artwork } returns dispatcher
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = host.get()
        activity.setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        try {
            val prefs = ProfilePrefsManager(activity).apply {
                putString(Prefs.Key.UI_THEME, "Dark")
                putString(Prefs.Key.DASHBOARD_TIPO, "classic")
                putString(Prefs.Key.MOTION_MODE, "high")
                putBoolean(Prefs.Key.CARD_MAP_ENABLED, false)
            }
            val firstRoot = LinearLayout(activity)
            val firstThumbnails = listOf("classic", "card", "performance").associateBy { ImageView(activity) }
            firstThumbnails.keys.forEach(firstRoot::addView)
            activity.setContentView(firstRoot)
            SettingsDashboardPreviews(activity, prefs).bind(firstRoot, firstThumbnails)
            runCurrent()
            val firstBitmaps = firstThumbnails.values.zip(firstThumbnails.keys)
                .associate { (dashboard, view) -> dashboard to (view.drawable as BitmapDrawable).bitmap }

            val secondRoot = LinearLayout(activity)
            val secondThumbnails = listOf("classic", "card", "performance").associateBy { ImageView(activity) }
            secondThumbnails.keys.forEach(secondRoot::addView)
            activity.setContentView(secondRoot)
            SettingsDashboardPreviews(activity, prefs).bind(secondRoot, secondThumbnails)
            runCurrent()
            secondThumbnails.forEach { (view, dashboard) ->
                assertSame(firstBitmaps[dashboard], (view.drawable as BitmapDrawable).bitmap)
            }
        } finally {
            host.pause().stop().destroy()
            runCurrent()
            unmockkObject(DispatcherProvider)
            Dispatchers.resetMain()
        }
    }
}
