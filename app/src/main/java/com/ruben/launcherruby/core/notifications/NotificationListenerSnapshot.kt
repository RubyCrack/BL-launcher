package com.ruben.launcherruby.core.notifications

import java.util.Collections
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.concurrent.atomic.AtomicReference

class NotificationListenerSnapshot(
    val connected: Boolean,
    activePackages: Set<String>,
    val inventoryReady: Boolean = connected
) {
    val activePackages: Set<String> =
        Collections.unmodifiableSet(LinkedHashSet(activePackages))

    override fun equals(other: Any?): Boolean =
        other is NotificationListenerSnapshot &&
            connected == other.connected && inventoryReady == other.inventoryReady &&
            activePackages == other.activePackages

    override fun hashCode(): Int = 31 * (31 * connected.hashCode() + inventoryReady.hashCode()) + activePackages.hashCode()

    override fun toString(): String =
        "NotificationListenerSnapshot(connected=$connected, inventoryReady=$inventoryReady, activePackages=$activePackages)"
}

internal class NotificationListenerLease

/** Single-writer notification inventory published to readers as one atomic snapshot. */
internal class NotificationListenerState {
    private val lock = Any()
    private val packagesByNotificationKey = LinkedHashMap<String, String>()
    private val snapshotReference = AtomicReference(NotificationListenerSnapshot(false, emptySet()))
    private var currentLease: NotificationListenerLease? = null

    fun snapshot(): NotificationListenerSnapshot = snapshotReference.get()

    fun connect(activeNotifications: Map<String, String>? = null): NotificationListenerLease = synchronized(lock) {
        val lease = NotificationListenerLease()
        currentLease = lease
        replace(lease, activeNotifications)
        lease
    }

    fun replace(lease: NotificationListenerLease, packages: Map<String, String>?) = synchronized(lock) {
        if (currentLease !== lease) return@synchronized
        packagesByNotificationKey.clear()
        packages?.forEach { (key, packageName) -> putNotification(key, packageName) }
        publish(connected = true, inventoryReady = packages != null)
    }

    fun isCurrent(lease: NotificationListenerLease): Boolean = synchronized(lock) {
        ownsLease(lease)
    }

    fun onNotificationPosted(
        lease: NotificationListenerLease,
        notificationKey: String,
        packageName: String
    ): Boolean = synchronized(lock) {
        if (!ownsLease(lease)) return@synchronized false
        if (putNotification(notificationKey, packageName)) publish(connected = true)
        true
    }

    fun onNotificationRemoved(
        lease: NotificationListenerLease,
        notificationKey: String
    ): Boolean = synchronized(lock) {
        if (!ownsLease(lease)) return@synchronized false
        if (packagesByNotificationKey.remove(notificationKey.trim()) != null) publish(connected = true)
        true
    }

    fun disconnect(lease: NotificationListenerLease): Boolean = synchronized(lock) {
        if (!ownsLease(lease)) return@synchronized false
        currentLease = null
        packagesByNotificationKey.clear()
        publish(connected = false)
        true
    }

    private fun ownsLease(lease: NotificationListenerLease): Boolean =
        currentLease === lease && snapshotReference.get().connected

    private fun putNotification(notificationKey: String, packageName: String): Boolean {
        val normalizedKey = notificationKey.trim()
        val normalizedPackage = packageName.trim()
        if (normalizedKey.isNotEmpty() && normalizedPackage.isNotEmpty()) {
            return packagesByNotificationKey.put(normalizedKey, normalizedPackage) != normalizedPackage
        }
        return false
    }

    private fun publish(connected: Boolean, inventoryReady: Boolean = connected && snapshot().inventoryReady) {
        snapshotReference.set(
            NotificationListenerSnapshot(
                connected = connected,
                inventoryReady = inventoryReady,
                activePackages = if (connected) packagesByNotificationKey.values.toSet() else emptySet()
            )
        )
    }
}
