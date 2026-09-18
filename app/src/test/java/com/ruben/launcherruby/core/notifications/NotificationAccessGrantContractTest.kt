package com.ruben.launcherruby.core.notifications

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAccessGrantContractTest {

    @Test
    fun settingsAndMemoryBackendDelegateExactGrantChecksToTheSharedPolicy() {
        val settings = File(
            "src/main/java/com/ruben/launcherruby/ui/settings/SettingsPermissionsController.kt"
        ).readText()
        val backend = File(
            "src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizer.kt"
        ).readText()

        assertTrue(settings.contains("NotificationAccessPolicy.isComponentEnabled("))
        assertTrue(backend.contains("NotificationAccessPolicy.isComponentEnabled("))
        assertTrue(settings.contains("NotificationReceiver::class.java.name"))
        assertTrue(backend.contains("NotificationReceiver::class.java.name"))
        assertFalse(settings.contains("ComponentName.unflattenFromString"))
        assertFalse(backend.contains("ComponentName.unflattenFromString"))
    }

    @Test
    fun proguardKeepsTheCurrentNotificationReceiverClass() {
        val proguard = File("proguard-rules.pro").readText()

        assertTrue(proguard.contains("com.ruben.launcherruby.core.notifications.NotificationReceiver"))
        assertFalse(proguard.contains("com.ruben.launcherruby.core.common.NotificationReceiver"))
    }

    @Test
    fun launcherDiagnosticsChecksTheExactCurrentListenerComponent() {
        val diagnostics = File(
            "src/main/java/com/ruben/launcherruby/core/diagnostics/LauncherDiagnostics.kt"
        ).readText()

        assertTrue(diagnostics.contains("NotificationAccessPolicy.isComponentEnabled("))
        assertTrue(diagnostics.contains("NotificationReceiver::class.java.name"))
        assertFalse(diagnostics.contains("enabled.contains(context.packageName"))
    }
}
