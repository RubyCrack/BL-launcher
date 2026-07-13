package com.ruben.launcherruby.features.weather

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherBlockingCallExecutorTest {
    @Test
    fun timeoutReturnsWithoutWaitingForBlockingCallToFinish() = runBlocking {
        val executor = WeatherBlockingCallExecutor("WeatherBlockingTest")
        try {
            val startedAt = System.nanoTime()
            val result = executor.run(timeoutMs = 50L) {
                Thread.sleep(1_000L)
                "late"
            }
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L

            assertNull(result)
            assertTrue("elapsed=$elapsedMs", elapsedMs < 500L)
        } finally {
            executor.close()
        }
    }
}
