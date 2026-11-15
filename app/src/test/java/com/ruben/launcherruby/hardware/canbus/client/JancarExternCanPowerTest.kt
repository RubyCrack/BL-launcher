package com.ruben.launcherruby.hardware.canbus.client

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Looper
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class JancarExternCanPowerTest {
    @Test fun retriesAreBoundedAndAQueuedRetryCannotBindDuringSuspend() {
        val client = JancarExternCanClient
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.bindService(any<Intent>(), any<ServiceConnection>(), any<Int>()) } returns false
        val appContext = client.javaClass.getDeclaredField("appContext").apply { isAccessible = true }
        val reconnect = client.javaClass.getDeclaredField("reconnect").apply { isAccessible = true }
            .get(client) as ServiceReconnectController
        val looper = shadowOf(Looper.getMainLooper())
        try {
            client.start(context)
            looper.idleFor(2, TimeUnit.MINUTES)
            verify(exactly = 6) { context.bindService(any<Intent>(), any<ServiceConnection>(), any<Int>()) }

            client.retryIfExhausted()
            client.setPowerAwake(false)
            looper.idleFor(2, TimeUnit.MINUTES)
            verify(exactly = 6) { context.bindService(any<Intent>(), any<ServiceConnection>(), any<Int>()) }

            client.setPowerAwake(true)
            verify(exactly = 7) { context.bindService(any<Intent>(), any<ServiceConnection>(), any<Int>()) }
        } finally {
            appContext.set(client, null)
            client.setPowerAwake(true)
            reconnect.connected()
        }
    }

    @Test fun nearestRadarZoneIgnoresSentinelsAndChecksAllFourPositions() {
        val client = JancarExternCanClient
        assertEquals(Int.MIN_VALUE, client.nearestObstacle(-1, 5, 6, Int.MIN_VALUE))
        assertEquals(1, client.nearestObstacle(1, -5, 5, 6))
        assertEquals(2, client.nearestObstacle(4, 2, 5, 6))
        assertEquals(3, client.nearestObstacle(5, 4, 3, 6))
        assertEquals(0, client.nearestObstacle(4, 3, 2, 0))
    }
}
