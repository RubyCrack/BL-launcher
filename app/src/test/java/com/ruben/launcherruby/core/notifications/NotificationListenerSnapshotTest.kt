package com.ruben.launcherruby.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationListenerSnapshotTest {

    @Test
    fun connectionReplacementPublishesOnlyTheLatestNotifications() {
        val state = NotificationListenerState()
        state.connect(mapOf("old" to "com.example.old"))

        state.connect(mapOf("new" to "com.example.new"))

        assertEquals(
            NotificationListenerSnapshot(true, setOf("com.example.new")),
            state.snapshot()
        )
    }

    @Test
    fun postsAndRemovalsAreTrackedByNotificationKey() {
        val state = NotificationListenerState()
        state.connect(emptyMap())
        state.onNotificationPosted("first", "com.example.shared")
        state.onNotificationPosted("second", "com.example.shared")
        state.onNotificationPosted("third", "com.example.other")

        state.onNotificationRemoved("first")
        assertEquals(setOf("com.example.shared", "com.example.other"), state.snapshot().activePackages)

        state.onNotificationRemoved("second")
        assertEquals(setOf("com.example.other"), state.snapshot().activePackages)
    }

    @Test
    fun publishedPackageSetCannotBeMutatedByReaders() {
        val state = NotificationListenerState()
        state.connect(mapOf("first" to "com.example.first"))
        val snapshot = state.snapshot()

        val mutablePackages = snapshot.activePackages as MutableSet<String>
        runCatching { mutablePackages.add("com.example.second") }

        assertEquals(setOf("com.example.first"), snapshot.activePackages)
        assertEquals(setOf("com.example.first"), state.snapshot().activePackages)
    }

    @Test
    fun disconnectFailsClosedAndClearsPackages() {
        val state = NotificationListenerState()
        state.connect(mapOf("first" to "com.example.first"))

        state.disconnect()

        assertFalse(state.snapshot().connected)
        assertTrue(state.snapshot().activePackages.isEmpty())
    }

    @Test
    fun disconnectedStateRejectsLateNotificationCallbacks() {
        val state = NotificationListenerState()

        assertFalse(state.onNotificationPosted("late", "com.example.late"))
        assertFalse(state.onNotificationRemoved("late"))

        state.connect(mapOf("active" to "com.example.active"))

        assertTrue(state.onNotificationPosted("new", "com.example.new"))
        assertTrue(state.onNotificationRemoved("new"))
    }
}
