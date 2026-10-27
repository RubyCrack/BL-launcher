package com.ruben.launcherruby.features.music.artwork

import android.app.Application
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SessionArtworkIsolationTest {
    @Test fun cancellationStillSignalsTheProvider() = runBlocking {
        val entered = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val loader = SessionArtworkLoader(RuntimeEnvironment.getApplication()) { _, signal ->
            signal.setOnCancelListener { cancelled.countDown() }
            entered.countDown()
            try { cancelled.await(3, TimeUnit.SECONDS) } catch (_: InterruptedException) { }
            signal.throwIfCanceled()
            null
        }
        val job = launch(Dispatchers.Default) { loader.load("PAPA", 1, listOf("content://player/cover")) }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            withTimeout(1_000) { job.cancelAndJoin() }
            assertEquals(0L, cancelled.count)
        } finally { job.cancelAndJoin() }
    }

    @Test fun cancelledNonCooperativeProvidersMustNotStarveOtherNetworkWork() = runBlocking {
        val entered = CountDownLatch(2)
        val release = CountDownLatch(1)
        val marker = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val jobs = List(2) { index ->
            val loader = SessionArtworkLoader(RuntimeEnvironment.getApplication()) { _, _ ->
                entered.countDown()
                while (release.count > 0) {
                    try { check(release.await(5, TimeUnit.SECONDS)) } catch (_: InterruptedException) { }
                }
                null
            }
            scope.launch { loader.load("PAPA", 1, listOf("content://unresponsive.player/art/$index")) }
        }
        var unrelated: Job? = null
        try {
            assertTrue("Both network workers entered the provider", entered.await(3, TimeUnit.SECONDS))
            jobs.forEach { it.cancel() }
            withTimeout(1_000) { jobs.joinAll() }
            unrelated = scope.launch(DispatcherProvider.network) { marker.countDown() }
            assertTrue("Canceled artwork must release/isolate the shared network budget", marker.await(250, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
            withTimeout(5_000) { jobs.joinAll(); unrelated?.join() }
            scope.cancel()
        }
    }
}
