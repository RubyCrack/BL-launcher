package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsMemoryOptimizerLifecycleContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMemoryOptimizerController.kt"
    ).readText()

    @Test
    fun controllerOwnsAndDismissesItsDialog() {
        assertTrue(source.contains("private var dialog"))
        assertTrue(source.contains("fun dismissDialogs()"))
        assertTrue(source.contains("dialog?.dismiss()"))
        assertTrue(source.contains("dialog = null"))
    }
}
