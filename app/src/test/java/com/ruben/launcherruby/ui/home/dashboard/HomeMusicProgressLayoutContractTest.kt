package com.ruben.launcherruby.ui.home.dashboard

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicProgressLayoutContractTest {
    private val layout = File("src/main/res/layout/activity_home_card.xml").readText()

    @Test
    fun timeLabelsStayAtParentEdgesWhenLineProgressIsGone() {
        val currentTime = openingTag("txtTimeCurrent")
        val totalTime = openingTag("txtTimeTotal")

        assertTrue(
            currentTime.contains("""app:layout_constraintStart_toStartOf="parent"""")
        )
        assertTrue(
            totalTime.contains("""app:layout_constraintEnd_toEndOf="parent"""")
        )
        assertFalse(currentTime.contains("""@id/musicProgress""""))
        assertFalse(totalTime.contains("""@id/musicProgress""""))
    }

    @Test
    fun timeLabelsKeepTheProgressBarHorizontalInset() {
        listOf("txtTimeCurrent", "txtTimeTotal").forEach { id ->
            assertTrue(
                "$id must keep a 6dp outer inset",
                openingTag(id).contains("""android:layout_marginHorizontal="6dp"""")
            )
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
