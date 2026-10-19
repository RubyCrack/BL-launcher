package com.ruben.launcherruby.ui.home.map

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMapPresentationContractTest {

    private val layout = File("src/main/res/layout/stub_map_content.xml").readText()
    private val cardLayout = File("src/main/res/layout/activity_home_card.xml").readText()
    private val strings = File("src/main/res/values/strings.xml").readText()
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapPresentationController.kt"
    ).readText()
    private val activity = File("src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt")
        .readText()

    @Test
    fun autoCenterPausedBannerUsesTheSharedStaticHmiContract() {
        val banner = openingTag(layout, "mapAutoCenterPausedBanner")

        assertTrue(strings.contains("<string name=\"map_auto_center_paused\">AUTOCENTRADO PAUSADO</string>"))
        assertTrue(banner.contains("android:layout_height=\"48dp\""))
        assertTrue(banner.contains("android:text=\"@string/map_auto_center_paused\""))
        assertTrue(banner.contains("android:textSize=\"14sp\""))
        assertTrue(banner.contains("android:textStyle=\"bold\""))
        assertTrue(banner.contains("android:visibility=\"gone\""))
        assertTrue(banner.contains("android:importantForAccessibility=\"yes\""))
        assertTrue(banner.contains("android:accessibilityLiveRegion=\"polite\""))
        assertTrue(layout.indexOf("@+id/mapAutoCenterPausedBanner") > layout.indexOf("@+id/mapNetworkBanner"))
    }

    @Test
    fun homeRendersMapManagerPauseStateWithoutAnimation() {
        assertTrue(controller.contains("fun renderAutoCenterPaused(paused: Boolean)"))
        assertTrue(controller.contains("autoCenterPausedBanner?.visibility = if (paused) View.VISIBLE else View.GONE"))
        assertTrue(activity.contains("onAutoCenterPausedChanged = center@{ paused ->"))
        assertTrue(activity.contains("mapPresentationController.renderAutoCenterPaused(paused)"))
        assertTrue(!controller.contains("renderAutoCenterPaused(paused: Boolean) {\n        autoCenterPausedBanner?.animate"))
    }

    @Test
    fun startupStatusBannerIsDrawnAboveTheFlashShield() {
        val shieldIndex = cardLayout.indexOf("@+id/mapFlashbangShield")
        val startupBannerIndex = cardLayout.indexOf("@+id/mapStartupStatusBanner")
        val startupBanner = openingTag(cardLayout, "mapStartupStatusBanner")

        assertTrue(shieldIndex >= 0)
        assertTrue(startupBannerIndex > shieldIndex)
        assertTrue(startupBanner.contains("android:layout_height=\"48dp\""))
        assertTrue(startupBanner.contains("android:text=\"@string/map_status_map_loading\""))
    }

    private fun openingTag(layout: String, id: String): String {
        val marker = "android:id=\"@+id/$id\""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        return layout.substring(layout.lastIndexOf('<', markerIndex), layout.indexOf('>', markerIndex) + 1)
    }
}
