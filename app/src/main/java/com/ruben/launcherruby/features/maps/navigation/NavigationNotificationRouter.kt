package com.ruben.launcherruby.features.maps.navigation

data class NavigationNotificationPayload(
    val key: String,
    val packageName: String,
    val isOngoing: Boolean,
    val title: String?,
    val text: String?,
    val sub: String?,
    val big: String?,
    val postedAtMillis: Long = 0L
)

/** Routes only notification providers with a dedicated parser. */
object NavigationNotificationRouter {
    const val MAPS_PACKAGE = "com.google.android.apps.maps"
    const val WAZE_PACKAGE = "com.waze"

    internal fun isSupportedPackage(packageName: String): Boolean =
        packageName == MAPS_PACKAGE || packageName == WAZE_PACKAGE

    fun parseResult(payload: NavigationNotificationPayload): NavigationParseResult {
        if (!payload.isOngoing) return NavigationParseResult.NotNavigation
        return when (payload.packageName) {
            MAPS_PACKAGE -> NavigationNotificationParser.parseResult(
                payload.title,
                payload.text,
                payload.sub,
                payload.big
            )
            WAZE_PACKAGE -> WazeNavigationNotificationParser.parseResult(
                payload.title,
                payload.text,
                payload.sub,
                payload.big
            )
            else -> NavigationParseResult.NotNavigation
        }
    }

    internal fun coldStartPriority(packageName: String): Int = when (packageName) {
        WAZE_PACKAGE -> 2
        MAPS_PACKAGE -> 1
        else -> 0
    }
}
