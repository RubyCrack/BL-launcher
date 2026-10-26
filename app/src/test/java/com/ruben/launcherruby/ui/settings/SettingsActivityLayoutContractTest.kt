package com.ruben.launcherruby.ui.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class SettingsActivityLayoutContractTest {
    @Test
    fun sidebarUsesLocalizedAccessibleLabelsAnd64dpActions() {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val nodes = parser.parse(File("src/main/res/layout/activity_settings.xml")).getElementsByTagName("TextView")
        val views = (0 until nodes.length).map { nodes.item(it) as Element }
        val stringNodes = parser.parse(File("src/main/res/values/strings.xml")).getElementsByTagName("string")
        val strings = (0 until stringNodes.length).map { stringNodes.item(it) as Element }
            .associate { it.getAttribute("name") to it.textContent }
        val buttons = mapOf(
            "btnMenuAppearance" to "settings_menu_appearance",
            "btnMenuFunctions" to "settings_menu_functions",
            "btnMenuConnections" to "settings_menu_connections",
            "btnMenuUser" to "settings_menu_user",
            "btnMenuSystem" to "settings_menu_system",
            "btnMenuAdvanced" to "settings_menu_advanced",
            "btnVolverSettings" to "settings_btn_volver"
        )
        for ((id, resource) in buttons) {
            val button = views.single { it.getAttribute("android:id") == "@+id/$id" }
            assertEquals(id, "@string/$resource", button.getAttribute("android:text"))
            assertEquals(id, "64dp", button.getAttribute("android:layout_height"))
            assertEquals(id, "true", button.getAttribute("android:clickable"))
            assertEquals(id, "true", button.getAttribute("android:focusable"))
            val description = button.getAttribute("android:contentDescription")
            assertTrue("$id needs a localized description", description.startsWith("@string/"))
            assertTrue("$id description must exist", !strings[description.removePrefix("@string/")].isNullOrBlank())
        }
        for (view in views) {
            assertEquals("@font/inter", view.getAttribute("android:fontFamily"))
            val text = view.getAttribute("android:text")
            assertTrue("Literal sidebar text: $text", text.startsWith("@string/"))
            assertTrue("Missing sidebar string: $text", !strings[text.removePrefix("@string/")].isNullOrBlank())
        }
        assertEquals(1, views.count { it.getAttribute("android:text") == "@string/settings_sidebar_title" })
    }
}
