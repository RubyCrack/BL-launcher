package com.ruben.launcherruby.features.maps.navigation

/** Rate-limits privacy-safe malformed navigation diagnostics by their safe signature. */
class NavigationParseDiagnosticGate {
    private var lastAcceptedSignature: String? = null
    private var lastAcceptedAtMs: Long? = null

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
        val previousAcceptedAtMs = lastAcceptedAtMs

        if (
            signature == lastAcceptedSignature &&
            previousAcceptedAtMs != null &&
            nowMs >= previousAcceptedAtMs &&
            nowMs - previousAcceptedAtMs < RATE_LIMIT_MS
        ) {
            return null
        }

        lastAcceptedSignature = signature
        lastAcceptedAtMs = nowMs
        return "NAV_PARSE_FAILED provider=$safeProvider reason=$safeReason fields=$safeFields"
    }

    @Synchronized
    fun reset() {
        lastAcceptedSignature = null
        lastAcceptedAtMs = null
    }

    private fun safeReasonToken(reason: NavigationParseResult.Malformed.Reason): String = when (reason) {
        NavigationParseResult.Malformed.Reason.MISSING_DISTANCE -> "missing_distance"
        NavigationParseResult.Malformed.Reason.MISSING_INSTRUCTION -> "missing_instruction"
    }

    private companion object {
        const val RATE_LIMIT_MS = 30_000L
    }
}
