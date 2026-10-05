package com.ruben.launcherruby.ui.home.theme

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeGraphicsQualityStylerInstrumentedTest {

    @Test
    fun partialDashboardsAndClassicClockSwitchAreSafeOnRealViews() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val root = ConstraintLayout(context)
            val guideline = androidx.constraintlayout.widget.Guideline(context).apply {
                id = R.id.classicVerticalSplit
            }
            root.addView(guideline, ConstraintLayout.LayoutParams(0, 0).apply {
                orientation = ConstraintLayout.LayoutParams.VERTICAL
                guidePercent = 0.5f
            })
            val clock = TextView(context).apply {
                id = R.id.txtClockMap
                text = "12:34"
                textSize = 30f
            }
            root.addView(clock, ConstraintLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                (40f * context.resources.displayMetrics.density).toInt()
            ).apply {
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            })

            fun apply(quality: String, dashboard: String = "classic") {
                HomeGraphicsQualityStyler.apply(
                    root = root,
                    dashboardType = dashboard,
                    quality = quality,
                    accentColor = 0xFF168A9A.toInt(),
                    allowEntryFeedback = false
                )
                val width = 1000
                val height = 600
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
                )
                root.layout(0, 0, width, height)
            }

            apply("enhanced")
            assertTrue("Realzado centra el reloj en el corte del dashboard",
                kotlin.math.abs(clock.left + clock.width / 2 - 500) <= 2)

            apply("standard")
            assertTrue("Estándar también mantiene el reloj centrado",
                kotlin.math.abs(clock.left + clock.width / 2 - 500) <= 2)
            assertEquals(34f * context.resources.displayMetrics.scaledDensity, clock.textSize, 0.1f)

            apply("enhanced")
            assertTrue("El segundo cambio a Realzado vuelve a centrar el reloj",
                kotlin.math.abs(clock.left + clock.width / 2 - 500) <= 2)

            // Los demás dashboards pueden omitir vistas opcionales durante la carga.
            for (dashboard in listOf("card", "performance")) {
                apply("standard", dashboard)
                apply("enhanced", dashboard)
            }
        }
    }
}
