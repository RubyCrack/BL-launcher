package com.ruben.launcherruby

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import com.ruben.launcherruby.features.spotify.SpotifyServices
import com.ruben.launcherruby.hardware.apps.AppIconCache
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@Suppress("DEPRECATION")
class BlackBirdApplicationMemoryTrimTest {

    @Test
    fun trimMemoryCoversAllSevenLevelsForIconsAndSpotifyArtwork() {
        val process = BlackBirdApplication()
        val keepLevels = listOf(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        )
        val trimLevels = listOf(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        )

        mockkObject(SpotifyServices.Companion)
        try {
            for (level in keepLevels) {
                AppIconCache.loadCached("com.example.icon") { ColorDrawable(Color.GREEN) }
                process.onTrimMemory(level)
                assertNotNull("level=$level should keep AppIconCache", AppIconCache["com.example.icon"])
                verify(exactly = 0) { SpotifyServices.trimArtworkMemoryIfInitialized() }
            }

            var expectedCalls = 0
            for (level in trimLevels) {
                AppIconCache.loadCached("com.example.icon") { ColorDrawable(Color.GREEN) }
                process.onTrimMemory(level)
                assertNull("level=$level should trim AppIconCache", AppIconCache["com.example.icon"])
                expectedCalls++
                verify(exactly = expectedCalls) { SpotifyServices.trimArtworkMemoryIfInitialized() }
            }

            AppIconCache.loadCached("com.example.icon") { ColorDrawable(Color.GREEN) }
            process.onLowMemory()
            assertNull("onLowMemory should trim AppIconCache", AppIconCache["com.example.icon"])
            verify(exactly = expectedCalls + 1) { SpotifyServices.trimArtworkMemoryIfInitialized() }
        } finally {
            unmockkObject(SpotifyServices.Companion)
            AppIconCache.trim()
        }
    }
}
