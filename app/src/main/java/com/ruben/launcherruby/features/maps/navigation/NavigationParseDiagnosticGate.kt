package com.ruben.launcherruby.features.maps.navigation

import java.util.LinkedHashMap

/** Rate-limits privacy-safe malformed navigation diagnostics by their safe signature. */
class NavigationParseDiagnosticGate {
    private val acceptedAtBySignature = LinkedHashMap<String, Long>(16, 0.75f, true)
    private var lastObservedNowMs: Long? = null

    fun accept(metadata: NavigationMalformedMetadata, nowMs: Long): String? = accept(
        provider = metadata.provider,
        reason = metadata.reason,
        fieldShape = metadata.fieldShape,
        nowMs = nowMs
    )

    @Synchronized
    fun accept(
        provider: NavigationNotificationProvider,
        reason: NavigationParseResult.Malformed.Reason,
        fieldShape: NavigationFieldShape,
        nowMs: Long
    ): String? {
        val safeProvider = provider.safeLabel
        val safeReason = safeReasonToken(reason)
        val safeFields = fieldShape.safeSummary()
        val signature = "$safeProvider|$safeReason|$safeFields"

        if (lastObservedNowMs?.let { nowMs < it } == true) {
            acceptedAtBySignature.clear()
        }
        lastObservedNowMs = nowMs
        pruneExpired(nowMs)

        val previousAcceptedAtMs = acceptedAtBySignature[signature]
        if (previousAcceptedAtMs != null && nowMs - previousAcceptedAtMs < RATE_LIMIT_MS) {
            return null
        }

        acceptedAtBySignature[signature] = nowMs
        evictLeastRecentlyUsedEntries()
        return "NAV_PARSE_FAILED provider=$safeProvider reason=$safeReason fields=$safeFields"
    }

    @Synchronized
    fun reset() {
        acceptedAtBySignature.clear()
        lastObservedNowMs = null
    }

    private fun pruneExpired(nowMs: Long) {
        val iterator = acceptedAtBySignature.entries.iterator()
        while (iterator.hasNext()) {
            if (nowMs - iterator.next().value >= RATE_LIMIT_MS) iterator.remove()
        }
    }

    private fun evictLeastRecentlyUsedEntries() {
        while (acceptedAtBySignature.size > MAX_SIGNATURES) {
            val iterator = acceptedAtBySignature.entries.iterator()
            iterator.next()
            iterator.remove()
        }
    }

    private fun safeReasonToken(reason: NavigationParseResult.Malformed.Reason): String = when (reason) {
        NavigationParseResult.Malformed.Reason.MISSING_DISTANCE -> "missing_distance"
        NavigationParseResult.Malformed.Reason.MISSING_INSTRUCTION -> "missing_instruction"
    }

    private companion object {
        const val RATE_LIMIT_MS = 30_000L
        const val MAX_SIGNATURES = 32
    }
}
