package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ClassicVolumeReadabilityTest {
    @Test fun interVolumeLabelFitsWithLargeText() {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply { densityDpi = 160; fontScale = 1.3f }
        val context = ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_LauncherRuby)
        val root = LayoutInflater.from(context).inflate(R.layout.layout_classic_volume_card, null)
        root.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(80, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        val label = root.findViewById<TextView>(R.id.txtMediaVolume)
        val layout = label.layout
        assertEquals(label.text.length, layout.getLineEnd(layout.lineCount - 1))
        assertTrue(layout.height <= label.height - label.compoundPaddingTop - label.compoundPaddingBottom)
        for (line in 0 until layout.lineCount) {
            assertEquals(0, layout.getEllipsisCount(line))
            assertTrue(layout.getLineMax(line) <= layout.width + 1)
        }
    }
}
