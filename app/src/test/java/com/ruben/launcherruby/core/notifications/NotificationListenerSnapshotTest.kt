package com.ruben.launcherruby.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test

class NotificationListenerSnapshotTest {

    @Test
    fun repeatedContentUpdatesKeepSnapshotAndStillAcceptNavigationProcessing() {
        val state = NotificationListenerState()
        val lease = state.connect(mapOf("navigation" to "com.google.android.apps.maps"))
        val original = state.snapshot()

        repeat(100) {
            assertTrue(state.onNotificationPosted(lease, "navigation", "com.google.android.apps.maps"))
            assertSame(original, state.snapshot())
        }
        assertTrue(state.onNotificationRemoved(lease, "unknown"))
        assertSame(original, state.snapshot())

        state.onNotificationPosted(lease, "navigation", "com.waze")
        assertEquals(setOf("com.waze"), state.snapshot().activePackages)
    }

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
        val lease = state.connect(emptyMap())
        state.onNotificationPosted(lease, "first", "com.example.shared")
        state.onNotificationPosted(lease, "second", "com.example.shared")
        state.onNotificationPosted(lease, "third", "com.example.other")

        state.onNotificationRemoved(lease, "first")
        assertEquals(setOf("com.example.shared", "com.example.other"), state.snapshot().activePackages)

        state.onNotificationRemoved(lease, "second")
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
        val lease = state.connect(mapOf("first" to "com.example.first"))

        state.disconnect(lease)

        assertFalse(state.snapshot().connected)
        assertTrue(state.snapshot().activePackages.isEmpty())
    }

    @Test
    fun disconnectedStateRejectsLateNotificationCallbacks() {
        val state = NotificationListenerState()
        val lease = state.connect(emptyMap())
        state.disconnect(lease)

        assertFalse(state.onNotificationPosted(lease, "late", "com.example.late"))
        assertFalse(state.onNotificationRemoved(lease, "late"))

        val currentLease = state.connect(mapOf("active" to "com.example.active"))

        assertTrue(state.onNotificationPosted(currentLease, "new", "com.example.new"))
        assertTrue(state.onNotificationRemoved(currentLease, "new"))
    }

    @Test
    fun staleLeaseCannotMutateReplacementOwnerSnapshot() {
        val state = NotificationListenerState()
        val staleLease = state.connect(mapOf("old" to "com.example.old"))
        val currentLease = state.connect(mapOf("new" to "com.example.new"))

        assertFalse(state.isCurrent(staleLease))
        assertTrue(state.isCurrent(currentLease))
        assertFalse(state.onNotificationPosted(staleLease, "late", "com.example.late"))
        assertFalse(state.onNotificationRemoved(staleLease, "new"))
        assertFalse(state.disconnect(staleLease))
        assertEquals(
            NotificationListenerSnapshot(true, setOf("com.example.new")),
            state.snapshot()
        )
    }
}
