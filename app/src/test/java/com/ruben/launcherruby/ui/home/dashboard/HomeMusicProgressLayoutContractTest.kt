package com.ruben.launcherruby.ui.home.dashboard

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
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

    @Test
    fun timeLabelsKeepASeparateLaneBelowSeekTarget() {
        assertTrue(openingTag("progressContainer").contains("""app:layout_constraintBottom_toTopOf="@id/txtTimeCurrent""""))
        listOf("txtTimeCurrent", "txtTimeTotal").forEach { id ->
            val label = openingTag(id)

            assertTrue(label.contains("""android:textSize="14sp""""))
            assertTrue(label.contains("""android:layout_marginBottom="4dp""""))
            assertTrue(
                label.contains(
                    """app:layout_constraintBottom_toTopOf="@id/controlsLayout""""
                )
            )
        }
    }

    @Test
    fun musicProgressDoesNotDeclareAFakeInitialPosition() {
        val progress = openingTag("musicProgress")

        assertFalse(progress.contains("""android:progress="40""""))
    }

    @Test
    fun cardMusicButtonsAreAccessibleAndTouchable() {
        listOf(
            "btnSelectorMusica",
            "btnPlayPause",
            "btnPrev",
            "btnNext",
            "btnShuffle",
            "btnRepeat"
        ).forEach { id ->
            val tag = openingTag(id)
            assertTrue("$id is missing contentDescription", tag.contains("contentDescription"))
            val width = Regex("""android:layout_width="(\d+)dp"""")
                .find(tag)?.groupValues?.get(1)?.toInt()
            val height = Regex("""android:layout_height="(\d+)dp"""")
                .find(tag)?.groupValues?.get(1)?.toInt()
            assertTrue("$id width was $width dp", width != null && width >= 48)
            assertTrue("$id height was $height dp", height != null && height >= 48)
        }
    }

    @Test fun transportButtonsRemainAboveRingInClassicLayout() {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/layout/activity_home.xml")).getElementsByTagName("*")
        val views = (0 until nodes.length).map { nodes.item(it) as Element }
        val ring = views.single { it.getAttribute("android:id") == "@+id/musicProgressRing" }
        for (id in listOf("btnPrev", "btnPlayPause", "btnNext")) {
            val button = views.single { it.getAttribute("android:id") == "@+id/$id" }
            assertTrue("$id must share the ring's parent", button.parentNode === ring.parentNode)
            assertTrue("$id must draw above the ring", views.indexOf(button) > views.indexOf(ring))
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
