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

    @Test
    fun bindRadioResolvesOnStorageDispatcherAndReturnsJob() {
        assertTrue("bindRadio must return Job", source.contains("fun bindRadio(binding: TabGeneralRadioBinding): Job"))
        assertTrue("bindRadio must offload resolution to storage dispatcher", source.contains("withContext(DispatcherProvider.storage)"))
        assertTrue("bindRadio must use applicationContext for safe resolution", source.contains("availableRadioSettings(activity.applicationContext)"))
        assertTrue("bindRadio must use ResourcesCompat for API 28 font loading", source.contains("ResourcesCompat.getFont(activity, R.font.inter)"))
    }
}
