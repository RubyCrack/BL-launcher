package com.ruben.launcherruby.core.notifications

import java.util.Collections
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.concurrent.atomic.AtomicReference

class NotificationListenerSnapshot(
    val connected: Boolean,
    activePackages: Set<String>
) {
    val activePackages: Set<String> =
        Collections.unmodifiableSet(LinkedHashSet(activePackages))

    override fun equals(other: Any?): Boolean =
        other is NotificationListenerSnapshot &&
            connected == other.connected &&
            activePackages == other.activePackages

    override fun hashCode(): Int = 31 * connected.hashCode() + activePackages.hashCode()

    override fun toString(): String =
        "NotificationListenerSnapshot(connected=$connected, activePackages=$activePackages)"
}

/** Single-writer notification inventory published to readers as one atomic snapshot. */
class NotificationListenerState {
    private val lock = Any()
    private val packagesByNotificationKey = LinkedHashMap<String, String>()
    private val snapshotReference = AtomicReference(NotificationListenerSnapshot(false, emptySet()))

    fun snapshot(): NotificationListenerSnapshot = snapshotReference.get()

    fun connect(activeNotifications: Map<String, String>) = synchronized(lock) {
        packagesByNotificationKey.clear()
        activeNotifications.forEach { (key, packageName) ->
            putNotification(key, packageName)
        }
        publish(connected = true)
    }

    fun onNotificationPosted(notificationKey: String, packageName: String): Boolean = synchronized(lock) {
        if (!snapshotReference.get().connected) return@synchronized false
        putNotification(notificationKey, packageName)
        publish(connected = true)
        true
    }

    fun onNotificationRemoved(notificationKey: String): Boolean = synchronized(lock) {
        if (!snapshotReference.get().connected) return@synchronized false
        packagesByNotificationKey.remove(notificationKey)
        publish(connected = true)
        true
    }

    fun disconnect() = synchronized(lock) {
        packagesByNotificationKey.clear()
        publish(connected = false)
    }

    private fun putNotification(notificationKey: String, packageName: String) {
        val normalizedKey = notificationKey.trim()
        val normalizedPackage = packageName.trim()
        if (normalizedKey.isNotEmpty() && normalizedPackage.isNotEmpty()) {
            packagesByNotificationKey[normalizedKey] = normalizedPackage
        }
    }

    private fun publish(connected: Boolean) {
        snapshotReference.set(
            NotificationListenerSnapshot(
                connected = connected,
                activePackages = if (connected) packagesByNotificationKey.values.toSet() else emptySet()
            )
        )
    }
}
