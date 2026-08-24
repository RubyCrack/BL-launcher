package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationParseDiagnosticGateTest {

    @Test
    fun identicalDiagnosticIsRejectedAt29999MsAndAcceptedAt30000Ms() {
        val gate = NavigationParseDiagnosticGate()
        val metadata = metadata()

        assertTrue(gate.accept(metadata, nowMs = 0L) != null)
        assertNull(gate.accept(metadata, nowMs = 29_999L))
        assertTrue(gate.accept(metadata, nowMs = 30_000L) != null)
    }

    @Test
    fun eachSignatureRetainsItsOwnRateLimitTimestamp() {
        val gate = NavigationParseDiagnosticGate()
        val maps = metadata()
        val waze = metadata(
            provider = NavigationNotificationProvider.WAZE,
            reason = NavigationParseResult.Malformed.Reason.MISSING_INSTRUCTION
        )

        assertTrue(gate.accept(maps, nowMs = 1_000L) != null)
        assertTrue(gate.accept(waze, nowMs = 1_001L) != null)
        assertNull(gate.accept(maps, nowMs = 1_003L))
        assertTrue(gate.accept(maps, nowMs = 31_000L) != null)
    }

    @Test
    fun clockRollbackAfterRejectedObservationClearsEverySignature() {
        val gate = NavigationParseDiagnosticGate()
        val maps = metadata()
        val waze = metadata(provider = NavigationNotificationProvider.WAZE)

        assertTrue(gate.accept(maps, nowMs = 1_000L) != null)
        assertNull(gate.accept(maps, nowMs = 2_000L))
        assertTrue(gate.accept(waze, nowMs = 1_500L) != null)
        assertTrue(gate.accept(maps, nowMs = 1_501L) != null)
        assertNull(gate.accept(maps, nowMs = 1_502L))
    }

    @Test
    fun leastRecentlyUsedSignatureIsEvictedAtThirtyTwoEntries() {
        val gate = NavigationParseDiagnosticGate()
        val signatures = (0..32).map(::metadataWithTitleLength)

        signatures.take(32).forEach { signature ->
            assertTrue(gate.accept(signature, nowMs = 0L) != null)
        }
        assertNull(gate.accept(signatures[0], nowMs = 1L))
        assertTrue(gate.accept(signatures[32], nowMs = 2L) != null)

        assertNull(gate.accept(signatures[0], nowMs = 3L))
        assertTrue(gate.accept(signatures[1], nowMs = 3L) != null)
    }

    @Test
    fun resetAllowsTheSameDiagnosticImmediately() {
        val gate = NavigationParseDiagnosticGate()
        val metadata = metadata()

        assertTrue(gate.accept(metadata, nowMs = 0L) != null)
        assertNull(gate.accept(metadata, nowMs = 1L))

        gate.reset()

        assertTrue(gate.accept(metadata, nowMs = 1L) != null)
    }

    @Test
    fun acceptedDiagnosticUsesOnlySafeProviderReasonAndFieldShape() {
        val gate = NavigationParseDiagnosticGate()
        val sensitiveTitle = "Calle Secreta 42"
        val sensitiveText = "Gira hacia Destino privado"
        val metadata = NavigationMalformedMetadata(
            provider = NavigationNotificationProvider.MAPS,
            reason = NavigationParseResult.Malformed.Reason.MISSING_DISTANCE,
            fieldShape = NavigationFieldShape.from(
                title = sensitiveTitle,
                text = sensitiveText,
                sub = null,
                big = null
            )
        )

        val diagnostic = requireNotNull(gate.accept(metadata, nowMs = 0L))

        assertEquals(
            "NAV_PARSE_FAILED provider=maps reason=missing_distance " +
                "fields=title=present:16,text=present:26,sub=missing:0,big=missing:0",
            diagnostic
        )
        assertFalse(diagnostic.contains(sensitiveTitle))
        assertFalse(diagnostic.contains(sensitiveText))
    }

    private fun metadata(
        provider: NavigationNotificationProvider = NavigationNotificationProvider.MAPS,
        reason: NavigationParseResult.Malformed.Reason =
            NavigationParseResult.Malformed.Reason.MISSING_DISTANCE
    ): NavigationMalformedMetadata = NavigationMalformedMetadata(
        provider = provider,
        reason = reason,
        fieldShape = NavigationFieldShape(
            titlePresent = true,
            titleLength = 7,
            textPresent = false,
            textLength = 0,
            subPresent = true,
            subLength = 3,
            bigPresent = false,
            bigLength = 0
        )
    )

    private fun metadataWithTitleLength(length: Int): NavigationMalformedMetadata =
        NavigationMalformedMetadata(
            provider = NavigationNotificationProvider.MAPS,
            reason = NavigationParseResult.Malformed.Reason.MISSING_DISTANCE,
            fieldShape = NavigationFieldShape(
                titlePresent = true,
                titleLength = length,
                textPresent = false,
                textLength = 0,
                subPresent = false,
                subLength = 0,
                bigPresent = false,
                bigLength = 0
            )
        )
}
