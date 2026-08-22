package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsXmlHierarchyContractTest {
    private val functionsSource = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsFunctionsSectionController.kt"
    ).readText()

    @Test
    fun functionsUseCanonicalFeatureLayoutNames() {
        assertTrue(File("src/main/res/layout/tab_features_general.xml").isFile)
        assertTrue(File("src/main/res/layout/tab_features_driver.xml").isFile)
        assertFalse(File("src/main/res/layout/tab_feautres_general.xml").exists())
        assertFalse(File("src/main/res/layout/tab_feautres_driver.xml").exists())
        assertTrue(functionsSource.contains("R.layout.tab_features_general"))
        assertTrue(functionsSource.contains("R.layout.tab_features_driver"))
    }

    @Test
    fun canonicalFeatureLayoutsKeepTheirBindingIds() {
        assertLayoutContains(
            File("src/main/res/layout/tab_features_general.xml"),
            "btnWidgetOff",
            "btnWidgetOn",
            "btnSeleccionarNavApp"
        )
        assertLayoutContains(
            File("src/main/res/layout/tab_features_driver.xml"),
            "btnDriverOff",
            "btnDriverOn"
        )
    }

    private fun assertLayoutContains(layout: File, vararg ids: String) {
        val source = layout.readText()
        ids.forEach { id ->
            assertTrue("${layout.name} is missing $id", source.contains("android:id=\"@+id/$id\""))
        }
    }
}
