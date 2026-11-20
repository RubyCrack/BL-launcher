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
    private fun valid(request: Long, selected: String): Boolean = request == version && selected == profile && accounts.generation(selected) == identity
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
        val previous = state.value
        if (readPlayback) contextNameOperation?.cancel()
        mutable.value = previous.copy(loading = true, failure = null)
        operation = scope.launch {
            var loadedPage: SpotifyPlaylistPage? = null
            try {
                if (accounts.localState(selected) == SpotifyConnectionState.Disconnected) {
                    if (valid(request, selected)) mutable.value = previous.copy(loading = false, canPlay = false,
                        failure = SpotifyFailure.RECONNECT_REQUIRED, showAccountAction = true)
                    else closeIfSuperseded(selected, coroutineContext[Job])
                    return@launch
                }
                val canControl = accounts.canControlPlayback(selected)
                val (page, playback) = coroutineScope {
                    val pageDeferred = async { repository.page(selected, offset, force) }
                    val playbackDeferred = if (readPlayback) async {
                        try { Result.success(repository.playback(selected, force)) }
                        catch (e: CancellationException) { throw e }
                        catch (e: SpotifyRequestException) {
                            if (e.failure == SpotifyFailure.RECONNECT_REQUIRED) throw e
                            Result.failure<SpotifyPlaybackContext>(e)
                        }
                    } else null
                    var pageValue: SpotifyPlaylistPage? = null
                    val pageCancel = try { pageValue = pageDeferred.await(); null } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        e
                    }
                    val playbackValue = try { playbackDeferred?.await() } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        throw e
                    }
                    if (pageCancel != null) throw pageCancel
                    pageValue!! to playbackValue
                }
                if (page.offset != offset || (page.hasNext && page.items.size != 20)) {
                    throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE)
                }
                loadedPage = page
                val availableState = previous.copy(total = page.total, contextLabel = state.value.contextLabel,
                    rows = (if (offset == 0) page.items else previous.rows.take(offset) + page.items).take(page.total),
                    nextOffset = (offset + 20).takeIf { page.hasNext && it <= 100_000 })
                val playbackValue = playback?.getOrThrow()
                val playlistId = playbackValue?.playlistId
                val knownName = playlistId?.let { id -> availableState.rows.firstOrNull { it?.id == id }?.name }
                val label = when {
                    playbackValue == null -> availableState.contextLabel
                    playlistId == null -> "Sin playlist activa"
                    knownName != null -> "Playlist actual: $knownName"
                    else -> "Playlist actual no disponible"
                }
                if (!valid(request, selected)) { closeIfSuperseded(selected, coroutineContext[Job]); return@launch }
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
                publishFailure(request, selected, e.failure) { current ->
                    if (page == null) current
                    else current.copy(
                        total = page.total,
                        rows = (if (offset == 0) page.items else previous.rows.take(offset) + page.items).take(page.total),
                        nextOffset = (offset + 20).takeIf { page.hasNext && it <= 100_000 }
                    )
                }
            }
        }
    }

    private fun loadContextName(selected: String, playlistId: String) {
        val accountIdentity = identity
        contextNameOperation?.cancel()
        contextNameOperation = scope.launch {
            val name = try {
                repository.contextName(selected, playlistId)
            } catch (_: SpotifyRequestException) {
                null
            } ?: return@launch
            val latest = state.value
            if (profile == selected && accounts.generation(selected) == accountIdentity &&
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
        mutable.value = current.copy(loadingTracks = true, detailFailure = null)
        detailOperation = scope.launch {
            try {
                val page = repository.tracks(selected, playlist.id, offset, force)
                if (page.offset != offset || (page.hasNext && page.items.size != 20))
                    throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE)
                if (!valid(request, selected)) { closeIfSuperseded(selected, coroutineContext[Job]); return@launch }
                val latest = state.value
                mutable.value = latest.copy(loadingTracks = false, trackTotal = page.total,
                    tracks = (if (offset == 0) page.items else latest.tracks.take(offset) + page.items).take(page.total),
                    nextTrackOffset = (offset + 20).takeIf { page.hasNext && it <= 100_000 })
            } catch (e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch (e: SpotifyRequestException) {
                if (e.failure == SpotifyFailure.RECONNECT_REQUIRED) {
                    publishFailure(request, selected, e.failure) { it.copy(loadingTracks = false) }
                } else if (valid(request, selected)) {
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
        mutable.value = state.value.copy(loading = true)
        operation = scope.launch {
            try {
                val canControl = accounts.canControlPlayback(selected)
                val playback = repository.playback(selected, true)
                if (valid(request, selected)) mutable.value = state.value.copy(loading = false,
                    playAccepted = false, showPreviousData = false,
                    currentPlaylistId = playback.playlistId, currentTrackId = playback.trackId, deviceName = playback.deviceName,
                    canPlay = canControl && playback.controllable, showAccountAction = !canControl,
                    failure = if (!canControl) SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED
                        else if (!playback.controllable) SpotifyFailure.NO_ACTIVE_DEVICE else null)
                else closeIfSuperseded(selected, coroutineContext[Job])
            } catch (e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch (e: SpotifyRequestException) {
                publishFailure(request, selected, e.failure)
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
        mutable.value = current.copy(sending = true, failure = null, playAccepted = false)
        operation = scope.launch {
            var accepted = false
            try {
                if (position == null) repository.play(selected, playlist.id)
                else repository.playTrack(selected, playlist.id, position)
                accepted = true
                if (!valid(request, selected)) { closeIfSuperseded(selected, coroutineContext[Job]); return@launch }
                // Confirm once after ACK; the command is never retried on a read failure.
                val playback = repository.playback(selected, true)
                if (valid(request, selected)) mutable.value = state.value.copy(sending = false,
                    currentPlaylistId = playback.playlistId, currentTrackId = playback.trackId, deviceName = playback.deviceName,
                    canPlay = playback.controllable,
                    failure = if (playback.controllable) null else SpotifyFailure.NO_ACTIVE_DEVICE)
                else closeIfSuperseded(selected, coroutineContext[Job])
            } catch (e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch (e: SpotifyRequestException) {
                publishFailure(request, selected, e.failure) { it.copy(playAccepted = accepted) }
            }
        }
    }
    private fun loadQueue(force: Boolean) {
        if(!state.value.visible || operation?.isActive==true) return
        val selected=profile ?: return; val request=version; val previous=state.value
        mutable.value=previous.copy(loading=true,failure=null,skipAccepted=false)
        operation=scope.launch {
            try { readQueue(request,selected,force,previous.copy(skipAccepted=false)) }
            catch(e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch(e: SpotifyRequestException) { publishFailure(request,selected,e.failure) }
        }
    }
    private suspend fun readQueue(request: Long, selected: String, force: Boolean, previous: SpotifyLibraryUiState) {
        if(accounts.localState(selected)==SpotifyConnectionState.Disconnected) {
            if(valid(request,selected)) mutable.value=previous.copy(loading=false,sending=false,canPlay=false,
                failure=SpotifyFailure.RECONNECT_REQUIRED,showAccountAction=true,showPreviousData=previous.queue!=null)
            else closeIfSuperseded(selected, currentCoroutineContext()[Job])
            return
        }
        val (queue, playbackResult) = coroutineScope {
            val queueDeferred = async { repository.queue(selected, force) }
            val playbackDeferred = async {
                try { Result.success(repository.playback(selected, force)) }
                catch (e: CancellationException) { throw e }
                catch (e: SpotifyRequestException) {
                    if (e.failure == SpotifyFailure.RECONNECT_REQUIRED) throw e
                    Result.failure<SpotifyPlaybackContext>(e)
                }
            }
            var queueValue: SpotifyQueue? = null
            val queueCancel = try { queueValue = queueDeferred.await(); null } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                e
            }
            val playbackValue = try { playbackDeferred.await() } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                throw e
            }
            if (queueCancel != null) throw queueCancel
            queueValue!! to playbackValue
        }
        val playback = playbackResult.getOrNull()
        val canControl=accounts.canControlPlayback(selected)
        if(valid(request,selected)) mutable.value=previous.copy(queue=queue,loading=false,sending=false,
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
        val selected=profile ?: return; val request=version
        mutable.value=current.copy(sending=true,failure=null,skipAccepted=false)
        operation=scope.launch {
            var previous=current.copy(skipAccepted=false)
            try {
                repository.skipNext(selected)
                if(!valid(request,selected)) { closeIfSuperseded(selected, coroutineContext[Job]); return@launch }
                previous=current.copy(skipAccepted=true,showPreviousData=true)
                mutable.value=previous.copy(loading=true,sending=false,canPlay=false)
                // One read after an accepted command; a failed read never replays the command.
                readQueue(request,selected,true,previous)
            } catch(e: CancellationException) { handleCancellation(selected, e, coroutineContext[Job]) }
            catch(e: SpotifyRequestException) { publishFailure(request,selected,e.failure) }
        }
    }
    private suspend fun publishFailure(
        request: Long,
        selected: String,
        failure: SpotifyFailure,
        merge: (SpotifyLibraryUiState) -> SpotifyLibraryUiState = { it }
    ) {
        if (request != version || selected != profile) return
        val disconnectGeneration = identity + 1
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
        if (request != version || selected != profile) return
        if (!disconnectedHere && !valid(request, selected)) {
            closeIfSuperseded(selected, currentCoroutineContext()[Job])
            return
        }
        if (disconnectedHere) identity = disconnectGeneration
        val current = merge(state.value)
        mutable.value = current.copy(loading = false, sending = false, canPlay = false, failure = failure,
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
}
