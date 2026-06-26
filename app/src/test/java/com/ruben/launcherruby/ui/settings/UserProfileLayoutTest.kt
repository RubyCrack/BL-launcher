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
}
