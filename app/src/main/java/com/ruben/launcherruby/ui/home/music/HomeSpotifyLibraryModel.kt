package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.spotify.auth.*
import com.ruben.launcherruby.features.spotify.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    private var detailOperation: Job? = null
    private var contextNameOperation: Job? = null
    fun open(profileId: String, tab: SpotifyLibraryTab = SpotifyLibraryTab.PLAYLISTS) {
        if (state.value.visible && profile == profileId && state.value.tab == tab) return
        stopWork(); SpotifyConfig.requireProfile(profileId)
        profile = profileId; identity = accounts.generation(profileId)
        mutable.value = SpotifyLibraryUiState(visible = true, tab = tab)
        identityWatcher = scope.launch {
            accounts.identityChanges.collect {
                if (profile == profileId && accounts.generation(profileId) != identity &&
                    operation?.isActive != true && detailOperation?.isActive != true) close()
            }
        }
        if(tab==SpotifyLibraryTab.QUEUE) loadQueue(false) else load(0, false, readPlayback = true)
    }
    fun switchTab(tab: SpotifyLibraryTab) { if(state.value.visible) profile?.let { open(it,tab) } }
    fun loadMore() {
        val current = state.value
        if(current.tab!=SpotifyLibraryTab.PLAYLISTS) return
        if (current.selectedPlaylist != null) {
            if (current.detailFailure == null) current.nextTrackOffset?.let { loadTracks(it, false) }
            return
        }
        if (current.failure == null || current.failure == SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED ||
            current.failure == SpotifyFailure.NO_ACTIVE_DEVICE) current.nextOffset?.let { load(it, false, false) }
    }
    fun refresh() {
        if (state.value.selectedPlaylist != null) {
            if (operation?.isActive == true) return
            loadTracks(0, true)
            refreshPlayback()
        }
        else if(state.value.tab==SpotifyLibraryTab.QUEUE) loadQueue(true) else load(0, true, true)
    }
    private fun valid(request: Long, selected: String, expectedIdentity: Long): Boolean =
        request == version && selected == profile && identity == expectedIdentity &&
            accounts.generation(selected) == expectedIdentity
    private fun closeIfSuperseded(selected: String, self: Job? = null) {
        val otherActive = (operation?.takeIf { it !== self }?.isActive == true) ||
            (detailOperation?.takeIf { it !== self }?.isActive == true)
        if (!otherActive && profile == selected && accounts.generation(selected) != identity) close()
    }
    private fun handleCancellation(selected: String, e: CancellationException, self: Job? = null): Nothing {
        closeIfSuperseded(selected, self)
        throw e
    }
    private fun load(offset: Int, force: Boolean, readPlayback: Boolean) {
        if (!state.value.visible || operation?.isActive == true) return
        val selected = profile ?: return
        val request = version
        val expectedIdentity = identity
        val previous = state.value
        if (readPlayback) contextNameOperation?.cancel()
        mutable.value = previous.copy(loading = true, failure = null)
        operation = scope.launch {
            var loadedPage: SpotifyPlaylistPage? = null
            try {
                if (accounts.localState(selected) == SpotifyConnectionState.Disconnected) {
                    if (valid(request, selected, expectedIdentity)) mutable.value = previous.copy(loading = false, canPlay = false,
                        failure = SpotifyFailure.RECONNECT_REQUIRED, showAccountAction = true)
                    else closeIfSuperseded(selected, coroutineContext[Job])
                    return@launch
                }
                val canControl = accounts.canControlPlayback(selected)
                val (page, playback) = if (readPlayback) {
                    fetchWithPlayback(selected, force) { repository.page(selected, offset, force) }
                } else {
                    repository.page(selected, offset, force) to null
                }
                validatePage(page.offset, offset, page.hasNext, page.items.size)
                loadedPage = page
                val availableState = previous.copy(
                    total = page.total,
                    contextLabel = state.value.contextLabel,
                    rows = mergePage(previous.rows, page.items, offset, page.total),
                    nextOffset = nextPageOffset(offset, page.hasNext)
                )
                val playbackValue = playback?.getOrThrow()
                val playlistId = playbackValue?.playlistId
                val knownName = playlistId?.let { id -> availableState.rows.firstOrNull { it?.id == id }?.name }
                val label = when {
                    playbackValue == null -> availableState.contextLabel
                    playlistId == null -> "Sin playlist activa"
                    knownName != null -> "Playlist actual: $knownName"
                    else -> "Playlist actual no disponible"
                }
                if (!valid(request, selected, expectedIdentity)) { closeIfSuperseded(selected, coroutineContext[Job]); return@launch }
                mutable.value = availableState.copy(loading = false, contextLabel = label,
                    currentTrackId = if (readPlayback) playbackValue?.trackId else previous.currentTrackId,
                    currentPlaylistId = if (readPlayback) playbackValue?.playlistId else previous.currentPlaylistId,
                    deviceName = if (readPlayback) playbackValue?.deviceName else previous.deviceName,
                    canPlay = canControl && (playbackValue?.controllable ?: previous.canPlay),
                    failure = if (!canControl) SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED else if (playbackValue != null && !playbackValue.controllable) SpotifyFailure.NO_ACTIVE_DEVICE else if (playbackValue == null) previous.failure else null,
                    showAccountAction = !canControl, showPreviousData = if (readPlayback) false else previous.showPreviousData)
                if (playlistId != null && knownName == null) loadContextName(selected, playlistId)
            } catch (e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch (e: SpotifyRequestException) {
                val page = loadedPage
                publishFailure(request, selected, expectedIdentity, e.failure) { current ->
                    if (page == null) current
                    else current.copy(
                        total = page.total,
                        rows = mergePage(previous.rows, page.items, offset, page.total),
                        nextOffset = nextPageOffset(offset, page.hasNext)
                    )
                }
            }
        }
    }

    private fun loadContextName(selected: String, playlistId: String) {
        val request = version
        val accountIdentity = identity
        contextNameOperation?.cancel()
        contextNameOperation = scope.launch {
            val name = try {
                repository.contextName(selected, playlistId)
            } catch (_: SpotifyRequestException) {
                null
            } ?: return@launch
            val latest = state.value
            if (request == version && profile == selected && accounts.generation(selected) == accountIdentity &&
                latest.currentPlaylistId == playlistId
            ) {
                mutable.value = latest.copy(contextLabel = "Playlist actual: $name")
            }
        }
    }
    fun openPlaylist(playlistId: String) {
        val current = state.value
        if (!current.visible || current.tab != SpotifyLibraryTab.PLAYLISTS || current.sending) return
        val playlist = current.rows.firstOrNull { it?.id == playlistId } ?: return
        version++; operation?.cancel(); operation = null
        detailOperation?.cancel(); detailOperation = null
        mutable.value = current.copy(selectedPlaylist = playlist, tracks = emptyList(), trackTotal = 0,
            nextTrackOffset = null, detailFailure = null, loading = false, loadingTracks = false, playAccepted = false)
        loadTracks(0, false)
    }
    fun backToLibrary() {
        val current = state.value
        if (current.selectedPlaylist == null) return
        version++; detailOperation?.cancel(); detailOperation = null
        operation?.cancel(); operation = null
        mutable.value = current.copy(selectedPlaylist = null, tracks = emptyList(), trackTotal = 0,
            nextTrackOffset = null, loading = false, loadingTracks = false, detailFailure = null, sending = false,
            playAccepted = false)
    }
    private fun loadTracks(offset: Int, force: Boolean) {
        val current = state.value
        val playlist = current.selectedPlaylist ?: return
        val selected = profile ?: return
        if (!current.visible || detailOperation?.isActive == true) return
        val request = version
        val expectedIdentity = identity
        mutable.value = current.copy(loadingTracks = true, detailFailure = null)
        detailOperation = scope.launch {
            try {
                val page = repository.tracks(selected, playlist.id, offset, force)
                validatePage(page.offset, offset, page.hasNext, page.items.size)
                if (!valid(request, selected, expectedIdentity)) { closeIfSuperseded(selected, coroutineContext[Job]); return@launch }
                val latest = state.value
                mutable.value = latest.copy(
                    loadingTracks = false,
                    trackTotal = page.total,
                    tracks = mergePage(latest.tracks, page.items, offset, page.total),
                    nextTrackOffset = nextPageOffset(offset, page.hasNext)
                )
            } catch (e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch (e: SpotifyRequestException) {
                if (e.failure == SpotifyFailure.RECONNECT_REQUIRED) {
                    publishFailure(request, selected, expectedIdentity, e.failure) { it.copy(loadingTracks = false) }
                } else if (valid(request, selected, expectedIdentity)) {
                    mutable.value = state.value.copy(loadingTracks = false, detailFailure = e.failure)
                } else {
                    closeIfSuperseded(selected, coroutineContext[Job])
                }
            }
        }
    }
    private fun refreshPlayback() {
        val selected = profile ?: return
        val request = version
        val expectedIdentity = identity
        mutable.value = state.value.copy(loading = true)
        operation = scope.launch {
            try {
                val canControl = accounts.canControlPlayback(selected)
                val playback = repository.playback(selected, true)
                if (valid(request, selected, expectedIdentity)) mutable.value = state.value.copy(loading = false,
                    playAccepted = false, showPreviousData = false,
                    currentPlaylistId = playback.playlistId, currentTrackId = playback.trackId, deviceName = playback.deviceName,
                    canPlay = canControl && playback.controllable, showAccountAction = !canControl,
                    failure = if (!canControl) SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED
                        else if (!playback.controllable) SpotifyFailure.NO_ACTIVE_DEVICE else null)
                else closeIfSuperseded(selected, coroutineContext[Job])
            } catch (e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch (e: SpotifyRequestException) {
                publishFailure(request, selected, expectedIdentity, e.failure)
            }
        }
    }
    fun playSelected() { playDetail(null) }
    fun playTrack(position: Int) { playDetail(position) }
    private fun playDetail(position: Int?) {
        val current = state.value
        val playlist = current.selectedPlaylist ?: return
        val selected = profile ?: return
        if (!current.visible || current.sending || !current.canPlay || operation?.isActive == true) return
        if (position != null && current.tracks.getOrNull(position)?.playable != true) return
        val request = version
        val expectedIdentity = identity
        mutable.value = current.copy(sending = true, failure = null, playAccepted = false)
        operation = scope.launch {
            var accepted = false
            try {
                if (position == null) repository.play(selected, playlist.id)
                else repository.playTrack(selected, playlist.id, position)
                accepted = true
                if (!valid(request, selected, expectedIdentity)) { closeIfSuperseded(selected, coroutineContext[Job]); return@launch }
                // Confirm once after ACK; the command is never retried on a read failure.
                val playback = repository.playback(selected, true)
                if (valid(request, selected, expectedIdentity)) mutable.value = state.value.copy(sending = false,
                    currentPlaylistId = playback.playlistId, currentTrackId = playback.trackId, deviceName = playback.deviceName,
                    canPlay = playback.controllable,
                    failure = if (playback.controllable) null else SpotifyFailure.NO_ACTIVE_DEVICE)
                else closeIfSuperseded(selected, coroutineContext[Job])
            } catch (e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch (e: SpotifyRequestException) {
                publishFailure(request, selected, expectedIdentity, e.failure) { it.copy(playAccepted = accepted) }
            }
        }
    }
    private fun loadQueue(force: Boolean) {
        if(!state.value.visible || operation?.isActive==true) return
        val selected=profile ?: return; val request=version; val expectedIdentity=identity; val previous=state.value
        mutable.value=previous.copy(loading=true,failure=null,skipAccepted=false)
        operation=scope.launch {
            try { readQueue(request,selected,expectedIdentity,force,previous.copy(skipAccepted=false)) }
            catch(e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch(e: SpotifyRequestException) { publishFailure(request,selected,expectedIdentity,e.failure) }
        }
    }
    private suspend fun readQueue(request: Long, selected: String, expectedIdentity: Long, force: Boolean, previous: SpotifyLibraryUiState) {
        if(accounts.localState(selected)==SpotifyConnectionState.Disconnected) {
            if(valid(request,selected,expectedIdentity)) mutable.value=previous.copy(loading=false,sending=false,canPlay=false,
                failure=SpotifyFailure.RECONNECT_REQUIRED,showAccountAction=true,showPreviousData=previous.queue!=null)
            else closeIfSuperseded(selected, currentCoroutineContext()[Job])
            return
        }
        val (queue, playbackResult) = fetchWithPlayback(selected, force) {
            repository.queue(selected, force)
        }
        val playback = playbackResult.getOrNull()
        val canControl=accounts.canControlPlayback(selected)
        if(valid(request,selected,expectedIdentity)) mutable.value=previous.copy(queue=queue,loading=false,sending=false,
            deviceName = playback?.deviceName,
            canPlay=canControl && playback?.controllable == true && queue.current!=null && queue.upcoming.isNotEmpty(),
            failure=if(!canControl) SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED
                else (playbackResult.exceptionOrNull() as? SpotifyRequestException)?.failure
                    ?: if (queue.current != null && playback?.controllable != true) SpotifyFailure.NO_ACTIVE_DEVICE else null,
            showAccountAction=!canControl,showPreviousData=false)
        else closeIfSuperseded(selected, currentCoroutineContext()[Job])
    }
    fun skipNext() {
        val current=state.value
        if(current.tab!=SpotifyLibraryTab.QUEUE || !current.visible || current.loading || current.sending ||
            !current.canPlay || current.failure!=null || operation?.isActive==true) return
        val selected=profile ?: return; val request=version; val expectedIdentity=identity
        mutable.value=current.copy(sending=true,failure=null,skipAccepted=false)
        operation=scope.launch {
            var previous=current.copy(skipAccepted=false)
            try {
                repository.skipNext(selected)
                if(!valid(request,selected,expectedIdentity)) { closeIfSuperseded(selected, coroutineContext[Job]); return@launch }
                previous=current.copy(skipAccepted=true,showPreviousData=true)
                mutable.value=previous.copy(loading=true,sending=false,canPlay=false)
                // One read after an accepted command; a failed read never replays the command.
                readQueue(request,selected,expectedIdentity,true,previous)
            } catch(e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch(e: SpotifyRequestException) { publishFailure(request,selected,expectedIdentity,e.failure) }
        }
    }
    private suspend fun publishFailure(
        request: Long,
        selected: String,
        expectedIdentity: Long,
        failure: SpotifyFailure,
        merge: (SpotifyLibraryUiState) -> SpotifyLibraryUiState = { it }
    ) {
        if (request != version || selected != profile || identity != expectedIdentity) return
        val disconnectGeneration = expectedIdentity + 1
        val disconnectedHere = if (failure == SpotifyFailure.RECONNECT_REQUIRED &&
            accounts.generation(selected) == disconnectGeneration
        ) {
            try {
                accounts.localState(selected) == SpotifyConnectionState.Disconnected &&
                    accounts.generation(selected) == disconnectGeneration
            } catch (e: CancellationException) {
                handleCancellation(selected, e, currentCoroutineContext()[Job])
            } catch (_: SpotifyRequestException) {
                false
            }
        } else {
            false
        }
        if (request != version || selected != profile || identity != expectedIdentity) return
        if (!disconnectedHere && !valid(request, selected, expectedIdentity)) {
            closeIfSuperseded(selected, currentCoroutineContext()[Job])
            return
        }
        if (disconnectedHere) identity = disconnectGeneration
        val clearDetail = failure == SpotifyFailure.RECONNECT_REQUIRED || disconnectedHere
        if (clearDetail) {
            detailOperation?.cancel()
            detailOperation = null
            if (currentCoroutineContext()[Job] !== operation) {
                operation?.cancel()
                operation = null
            }
        }
        val current = merge(state.value)
        mutable.value = current.copy(loading = false, sending = false, canPlay = false, failure = failure,
            loadingTracks = if (clearDetail) false else current.loadingTracks,
            showAccountAction = failure in setOf(SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED, SpotifyFailure.RECONNECT_REQUIRED),
            showPreviousData = current.rows.isNotEmpty() || current.queue != null)
    }
    fun close() {
        stopWork()
        mutable.value = SpotifyLibraryUiState()
    }
    private fun stopWork() {
        version++; identityWatcher?.cancel(); identityWatcher = null
        contextNameOperation?.cancel(); contextNameOperation = null
        operation?.cancel(); operation = null; detailOperation?.cancel(); detailOperation = null; profile = null
    }

    private suspend fun <T> fetchWithPlayback(
        selected: String,
        force: Boolean,
        primary: suspend () -> T
    ): Pair<T, Result<SpotifyPlaybackContext>> = coroutineScope {
        val primaryDeferred = async { primary() }
        val playbackDeferred = async {
            try { Result.success(repository.playback(selected, force)) }
            catch (e: CancellationException) { throw e }
            catch (e: SpotifyRequestException) {
                if (e.failure == SpotifyFailure.RECONNECT_REQUIRED) throw e
                Result.failure<SpotifyPlaybackContext>(e)
            }
        }
        val primaryResult = try {
            Result.success(primaryDeferred.await())
        } catch (e: CancellationException) {
            // A parallel read can report RECONNECT_REQUIRED after this request loses its account generation.
            currentCoroutineContext().ensureActive()
            Result.failure(e)
        }
        val playbackValue = try { playbackDeferred.await() } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw e
        }
        primaryResult.getOrThrow() to playbackValue
    }

    private fun validatePage(actualOffset: Int, expectedOffset: Int, hasNext: Boolean, size: Int) {
        if (actualOffset != expectedOffset || (hasNext && size != PAGE_SIZE)) {
            throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE)
        }
    }

    private fun <T> mergePage(existing: List<T>, incoming: List<T>, offset: Int, total: Int): List<T> =
        (if (offset == 0) incoming else existing.take(offset) + incoming).take(total)

    private fun nextPageOffset(offset: Int, hasNext: Boolean): Int? =
        (offset + PAGE_SIZE).takeIf { hasNext && it <= MAX_OFFSET }

    private companion object {
        const val PAGE_SIZE = 20
        const val MAX_OFFSET = 100_000
    }
}
