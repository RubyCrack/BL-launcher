package com.ruben.launcherruby.ui.activities

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class AppsActivityLayoutContractTest {
    @Test
    fun drawerUsesLocalizedTextInterAndAccessible64dpCloseButton() {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val stringNodes = parser.parse(File("src/main/res/values/strings.xml")).getElementsByTagName("string")
        val strings = (0 until stringNodes.length).map { stringNodes.item(it) as Element }
            .associate { it.getAttribute("name") to it.textContent }
        assertEquals("Aplicaciones", strings["apps_drawer_title"])
        assertEquals("Cerrar aplicaciones", strings["apps_drawer_close"])
        assertEquals("No hay aplicaciones disponibles", strings["apps_drawer_empty"])
        val layouts = listOf("activity_apps", "item_app").associateWith { name ->
            val nodes = parser.parse(File("src/main/res/layout/$name.xml")).getElementsByTagName("*")
            (0 until nodes.length).map { nodes.item(it) as Element }
        }
        for ((name, views) in layouts) for (view in views) {
            for (attribute in listOf("text", "hint", "contentDescription")) {
                val value = view.getAttribute("android:$attribute")
                if (value.isBlank()) continue
                assertTrue("$name literal $attribute: $value", value.startsWith("@string/"))
                assertTrue("Missing $value", !strings[value.removePrefix("@string/")].isNullOrBlank())
            }
            if (view.tagName == "TextView") {
                assertEquals("$name font", "@font/inter", view.getAttribute("android:fontFamily"))
            }
        }
        val activity = layouts.getValue("activity_apps")
        val animatedBgIndex = activity.indexOfFirst { it.getAttribute("android:id") == "@+id/animatedBackground" }
        val bgGradientIndex = activity.indexOfFirst { it.getAttribute("android:id") == "@+id/backgroundGradient" }
        assertTrue(animatedBgIndex >= 0 && bgGradientIndex == animatedBgIndex + 1)
        val close = activity.single { it.getAttribute("android:id") == "@+id/btnCerrarApps" }
        assertEquals("64dp", close.getAttribute("android:layout_width"))
        assertEquals("64dp", close.getAttribute("android:layout_height"))
        assertEquals("@string/apps_drawer_close", close.getAttribute("android:contentDescription"))
        val topBar = close.parentNode as Element
        assertEquals("72dp", topBar.getAttribute("android:layout_height"))
        assertEquals("center_vertical", topBar.getAttribute("android:gravity"))
        assertEquals(1, activity.count { it.getAttribute("android:text") == "@string/apps_drawer_title" })
        assertEquals(1, activity.count { it.getAttribute("android:text") == "@string/apps_drawer_empty" })
        val item = layouts.getValue("item_app")
        assertEquals(listOf("LinearLayout", "ImageView", "TextView"), item.map { it.tagName })
        assertEquals("@+id/imgAppIcon", item[1].getAttribute("android:id"))
        assertEquals("@+id/txtAppName", item[2].getAttribute("android:id"))
    }
}
