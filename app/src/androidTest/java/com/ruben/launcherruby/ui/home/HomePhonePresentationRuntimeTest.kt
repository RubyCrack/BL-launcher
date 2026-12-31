package com.ruben.launcherruby.ui.home

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.text.Layout
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.theme.ContrastMath
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.features.phone.CallCardState
import com.ruben.launcherruby.testing.DiagnosticTestActivity
import com.ruben.launcherruby.ui.home.dashboard.HomeCardDashboardController
import com.ruben.launcherruby.ui.home.dashboard.HomeClassicDashboardController
import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.ui.home.theme.AndroidHomeThemeMotionPort
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@RunWith(AndroidJUnit4::class)
class HomePhonePresentationRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun incomingCallFitsAtBothResolutionsAndFontScales() = instrumentation.runOnMainSync {
        for (dashboard in dashboards) {
            for (scale in listOf(1f, 1.3f)) {
                Fixture(instrumentation.targetContext, dashboard, scale).use { fixture ->
                    fixture.theme("Light")
                    for ((width, height) in listOf(800 to 480, 1024 to 600)) {
                        fixture.calls.value = CallCardState.from(1, longNumber, longContact)
                        fixture.measure(width, height)
                        val case = "$dashboard, ${width}x$height, font $scale"
                        fixture.assertFits(case, fixture.status, fixture.primary, fixture.secondary)
                        assertEquals(case, "Llamada entrante", fixture.status.text.toString())
                        assertEquals(case, 0, fixture.status.layout.getEllipsisCount(0))
                        assertEquals(case, TextUtils.TruncateAt.END, fixture.primary.ellipsize)
                        assertEquals(case, longContact, fixture.primary.text.toString())
                        assertNumberSuffixFits(case, fixture.secondary)

                        fixture.calls.value = CallCardState.from(1, longNumber, "")
                        fixture.measure(width, height)
                        fixture.assertFits(case, fixture.status, fixture.primary)
                        assertEquals(case, View.GONE, fixture.secondary.visibility)
                        assertNumberSuffixFits(case, fixture.primary)
                    }
                }
            }
        }
    }

    @Test fun displayedCallMaintainsContrastWhenLightAndDarkThemesRefresh() = instrumentation.runOnMainSync {
        for (dashboard in dashboards) {
            Fixture(instrumentation.targetContext, dashboard, 1f).use { fixture ->
                fixture.theme("Light")
                fixture.calls.value = CallCardState.from(4, "+34 600 000 000", "Contacto")
                fixture.measure(800, 480)
                val light = fixture.checkDrawnContrast("$dashboard, Light on show")
                fixture.theme("Dark")
                val dark = fixture.checkDrawnContrast("$dashboard, Dark while visible")
                assertTrue("$dashboard background did not respond to theme", light != dark)
                fixture.theme("Light")
                assertEquals(light, fixture.checkDrawnContrast("$dashboard, Light while visible"))
            }
        }
    }

    @Test fun onlyCallStatusPublishesLiveRegionUpdates() {
        val automation = instrumentation.uiAutomation
        val serviceInfo = automation.serviceInfo
        val previousFlags = serviceInfo.flags
        serviceInfo.flags = previousFlags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo = serviceInfo
        try {
            for (dashboard in dashboards) {
                val widgetEvents = LinkedBlockingQueue<String>()
                ActivityScenario.launch(DiagnosticTestActivity::class.java).use { scenario ->
                    lateinit var fixture: Fixture
                    scenario.onActivity { activity ->
                        fixture = Fixture(activity, dashboard, 1f)
                        activity.setContentView(fixture.root)
                        fixture.status.accessibilityDelegate = object : View.AccessibilityDelegate() {
                            override fun sendAccessibilityEventUnchecked(host: View, event: AccessibilityEvent) {
                                if (host.isShown && event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                                    event.contentChangeTypes == AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT
                                ) {
                                    widgetEvents.add(fixture.status.text.toString())
                                }
                                super.sendAccessibilityEventUnchecked(host, event)
                            }
                        }
                    }
                    try {
                        automation.waitForIdle(250, 5_000)
                        automation.expectNoLiveRegionUpdate {
                            scenario.onActivity {
                                fixture.calls.value = CallCardState.from(1, "", "")
                                fixture.calls.value = CallCardState.HIDDEN
                            }
                        }
                        assertTrue("$dashboard announced a call that ended before layout", widgetEvents.isEmpty())

                        automation.expectLiveRegionUpdate("Llamada entrante") {
                            scenario.onActivity {
                                assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, fixture.status.accessibilityLiveRegion)
                                assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, fixture.primary.accessibilityLiveRegion)
                                assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, fixture.secondary.accessibilityLiveRegion)
                                fixture.calls.value = CallCardState.from(1, "+34 600 000 000", "Contacto")
                            }
                        }
                        assertEquals(dashboard.toString(), "Llamada entrante", widgetEvents.poll())

                        automation.expectNoLiveRegionUpdate {
                            scenario.onActivity {
                                fixture.calls.value = CallCardState.from(1, "+34 611 111 111", "Otro contacto")
                            }
                        }
                        assertNull(dashboard.toString(), widgetEvents.poll())

                        automation.expectLiveRegionUpdate("En llamada") {
                            scenario.onActivity {
                                fixture.calls.value = CallCardState.from(4, "+34 611 111 111", "Otro contacto")
                            }
                        }
                        assertEquals(dashboard.toString(), "En llamada", widgetEvents.poll())

                        // Check the view's event when status and caller metadata change together.
                        scenario.onActivity {
                            fixture.calls.value = CallCardState.from(2, "+358 50 123 4567", "Taller")
                        }
                        assertEquals(dashboard.toString(), "Llamando…", widgetEvents.poll(5, TimeUnit.SECONDS))
                        automation.waitForIdle(250, 5_000)
                        assertNull(dashboard.toString(), widgetEvents.poll())

                        automation.expectNoLiveRegionUpdate {
                            scenario.onActivity {
                                fixture.calls.value = CallCardState.HIDDEN
                            }
                        }
                        automation.expectLiveRegionUpdate("Llamando…") {
                            scenario.onActivity { fixture.calls.value = CallCardState.from(2, "", "") }
                        }
                        assertEquals(dashboard.toString(), "Llamando…", widgetEvents.poll())
                        assertNull(dashboard.toString(), widgetEvents.poll())
                    } finally {
                        scenario.onActivity { fixture.close() }
                    }
                }
            }
        } finally {
            serviceInfo.flags = previousFlags
            automation.serviceInfo = serviceInfo
        }
    }

    @Suppress("DEPRECATION")
    private fun AccessibilityEvent.liveRegionText(): String? {
        if (eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return null
        val node = source ?: return null
        try {
            if (!node.refresh() || !node.isVisibleToUser || node.liveRegion == View.ACCESSIBILITY_LIVE_REGION_NONE) return null
            return node.text?.toString()?.takeIf(String::isNotBlank)
        } finally {
            node.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun UiAutomation.expectLiveRegionUpdate(expected: String, action: () -> Unit) {
        executeAndWaitForEvent(action, { it.liveRegionText() == expected }, 5_000).recycle()
        waitForIdle(250, 5_000)
    }

    @Suppress("DEPRECATION")
    private fun UiAutomation.expectNoLiveRegionUpdate(action: () -> Unit) {
        try {
            val event = executeAndWaitForEvent(action, { it.liveRegionText() != null }, 500)
            val text = event.liveRegionText()
            event.recycle()
            throw AssertionError("Unexpected live region update: $text")
        } catch (_: TimeoutException) {
            // This action is expected to leave live region text untouched.
        }
    }

    private fun assertNumberSuffixFits(case: String, text: TextView) {
        assertEquals(case, longNumber, text.text.toString())
        assertEquals(case, TextUtils.TruncateAt.MIDDLE, text.ellipsize)
        val layout = text.layout
        assertEquals(case, Layout.DIR_LEFT_TO_RIGHT, layout.getParagraphDirection(0))
        assertEquals(case, longNumber.length, layout.getLineEnd(0))
        val count = layout.getEllipsisCount(0)
        if (text.paint.measureText(longNumber) > layout.width + 1) {
            assertTrue("$case long number clipped without an ellipsis", count > 0)
        }
        if (count > 0) {
            assertTrue("$case country prefix clipped", layout.getEllipsisStart(0) >= 1)
            assertTrue("$case number suffix clipped", layout.getEllipsisStart(0) + count <= longNumber.length - 4)
        } else {
            assertTrue("$case number overruns the text box", layout.getLineWidth(0) <= layout.width)
        }
    }

    private class Fixture(base: Context, dashboard: Dashboard, scale: Float) : AutoCloseable {
        private val context = ContextThemeWrapper(base.createConfigurationContext(
            Configuration(base.resources.configuration).apply {
                fontScale = scale
                densityDpi = 160
            }
        ), R.style.Theme_LauncherRuby)
        private val inflater = LayoutInflater.from(context)
        private val views = HomeViews()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        private val classic = if (dashboard == Dashboard.CARD) null else
            HomeClassicDashboardController(context, scope, ActivityHomeBinding.inflate(inflater), views) {}
        private val presentation = classic ?: HomeCardDashboardController(ActivityHomeCardBinding.inflate(inflater),
            views, {}, {}, {}, {}, {})
        private val quality = if (dashboard == Dashboard.CLASSIC_MINIMAL) "minimal" else "standard"
        private var themeName = "Dark"
        val root get() = presentation.root
        private val phone get() = requireNotNull(views.phoneWidget)
        val status get() = requireNotNull(views.txtPhoneStatus)
        val primary get() = requireNotNull(views.txtPhonePrimary)
        val secondary get() = requireNotNull(views.txtPhoneSecondary)
        val calls = MutableStateFlow(CallCardState.HIDDEN)

        private val controller = HomePhoneCardController({ views.phoneWidget }, { views.musicBackdropHost },
            { views.phoneAnimatedBackground }, { views.txtPhoneStatus }, { views.txtPhonePrimary },
            { views.txtPhoneSecondary }, { themeName }, { false }, { ThermalLevel.NORMAL }, { false },
            callStates = { calls })
        private val themePort = AndroidHomeThemeMotionPort(scope, views, ProfilePrefsManager(context),
            { emptyList() }, { classic }, {}, {}, { true }, {}, {}, controller::onMotionPolicyChanged, {}, {}, {})

        init {
            presentation.bindShell()
            classic?.bindPhoneWidget()
            if (quality == "minimal") classic?.setMinimal(true, showObd = false)
            controller.start(scope)
        }

        fun theme(name: String) {
            themeName = name
            themePort.renderTheme(name, HomeThemeApplyReason.COLD_SHELL, false, false)
            val colors = ThemeManager.getThemeColors(name)
            HomeGraphicsQualityStyler.apply(root, presentation.dashboardType, quality, colors.accent,
                primaryColor = colors.primary, secondaryColor = colors.secondary, allowEntryFeedback = false)
        }

        fun measure(width: Int, height: Int) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, width, height)
        }

        fun assertFits(case: String, vararg labels: TextView) {
            val phoneBounds = Rect(0, 0, phone.width, phone.height)
            var previousBottom = 0
            for (label in labels) {
                val bounds = Rect(0, 0, label.width, label.height)
                (phone as ViewGroup).offsetDescendantRectToMyCoords(label, bounds)
                assertTrue("$case ${label.text} outside card: $bounds in $phoneBounds", phoneBounds.contains(bounds))
                assertTrue("$case ${label.text} overlaps the previous label", bounds.top >= previousBottom)
                assertEquals(case, 1, label.lineCount)
                assertTrue("$case ${label.text} clipped vertically", label.layout.height <= label.height)
                previousBottom = bounds.bottom
            }
        }

        fun checkDrawnContrast(case: String): Int {
            val gradient = requireNotNull(views.phoneAnimatedBackground)
            assertEquals(case, 1f, gradient.alpha, 0f)
            val bitmap = Bitmap.createBitmap(gradient.width, gradient.height, Bitmap.Config.ARGB_8888)
            try {
                gradient.draw(Canvas(bitmap))
                for (x in listOf(0, bitmap.width / 2, bitmap.width - 1)) {
                    for (y in listOf(0, bitmap.height / 2, bitmap.height - 1)) {
                        val surface = bitmap.getPixel(x, y)
                        assertEquals(case, 255, Color.alpha(surface))
                        for (label in listOf(status, primary, secondary)) {
                            val foreground = ColorUtils.compositeColors(label.currentTextColor, surface)
                            val ratio = ContrastMath.contrastRatio(foreground, surface)
                            assertTrue("$case ${label.text} contrast $ratio", ratio >= 4.5)
                        }
                    }
                }
                return bitmap.getPixel(0, 0)
            } finally { bitmap.recycle() }
        }

        override fun close() {
            controller.onDestroy()
            presentation.destroy()
            scope.cancel()
        }
    }

    private enum class Dashboard { CARD, CLASSIC, CLASSIC_MINIMAL }

    private companion object {
        val dashboards = Dashboard.entries
        const val longContact = "Alejandra de la Concepción Fernández de Valderrama y Villanueva"
        const val longNumber = "+358 (0) 50 123 456 789 ext. 0123456789012345678901234567890123456789"
    }
}
