package com.ruben.launcherruby.features.maps.navigation

sealed class NavigationNotificationUpdate {
    data class Publish(val state: NavigationState.State) : NavigationNotificationUpdate()
    object Clear : NavigationNotificationUpdate()
    object Ignore : NavigationNotificationUpdate()
}

enum class NavigationNotificationProvider(val safeLabel: String) {
    MAPS("maps"),
    WAZE("waze")
}

data class NavigationMalformedMetadata(
    val provider: NavigationNotificationProvider,
    val reason: NavigationParseResult.Malformed.Reason,
    val fieldShape: NavigationFieldShape
)

data class NavigationCoordinatorDecision(
    val update: NavigationNotificationUpdate,
    val expiresAtMs: Long? = null,
    val cancelExpiry: Boolean = false,
    val malformedMetadata: NavigationMalformedMetadata? = null
)

class NavigationNotificationCoordinator {
    private data class Candidate(
        val key: String,
        val state: NavigationState.State,
        val updateOrder: Long
    )

    private val candidatesByKey = mutableMapOf<String, Candidate>()
    private var nextUpdateOrder = 0L
    private var ownerKey: String? = null
    private var graceDeadlineMs: Long? = null

    @Synchronized
    fun onNotificationsInitialized(
        payloads: List<NavigationNotificationPayload>,
        nowMs: Long
    ): NavigationCoordinatorDecision {
        clear()

        payloads.mapNotNull { payload ->
            val result = NavigationNotificationRouter.parseResult(payload)
            (result as? NavigationParseResult.Success)?.let { payload to it.state }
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

        return publishMostRecentCandidateOrClear(cancelExpiry = true)
    }

    @Synchronized
    fun onNotificationUpdated(
        payload: NavigationNotificationPayload,
        nowMs: Long
    ): NavigationCoordinatorDecision = when (
        val result = NavigationNotificationRouter.parseResult(payload)
    ) {
        is NavigationParseResult.Success -> publishSuccess(payload.key, result.state)
        NavigationParseResult.NotNavigation -> removeNotNavigation(payload.key)
        is NavigationParseResult.Malformed -> handleMalformed(payload, result, nowMs)
    }

    @Synchronized
    fun onNotificationRemoved(notificationKey: String): NavigationCoordinatorDecision {
        candidatesByKey.remove(notificationKey)
        if (notificationKey != ownerKey) return ignore()

        clearOwner()
        return publishMostRecentCandidateOrClear(cancelExpiry = true)
    }

    @Synchronized
    fun onGraceExpired(nowMs: Long): NavigationCoordinatorDecision {
        val deadline = graceDeadlineMs ?: return ignore()
        if (nowMs < deadline) {
            return NavigationCoordinatorDecision(
                update = NavigationNotificationUpdate.Ignore,
                expiresAtMs = deadline
            )
        }

        clearOwner()
        return NavigationCoordinatorDecision(
            update = NavigationNotificationUpdate.Clear,
            cancelExpiry = true
        )
    }

    @Synchronized
    fun clear() {
        candidatesByKey.clear()
        nextUpdateOrder = 0L
        clearOwner()
    }

    private fun publishSuccess(
        notificationKey: String,
        state: NavigationState.State
    ): NavigationCoordinatorDecision {
        val candidate = Candidate(
            key = notificationKey,
            state = state,
            updateOrder = ++nextUpdateOrder
        )
        candidatesByKey[notificationKey] = candidate
        claim(candidate)
        return NavigationCoordinatorDecision(
            update = NavigationNotificationUpdate.Publish(state),
            cancelExpiry = true
        )
    }

    private fun removeNotNavigation(notificationKey: String): NavigationCoordinatorDecision {
        candidatesByKey.remove(notificationKey)
        if (notificationKey != ownerKey) return ignore()

        clearOwner()
        return publishMostRecentCandidateOrClear(cancelExpiry = true)
    }

    private fun handleMalformed(
        payload: NavigationNotificationPayload,
        malformed: NavigationParseResult.Malformed,
        nowMs: Long
    ): NavigationCoordinatorDecision {
        val metadata = NavigationMalformedMetadata(
            provider = providerFor(payload.packageName),
            reason = malformed.reason,
            fieldShape = malformed.fieldShape
        )
        candidatesByKey.remove(payload.key)
        if (payload.key != ownerKey) return ignore(metadata)

        val fallback = candidatesByKey.values.maxByOrNull(Candidate::updateOrder)
        if (fallback != null) {
            claim(fallback)
            return NavigationCoordinatorDecision(
                update = NavigationNotificationUpdate.Publish(fallback.state),
                cancelExpiry = true,
                malformedMetadata = metadata
            )
        }

        val deadline = graceDeadlineMs ?: (nowMs + MALFORMED_GRACE_MS).also {
            graceDeadlineMs = it
        }
        if (nowMs >= deadline) {
            clearOwner()
            return NavigationCoordinatorDecision(
                update = NavigationNotificationUpdate.Clear,
                cancelExpiry = true,
                malformedMetadata = metadata
            )
        }
        return NavigationCoordinatorDecision(
            update = NavigationNotificationUpdate.Ignore,
            expiresAtMs = deadline,
            malformedMetadata = metadata
        )
    }

    private fun publishMostRecentCandidateOrClear(
        cancelExpiry: Boolean
    ): NavigationCoordinatorDecision {
        val selected = candidatesByKey.values.maxByOrNull(Candidate::updateOrder)
            ?: return NavigationCoordinatorDecision(
                update = NavigationNotificationUpdate.Clear,
                cancelExpiry = cancelExpiry
            )
        claim(selected)
        return NavigationCoordinatorDecision(
            update = NavigationNotificationUpdate.Publish(selected.state),
            cancelExpiry = cancelExpiry
        )
    }

    private fun claim(candidate: Candidate) {
        ownerKey = candidate.key
        graceDeadlineMs = null
    }

    private fun clearOwner() {
        ownerKey = null
        graceDeadlineMs = null
    }

    private fun ignore(
        malformedMetadata: NavigationMalformedMetadata? = null
    ): NavigationCoordinatorDecision = NavigationCoordinatorDecision(
        update = NavigationNotificationUpdate.Ignore,
        malformedMetadata = malformedMetadata
    )

    private fun providerFor(packageName: String): NavigationNotificationProvider =
        when (packageName) {
            NavigationNotificationRouter.MAPS_PACKAGE -> NavigationNotificationProvider.MAPS
            NavigationNotificationRouter.WAZE_PACKAGE -> NavigationNotificationProvider.WAZE
            else -> error("Malformed result from unsupported navigation provider")
        }

    private companion object {
        const val MALFORMED_GRACE_MS = 15_000L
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
