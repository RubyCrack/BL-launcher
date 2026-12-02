package com.ruben.launcherruby.features.spotify.auth

import com.ruben.launcherruby.features.spotify.data.SpotifyHttpClient
import com.ruben.launcherruby.features.spotify.data.SpotifyHttpResponse
import io.mockk.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class SpotifyUserProfileTest {
    @Test fun parsesIdentityWithoutRequiringOptionalFields() {
        val user = SpotifyTokenGateway.parseProfile("""{"id":"driver","display_name":"Conductor","product":"premium","images":[{"url":"https://i.scdn.co/image/avatar"}]}""")
        assertEquals("driver", user.id)
        assertEquals("Conductor", user.displayName)
        assertEquals("premium", user.product)
        assertEquals("https://i.scdn.co/image/avatar", user.avatarUrl)
        val minimal = SpotifyTokenGateway.parseProfile("""{"id":"driver","display_name":null,"product":null,"images":[]}""")
        assertEquals("driver", minimal.displayName)
        assertNull(minimal.product)
        assertNull(minimal.avatarUrl)
    }
    @Test fun rejectsMalformedIdentity() {
        for (body in listOf("not json", "{}", "{\"id\":12}", "{\"id\":\" \"}")) {
            try { SpotifyTokenGateway.parseProfile(body); fail(body) }
            catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.INVALID_RESPONSE, e.failure) }
        }
    }
    @Test fun profileUsesBearerAndMapsHttpErrors() = runTest {
        val http = mockk<SpotifyHttpClient>()
        val gateway = SpotifyTokenGateway(http)
        val request = slot<Request>()
        coEvery { http.execute(capture(request)) } returns SpotifyHttpResponse(200, """{"id":"driver"}""", null)
        assertEquals("driver", gateway.profile("secret").id)
        assertEquals("https://api.spotify.com/v1/me", request.captured.url.toString())
        assertEquals("Bearer secret", request.captured.header("Authorization"))
        for ((status, expected) in listOf(400 to SpotifyFailure.NETWORK, 401 to SpotifyFailure.RECONNECT_REQUIRED,
            403 to SpotifyFailure.FORBIDDEN, 429 to SpotifyFailure.RATE_LIMITED, 500 to SpotifyFailure.NETWORK)) {
            coEvery { http.execute(any()) } returns SpotifyHttpResponse(status, null, 30)
            try { gateway.profile("secret"); fail("HTTP $status") }
            catch (e: SpotifyRequestException) { assertEquals(expected, e.failure); assertEquals(30L, e.retryAfterSeconds) }
        }
        coEvery { http.execute(any()) } throws SpotifyRequestException(SpotifyFailure.NETWORK)
        try { gateway.profile("secret"); fail("timeout accepted") }
        catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.NETWORK, e.failure) }
        coEvery { http.execute(any()) } throws CancellationException()
        try { gateway.profile("secret"); fail("cancellation swallowed") } catch (_: CancellationException) { }
    }

    @Test fun parsePlaybackTreatsNullDeviceNameAsNull() {
        val probe = SpotifyTokenGateway.parsePlayback("""{"is_playing":true,"device":{"name":null},"context":null}""")
        assertNull(probe.deviceName)
    }
}
