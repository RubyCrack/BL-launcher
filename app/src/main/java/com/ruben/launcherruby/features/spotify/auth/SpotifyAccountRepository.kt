package com.ruben.launcherruby.features.spotify.auth

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** No owned jobs, no polling, and no UI references. All network work has a caller. */
internal class SpotifyAccountRepository(
    private val store: SpotifyCredentialStore,
    private val gateway: SpotifyAccountGateway,
    private val nowEpochMs: () -> Long = System::currentTimeMillis,
    private val nowElapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val onInvalidated: (String) -> Unit = {}
) {
    private class Account {
        val generation = AtomicLong()
        val writes = Mutex()
        val refresh = Mutex()
        val retryAt = AtomicLong(Long.MIN_VALUE)
    }
    private val accounts = ConcurrentHashMap<String, Account>()
    private val changes = MutableStateFlow(0L)
    val identityChanges = changes.asStateFlow()
    private fun invalidated(profile: String) { onInvalidated(profile); changes.update { it + 1 } }
    private fun account(profile: String): Account {
        SpotifyConfig.requireProfile(profile)
        return accounts.getOrPut(profile) { Account() }
    }
    fun generation(profileId: String) = account(profileId).generation.get()
    fun invalidatePending(profileId: String): Long = account(profileId).generation.incrementAndGet().also { invalidated(profileId) }
    suspend fun localState(profileId: String): SpotifyConnectionState = account(profileId).writes.withLock {
        if (store.read(profileId) == null) SpotifyConnectionState.Disconnected else SpotifyConnectionState.Connected()
    }
    suspend fun accept(callback: SpotifyCallbackResult.Accepted) {
        val owner = account(callback.profileId)
        checkGeneration(owner, callback.generation)
        checkCooldown(owner)
        try {
            commit(callback.profileId, owner, callback.generation, gateway.exchange(callback), replacing = true)
        } catch (failure: SpotifyRequestException) {
            owner.writes.withLock {
                checkGeneration(owner, callback.generation)
                rememberCooldown(owner, failure)
            }
            throw failure
        }
    }
    suspend fun disconnect(profileId: String) {
        val owner = account(profileId)
        withContext(NonCancellable) {
            owner.writes.withLock {
                owner.generation.incrementAndGet()
                owner.retryAt.set(Long.MIN_VALUE)
                invalidated(profileId)
                store.clear(profileId)
            }
        }
    }
    private suspend fun disconnectIfGeneration(profileId: String, expectedGeneration: Long) {
        val owner = account(profileId)
        withContext(NonCancellable) {
            owner.writes.withLock {
                if (!owner.generation.compareAndSet(expectedGeneration, expectedGeneration + 1)) return@withLock
                owner.retryAt.set(Long.MIN_VALUE)
                invalidated(profileId)
                store.clear(profileId)
            }
        }
    }
    suspend fun canControlPlayback(profileId: String): Boolean = account(profileId).writes.withLock {
        store.read(profileId)?.grantedScopes?.contains(SpotifyConfig.PLAYBACK_SCOPE) == true
    }
    suspend fun profile(profileId: String): SpotifyUserProfile? {
        val scopes = account(profileId).writes.withLock { store.read(profileId)?.grantedScopes }
        // Existing accounts retain playback access until the user chooses to reconnect.
        if (scopes?.contains(SpotifyConfig.PROFILE_SCOPE) != true) return null
        return withAccessToken(profileId, setOf(SpotifyConfig.PROFILE_SCOPE), gateway::profile)
    }
    suspend fun probe(profileId: String): SpotifyPlaybackProbe = withAccessToken(profileId, SpotifyConfig.READ_SCOPE_SET, gateway::probe)

    suspend fun <T> withAccessToken(profileId: String, requiredScopes: Set<String>, operation: suspend (String) -> T): T {
        val owner = account(profileId)
        val generation = owner.generation.get()
        fun requireScopes(token: SpotifyCredentials) {
            if (!token.grantedScopes.containsAll(requiredScopes)) throw SpotifyRequestException(SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED)
        }
        checkCooldown(owner)
        var hadCredentials = false
        try {
            var token = owner.writes.withLock { store.read(profileId) } ?: throw SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
            hadCredentials = true
            checkGeneration(owner, generation)
            requireScopes(token)
            if (isExpiredOrClockShifted(token, nowEpochMs())) token = renewed(profileId, owner, generation, token, false)
            requireScopes(token)
            val result = try { operation(token.accessToken) } catch (failure: SpotifyRequestException) {
                if (failure.failure != SpotifyFailure.RECONNECT_REQUIRED) throw failure
                token = renewed(profileId, owner, generation, token, true)
                requireScopes(token)
                operation(token.accessToken)
            }
            checkGeneration(owner, generation)
            currentCoroutineContext().ensureActive()
            return result
        } catch (failure: SpotifyRequestException) {
            owner.writes.withLock {
                checkGeneration(owner, generation)
                rememberCooldown(owner, failure)
            }
            if (hadCredentials && failure.failure == SpotifyFailure.RECONNECT_REQUIRED) disconnectIfGeneration(profileId, generation)
            throw failure
        }
    }
    private suspend fun renewed(profile: String, owner: Account, generation: Long, previous: SpotifyCredentials, force: Boolean): SpotifyCredentials =
        owner.refresh.withLock {
            checkGeneration(owner, generation)
            checkCooldown(owner)
            val current = owner.writes.withLock { store.read(profile) } ?: throw SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
            if (current.accessToken != previous.accessToken || (!force && !isExpiredOrClockShifted(current, nowEpochMs()))) return@withLock current
            val next = gateway.refresh(current)
            commit(profile, owner, generation, next)
            next
        }

    private suspend fun commit(profile: String, owner: Account, generation: Long, credentials: SpotifyCredentials, replacing: Boolean = false) {
        val caller = currentCoroutineContext()[Job]
        // A cancelled disk write cannot leave a newly authorized account behind; same-gen refresh must never roll back a rotated token.
        withContext(NonCancellable) {
            owner.writes.withLock {
                checkGeneration(owner, generation)
                if (replacing && caller?.isActive == false) throw CancellationException()
                val previous = try { store.read(profile) } catch (failure: SpotifyCredentialCorruptionException) {
                    if (!replacing) throw failure
                    store.clear(profile)
                    null
                }
                store.write(profile, credentials)
                if (owner.generation.get() != generation || (replacing && caller?.isActive == false)) {
                    if (previous == null) store.clear(profile) else store.write(profile, previous)
                    throw CancellationException()
                }
                if (replacing) { owner.generation.incrementAndGet(); owner.retryAt.set(Long.MIN_VALUE); invalidated(profile) }
            }
        }
    }
    private fun isExpiredOrClockShifted(token: SpotifyCredentials, now: Long): Boolean {
        if (token.expiresAtEpochMs == Long.MAX_VALUE) return false
        return now >= token.expiresAtEpochMs - 30_000L ||
            (token.expiresAtEpochMs > 86_400_000L && token.expiresAtEpochMs - 86_400_000L > now)
    }
    private fun checkGeneration(owner: Account, expected: Long) {
        if (owner.generation.get() != expected) throw CancellationException("Spotify operation superseded")
    }
    private fun checkCooldown(owner: Account) {
        val deadline = owner.retryAt.get()
        val now = nowElapsedMs()
        if (deadline > now) throw SpotifyRequestException(SpotifyFailure.RATE_LIMITED, (deadline - now + 999) / 1000)
    }
    private fun rememberCooldown(owner: Account, failure: SpotifyRequestException) {
        if (failure.failure == SpotifyFailure.RATE_LIMITED) {
            val deadline = nowElapsedMs() + (failure.retryAfterSeconds ?: 30).coerceIn(1, 86400) * 1000
            owner.retryAt.updateAndGet { maxOf(it, deadline) }
        }
    }
}
