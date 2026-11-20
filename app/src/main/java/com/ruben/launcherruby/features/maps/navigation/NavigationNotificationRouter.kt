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
        providerFor(packageName) != null

    fun parseResult(payload: NavigationNotificationPayload): NavigationParseResult {
        if (!payload.isOngoing) return NavigationParseResult.NotNavigation
        val provider = providerFor(payload.packageName) ?: return NavigationParseResult.NotNavigation
        return NavigationNotificationTextParser.parseResult(
            provider = provider,
            title = payload.title,
            text = payload.text,
            sub = payload.sub,
            big = payload.big
        )
    }

    internal fun providerFor(packageName: String): NavigationNotificationProvider? = when (packageName) {
        MAPS_PACKAGE -> NavigationNotificationProvider.MAPS
        WAZE_PACKAGE -> NavigationNotificationProvider.WAZE
        else -> null
    }

    internal fun coldStartPriority(packageName: String): Int = when (packageName) {
        WAZE_PACKAGE -> 2
        MAPS_PACKAGE -> 1
        else -> 0
    }
}
