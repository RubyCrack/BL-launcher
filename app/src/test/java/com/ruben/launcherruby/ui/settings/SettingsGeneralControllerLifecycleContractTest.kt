package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsGeneralControllerLifecycleContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsGeneralController.kt"
    ).readText()

    @Test
    fun errorDialogsAreOwnedAndReleasedWithController() {
        assertTrue(source.contains("private var activeDialog"))
        assertTrue(source.contains("showTrackedDialog"))
        val dismiss = source.substringAfter("fun dismissDialogs()")
        assertTrue(dismiss.contains("activeDialog?.dismiss()"))
        assertTrue(dismiss.contains("activeDialog = null"))
    }
}
