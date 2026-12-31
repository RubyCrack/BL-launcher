package com.ruben.launcherruby.ui.home.dashboard

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePerformanceMusicContractTest {
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeCruisePanelController.kt"
    ).readText()
    private val layout = File(
        "src/main/res/layout/activity_home_performance.xml"
    ).readText()

    @Test
    fun cruiseStripUsesSnapshotRadioStateAndSafeTogglePolicy() {
        assertTrue(controller.contains("state.esRadio"))
        assertTrue(
            controller.contains(
                "HomeMusicPresentationPolicy.shouldToggleSurface"
            )
        )
    }

    @Test
    fun stationButtonsFollowTheRadioSeekingSnapshot() {
        assertTrue(controller.contains("state.radioSeeking"))
        assertTrue(controller.contains("binding.btnPrevCruise.isEnabled"))
        assertTrue(controller.contains("binding.btnNextCruise.isEnabled"))
    }

    @Test
    fun extraCruiseControlsMeetTheMinimumTouchTarget() {
        listOf("btnShuffleCruise", "btnRepeatCruise").forEach { id ->
            val tag = openingTag(id)
            val width = Regex("""android:layout_width="(\d+)dp"""")
                .find(tag)?.groupValues?.get(1)?.toInt()
            val height = Regex("""android:layout_height="(\d+)dp"""")
                .find(tag)?.groupValues?.get(1)?.toInt()
            assertTrue("$id width was $width dp", width != null && width >= 48)
            assertTrue("$id height was $height dp", height != null && height >= 48)
        }
    }

    private fun openingTag(id: String): String {
        val marker = """android:id="@+id/$id""""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        val start = layout.lastIndexOf('<', markerIndex)
        val end = layout.indexOf('>', markerIndex)
        return layout.substring(start, end + 1)
    }
}
