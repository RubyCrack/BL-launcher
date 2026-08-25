package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeBottomDockContractTest {
    private val layout = File("src/main/res/layout/layout_bottom_dock.xml").readText()

    @Test
    fun optimizerUsesRocketAndAccessibleDescription() {
        val optimizerButton = openingTag("btnHome")
        assertTrue(optimizerButton.contains("""android:src="@drawable/ic_rocket""""))
        assertTrue(
            optimizerButton.contains(
                """android:contentDescription="@string/optimize_memory""""
            )
        )
    }

    @Test
    fun optimizerTouchTargetIsAtLeast48DpHigh() {
        val optimizerButton = openingTag("btnHome")
        val height = Regex("""android:layout_height="(\d+)dp"""")
            .find(optimizerButton)
            ?.groupValues
            ?.get(1)
            ?.toInt()

        assertTrue("btnHome height was $height dp", height != null && height >= 48)
    }

    @Test
    fun profileButtonUsesUserIconAndAccessibleDescription() {
        val profileButton = openingTag("btnProfile")
        val profileCell = openingTag("profileCell")
        assertTrue(profileButton.contains("""app:srcCompat="@drawable/ic_sidebar_user""""))
        assertTrue(
            profileCell.contains(
                """android:contentDescription="@string/user_active_profile""""
            )
        )
    }

    @Test
    fun profileAvatarIsSquareAndTheContainingCellKeepsTheFullDockTouchTarget() {
        val profileButton = openingTag("btnProfile")
        val profileCell = openingTag("profileCell")

        assertTrue(profileButton.contains("""android:layout_width="56dp""""))
        assertTrue(profileButton.contains("""android:layout_height="56dp""""))
        assertTrue(profileCell.contains("""android:layout_height="match_parent""""))
        assertTrue(profileCell.contains("""android:clickable="true""""))
        assertTrue(profileCell.contains("""android:contentDescription="@string/user_active_profile""""))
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
