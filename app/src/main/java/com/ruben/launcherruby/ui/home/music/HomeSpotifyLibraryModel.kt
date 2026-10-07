package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.spotify.auth.*
import com.ruben.launcherruby.features.spotify.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/** Only an explicit open owns work. Closing invalidates all suspended publications. */
internal class HomeSpotifyLibraryModel(
    private val scope: CoroutineScope,
    private val repository: SpotifyLibraryRepository,
    private val accounts: SpotifyAccountRepository
) {
    private val mutable = MutableStateFlow(SpotifyLibraryUiState())
    val state: StateFlow<SpotifyLibraryUiState> = mutable.asStateFlow()
    private var profile: String? = null
    private var version = 0L
    private var identity = 0L
    private var operation: Job? = null
    private var identityWatcher: Job? = null
    fun open(profileId: String) {
        if (state.value.visible && profile == profileId) return
        close(); SpotifyConfig.requireProfile(profileId)
        profile = profileId; identity = accounts.generation(profileId)
        mutable.value = SpotifyLibraryUiState(visible = true)
        identityWatcher = scope.launch {
            accounts.identityChanges.first { accounts.generation(profileId) != identity }
            if (profile == profileId) close()
        }
        load(0, false, readPlayback = true)
    }
    fun next() {
        val current = state.value
        if ((current.pageIndex + 1L) * 5 < current.total && (current.pageIndex + 1L) * 5 <= 100_000) load(current.pageIndex + 1, false, false)
    }
    fun previous() { if (state.value.pageIndex > 0) load(state.value.pageIndex - 1, false, false) }
    fun refresh() { load(state.value.pageIndex, true, true) }
    private fun valid(request: Long, selected: String): Boolean = request == version && selected == profile && accounts.generation(selected) == identity
    private fun load(index: Int, force: Boolean, readPlayback: Boolean) {
        if (!state.value.visible || operation?.isActive == true) return
        val selected = profile ?: return
        val request = version
        val previous = state.value
        mutable.value = previous.copy(loading = true, failure = null, selectionAccepted = false)
        operation = scope.launch {
            var availableState = previous
            try {
                if (accounts.localState(selected) == SpotifyConnectionState.Disconnected) {
                    if (valid(request, selected)) mutable.value = previous.copy(loading = false, canPlay = false,
                        failure = SpotifyFailure.RECONNECT_REQUIRED, showAccountAction = true)
                    return@launch
                }
                val canControl = accounts.canControlPlayback(selected)
                val (page, playback) = coroutineScope {
                    val page = async { repository.page(selected, (index / 4) * 20, force) }
                    val playback = if (readPlayback) async {
                        try { Result.success(repository.playback(selected, force)) }
                        catch (e: CancellationException) { throw e }
                        catch (e: SpotifyRequestException) { Result.failure<SpotifyPlaybackContext>(e) }
                    } else null
                    page.await() to playback?.await()
                }
                val shownIndex = index.coerceAtMost(((page.total.toLong() + 4) / 5 - 1).coerceAtLeast(0).toInt())
                val rowStart = (shownIndex * 5 - page.offset).coerceAtLeast(0)
                availableState = previous.copy(pageIndex = shownIndex, total = page.total, rows = page.items.drop(rowStart).take(5))
                val playbackValue = playback?.getOrThrow()
                val label = if (playbackValue == null) previous.contextLabel else playbackValue.playlistId?.let {
                    repository.contextName(selected, it)?.let { name -> "Playlist actual: $name" } ?: "Playlist actual no disponible"
                } ?: "Sin playlist activa"
                if (!valid(request, selected)) return@launch
                mutable.value = availableState.copy(loading = false, contextLabel = label,
                    canPlay = canControl && (playbackValue?.controllable ?: previous.canPlay),
                    failure = if (!canControl) SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED else if (playbackValue != null && !playbackValue.controllable) SpotifyFailure.NO_ACTIVE_DEVICE else if (playbackValue == null) previous.failure else null,
                    showAccountAction = !canControl, showPreviousData = if (readPlayback) false else previous.showPreviousData)
            } catch (e: CancellationException) { throw e }
            catch (e: SpotifyRequestException) { publishFailure(request, selected, e.failure, availableState) }
        }
    }
    fun select(playlistId: String) {
        val current = state.value
        if (!current.visible || current.loading || current.sending || !current.canPlay || operation?.isActive == true || current.rows.none { it?.id == playlistId }) return
        val selected = profile ?: return; val request = version
        mutable.value = current.copy(sending = true, failure = null)
        operation = scope.launch {
            try {
                repository.play(selected, playlistId)
                if (valid(request, selected)) mutable.value = state.value.copy(visible = false, sending = false, selectionAccepted = true)
            } catch (e: CancellationException) { throw e }
            catch (e: SpotifyRequestException) { publishFailure(request, selected, e.failure, current) }
        }
    }
    private suspend fun publishFailure(request: Long, selected: String, failure: SpotifyFailure, previous: SpotifyLibraryUiState) {
        val disconnectedHere = failure == SpotifyFailure.RECONNECT_REQUIRED && accounts.generation(selected) == identity + 1 && accounts.localState(selected) == SpotifyConnectionState.Disconnected
        if (request != version || selected != profile || (!disconnectedHere && !valid(request, selected))) return
        if (disconnectedHere) identity = accounts.generation(selected)
        mutable.value = previous.copy(loading = false, sending = false, canPlay = false, failure = failure,
            showAccountAction = failure in setOf(SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED, SpotifyFailure.RECONNECT_REQUIRED),
            showPreviousData = previous.rows.isNotEmpty())
    }
    fun close() {
        version++; identityWatcher?.cancel(); identityWatcher = null
        operation?.cancel(); operation = null; profile = null
        mutable.value = SpotifyLibraryUiState()
    }
}
