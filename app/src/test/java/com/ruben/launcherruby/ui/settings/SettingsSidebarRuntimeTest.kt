package com.ruben.launcherruby.ui.settings

import android.animation.ValueAnimator
import android.app.Application
import android.content.res.Configuration
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.ActivitySettingsBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsSidebarRuntimeTest {
    @Test fun titleHasReadableContrastAcrossAllThemes() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val context = ContextThemeWrapper(app, R.style.Theme_LauncherRuby)
        val profiles = ProfilePrefsManager(context)
        val binding = ActivitySettingsBinding.inflate(LayoutInflater.from(context))
        val styler = SettingsUiStyler(context, profiles)
        val title = binding.sidebar.getChildAt(0) as TextView
        for (theme in ThemeManager.themeNames) {
            profiles.putString(Prefs.Key.UI_THEME, theme)
            styler.applySettingsChrome(binding.animatedBackground, binding.sidebarContainer,
                binding.sidebar, binding.sidebarSelectionPill, binding.btnVolverSettings)
            val background = binding.sidebarContainer.cardBackgroundColor.defaultColor
            val foreground = ColorUtils.compositeColors(title.currentTextColor, background)
            assertTrue("Unreadable sidebar title in $theme",
                ColorUtils.calculateContrast(foreground, background) >= 4.5)
        }
    }

    @Test fun reducedMotionScrollsOnlyEnoughToRevealSelection() = withSidebar(MotionSettingsManager.MODE_OFF) { binding, controller, _ ->
        val scroll = binding.sidebarScrollView
        controller.select(SettingsSection.FUNCTIONS)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Already-visible selection must not scroll", 0, scroll.scrollY)
        controller.select(SettingsSection.ADVANCED)
        shadowOf(Looper.getMainLooper()).idle()
        val target = binding.btnMenuAdvanced
        assertEquals("Motion off must reveal the bottom edge immediately",
            target.bottom - scroll.height, scroll.scrollY)
        val offset = scroll.scrollY
        controller.select(SettingsSection.SYSTEM)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Visible selection must retain the scroll position", offset, scroll.scrollY)
        controller.select(SettingsSection.APPEARANCE)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, scroll.scrollY)
    }

    @Test fun systemMotionOffRevealsSelectionImmediatelyWithProfileMotionOn() =
        withSidebar(MotionSettingsManager.MODE_MEDIUM) { binding, controller, _ ->
            val setter = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
                .apply { isAccessible = true }
            val previousScale = ValueAnimator.getDurationScale()
            try {
                controller.select(SettingsSection.FUNCTIONS)
                shadowOf(Looper.getMainLooper()).idle()
                setter.invoke(null, 0f)
                controller.select(SettingsSection.ADVANCED)
                shadowOf(Looper.getMainLooper()).idle()
                val active = binding.btnMenuAdvanced
                assertEquals(active.bottom - binding.sidebarScrollView.height, binding.sidebarScrollView.scrollY)
                assertEquals(active.y, binding.sidebarSelectionPill.translationY, 0f)
                assertEquals(1f, binding.sidebarSelectionPill.alpha, 0f)
            } finally {
                setter.invoke(null, previousScale)
            }
        }

    @Test fun rapidSelectionsCancelEarlierScrollWithoutMovingAnAlreadyVisibleButton() {
        for ((mode, section) in listOf(
            MotionSettingsManager.MODE_MEDIUM to SettingsSection.USER,
            MotionSettingsManager.MODE_OFF to SettingsSection.USER,
            MotionSettingsManager.MODE_OFF to SettingsSection.APPEARANCE
        )) {
            withSidebar(MotionSettingsManager.MODE_MEDIUM) { binding, controller, profiles ->
                val scroll = binding.sidebarScrollView
                shadowOf(Looper.getMainLooper()).idle()
                scroll.fling(500)
                ShadowSystemClock.advanceBy(40, TimeUnit.MILLISECONDS)
                scroll.computeScroll()
                val previousTarget = binding.btnMenuAdvanced.bottom - scroll.height
                assertTrue("Expected an unfinished scroll: ${scroll.scrollY} / $previousTarget",
                    scroll.scrollY in 1 until previousTarget)
                profiles.putString(Prefs.Key.MOTION_MODE, mode)
                controller.select(section)
                shadowOf(Looper.getMainLooper()).idle()
                val settled = scroll.scrollY
                if (section == SettingsSection.APPEARANCE) assertEquals(0, settled)
                val active = if (section == SettingsSection.USER) binding.btnMenuUser else binding.btnMenuAppearance
                assertTrue(active.top >= settled && active.bottom <= settled + scroll.height)
                ShadowSystemClock.advanceBy(500, TimeUnit.MILLISECONDS)
                scroll.computeScroll()
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals("Earlier animation moved the new selection: $mode / $section", settled, scroll.scrollY)
            }
        }
    }

    private fun withSidebar(mode: String, test: (ActivitySettingsBinding, SettingsSidebarController, ProfilePrefsManager) -> Unit) {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val config = Configuration(activity.resources.configuration).apply {
            densityDpi = 160
            fontScale = 1.3f
            screenWidthDp = 800
            screenHeightDp = 480
        }
        val context = ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_LauncherRuby)
        val binding = ActivitySettingsBinding.inflate(LayoutInflater.from(context))
        activity.setContentView(binding.root)
        val profiles = ProfilePrefsManager(context)
        profiles.putString(Prefs.Key.MOTION_MODE, mode)
        val controller = SettingsSidebarController(binding, profiles)
        try {
            binding.root.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY))
            binding.root.layout(0, 0, 800, 480)
            test(binding, controller, profiles)
        } finally {
            controller.clear()
            owner.pause().stop().destroy()
        }
    }
}
