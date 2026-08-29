package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsOperationalNoticesControllerContractTest {
    private val controllerSource = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticesController.kt"
    ).readText()
    private val actionsSource = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthActionsController.kt"
    ).readText()
    private val activitySource = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt"
    ).readText()

    @Test
    fun controllerShowsResolvableActionsAndReleasesItsDialogs() {
        listOf(
            "fun bind(button: TextView, diagnostics: LauncherDiagnostics.Snapshot)",
            "Sin avisos activos",
            "POR QUÉ",
            "OCULTAR SESIÓN",
            "fun dismissDialogs()",
            "resolveActivity(activity.packageManager)",
            "activeDialog?.dismiss()"
        ).forEach { contract -> assertTrue(controllerSource.contains(contract)) }
    }

    @Test
    fun healthActionsDelegateNoticesAndSettingsDestroysThem() {
        assertTrue(actionsSource.contains("operationalNoticesController.bind(button, diagnostics)"))
        assertTrue(actionsSource.contains("fun dismissDialogs()"))
        assertTrue(activitySource.contains("settingsHealthActionsControllerDelegate.value.dismissDialogs()"))
    }
}
