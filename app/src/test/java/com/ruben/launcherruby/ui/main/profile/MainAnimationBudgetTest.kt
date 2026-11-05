package com.ruben.launcherruby.ui.main.profile

import android.animation.ValueAnimator
import android.app.Application
import android.os.Looper
import android.view.View
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.activities.MainActivity
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MainAnimationBudgetTest {
    @Test fun profileBreathingIsBoundedToTheThermalFrameInterval() = fixture(true) { main ->
        for (method in listOf("pararRespiracion", "iniciarRespiracion")) {
            main.javaClass.getDeclaredMethod(method).apply { isAccessible = true }.invoke(main)
        }
        shadowOf(Looper.getMainLooper()).idle()
        val group = main.findViewById<View>(R.id.contenedorPerfiles)
        val alpha = group.alpha
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(32))
        assertEquals(alpha, group.alpha, 0f)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1))
        assertTrue(group.alpha < alpha)
    }

    @Test fun disabledSystemMotionDoesNotStartProfileBreathing() = fixture(false) { main ->
        assertNull(field(main, "animadorRespiracion"))
        assertFalse(field(main, "respirandoActivo") as Boolean)
    }

    @Test fun accOffStopsBreathingWithoutWaitingForActivityPause() = fixture(true) { main ->
        assertNotNull(field(main, "animadorRespiracion"))
        power.value = power.value.copy(powerAwake = false, powerRevision = power.value.powerRevision + 1)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(field(main, "animadorRespiracion"))
        assertFalse(field(main, "respirandoActivo") as Boolean)
    }

    private fun fixture(enabled: Boolean, test: (MainActivity) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(Prefs.FILE, 0).edit().clear()
            .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
            .putString(Prefs.Key.PERFIL_POR_DEFECTO, "NONE")
            .putString(Prefs.Key.MOTION_MODE, "high").commit()
        val original = power.value
        val health = LauncherEventBus.health.value
        LauncherEventBus.updateThermal(ThermalLevel.NORMAL, null)
        power.value = McuState()
        setScale(if (enabled) 1f else 0f)
        val fixture = Robolectric.buildActivity(MainActivity::class.java, MainActivity.profileSelectorIntent(app))
            .create().start().resume().visible()
        try { shadowOf(Looper.getMainLooper()).idle(); test(fixture.get()) }
        finally {
            fixture.pause().stop().destroy()
            power.value = original
            LauncherEventBus.updateThermal(health.thermalLevel, health.thermalTempC)
            setScale(1f)
        }
    }

    private fun setScale(scale: Float) = ValueAnimator::class.java
        .getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        .apply { isAccessible = true }.invoke(null, scale)
    private fun field(main: MainActivity, name: String): Any? = MainActivity::class.java
        .getDeclaredField(name).run { isAccessible = true; get(main) }
    @Suppress("UNCHECKED_CAST")
    private val power get() = JancarMcuEventMonitor::class.java.getDeclaredField("_state")
        .run { isAccessible = true; get(null) as MutableStateFlow<McuState> }
}
