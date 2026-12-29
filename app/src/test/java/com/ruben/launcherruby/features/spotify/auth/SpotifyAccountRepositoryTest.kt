package com.ruben.launcherruby.features.spotify.auth

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SpotifyAccountRepositoryTest {
    private class Store : SpotifyCredentialStore {
        val values = mutableMapOf<String, SpotifyCredentials>()
        var readFailure: SpotifyRequestException? = null
        var onWrite: (() -> Unit)? = null
        var afterWrite: (suspend () -> Unit)? = null
        var clears = 0
        override suspend fun read(profileId: String): SpotifyCredentials? {
            readFailure?.let { throw it }
            return values[profileId]
        }
        override suspend fun write(profileId: String, credentials: SpotifyCredentials) { values[profileId] = credentials; onWrite?.invoke(); afterWrite?.invoke() }
        override suspend fun clear(profileId: String) { clears++; values.remove(profileId); readFailure = null }
    }
    private fun credentials(access: String = "old", expires: Long = 0) = SpotifyCredentials(access, "refresh", SpotifyConfig.SCOPES.split(' ').toSet(), expires)
    private class Gateway : SpotifyAccountGateway {
        var exchanges = 0; var refreshes = 0; var probes = 0
        var gate: CompletableDeferred<Unit>? = null
        var error: SpotifyRequestException? = null
        override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials {
            exchanges++; gate?.await(); return SpotifyCredentials("new", "refresh", SpotifyConfig.SCOPES.split(' ').toSet(), 1_000_000)
        }
        override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials { refreshes++; gate?.await(); return SpotifyCredentials("renewed", previous.refreshToken, previous.grantedScopes, 1_000_000) }
        override suspend fun profile(accessToken: String): SpotifyUserProfile = SpotifyUserProfile("test-user", "Conductor", null, null)
        override suspend fun probe(accessToken: String): SpotifyPlaybackProbe { probes++; error?.let { throw it }; return SpotifyPlaybackProbe("phone", "playlist", true, true) }
    }
    @Test fun readingLocalStateMakesNoRequest() = runTest {
        val store = Store(); val gateway = Gateway()
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 })
        assertEquals(SpotifyConnectionState.Disconnected, repo.localState("PAPA"))
        store.values["PAPA"] = credentials()
        assertEquals(SpotifyConnectionState.Connected(), repo.localState("PAPA"))
        assertEquals(0, gateway.probes + gateway.refreshes + gateway.exchanges)
    }
    @Test fun disconnectAndProfileInvalidationRejectLateExchange() = runTest {
        for (disconnect in listOf(true, false)) {
            val store = Store(); val gateway = Gateway().apply { gate = CompletableDeferred() }
            store.values["PAPA"] = credentials()
            val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 })
            val generation = repo.invalidatePending("PAPA")
            val job = async { repo.accept(SpotifyCallbackResult.Accepted("fake", "verifier", "PAPA", generation)) }
            yield()
            if (disconnect) repo.disconnect("PAPA") else repo.invalidatePending("PAPA")
            gateway.gate!!.complete(Unit)
            try { job.await(); fail("late exchange committed") } catch (_: CancellationException) { }
            assertNull(store.values["RUBEN"])
            if (disconnect) assertNull(store.values["PAPA"]) else assertEquals("old", store.values["PAPA"]?.accessToken)
        }
    }
    @Test fun simultaneousRequestsRenewOnlyOnce() = runTest {
        val store = Store().apply { values["PAPA"] = credentials() }
        val gateway = Gateway().apply { gate = CompletableDeferred() }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 })
        val first = async { repo.probe("PAPA") }; val second = async { repo.probe("PAPA") }
        yield(); gateway.gate!!.complete(Unit)
        assertEquals("phone", first.await().deviceName); second.await()
        assertEquals(1, gateway.refreshes)
    }
    @Test fun repeatedUnauthorizedClearsOnlyAffectedProfileAndRetriesOnce() = runTest {
        val store = Store().apply { values["PAPA"] = credentials(expires = 1_000_000); values["RUBEN"] = credentials() }
        val gateway = Gateway().apply { error = SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED) }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 })
        try { repo.probe("PAPA"); fail("401 accepted") } catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.RECONNECT_REQUIRED, e.failure) }
        assertEquals(2, gateway.probes); assertEquals(1, gateway.refreshes)
        assertNull(store.values["PAPA"]); assertNotNull(store.values["RUBEN"])
    }
    @Test fun cooldownDoesNotScheduleRetryAndForbiddenDoesNotRefresh() = runTest {
        val store = Store().apply { values["PAPA"] = credentials(expires = 1_000_000) }
        val gateway = Gateway().apply { error = SpotifyRequestException(SpotifyFailure.RATE_LIMITED, 60) }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 }, nowElapsedMs = { 0 })
        repeat(2) { try { repo.probe("PAPA"); fail() } catch (_: SpotifyRequestException) {} }
        assertEquals(1, gateway.probes); assertEquals(0, gateway.refreshes)
        val other = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 })
        gateway.error = SpotifyRequestException(SpotifyFailure.FORBIDDEN)
        try { other.probe("PAPA"); fail() } catch (_: SpotifyRequestException) {}
        assertEquals(0, gateway.refreshes)
    }
    @Test fun disconnectWhileRefreshingDoesNotResurrectCredentials() = runTest {
        val store = Store().apply { values["PAPA"] = credentials() }
        val gateway = Gateway().apply { gate = CompletableDeferred() }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 })
        val job = async { repo.probe("PAPA") }; yield()
        repo.disconnect("PAPA"); gateway.gate!!.complete(Unit)
        try { job.await(); fail("late refresh committed") } catch (_: CancellationException) {}
        assertNull(store.values["PAPA"]); assertEquals(0, gateway.probes)
    }
    @Test fun readOnlyAccountRenewsButMissingControlPermissionPreservesAccount() = runTest {
        val store = Store().apply { values["PAPA"] = SpotifyCredentials("old", "refresh", setOf("user-read-currently-playing", "user-read-playback-state", "playlist-read-private"), 0) }
        val gateway = Gateway()
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 })
        assertEquals("phone", repo.probe("PAPA").deviceName)
        assertFalse(repo.canControlPlayback("PAPA"))
        var sent = false
        try {
            repo.withAccessToken("PAPA", setOf("user-modify-playback-state")) { sent = true }
            fail("Missing permission accepted")
        } catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED, e.failure) }
        assertFalse(sent); assertNotNull(store.values["PAPA"]); assertEquals(1, gateway.refreshes)
    }
    @Test fun replacementAccountRejectsInFlightRead() = runTest {
        val store = Store().apply { values["PAPA"] = credentials(expires = 1_000_000) }
        val repo = SpotifyAccountRepository(store, Gateway(), nowEpochMs = { 10_000 })
        val barrier = CompletableDeferred<Unit>()
        val read = async { repo.withAccessToken("PAPA", emptySet()) { barrier.await(); "old data" } }
        yield()
        repo.accept(SpotifyCallbackResult.Accepted("fake", "verifier", "PAPA", repo.generation("PAPA")))
        barrier.complete(Unit)
        try { read.await(); fail("stale read accepted") } catch (_: CancellationException) { }
    }

    @Test fun wallClockRollbackDoesNotExtendCooldown() = runTest {
        var wall = 1_000_000L
        var elapsed = 0L
        val store = Store().apply { values["PAPA"] = credentials(expires = Long.MAX_VALUE) }
        val gateway = Gateway().apply { error = SpotifyRequestException(SpotifyFailure.RATE_LIMITED, 60) }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { wall }, nowElapsedMs = { elapsed })
        assertEquals(60L, requestFailure { repo.probe("PAPA") }.retryAfterSeconds)
        wall -= 8L * 365 * 24 * 60 * 60 * 1000
        assertEquals(60L, requestFailure { repo.probe("PAPA") }.retryAfterSeconds)
        wall = 1_000_000L + 8L * 365 * 24 * 60 * 60 * 1000
        elapsed = 59_999
        assertEquals(1L, requestFailure { repo.probe("PAPA") }.retryAfterSeconds)
        assertEquals(1, gateway.probes)
        elapsed = 60_000
        gateway.error = null
        assertEquals("phone", repo.probe("PAPA").deviceName)
        assertEquals(2, gateway.probes)
    }

    @Test fun concurrentRateLimitsKeepLongestDeadline() = runTest {
        var elapsed = 0L
        val store = Store().apply { values["PAPA"] = credentials(expires = 1_000_000); values["RUBEN"] = credentials(expires = 1_000_000) }
        val gateway = Gateway()
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 }, nowElapsedMs = { elapsed })
        val longWait = CompletableDeferred<Unit>(); val shortWait = CompletableDeferred<Unit>()
        val first = async { requestFailure { repo.withAccessToken("PAPA", emptySet()) {
            longWait.await(); throw SpotifyRequestException(SpotifyFailure.RATE_LIMITED, 120)
        } } }
        val second = async { requestFailure { repo.withAccessToken("PAPA", emptySet()) {
            shortWait.await(); throw SpotifyRequestException(SpotifyFailure.RATE_LIMITED, 10)
        } } }
        yield(); longWait.complete(Unit); first.await()
        elapsed = 5_000; shortWait.complete(Unit); second.await()
        assertEquals(115L, requestFailure { repo.probe("PAPA") }.retryAfterSeconds)
        assertEquals(0, gateway.probes)
        assertEquals("phone", repo.probe("RUBEN").deviceName)
        elapsed = 120_000
        assertEquals("phone", repo.probe("PAPA").deviceName)
    }

    @Test fun newAuthorizationReplacesUnreadableCredentials() = runTest {
        val store = Store().apply {
            readFailure = SpotifyCredentialCorruptionException()
            values["RUBEN"] = credentials("other")
        }
        val repo = SpotifyAccountRepository(store, Gateway())
        repo.accept(SpotifyCallbackResult.Accepted("fake", "verifier", "PAPA", repo.generation("PAPA")))
        assertEquals("new", store.values["PAPA"]?.accessToken)
        assertEquals("other", store.values["RUBEN"]?.accessToken)
        assertEquals(1, store.clears)
        assertEquals(1L, repo.generation("PAPA"))
    }

    @Test fun temporaryStorageFailureDoesNotEraseCredentialsDuringAuthorization() = runTest {
        val store = Store().apply {
            values["PAPA"] = credentials()
            readFailure = SpotifyRequestException(SpotifyFailure.STORAGE)
        }
        val repo = SpotifyAccountRepository(store, Gateway())
        assertEquals(SpotifyFailure.STORAGE, requestFailure {
            repo.accept(SpotifyCallbackResult.Accepted("fake", "verifier", "PAPA", repo.generation("PAPA")))
        }.failure)
        assertEquals("old", store.values["PAPA"]?.accessToken)
        assertEquals(0, store.clears)
        assertEquals(0L, repo.generation("PAPA"))
    }

    @Test fun corruptionOutsideNewAuthorizationDoesNotEraseCredentials() = runTest {
        val store = Store().apply { readFailure = SpotifyCredentialCorruptionException() }
        val gateway = Gateway()
        val repo = SpotifyAccountRepository(store, gateway)
        assertEquals(SpotifyFailure.STORAGE, requestFailure { repo.localState("PAPA") }.failure)
        assertEquals(SpotifyFailure.STORAGE, requestFailure { repo.probe("PAPA") }.failure)
        assertEquals(0, store.clears)
        assertEquals(0, gateway.exchanges + gateway.refreshes + gateway.probes)
    }

    @Test fun invalidationDuringReplacementRestoresReadableAccountOrClearsNewAccount() = runTest {
        for (corrupt in listOf(false, true)) {
            val store = Store().apply {
                values["PAPA"] = credentials()
                if (corrupt) readFailure = SpotifyCredentialCorruptionException()
            }
            val repo = SpotifyAccountRepository(store, Gateway())
            store.onWrite = { store.onWrite = null; repo.invalidatePending("PAPA") }
            try {
                repo.accept(SpotifyCallbackResult.Accepted("fake", "verifier", "PAPA", repo.generation("PAPA")))
                fail("superseded authorization committed")
            } catch (_: CancellationException) { }
            if (corrupt) assertNull(store.values["PAPA"]) else assertEquals("old", store.values["PAPA"]?.accessToken)
        }
    }

    @Test fun disconnectAndReplacementClearRateLimitCooldown() = runTest {
        var elapsed = 0L
        val store = Store().apply { values["PAPA"] = credentials(expires = 1_000_000) }
        val gateway = Gateway().apply { error = SpotifyRequestException(SpotifyFailure.RATE_LIMITED, 60) }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 }, nowElapsedMs = { elapsed })
        assertEquals(SpotifyFailure.RATE_LIMITED, requestFailure { repo.probe("PAPA") }.failure)

        repo.disconnect("PAPA")
        gateway.error = null
        repo.accept(SpotifyCallbackResult.Accepted("fake", "verifier", "PAPA", repo.generation("PAPA")))
        assertEquals("phone", repo.probe("PAPA").deviceName)

        gateway.error = SpotifyRequestException(SpotifyFailure.RATE_LIMITED, 60)
        assertEquals(SpotifyFailure.RATE_LIMITED, requestFailure { repo.probe("PAPA") }.failure)
        elapsed = 60_000L
        gateway.error = null
        repo.accept(SpotifyCallbackResult.Accepted("fake", "verifier", "PAPA", repo.generation("PAPA")))
        elapsed = 1_000L
        assertEquals("phone", repo.probe("PAPA").deviceName)
    }

    @Test fun withAccessTokenOnDisconnectedProfileDoesNotClearOrInvalidate() = runTest {
        val store = Store()
        var invalidated = 0
        val repo = SpotifyAccountRepository(store, Gateway(), onInvalidated = { invalidated++ })
        assertEquals(SpotifyFailure.RECONNECT_REQUIRED, requestFailure {
            repo.withAccessToken("PAPA", emptySet()) { "never" }
        }.failure)
        assertEquals(0, store.clears)
        assertEquals(0, invalidated)
        assertEquals(0L, repo.generation("PAPA"))
    }

    @Test fun concurrentUnauthorizedCallsIncrementGenerationOnce() = runTest {
        val store = Store().apply { values["PAPA"] = credentials(expires = 1_000_000) }
        val probeGate = CompletableDeferred<Unit>()
        var invalidated = 0
        val gateway = object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted) = error("unexpected")
            override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials =
                throw SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
            override suspend fun profile(accessToken: String) = error("unexpected")
            override suspend fun probe(accessToken: String): SpotifyPlaybackProbe {
                probeGate.await()
                throw SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
            }
        }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 }, onInvalidated = { invalidated++ })
        assertEquals(0L, repo.generation("PAPA"))
        val first = async { runCatching { repo.probe("PAPA") } }
        val second = async { runCatching { repo.probe("PAPA") } }
        yield()
        probeGate.complete(Unit)
        val firstFailure = first.await().exceptionOrNull()
        val secondFailure = second.await().exceptionOrNull()
        assertEquals(SpotifyFailure.RECONNECT_REQUIRED, (firstFailure as SpotifyRequestException).failure)
        assertTrue(secondFailure is CancellationException || (secondFailure as? SpotifyRequestException)?.failure == SpotifyFailure.RECONNECT_REQUIRED)
        assertEquals(1L, repo.generation("PAPA"))
        assertEquals(1, invalidated)
        assertEquals(1, store.clears)
        assertNull(store.values["PAPA"])
    }

    private suspend fun requestFailure(operation: suspend () -> Any?): SpotifyRequestException {
        try { operation(); fail("request should fail") }
        catch (failure: SpotifyRequestException) { return failure }
        error("request succeeded")
    }

    @Test fun callerCancellationMidRefreshPreservesRotatedRefreshToken() = runTest {
        val store = Store().apply {
            values["PAPA"] = credentials(access = "old-access", expires = 0)
        }
        val writing = CompletableDeferred<Unit>()
        val finishWrite = CompletableDeferred<Unit>()
        store.afterWrite = { writing.complete(Unit); finishWrite.await() }
        val gateway = object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted) = error("unexpected")
            override suspend fun refresh(previous: SpotifyCredentials) =
                SpotifyCredentials("new-access", "rotated-refresh", previous.grantedScopes, 1_000_000)
            override suspend fun profile(accessToken: String) = error("unexpected")
            override suspend fun probe(accessToken: String): SpotifyPlaybackProbe {
                delay(1_000)
                return SpotifyPlaybackProbe("phone", "playlist", true, true)
            }
        }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 })
        val job = async { repo.probe("PAPA") }
        writing.await()
        job.cancel()
        finishWrite.complete(Unit)
        job.join()
        assertTrue(job.isCancelled)
        assertEquals("new-access", store.values["PAPA"]?.accessToken)
        assertEquals("rotated-refresh", store.values["PAPA"]?.refreshToken)
    }

    @Test fun gnssWallClockRollbackOver24HoursTriggersProactiveRefresh() = runTest {
        val future2026 = 1_800_000_000_000L
        val rollback2018 = 1_528_000_000_000L
        val store = Store().apply { values["PAPA"] = credentials(expires = future2026) }
        val gateway = Gateway()
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { rollback2018 })
        assertEquals("phone", repo.probe("PAPA").deviceName)
        assertEquals(1, gateway.refreshes)
        assertEquals("renewed", store.values["PAPA"]?.accessToken)
    }

    @Test fun invalidationDuringRefreshWritePreservesRotatedRefreshToken() = runTest {
        val store = Store().apply { values["PAPA"] = credentials(access = "old-access", expires = 0) }
        val gateway = object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted) = error("unexpected")
            override suspend fun refresh(previous: SpotifyCredentials) =
                SpotifyCredentials("new-access", "rotated-refresh", previous.grantedScopes, 1_000_000)
            override suspend fun profile(accessToken: String) = error("unexpected")
            override suspend fun probe(accessToken: String) = error("unexpected")
        }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 })
        store.onWrite = { store.onWrite = null; repo.invalidatePending("PAPA") }
        try {
            repo.probe("PAPA")
            fail("superseded refresh should cancel")
        } catch (_: CancellationException) {
        }
        assertEquals("rotated-refresh", store.values["PAPA"]?.refreshToken)
        assertEquals("new-access", store.values["PAPA"]?.accessToken)
    }

    @Test fun concurrentRefreshRateLimitRecordsCooldownBeforeReleasingRefreshLock() = runTest {
        val store = Store().apply { values["PAPA"] = credentials(access = "old-access", expires = 0) }
        val refreshGate = CompletableDeferred<Unit>()
        var refreshAttempts = 0
        val gateway = object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted) = error("unexpected")
            override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials {
                refreshAttempts++
                refreshGate.await()
                throw SpotifyRequestException(SpotifyFailure.RATE_LIMITED, 60)
            }
            override suspend fun profile(accessToken: String) = error("unexpected")
            override suspend fun probe(accessToken: String) = error("unexpected")
        }
        val repo = SpotifyAccountRepository(store, gateway, nowEpochMs = { 10_000 }, nowElapsedMs = { 0 })
        val first = async { requestFailure { repo.probe("PAPA") } }
        val second = async { requestFailure { repo.probe("PAPA") } }
        yield()
        refreshGate.complete(Unit)
        assertEquals(SpotifyFailure.RATE_LIMITED, first.await().failure)
        assertEquals(SpotifyFailure.RATE_LIMITED, second.await().failure)
        assertEquals("Second queued caller must observe cooldown before calling refresh()", 1, refreshAttempts)
    }
}
