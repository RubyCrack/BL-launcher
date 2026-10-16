package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.features.weather.WeatherManager.WeatherState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import sun.misc.Unsafe
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext

class WeatherStalePublicationTest {
    @Test fun queuedStaleMarkKeepsNewerCanReadingAndSurvivesUnitRefresh() {
        val fixture = Fixture()
        try {
            fixture.markStale()
            fixture.manager.actualizarTemperaturaCanbus(30)
            fixture.main.runNext()
            assertEquals(30, fixture.state.value.tempCelsius)
            assertTrue(fixture.state.value.stale)
            fixture.reduce(WeatherStateReducer.Event.UnitChanged(true))
            fixture.main.runNext() // Old CAN publication must read the current projection.
            assertEquals("86°F", fixture.state.value.textoCorto)
            assertTrue(fixture.state.value.stale)
            assertTrue(fixture.state.value.fromCache)
        } finally { fixture.close() }
    }

    @Test fun queuedStaleMarkCannotMarkNewApiResponseAsOld() {
        val fixture = Fixture()
        try {
            fixture.markStale()
            val fresh = WeatherStateFactory.fromApi(21, "☀️", 0, "Madrid", false, System.currentTimeMillis())
            fixture.publishApi(fresh)
            fixture.main.runNext()
            assertEquals(fresh, fixture.state.value)
            assertFalse(fixture.state.value.stale)
            assertFalse(fixture.state.value.fromCache)
        } finally { fixture.close() }
    }

    // Exercise real publication without Android initialization, disk or network clients.
    private class Fixture {
        val main = QueuedDispatcher()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        private val old = WeatherStateFactory.fromApi(20, "☀️", 0, "Madrid", false,
            System.currentTimeMillis() - 7_200_000L)
        val state = MutableStateFlow(old)
        val manager = (Unsafe::class.java.getDeclaredField("theUnsafe").apply {
            isAccessible = true
        }.get(null) as Unsafe).allocateInstance(WeatherManager::class.java) as WeatherManager
        init {
            val reduced = WeatherStateReducer.reduce(WeatherStateReducer.State(),
                WeatherStateReducer.Event.ApiUpdate(old))
            for ((name, value) in mapOf("weatherReducerLock" to Any(), "weatherReducerState" to reduced,
                "_state" to state, "scope" to scope, "mainDispatcher" to main, "liberado" to AtomicBoolean(false),
                "nowMs" to { System.currentTimeMillis() })) {
                WeatherManager::class.java.getDeclaredField(name).apply { isAccessible = true }.set(manager, value)
            }
        }
        fun markStale() = WeatherManager::class.java.getDeclaredMethod("marcarEstadoActualComoCacheSiViejo")
            .apply { isAccessible = true }.invoke(manager)
        fun reduce(event: WeatherStateReducer.Event) = WeatherManager::class.java
            .getDeclaredMethod("reducirEstado", WeatherStateReducer.Event::class.java)
            .apply { isAccessible = true }.invoke(manager, event)
        fun publishApi(state: WeatherState) = WeatherManager::class.java
            .getDeclaredMethod("aplicarNuevoEstadoApi", WeatherState::class.java)
            .apply { isAccessible = true }.invoke(manager, state)
        fun close() = scope.cancel()
    }
    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.addLast(block) }
        fun runNext() { tasks.removeFirst().run() }
    }
}
