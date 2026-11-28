package com.ruben.launcherruby.ui.main.profile

import android.animation.ValueAnimator
import android.app.Application
import android.os.Looper
import android.view.View
import com.ruben.launcherruby.R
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
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MainAnimationBudgetTest {
    @Test fun profileGroupStaysOpaqueWithoutAHardwareLayerEvenWhenMotionIsOn() = fixture(true) { main ->
        val group = main.findViewById<View>(R.id.contenedorPerfiles)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        assertEquals(1f, group.alpha, 0f)
        assertEquals(View.LAYER_TYPE_NONE, group.layerType)
    }

    @Test fun disabledSystemMotionShowsBothProfilesImmediately() = fixture(false) { main ->
        for (id in listOf(R.id.btnPapa, R.id.btnRuben)) {
            val button = main.findViewById<View>(id)
            assertEquals(1f, button.alpha, 0f)
            assertEquals(0f, button.translationX, 0f)
        }
    }

    @Test fun darkThemeHidesStaticGradientLayerSoAnimatedBackgroundIsNotOverdrawn() = fixture(true) { main ->
        assertEquals(View.GONE, main.findViewById<View>(R.id.backgroundGradient).visibility)
    }

    private fun fixture(enabled: Boolean, test: (MainActivity) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(Prefs.FILE, 0).edit().clear()
            .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
            .putString(Prefs.Key.PERFIL_POR_DEFECTO, "NONE")
            .putString(Prefs.Key.MOTION_MODE, "high").commit()
        val original = power.value
        val previousScale = ValueAnimator.getDurationScale()
        power.value = McuState()
        setScale(if (enabled) 1f else 0f)
        val fixture = Robolectric.buildActivity(MainActivity::class.java, MainActivity.profileSelectorIntent(app))
            .create().start().resume().visible()
        try { shadowOf(Looper.getMainLooper()).idle(); test(fixture.get()) }
        finally {
            fixture.pause().stop().destroy()
            power.value = original
            setScale(previousScale)
        }
    }

    private fun setScale(scale: Float) = ValueAnimator::class.java
        .getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        .apply { isAccessible = true }.invoke(null, scale)
    @Suppress("UNCHECKED_CAST")
    private val power get() = JancarMcuEventMonitor::class.java.getDeclaredField("_state")
        .run { isAccessible = true; get(null) as MutableStateFlow<McuState> }
}
