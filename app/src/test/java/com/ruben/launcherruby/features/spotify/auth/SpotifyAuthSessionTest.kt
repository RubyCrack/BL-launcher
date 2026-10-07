package com.ruben.launcherruby.features.spotify.auth

import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.*
import org.junit.Test

class SpotifyAuthSessionTest {
    private var now = 100L
    private fun session() = SpotifyAuthSession(nowElapsedMs = { now })
    private fun state(request: SpotifyAuthorizationRequest): String = URI(request.authorizationUrl).rawQuery
        .split('&').first { it.startsWith("state=") }.substringAfter('=')
    private fun callback(request: SpotifyAuthorizationRequest, suffix: String = "&code=test-code") =
        "/callback?state=${state(request)}$suffix"

    @Test fun rfc7636ChallengeAndPlaybackScopes() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            SpotifyAuthSession.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val request = session().prepare("RUBEN", 4)
        val query = URLDecoder.decode(URI(request.authorizationUrl).rawQuery, "UTF-8")
        assertTrue(query.contains("redirect_uri=http://127.0.0.1:8888/callback"))
        assertTrue(query.contains("scope=user-read-currently-playing user-read-playback-state playlist-read-private"))
        assertTrue(query.contains("user-modify-playback-state"))
        assertFalse(request.toString().contains(state(request)))
    }

    @Test fun callbackIsConsumedOnceAndRetainsOriginatingProfile() {
        val session = session()
        val request = session.prepare("PAPA", 9)
        val result = session.consume("127.0.0.1:8888", callback(request)) as SpotifyCallbackResult.Accepted
        assertEquals("PAPA", result.profileId)
        assertEquals(9L, result.generation)
        assertEquals("test-code", result.code)
        assertFalse(result.toString().contains("test-code"))
        assertEquals(SpotifyCallbackResult.Invalid, session.consume("127.0.0.1:8888", callback(request)))
    }

    @Test fun invalidRequestsDoNotConsumeValidTransaction() {
        val session = session()
        val request = session.prepare("RUBEN", 1)
        val invalid = listOf(
            "/callback?code=x", "/callback?state=wrong&code=x",
            callback(request, "&code=x&code=y"), callback(request, "&code=x&error=denied"),
            callback(request) + "&state=${state(request)}", callback(request) + "#fragment",
            "/callback?state=%FF&code=x", "/callback?state=%GG&code=x", "/other?state=${state(request)}&code=x",
            callback(request, "&code="), callback(request, "&code=x&%73tate=other")
        )
        for (target in invalid) assertEquals(target, SpotifyCallbackResult.Invalid, session.consume("127.0.0.1:8888", target))
        assertEquals(SpotifyCallbackResult.Invalid, session.consume("evil.example:8888", callback(request)))
        assertTrue(session.consume("127.0.0.1:8888", callback(request)) is SpotifyCallbackResult.Accepted)
    }

    @Test fun oauthResponseExtensionsDoNotInvalidateTheAuthorization() {
        for (extension in listOf("&scope=playlist-read-private", "&iss=https%3A%2F%2Faccounts.spotify.com",
            "&optional=", "&description=m%C3%BAsica")) {
            val session = session()
            val request = session.prepare("PAPA", 9)
            val result = session.consume("127.0.0.1:8888", callback(request) + extension)
            assertTrue(extension, result is SpotifyCallbackResult.Accepted)
            assertEquals("test-code", (result as SpotifyCallbackResult.Accepted).code)
            assertEquals(SpotifyCallbackResult.Invalid, session.consume("127.0.0.1:8888", callback(request)))
        }
    }

    @Test fun denialExtensionsAreAllowedButDuplicateAndAmbiguousResponsesAreRejected() {
        val session = session()
        val request = session.prepare("RUBEN", 2)
        for (suffix in listOf("&code=x&code=y&scope=read", "&code=x&error=denied&scope=read",
            "&error=denied&error=other", "&code=x&extra=a&extra=b")) {
            assertEquals(SpotifyCallbackResult.Invalid, session.consume("127.0.0.1:8888", callback(request, suffix)))
        }
        assertEquals(SpotifyCallbackResult.Denied, session.consume("127.0.0.1:8888",
            callback(request, "&error=access_denied&error_description=No%20autorizado")))
    }

    @Test fun authorizationCodesAreBoundedByTheRequestInsteadOfAnAssumedTwoKilobyteSize() {
        val session = session()
        val request = session.prepare("PAPA", 3)
        val code = "a".repeat(3000)
        val result = session.consume("127.0.0.1:8888", callback(request, "&code=$code"))
        assertTrue(result is SpotifyCallbackResult.Accepted)
        assertEquals(code, (result as SpotifyCallbackResult.Accepted).code)
    }

    @Test fun expirationCancellationAndDenial() {
        val session = session()
        var request = session.prepare("RUBEN", 1)
        now += 300_000
        assertEquals(SpotifyCallbackResult.Expired, session.consume("127.0.0.1:8888", callback(request)))
        request = session.prepare("PAPA", 2)
        assertEquals(SpotifyCallbackResult.Denied, session.consume("127.0.0.1:8888", callback(request, "&error=access_denied")))
        request = session.prepare("PAPA", 3)
        session.cancel()
        assertEquals(SpotifyCallbackResult.Invalid, session.consume("127.0.0.1:8888", callback(request)))
    }

    @Test fun freshTransactionsAndUnknownProfile() {
        val session = session()
        assertNotEquals(state(session.prepare("PAPA", 1)), state(session.prepare("PAPA", 2)))
        assertThrows(IllegalArgumentException::class.java) { session.prepare("unknown", 1) }
    }
}
