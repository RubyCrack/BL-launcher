package com.ruben.launcherruby.hardware.canbus.connection

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class JancarCanBusConnectionRecoveryTest {
    @Test fun linkToDeathFailurePublishesDisconnectedAndSchedulesRecovery() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val events = mutableListOf<Pair<Boolean, String>>()
        val diagnostics = mutableListOf<String>()
        val dead = java.lang.reflect.Proxy.newProxyInstance(
            IBinder::class.java.classLoader, arrayOf(IBinder::class.java)
        ) { _, method, _ ->
            if (method.name == "linkToDeath") error("CAN binder already dead")
            null
        } as IBinder
        val controller = JancarCanBusConnectionController(
            scope, { dead }, { _, _ -> }, { connected, reason -> events += connected to reason }, diagnostics::add
        )
        val connection = controller.javaClass.getDeclaredField("connection")
            .apply { isAccessible = true }.get(controller) as ServiceConnection
        try {
            connection.onServiceConnected(ComponentName("test", "CAN"), dead)
            assertNull(controller.activeBinder())
            assertTrue(events.contains(false to "service_setup_error"))
            assertFalse(events.any { it.first })
            assertTrue(diagnostics.any { it.startsWith("RECONNECT_SCHEDULED reason=setup_error") })
        } finally { scope.cancel() }
    }

    @Test fun supersededLinkFailureCannotClearTheReplacementBinder() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        fun binder(onLink: () -> Unit): IBinder = java.lang.reflect.Proxy.newProxyInstance(
            IBinder::class.java.classLoader, arrayOf(IBinder::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "linkToDeath" -> { onLink(); null }
                "unlinkToDeath" -> true
                else -> null
            }
        } as IBinder
        val old = binder {
            entered.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            error("old binder died during linking")
        }
        val replacement = binder {}
        val events = mutableListOf<Pair<Boolean, String>>()
        val controller = JancarCanBusConnectionController(
            scope, { it }, { _, _ -> }, { connected, reason -> events += connected to reason }, {}
        )
        val connection = controller.javaClass.getDeclaredField("connection")
            .apply { isAccessible = true }.get(controller) as ServiceConnection
        val setup = thread { connection.onServiceConnected(ComponentName("test", "CAN"), old) }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            connection.onServiceConnected(ComponentName("test", "CAN"), replacement)
            release.countDown()
            setup.join(3_000L)
            assertFalse(setup.isAlive)
            assertSame(replacement, controller.activeBinder())
            assertFalse(events.contains(false to "service_setup_error"))
        } finally { release.countDown(); setup.join(3_000L); scope.cancel() }
    }

}
