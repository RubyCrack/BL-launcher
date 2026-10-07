package com.ruben.launcherruby.features.spotify.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpotifyTokenGatewayTest {
    @Test fun refreshWithoutNewTokenPreservesOldAndScopes() {
        val old = SpotifyCredentials("old-access", "old-refresh", SpotifyConfig.READ_SCOPES.split(' ').toSet(), 1)
        val result = SpotifyTokenGateway.parseCredentials("""{"access_token":"new-access","token_type":"Bearer","expires_in":3600}""", 100, old)
        assertEquals("old-refresh", result.refreshToken)
        assertEquals(3_600_100L, result.expiresAtEpochMs)
        assertEquals(old.grantedScopes, result.grantedScopes)
    }
    @Test fun malformedAndUnderScopedTokensAreRejected() {
        for (json in listOf("{", "{}", """{"access_token":"x","refresh_token":"r","expires_in":0}""",
            """{"access_token":"x","refresh_token":"r","token_type":"Bearer","expires_in":3600,"scope":"user-read-playback-state"}""")) {
            try { SpotifyTokenGateway.parseCredentials(json, 0, null); fail("invalid token accepted") }
            catch (failure: SpotifyRequestException) { assertEquals(SpotifyFailure.INVALID_RESPONSE, failure.failure) }
        }
    }
    @Test fun playbackWithAbsentMetadataIsSupported() {
        val result = SpotifyTokenGateway.parsePlayback("""{"is_playing":true,"device":null,"context":null}""")
        assertTrue(result.available)
        assertNull(result.deviceName)
        assertNull(result.contextType)
    }
    @Test fun nullStructuredAndControlCharacterTokensAreRejected() {
        for (access in listOf("null", "{}", "\"bad\\u0000token\"", "\"bad\\u00e9token\"")) {
            val json = """{"access_token":$access,"refresh_token":"refresh","token_type":"Bearer","expires_in":3600,"scope":"${SpotifyConfig.SCOPES}"}"""
            try { SpotifyTokenGateway.parseCredentials(json, 0, null); fail("non-string or unsafe token accepted") }
            catch (failure: SpotifyRequestException) { assertEquals(SpotifyFailure.INVALID_RESPONSE, failure.failure) }
        }
    }
}
