package com.ruben.launcherruby.ui.activities

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppsEmptyStateContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/AppsActivity.kt"
    ).readText()
    private val layout = File("src/main/res/layout/activity_apps.xml").readText()

    @Test
    fun closeButtonUsesA56dpTouchTarget() {
        val closeButton = openingTag("btnCerrarApps")

        assertEquals("56dp", attribute(closeButton, "layout_width"))
        assertEquals("56dp", attribute(closeButton, "layout_height"))
    }

    @Test
    fun emptyStateIsCenteredBelowTopBarWithReadableSpanishCopy() {
        val emptyState = openingTag("txtAppsEmpty")

        assertTrue(emptyState.contains("android:visibility=\"gone\""))
        assertEquals("No hay aplicaciones disponibles", attribute(emptyState, "text"))
        assertEquals("18sp", attribute(emptyState, "textSize"))
        assertEquals("center", attribute(emptyState, "gravity"))
        assertTrue(emptyState.contains("android:textColor=\"#FFFFFF\""))
        assertTrue(emptyState.contains("app:layout_constraintTop_toBottomOf=\"@id/topBarApps\""))
        assertTrue(emptyState.contains("app:layout_constraintBottom_toBottomOf=\"parent\""))
        assertTrue(emptyState.contains("app:layout_constraintStart_toStartOf=\"parent\""))
        assertTrue(emptyState.contains("app:layout_constraintEnd_toEndOf=\"parent\""))
    }

    @Test
    fun loadingEmptyAndContentStatesRemainMutuallyExclusive() {
        assertTrue(source.contains("binding.progressBarApps.visibility = View.VISIBLE"))
        assertTrue(source.contains("binding.rvApps.visibility = View.GONE"))
        assertTrue(source.contains("binding.txtAppsEmpty.visibility = View.GONE"))
        assertTrue(source.contains("binding.progressBarApps.visibility = View.GONE"))
        assertTrue(source.contains("binding.rvApps.visibility = if (apps.isEmpty()) View.GONE else View.VISIBLE"))
        assertTrue(source.contains("binding.txtAppsEmpty.visibility = if (apps.isEmpty()) View.VISIBLE else View.GONE"))
    }

    private fun openingTag(viewId: String): String =
        Regex("""<[^>]*android:id="@\+id/$viewId"[^>]*>""", RegexOption.DOT_MATCHES_ALL)
            .find(layout)
            ?.value
            .orEmpty()

    private fun attribute(tag: String, name: String): String =
        Regex("""(?:android|app):$name="([^"]+)"""")
            .find(tag)
            ?.groupValues
            ?.get(1)
            ?: error("Missing $name in $tag")
}
