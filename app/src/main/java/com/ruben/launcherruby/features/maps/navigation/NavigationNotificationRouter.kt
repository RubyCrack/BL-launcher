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

    fun parse(payload: NavigationNotificationPayload): NavigationState.State? =
        (parseResult(payload) as? NavigationParseResult.Success)?.state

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

sealed class NavigationNotificationUpdate {
    data class Publish(val state: NavigationState.State) : NavigationNotificationUpdate()
    object Clear : NavigationNotificationUpdate()
    object Ignore : NavigationNotificationUpdate()
}

class NavigationNotificationCoordinator(
    private val ownership: NavigationNotificationOwnership = NavigationNotificationOwnership()
) {
    private data class Candidate(
        val key: String,
        val state: NavigationState.State,
        val updateOrder: Long
    )

    private val candidatesByKey = mutableMapOf<String, Candidate>()
    private var nextUpdateOrder = 0L

    @Synchronized
    fun onNotificationsInitialized(
        payloads: List<NavigationNotificationPayload>
    ): NavigationNotificationUpdate {
        candidatesByKey.clear()
        ownership.clear()
        nextUpdateOrder = 0L

        payloads.mapNotNull { payload ->
            NavigationNotificationRouter.parse(payload)?.let { state -> payload to state }
        }.sortedWith(
            compareBy<Pair<NavigationNotificationPayload, NavigationState.State>>(
                { NavigationNotificationRouter.coldStartPriority(it.first.packageName) },
                { it.first.postedAtMillis },
                { it.first.key }
            )
        ).forEach { (payload, state) ->
            candidatesByKey[payload.key] = Candidate(
                key = payload.key,
                state = state,
                updateOrder = ++nextUpdateOrder
            )
        }

        return publishMostRecentCandidateOrClear()
    }

    @Synchronized
    fun onNotificationUpdated(
        payload: NavigationNotificationPayload
    ): NavigationNotificationUpdate {
        val state = NavigationNotificationRouter.parse(payload)
        if (state != null) {
            candidatesByKey[payload.key] = Candidate(
                key = payload.key,
                state = state,
                updateOrder = ++nextUpdateOrder
            )
            ownership.claim(payload.key)
            return NavigationNotificationUpdate.Publish(state)
        }
        return removeCandidate(payload.key)
    }

    @Synchronized
    fun onNotificationRemoved(notificationKey: String): NavigationNotificationUpdate =
        removeCandidate(notificationKey)

    @Synchronized
    fun clear() {
        candidatesByKey.clear()
        ownership.clear()
        nextUpdateOrder = 0L
    }

    private fun removeCandidate(notificationKey: String): NavigationNotificationUpdate {
        if (candidatesByKey.remove(notificationKey) == null) {
            return NavigationNotificationUpdate.Ignore
        }
        if (!ownership.releaseIfOwned(notificationKey)) {
            return NavigationNotificationUpdate.Ignore
        }
        return publishMostRecentCandidateOrClear()
    }

    private fun publishMostRecentCandidateOrClear(): NavigationNotificationUpdate {
        val selected = candidatesByKey.values.maxByOrNull(Candidate::updateOrder)
            ?: return NavigationNotificationUpdate.Clear
        ownership.claim(selected.key)
        return NavigationNotificationUpdate.Publish(selected.state)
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
