package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoResumeLaunchRequestsTest {

    @Test fun markedPackage_isPendingInsideWindow() {
        val requests = AutoResumeLaunchRequests(windowMs = 30_000L)

        requests.mark("com.spotify.music", nowMs = 1_000L)

        assertTrue(requests.isPending("com.spotify.music", nowMs = 2_000L))
    }

    @Test fun pendingRequestExpiresAfterWindow() {
        val requests = AutoResumeLaunchRequests(windowMs = 30_000L)

        requests.mark("com.spotify.music", nowMs = 1_000L)

        assertFalse(requests.isPending("com.spotify.music", nowMs = 31_001L))
    }

    @Test fun consumeClearsPendingRequest() {
        val requests = AutoResumeLaunchRequests(windowMs = 30_000L)
        requests.mark("com.spotify.music", nowMs = 1_000L)

        assertTrue(requests.consume("com.spotify.music", nowMs = 2_000L))
        assertFalse(requests.isPending("com.spotify.music", nowMs = 2_001L))
    }

    @Test fun blankPackageIsIgnored() {
        val requests = AutoResumeLaunchRequests(windowMs = 30_000L)

        requests.mark("", nowMs = 1_000L)

        assertFalse(requests.isPending("", nowMs = 2_000L))
    }

    @Test fun clearCancelsPendingRequest() {
        val requests = AutoResumeLaunchRequests(windowMs = 30_000L)
        requests.mark("com.spotify.music", nowMs = 1_000L)

        requests.clear("com.spotify.music")

        assertFalse(requests.isPending("com.spotify.music", nowMs = 2_000L))
    }
}
