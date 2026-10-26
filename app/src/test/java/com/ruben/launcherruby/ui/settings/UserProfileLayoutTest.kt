package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UserProfileLayoutTest {

    @Test fun userTab_containsManageProfilesEntry() {
        val layout = File("src/main/res/layout/tab_user_profile.xml").readText()

        assertTrue(layout.contains("@+id/btnManageProfiles"))
    }

    @Test fun settingsLayouts_doNotUseThinProfileBorderForActionButtons() {
        val layoutDir = File("src/main/res/layout")
        val offenders = layoutDir.listFiles()
            ?.filter { it.extension == "xml" }
            ?.filter { file ->
                val text = file.readText()
                text.contains("@drawable/perfil_borde\"")
            }
            ?.map { it.name }
            .orEmpty()

        assertTrue("Unexpected perfil_borde in layouts: $offenders", offenders.isEmpty())
    }

    @Test fun userProfileActions_useCanonical64dpHeight() {
        val layout = File("src/main/res/layout/tab_user_profile.xml").readText()
        for (buttonId in listOf("btnSwitchProfile", "btnChooseProfile", "btnManageProfiles")) {
            assertTrue("$buttonId must have 64dp height", layout.contains("""android:id="@+id/$buttonId""""))
        }
        val parser = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val doc = parser.parse(File("src/main/res/layout/tab_user_profile.xml"))
        val nodes = doc.getElementsByTagName("TextView")
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as org.w3c.dom.Element
            val id = element.getAttribute("android:id")
            if (id in listOf("@+id/btnSwitchProfile", "@+id/btnChooseProfile", "@+id/btnManageProfiles")) {
                org.junit.Assert.assertEquals("$id must be 64dp", "64dp", element.getAttribute("android:layout_height"))
            }
        }
    }
}
