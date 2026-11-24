package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.events.DispatcherProvider
import android.os.SystemClock
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ruben.launcherruby.features.spotify.auth.*
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The consent transaction survives the external browser, never the owning ViewModel. */
internal class SettingsSpotifyViewModel(
    private val accounts: SpotifyAccountRepository,
    private val sessionFactory: () -> SpotifyAuthSession = { SpotifyAuthSession(nowElapsedMs = SystemClock::elapsedRealtime) },
    private val serverFactory: (SpotifyAuthSession) -> SpotifyLoopbackCallbackServer = ::SpotifyLoopbackCallbackServer,
    private val returnToSettings: () -> Unit = {}
) : ViewModel() {
    private val mutableState = MutableStateFlow<SpotifyConnectionState>(SpotifyConnectionState.LoadingLocal)
    val state: StateFlow<SpotifyConnectionState> = mutableState.asStateFlow()
    private val version = AtomicLong()
    private var profile: String? = null
    private var pendingAuthProfile: String? = null
    private var operation: Job? = null
    private var localRead: Job? = null
    private var automaticReturn: Job? = null
    private var server: SpotifyLoopbackCallbackServer? = null
    private var beforeProbe: SpotifyConnectionState = SpotifyConnectionState.Connected()
    var hasLocalAccount: Boolean = false
        private set

    fun loadLocal(profileId: String) {
        selectProfile(profileId)
        if (operation?.isActive == true) return
        // Returning from consent must not erase its failure with a local snapshot.
        val failure = state.value as? SpotifyConnectionState.Failed
        if (failure != null && failure.reason != SpotifyFailure.STORAGE) return
        localRead?.cancel()
        val request = version.incrementAndGet()
        localRead = viewModelScope.launch { runSafely(request) { publishLocal(profileId, request) } }
    }
    fun connect(profileId: String) {
        selectProfile(profileId)
        if (operation?.isActive == true) return
        localRead?.cancel()
        val request = version.incrementAndGet()
        pendingAuthProfile = profileId
        val generation = accounts.invalidatePending(profileId)
        mutableState.value = SpotifyConnectionState.Authorizing
        operation = viewModelScope.launch {
            try {
                runSafely(request) {
                    val (session, authorization) = withContext(DispatcherProvider.computation) {
                        val pending = sessionFactory()
                        pending to pending.prepare(profileId, generation)
                    }
                    val listener = serverFactory(session)
                    server = listener
                    try {
                        when (val callback = listener.awaitCallback {
                            viewModelScope.launch {
                                if (request == version.get()) mutableState.value = SpotifyConnectionState.AwaitingConsent(authorization)
                            }
                        }) {
                            is SpotifyCallbackResult.Accepted -> {
                                automaticReturn?.cancel()
                                // API 28 can return natively even when Chrome blocks timer-driven intents.
                                automaticReturn = viewModelScope.launch {
                                    delay(SpotifyConfig.RETURN_DELAY_MS)
                                    returnToSettings()
                                }
                                accounts.accept(callback)
                                if (pendingAuthProfile == profileId) pendingAuthProfile = null
                                publishLocal(profileId, request)
                            }
                            SpotifyCallbackResult.Expired -> throw SpotifyRequestException(SpotifyFailure.EXPIRED)
                            else -> publishLocal(profileId, request)
                        }
                    } finally { listener.close(); if (server === listener) server = null }
                }
            } finally {
                if (request == version.get() && pendingAuthProfile == profileId) pendingAuthProfile = null
            }
        }
    }
    fun browserLaunchResult(generation: Long, launched: Boolean) {
        val awaiting = state.value as? SpotifyConnectionState.AwaitingConsent ?: return
        if (awaiting.request.generation != generation) return
        if (launched) {
            SpotifyReturnActivity.armPendingReturn()
            mutableState.value = SpotifyConnectionState.Authorizing
        } else {
            cancelPending()
            mutableState.value = SpotifyConnectionState.Failed(SpotifyFailure.NO_BROWSER)
        }
    }
    fun onSettingsResumed() {
        automaticReturn?.cancel(); automaticReturn = null
        SpotifyReturnActivity.clearPendingReturn()
    }
    fun cancelAuthorization() {
        val selected = profile ?: return
        cancelPending()
        loadLocal(selected)
    }
    fun disconnect(profileId: String) {
        selectProfile(profileId)
        cancelPending()
        val request = version.incrementAndGet()
        mutableState.value = SpotifyConnectionState.LoadingLocal
        operation = viewModelScope.launch { runSafely(request) {
            accounts.disconnect(profileId)
            if (request == version.get()) { hasLocalAccount = false; mutableState.value = SpotifyConnectionState.Disconnected }
        } }
    }
    fun probe(profileId: String) {
        selectProfile(profileId)
        if (operation?.isActive == true) return
        localRead?.cancel()
        val request = version.incrementAndGet()
        beforeProbe = state.value
        mutableState.value = SpotifyConnectionState.Checking
        operation = viewModelScope.launch {
            runSafely(request) {
                val result = accounts.probe(profileId)
                if (request == version.get()) mutableState.value = SpotifyConnectionState.Checked(result, when (val previous = beforeProbe) {
                    is SpotifyConnectionState.Connected -> previous.user
                    is SpotifyConnectionState.Checked -> previous.user
                    else -> null
                })
            }
        }
    }
    fun cancelProbe() {
        if (state.value != SpotifyConnectionState.Checking) return
        version.incrementAndGet()
        operation?.cancel(); operation = null
        mutableState.value = beforeProbe
    }
    private fun selectProfile(profileId: String) {
        SpotifyConfig.requireProfile(profileId)
        if (profile != profileId) {
            cancelPending()
            profile = profileId
            hasLocalAccount = false
            mutableState.value = SpotifyConnectionState.LoadingLocal
        }
    }
    private fun cancelPending() {
        onSettingsResumed()
        version.incrementAndGet()
        pendingAuthProfile?.let(accounts::invalidatePending)
        pendingAuthProfile = null
        localRead?.cancel(); localRead = null
        operation?.cancel(); operation = null
        server?.close(); server = null
    }
    private suspend fun runSafely(request: Long, block: suspend () -> Unit) {
        try { block() } catch (cancel: CancellationException) { throw cancel }
        catch (failure: SpotifyRequestException) {
            if (request == version.get()) {
                if (failure.failure == SpotifyFailure.STORAGE || failure.failure == SpotifyFailure.RECONNECT_REQUIRED) hasLocalAccount = false
                mutableState.value = SpotifyConnectionState.Failed(failure.failure)
            }
        }
    }
    private suspend fun publishLocal(profileId: String, request: Long) {
        val local = accounts.localState(profileId)
        if (request != version.get()) return
        hasLocalAccount = local is SpotifyConnectionState.Connected
        mutableState.value = if (hasLocalAccount) SpotifyConnectionState.LoadingLocal else local
        if (local is SpotifyConnectionState.Connected) {
            val user = try { accounts.profile(profileId) }
            catch (failure: SpotifyRequestException) {
                if (failure.failure == SpotifyFailure.RECONNECT_REQUIRED || failure.failure == SpotifyFailure.STORAGE) throw failure
                null
            }
            if (request == version.get()) mutableState.value = SpotifyConnectionState.Connected(user)
        }
    }
    override fun onCleared() { cancelPending() }

    class Factory(private val accounts: SpotifyAccountRepository, context: Context) : ViewModelProvider.Factory {
        private val application = context.applicationContext
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass == SettingsSpotifyViewModel::class.java)
            @Suppress("UNCHECKED_CAST") return SettingsSpotifyViewModel(accounts, returnToSettings = {
                application.startActivity(Intent(application, SpotifyReturnActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) as T
        }
    }
}
