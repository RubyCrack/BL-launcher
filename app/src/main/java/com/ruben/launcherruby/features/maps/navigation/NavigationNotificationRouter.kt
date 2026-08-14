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
