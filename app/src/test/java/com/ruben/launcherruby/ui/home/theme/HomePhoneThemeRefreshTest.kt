package com.ruben.launcherruby.ui.home.theme

import android.app.Application
import android.view.View
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.features.phone.CallCardMode
import com.ruben.launcherruby.features.phone.CallCardState
import com.ruben.launcherruby.ui.home.HomePhoneCardController
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.music.MusicPanelContrastPolicy
import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomePhoneThemeRefreshTest {
    @Test fun themeApplicationRefreshesUnchangedCallWithoutRestartingItsMotion() {
        val context = RuntimeEnvironment.getApplication()
        val background = mockk<AnimatedGradientView>(relaxed = true)
        val phone = View(context)
        val views = HomeViews().apply { phoneAnimatedBackground = background }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val call = MutableStateFlow(CallCardState(CallCardMode.ACTIVE, "Contact", "123"))
        val controller = HomePhoneCardController({ phone }, { null }, { background }, { null }, { null }, { null },
            { "Dark" }, { false }, { ThermalLevel.NORMAL }, { false }, callStates = { call })
        val port = AndroidHomeThemeMotionPort(scope, views, ProfilePrefsManager(context), { emptyList() },
            { null }, {}, {}, { true }, {}, {}, controller::onMotionPolicyChanged, {}, {}, {})
        try {
            controller.start(scope)
            controller.onResume()
            for (theme in listOf("Light", "Dark")) {
                port.renderTheme(theme, HomeThemeApplyReason.REGULAR, false, false)
                val colors = ThemeManager.getThemeColors(theme)
                io.mockk.verifyOrder {
                    background.setMaxColorChannel(MusicPanelContrastPolicy.MAX_SURFACE_CHANNEL)
                    background.setColores(colors.primary, colors.secondary)
                }
                assertEquals(View.VISIBLE, phone.visibility)
            }
            verify(exactly = 0) { background.reanudarAnimador() }
        } finally {
            controller.onDestroy()
            scope.cancel()
        }
    }

    @Test fun performanceRootAnimatedBackgroundRemainsVisibleWhenAnimatedBgModeOff() {
        val context = RuntimeEnvironment.getApplication()
        val rootAnimated = AnimatedGradientView(context)
        val musicAnimated = AnimatedGradientView(context)
        val views = HomeViews().apply {
            animatedBackground = rootAnimated
            musicAnimatedBackground = musicAnimated
            backgroundGradient = null
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val port = AndroidHomeThemeMotionPort(scope, views, ProfilePrefsManager(context), { emptyList() },
            { null }, {}, {}, { true }, {}, {}, {}, {}, {}, {})
        try {
            port.renderTheme("Dark", HomeThemeApplyReason.COLD_SHELL, animatedBackgroundEnabled = false, onlyIfChanged = false)
            assertEquals(View.GONE, musicAnimated.visibility)
            port.renderTheme("Light", HomeThemeApplyReason.REGULAR, animatedBackgroundEnabled = true, onlyIfChanged = false)
            assertEquals(View.VISIBLE, rootAnimated.visibility)
            assertEquals(View.GONE, musicAnimated.visibility)
        } finally {
            scope.cancel()
        }
    }
}
