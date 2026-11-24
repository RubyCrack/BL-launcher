package com.ruben.launcherruby.core.notifications

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAccessGrantContractTest {

    @Test
    fun callersDelegateNotificationAccessChecksToNotificationReceiver() {
        val settings = File(
            "src/main/java/com/ruben/launcherruby/ui/settings/SettingsPermissionsController.kt"
        ).readText()
        val backend = File(
            "src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizer.kt"
        ).readText()
        val musicManager = File(
            "src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt"
        ).readText()
        val diagnostics = File(
            "src/main/java/com/ruben/launcherruby/core/diagnostics/LauncherDiagnostics.kt"
        ).readText()
        val receiver = File(
            "src/main/java/com/ruben/launcherruby/core/notifications/NotificationReceiver.kt"
        ).readText()

        listOf(settings, backend, musicManager, diagnostics).forEach { caller ->
            assertTrue(caller.contains("NotificationReceiver.isAccessGranted("))
            assertFalse(caller.contains("ComponentName.unflattenFromString"))
            assertFalse(caller.contains("enabled_notification_listeners"))
        }
        assertTrue(receiver.contains("NotificationAccessPolicy.isComponentEnabled("))
        assertTrue(receiver.contains("NotificationReceiver::class.java.name"))
        assertFalse(diagnostics.contains("enabled.contains(context.packageName"))
    }

    @Test
    fun proguardKeepsTheCurrentNotificationReceiverClass() {
        val proguard = File("proguard-rules.pro").readText()

        assertTrue(proguard.contains("com.ruben.launcherruby.core.notifications.NotificationReceiver"))
        assertFalse(proguard.contains("com.ruben.launcherruby.core.common.NotificationReceiver"))
    }
}
