package com.ruben.launcherruby.features.maps.navigation

data class NavigationNotificationPayload(
    val key: String,
    val packageName: String,
    val isOngoing: Boolean,
    val title: String?,
    val text: String?,
    val sub: String?,
    val big: String?
)

/** Routes only notification providers with a dedicated parser. */
object NavigationNotificationRouter {
    const val MAPS_PACKAGE = "com.google.android.apps.maps"
    const val WAZE_PACKAGE = "com.waze"

    fun parse(payload: NavigationNotificationPayload): NavigationState.State? {
        if (!payload.isOngoing) return null
        return when (payload.packageName) {
            MAPS_PACKAGE -> NavigationNotificationParser.parse(
                payload.title,
                payload.text,
                payload.sub,
                payload.big
            )
            WAZE_PACKAGE -> WazeNavigationNotificationParser.parse(
                payload.title,
                payload.text,
                payload.sub,
                payload.big
            )
            else -> null
        }
    }
}

sealed class NavigationNotificationUpdate {
    data class Publish(val state: NavigationState.State) : NavigationNotificationUpdate()
    object Clear : NavigationNotificationUpdate()
    object Ignore : NavigationNotificationUpdate()
}

class NavigationNotificationCoordinator(
    private val ownership: NavigationNotificationOwnership = NavigationNotificationOwnership()
) {
    fun onNotificationUpdated(
        payload: NavigationNotificationPayload
    ): NavigationNotificationUpdate {
        val state = NavigationNotificationRouter.parse(payload)
        if (state != null) {
            ownership.claim(payload.key)
            return NavigationNotificationUpdate.Publish(state)
        }
        return clearIfOwned(payload.key)
    }

    fun onNotificationRemoved(notificationKey: String): NavigationNotificationUpdate =
        clearIfOwned(notificationKey)

    fun clear() {
        ownership.clear()
    }

    private fun clearIfOwned(notificationKey: String): NavigationNotificationUpdate =
        if (ownership.releaseIfOwned(notificationKey)) {
            NavigationNotificationUpdate.Clear
        } else {
            NavigationNotificationUpdate.Ignore
        }
}

class NavigationNotificationOwnership {
    private var ownerKey: String? = null

    fun claim(notificationKey: String) {
        ownerKey = notificationKey
    }

    fun releaseIfOwned(notificationKey: String): Boolean {
        if (notificationKey != ownerKey) return false
        ownerKey = null
        return true
    }

    fun clear() {
        ownerKey = null
    }
}
