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
    private val candidatesByKey = linkedMapOf<String, NavigationState.State>()
    private var ownerKey: String? = null
    private var graceDeadlineMs: Long? = null

    @Synchronized
    fun onNotificationsInitialized(
        payloads: List<NavigationNotificationPayload>
    ): NavigationCoordinatorDecision {
        clear()
        return onNotificationsResynced(payloads)
    }

    @Synchronized
    internal fun onNotificationsResynced(
        payloads: List<NavigationNotificationPayload>
    ): NavigationCoordinatorDecision {
        val snapshot = payloads.mapNotNull { payload ->
            val result = NavigationNotificationRouter.parseResult(payload)
            (result as? NavigationParseResult.Success)?.let { payload to it.state }
        }.sortedWith(
            compareBy<Pair<NavigationNotificationPayload, NavigationState.State>>(
                { NavigationNotificationRouter.coldStartPriority(it.first.packageName) },
                { it.first.postedAtMillis },
                { it.first.key }
            )
        ).associateTo(linkedMapOf()) { (payload, state) -> payload.key to state }

        // Keep live ordering ahead of candidates only discovered in the snapshot.
        for (key in candidatesByKey.keys) {
            snapshot.remove(key)?.let { snapshot[key] = it }
        }
        val activeGraceOwner = ownerKey?.takeIf { graceDeadlineMs != null }
        if (
            snapshot.isEmpty() &&
            activeGraceOwner != null &&
            payloads.any {
                it.key == activeGraceOwner &&
                    NavigationNotificationRouter.parseResult(it) is NavigationParseResult.Malformed
            }
        ) {
            candidatesByKey.clear()
            return ignore()
        }
        candidatesByKey.clear()
        candidatesByKey.putAll(snapshot)

        return publishMostRecentCandidateOrClear()
    }

    @Synchronized
    fun onNotificationUpdated(
        payload: NavigationNotificationPayload,
        nowMs: Long
    ): NavigationCoordinatorDecision = when (
        val result = NavigationNotificationRouter.parseResult(payload)
    ) {
        is NavigationParseResult.Success -> publishSuccess(payload.key, result.state)
        NavigationParseResult.NotNavigation -> onNotificationRemoved(payload.key)
        is NavigationParseResult.Malformed -> handleMalformed(payload, result, nowMs)
    }

    @Synchronized
    fun onNotificationRemoved(notificationKey: String): NavigationCoordinatorDecision {
        candidatesByKey.remove(notificationKey)
        if (notificationKey != ownerKey) return ignore()

        clearOwner()
        return publishMostRecentCandidateOrClear()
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
        clearOwner()
    }

    private fun publishSuccess(
        notificationKey: String,
        state: NavigationState.State
    ): NavigationCoordinatorDecision {
        remember(notificationKey, state)
        claim(notificationKey)
        return NavigationCoordinatorDecision(
            update = NavigationNotificationUpdate.Publish(state),
            cancelExpiry = true
        )
    }

    private fun remember(notificationKey: String, state: NavigationState.State) {
        // Reinserting an existing key makes its valid update the newest fallback.
        candidatesByKey.remove(notificationKey)
        candidatesByKey[notificationKey] = state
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

        val fallback = candidatesByKey.entries.lastOrNull()
        if (fallback != null) {
            claim(fallback.key)
            return NavigationCoordinatorDecision(
                update = NavigationNotificationUpdate.Publish(fallback.value),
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

    private fun publishMostRecentCandidateOrClear(): NavigationCoordinatorDecision {
        val selected = candidatesByKey.entries.lastOrNull() ?: run {
            clearOwner()
            return NavigationCoordinatorDecision(
                update = NavigationNotificationUpdate.Clear,
                cancelExpiry = true
            )
        }
        claim(selected.key)
        return NavigationCoordinatorDecision(
            update = NavigationNotificationUpdate.Publish(selected.value),
            cancelExpiry = true
        )
    }

    private fun claim(notificationKey: String) {
        ownerKey = notificationKey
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
        NavigationNotificationRouter.providerFor(packageName)
            ?: error("Malformed result from unsupported navigation provider")

    private companion object {
        const val MALFORMED_GRACE_MS = 15_000L
    }
}
