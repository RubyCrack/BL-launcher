package com.ruben.launcherruby.features.spotify.data

import android.app.Application
import android.os.SystemClock
import com.ruben.launcherruby.features.spotify.SpotifyServices
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SpotifyLibraryClockTest {
    @Suppress("UNCHECKED_CAST")
    @Test fun productionClockExpiresPlaybackQueueAndPagesAcrossDeepSleep() = runBlocking {
        val production = SpotifyServices.get(RuntimeEnvironment.getApplication()).library
        val clock = production.javaClass.getDeclaredField("nowMs").apply { isAccessible = true }.get(production) as () -> Long
        val fixtures = SpotifyLibraryRepositoryTest()
        val gateway = SpotifyLibraryRepositoryTest.Gateway()
        val repo = SpotifyLibraryRepository(fixtures.accounts(), gateway, clock)
        repo.queue("PAPA"); repo.playback("PAPA"); repo.page("PAPA", 0)
        val uptime = SystemClock.uptimeMillis()
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(1))
        assertEquals(uptime, SystemClock.uptimeMillis())
        repo.queue("PAPA"); repo.playback("PAPA"); repo.page("PAPA", 0)
        assertEquals(2, gateway.queueCalls)
        assertEquals(2, gateway.playbackCalls)
        assertEquals(listOf(0, 0), gateway.offsets)
    }
}
