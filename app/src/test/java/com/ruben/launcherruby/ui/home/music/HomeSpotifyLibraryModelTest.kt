package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.spotify.data.*
import com.ruben.launcherruby.features.spotify.auth.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeSpotifyLibraryModelTest {
    private fun TestScope.settle() { runCurrent() }

    @Test fun slowOrFailedPlaylistNameDoesNotBlockTheLibraryOrPlayback() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply {
            context = SpotifyPlaybackContext(true, true, "1111111111111111111111")
            nameGate = CompletableDeferred()
            nameFailure = SpotifyRequestException(SpotifyFailure.NETWORK)
        }
        val accounts = SpotifyLibraryRepositoryTest().accounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        try {
            model.open("PAPA"); settle()
            assertEquals(1, gateway.names)
            assertEquals(20, model.state.value.rows.size)
            assertTrue(model.state.value.canPlay)
            assertFalse(model.state.value.loading)
            model.loadMore(); settle()
            assertEquals(40, model.state.value.rows.size)
            gateway.nameGate!!.complete(Unit); settle()
            assertNull(model.state.value.failure)
            assertTrue(model.state.value.canPlay)
        } finally {
            model.close()
        }
    }
    @Test fun openShowsTwentyItemsAndNextAppendsOnlyOnDemand() = runTest {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        assertTrue(gateway.offsets.isEmpty())
        model.open("PAPA"); model.open("PAPA"); settle()
        assertEquals(20,model.state.value.rows.size); assertEquals(listOf(0),gateway.offsets)
        settle(); assertEquals(listOf(0),gateway.offsets)
        model.loadMore(); model.loadMore(); settle()
        assertEquals(listOf(0,20),gateway.offsets); assertEquals(40,model.state.value.rows.size)
        assertEquals("Playlist 0",model.state.value.rows.first()!!.name)
        assertEquals("Playlist 39",model.state.value.rows.last()!!.name)
        model.close()
    }
    @Test fun closeAndProfileChangeDoNotPublishLateResponses() = runTest {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway().apply { gate=CompletableDeferred() }; val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); model.close(); gateway.gate!!.complete(Unit); settle()
        assertFalse(model.state.value.visible); assertTrue(model.state.value.rows.isEmpty())
        model.open("RUBEN"); settle(); assertEquals(20,model.state.value.rows.size); model.close()
    }
    @Test fun acceptedDetailPlaybackKeepsBrowserOpenAndDoubleTouchDoesNotDuplicateCommand() = runTest {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); val id=model.state.value.rows.first()!!.id
        model.openPlaylist(id); settle(); model.playSelected(); model.playSelected(); settle()
        assertEquals(1,gateway.plays); assertTrue(model.state.value.visible); assertNotNull(model.state.value.selectedPlaylist); assertFalse(model.state.value.sending)
        model.close(); model.open("PAPA"); settle(); assertNull(model.state.value.selectedPlaylist); model.close()
    }
    @Test fun identityChangeClosesIdleMenuImmediately() = runTest {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); assertTrue(model.state.value.visible)
        accounts.invalidatePending("PAPA"); settle(); assertFalse(model.state.value.visible); model.close()
    }
    @Test fun readOnlyAccountShowsReconnectWhileKeepingReadablePlaylists() = runTest {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts(SpotifyConfig.READ_SCOPES)
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); assertEquals(20,model.state.value.rows.size)
        assertTrue(model.state.value.showAccountAction); assertFalse(model.state.value.canPlay)
        model.openPlaylist(model.state.value.rows.first()!!.id); settle(); model.playSelected(); settle(); assertEquals(0,gateway.plays); model.close()
    }
    @Test fun failedRefreshPreservesPreviousDataAndDoesNotRetryAutomatically() = runTest {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); gateway.failure=SpotifyRequestException(SpotifyFailure.NETWORK)
        model.refresh(); model.refresh(); settle()
        assertEquals(SpotifyFailure.NETWORK,model.state.value.failure); assertTrue(model.state.value.showPreviousData)
        assertEquals(20,model.state.value.rows.size); assertFalse(model.state.value.canPlay); assertEquals(listOf(0,0),gateway.offsets); model.close()
    }
    @Test fun disconnectedAccountOffersSettingsWithoutAnyApiRequest() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts(connected=false)
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); assertTrue(model.state.value.visible); assertTrue(model.state.value.showAccountAction)
        assertEquals(SpotifyFailure.RECONNECT_REQUIRED,model.state.value.failure); assertTrue(gateway.offsets.isEmpty()); assertEquals(0,gateway.playbackCalls)
        model.close()
    }
    @Test fun cachedRowsRemainVisibleWhenPlaybackFailsAfterReopening() = runTest {
        var now=0L; val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway) { now },accounts)
        model.open("PAPA"); settle(); model.close(); now=3000
        gateway.playbackFailure=SpotifyRequestException(SpotifyFailure.NETWORK)
        model.open("PAPA"); settle(); assertEquals(20,model.state.value.rows.size); assertTrue(model.state.value.showPreviousData)
        assertEquals(SpotifyFailure.NETWORK,model.state.value.failure); assertFalse(model.state.value.canPlay); model.close()
    }
    @Test fun unavailableContextNameKeepsListsAndAlbumIsNotLabeledAsPlaylist() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway().apply {
            context=SpotifyPlaybackContext(true,true,"1111111111111111111111")
            nameFailure=SpotifyRequestException(SpotifyFailure.FORBIDDEN)
        }
        val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); assertEquals("Playlist actual no disponible",model.state.value.contextLabel)
        assertEquals(20,model.state.value.rows.size); assertTrue(model.state.value.canPlay); assertNull(model.state.value.failure)
        gateway.context=SpotifyPlaybackContext(true,true,null)
        model.refresh(); settle(); assertEquals("Sin playlist activa",model.state.value.contextLabel); model.close()
    }
    @Test fun stoppedDetailPlaybackCannotPublishOnNewProfileAndPendingDoubleTouchSendsOnce() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway().apply { playGate=CompletableDeferred() }; val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); val id=model.state.value.rows.first()!!.id
        model.openPlaylist(id); settle(); model.playSelected(); settle(); model.playSelected(); settle(); assertEquals(1,gateway.plays); assertTrue(model.state.value.sending)
        model.close(); model.open("RUBEN"); settle(); gateway.playGate!!.complete(Unit); settle()
        assertTrue(model.state.value.visible); assertNull(model.state.value.selectedPlaylist); assertFalse(model.state.value.sending); model.close()
    }
    @Test fun scrollingStopsAtLastBlockWithoutRepeatingPlaybackQueries() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.loadMore(); assertTrue(gateway.offsets.isEmpty())
        model.open("PAPA"); settle()
        repeat(4) { model.loadMore(); settle() }
        repeat(3) { model.loadMore(); settle() }
        assertEquals(listOf(0,20,40,60,80),gateway.offsets)
        assertEquals(100,model.state.value.rows.size); assertNull(model.state.value.nextOffset)
        assertEquals(1,gateway.playbackCalls); model.close()
    }
    @Test fun failedLoadMoreKeepsFoldersAndRequiresExplicitRefresh() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); gateway.failure=SpotifyRequestException(SpotifyFailure.NETWORK)
        model.loadMore(); settle(); model.loadMore(); settle()
        assertEquals(listOf(0,20),gateway.offsets); assertEquals(20,model.state.value.rows.size)
        assertEquals(SpotifyFailure.NETWORK,model.state.value.failure)
        assertTrue(model.state.value.showPreviousData); assertFalse(model.state.value.canPlay)
        gateway.failure=null; model.refresh(); settle()
        assertEquals(listOf(0,20,0),gateway.offsets); assertNull(model.state.value.failure); assertTrue(model.state.value.canPlay)
        model.close()
    }
    @Test fun closingWhileLoadingMoreDropsAllPendingFolders() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); gateway.gate=CompletableDeferred()
        model.loadMore(); settle(); model.close(); gateway.gate!!.complete(Unit); settle()
        assertFalse(model.state.value.visible); assertTrue(model.state.value.rows.isEmpty()); assertNull(model.state.value.nextOffset)
    }
    @Test fun refreshResetsFoldersAndUpdatesTheCurrentPlaylistHighlight() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway().apply {
            context=SpotifyPlaybackContext(true,true,"0000000000000000000000")
        }
        val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); model.loadMore(); settle()
        assertEquals(40,model.state.value.rows.size); assertEquals("0000000000000000000000",model.state.value.currentPlaylistId)
        gateway.context=SpotifyPlaybackContext(true,true,null); model.refresh(); settle()
        assertEquals(20,model.state.value.rows.size); assertEquals(20,model.state.value.nextOffset)
        assertNull(model.state.value.currentPlaylistId); assertEquals("Sin playlist activa",model.state.value.contextLabel)
        model.close()
    }
    @Test fun readOnlyAccountsCanScrollWithoutSendingPlaybackCommands() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts(SpotifyConfig.READ_SCOPES)
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); model.loadMore(); settle()
        assertEquals(listOf(0,20),gateway.offsets); assertEquals(40,model.state.value.rows.size)
        assertTrue(model.state.value.showAccountAction); assertFalse(model.state.value.canPlay)
        model.openPlaylist(model.state.value.rows.last()!!.id); settle(); model.playSelected(); settle(); assertEquals(0,gateway.plays)
        model.close()
    }
    @Test fun noActiveDeviceDoesNotPreventBrowsingTheRemainingFolders() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway().apply { context=SpotifyPlaybackContext(false,false,null) }
        val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); model.loadMore(); settle()
        assertEquals(listOf(0,20),gateway.offsets); assertEquals(40,model.state.value.rows.size)
        assertEquals(SpotifyFailure.NO_ACTIVE_DEVICE,model.state.value.failure); assertFalse(model.state.value.canPlay)
        assertEquals(1,gateway.playbackCalls); model.close()
    }
    @Test fun readOnlyBrowsingOpensDetailWithoutPlayingAndBackRetainsGrid() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway()
        val accounts = SpotifyLibraryRepositoryTest().accounts(SpotifyConfig.READ_SCOPES)
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle(); model.loadMore(); settle()
        val playlist = model.state.value.rows[21]!!
        model.openPlaylist(playlist.id); settle()
        assertEquals(playlist.id, model.state.value.selectedPlaylist?.id)
        assertEquals(20, model.state.value.tracks.size); assertFalse(model.state.value.canPlay)
        model.playSelected(); model.playTrack(0); settle()
        assertEquals(0, gateway.plays); assertTrue(gateway.trackPlays.isEmpty())
        model.backToLibrary(); assertNull(model.state.value.selectedPlaylist)
        assertTrue(model.state.value.tracks.isEmpty()); assertEquals(40, model.state.value.rows.size)
        model.close()
    }
    @Test fun forbiddenDetailDoesNotDisableHeaderPlayOrCloseTheBrowser() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply { trackFailure = SpotifyRequestException(SpotifyFailure.FORBIDDEN) }
        val accounts = SpotifyLibraryRepositoryTest().accounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle(); model.openPlaylist(model.state.value.rows[0]!!.id); settle()
        assertEquals(SpotifyFailure.FORBIDDEN, model.state.value.detailFailure)
        assertTrue(model.state.value.canPlay); model.playSelected(); model.playSelected(); settle()
        assertEquals(1, gateway.plays); assertTrue(model.state.value.visible)
        assertNotNull(model.state.value.selectedPlaylist); assertFalse(model.state.value.sending)
        model.close()
    }
    @Test fun detailPreservesNullSlotsAndDuplicateTrackPositions() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply {
            trackRows = List(20) { if (it == 0) null else SpotifyTrackItem("1111111111111111111111", "Repeated", "Artist", 1) }
            context = SpotifyPlaybackContext(true, true, "0000000000000000000000", "1111111111111111111111")
        }
        val accounts = SpotifyLibraryRepositoryTest().accounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle(); val id = model.state.value.rows[0]!!.id
        model.openPlaylist(id); settle(); model.loadMore(); model.loadMore(); settle()
        assertEquals(listOf(id to 0, id to 20), gateway.trackReads)
        assertEquals(40, model.state.value.tracks.size); assertNull(model.state.value.tracks[20])
        model.playTrack(20); model.playTrack(23); model.playTrack(24); settle()
        assertEquals(listOf(id to 23), gateway.trackPlays)
        assertEquals("1111111111111111111111", model.state.value.currentTrackId)
        assertEquals(2, gateway.playbackCalls); assertTrue(model.state.value.visible)
        model.close()
    }
    @Test fun backTabAndCloseCancelDetailWithoutPublishingLateTracks() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply { trackGate = CompletableDeferred() }
        val accounts = SpotifyLibraryRepositoryTest().accounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle(); val id = model.state.value.rows[0]!!.id
        model.openPlaylist(id); settle(); assertTrue(model.state.value.loadingTracks)
        model.backToLibrary(); gateway.trackGate!!.complete(Unit); settle()
        assertNull(model.state.value.selectedPlaylist); assertTrue(model.state.value.tracks.isEmpty())
        gateway.trackGate = CompletableDeferred(); model.openPlaylist(id); settle()
        model.switchTab(SpotifyLibraryTab.QUEUE); gateway.trackGate!!.complete(Unit); settle()
        assertEquals(SpotifyLibraryTab.QUEUE, model.state.value.tab); assertTrue(model.state.value.tracks.isEmpty())
        model.switchTab(SpotifyLibraryTab.PLAYLISTS); settle(); gateway.trackGate = CompletableDeferred()
        model.openPlaylist(id); settle(); model.close(); gateway.trackGate!!.complete(Unit); settle()
        assertFalse(model.state.value.visible); assertTrue(model.state.value.tracks.isEmpty())
    }
    @Test fun profileChangeDuringDetailDropsOldResultsAndPlaybackConfirmation() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply { trackGate = CompletableDeferred() }
        val accounts = SpotifyLibraryRepositoryTest().accounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle(); model.openPlaylist(model.state.value.rows[0]!!.id); settle()
        model.open("RUBEN"); gateway.trackGate!!.complete(Unit); settle()
        assertNull(model.state.value.selectedPlaylist); assertTrue(model.state.value.tracks.isEmpty())
        model.openPlaylist(model.state.value.rows[0]!!.id); settle(); accounts.invalidatePending("RUBEN"); settle()
        assertFalse(model.state.value.visible); model.close()
    }
    @Test fun trackFailureRequiresExplicitRefreshWithoutRepeatingPlaybackCommands() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway()
        val accounts = SpotifyLibraryRepositoryTest().accounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle(); model.openPlaylist(model.state.value.rows[0]!!.id); settle()
        gateway.trackFailure = SpotifyRequestException(SpotifyFailure.NETWORK)
        model.loadMore(); settle(); model.loadMore(); settle()
        assertEquals(20, model.state.value.tracks.size); assertEquals(2, gateway.trackReads.size)
        assertEquals(SpotifyFailure.NETWORK, model.state.value.detailFailure)
        gateway.trackFailure = null; model.refresh(); settle()
        assertNull(model.state.value.detailFailure); assertEquals(3, gateway.trackReads.size)
        gateway.playbackFailure = SpotifyRequestException(SpotifyFailure.NETWORK)
        model.playTrack(1); settle()
        assertEquals(1, gateway.trackPlays.size); assertFalse(model.state.value.sending)
        assertEquals(SpotifyFailure.NETWORK, model.state.value.failure)
        assertTrue(model.state.value.playAccepted)
        gateway.playbackFailure = null; model.refresh(); settle()
        assertNull(model.state.value.failure); assertTrue(model.state.value.canPlay)
        assertFalse(model.state.value.playAccepted)
        assertEquals(1, gateway.trackPlays.size); model.close()
    }
    @Test fun detailRefreshRestoresPlaybackAfterDeviceAppearsEvenWhenTracksAreForbidden() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply { context = SpotifyPlaybackContext(false, false, null) }
        val accounts = SpotifyLibraryRepositoryTest().accounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle(); model.openPlaylist(model.state.value.rows[0]!!.id); settle()
        assertFalse(model.state.value.canPlay)
        gateway.context = SpotifyPlaybackContext(true, true, null)
        gateway.trackFailure = SpotifyRequestException(SpotifyFailure.FORBIDDEN)
        model.refresh(); settle()
        assertTrue(model.state.value.canPlay); assertNull(model.state.value.failure)
        assertEquals(SpotifyFailure.FORBIDDEN, model.state.value.detailFailure)
        model.playSelected(); settle(); assertEquals(1, gateway.plays); model.close()
    }
    @Test fun backDuringDetailPlaybackRefreshDoesNotLeaveGridLoading() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway()
        val accounts = SpotifyLibraryRepositoryTest().accounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle(); model.openPlaylist(model.state.value.rows[0]!!.id); settle()
        gateway.playbackGate = CompletableDeferred(); model.refresh(); settle()
        assertTrue(model.state.value.loading); model.backToLibrary(); gateway.playbackGate!!.complete(Unit); settle()
        assertFalse(model.state.value.loading); assertNull(model.state.value.selectedPlaylist)
        model.loadMore(); settle(); assertEquals(40, model.state.value.rows.size); model.close()
    }

    private fun reconnectingAccounts(): SpotifyAccountRepository {
        val tokens = mutableMapOf("PAPA" to SpotifyCredentials("fake", "refresh", SpotifyConfig.SCOPES.split(' ').toSet(), Long.MAX_VALUE))
        return SpotifyAccountRepository(object : SpotifyCredentialStore {
            override suspend fun read(profileId: String) = tokens[profileId]
            override suspend fun write(profileId: String, credentials: SpotifyCredentials) { tokens[profileId] = credentials }
            override suspend fun clear(profileId: String) { tokens.remove(profileId) }
        }, object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials = error("unexpected exchange")
            override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials = throw SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
            override suspend fun profile(accessToken: String): SpotifyUserProfile = SpotifyUserProfile("test-user", "Conductor", null, null)
            override suspend fun probe(accessToken: String): SpotifyPlaybackProbe = error("unexpected probe")
        })
    }

    @Test fun reconnectRequiredDuringLoadKeepsPopupOpenWithAccountAction() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply {
            playbackFailure = SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
        }
        val accounts = reconnectingAccounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle()
        assertTrue(model.state.value.visible)
        assertEquals(SpotifyFailure.RECONNECT_REQUIRED, model.state.value.failure)
        assertTrue(model.state.value.showAccountAction)
        assertFalse(model.state.value.loading)
        assertFalse(model.state.value.canPlay)
        model.close()
    }

    @Test fun reconnectRequiredDuringLoadTracksAndRefreshPlaybackKeepsPopupOpen() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway()
        val accounts = reconnectingAccounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle()
        model.openPlaylist(model.state.value.rows[0]!!.id); settle()
        gateway.trackFailure = SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
        model.loadMore(); settle()
        assertTrue(model.state.value.visible)
        assertEquals(SpotifyFailure.RECONNECT_REQUIRED, model.state.value.failure)
        assertTrue(model.state.value.showAccountAction)
        assertFalse(model.state.value.loadingTracks)
        model.close()

        val refreshAccounts = reconnectingAccounts()
        val refreshGateway = SpotifyLibraryRepositoryTest.Gateway()
        val refreshModel = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(refreshAccounts, refreshGateway), refreshAccounts)
        refreshModel.open("PAPA"); settle()
        refreshModel.openPlaylist(refreshModel.state.value.rows[0]!!.id); settle()
        refreshGateway.playbackFailure = SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
        refreshModel.refresh(); settle()
        assertTrue(refreshModel.state.value.visible)
        assertEquals(SpotifyFailure.RECONNECT_REQUIRED, refreshModel.state.value.failure)
        assertTrue(refreshModel.state.value.showAccountAction)
        assertFalse(refreshModel.state.value.loading)
        refreshModel.close()
    }

    @Test fun supersededCredentialReadFailureClosesPopup() = runTest {
        val gate = CompletableDeferred<Unit>()
        val gateway = SpotifyLibraryRepositoryTest.Gateway()
        val store = object : SpotifyCredentialStore {
            override suspend fun read(profileId: String): SpotifyCredentials? {
                gate.await()
                throw SpotifyRequestException(SpotifyFailure.STORAGE)
            }
            override suspend fun write(profileId: String, credentials: SpotifyCredentials) = Unit
            override suspend fun clear(profileId: String) = Unit
        }
        val accounts = SpotifyAccountRepository(store, io.mockk.mockk<SpotifyAccountGateway>())
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        try {
            model.open("PAPA"); settle()
            assertTrue(model.state.value.loading)
            accounts.invalidatePending("PAPA"); settle()
            gate.complete(Unit); settle()
            assertFalse(model.state.value.visible)
        } finally {
            model.close()
        }
    }

    @Test fun externalDisconnectAndInvalidatePendingDuringActiveLoadClosePopupCleanly() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply { gate = CompletableDeferred() }
        val accounts = reconnectingAccounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA"); settle()
        accounts.invalidatePending("PAPA"); settle()
        gateway.gate!!.complete(Unit); settle()
        assertFalse(model.state.value.visible)
        assertTrue(model.state.value.rows.isEmpty())

        gateway.gate = CompletableDeferred()
        model.open("PAPA"); settle()
        accounts.disconnect("PAPA"); settle()
        gateway.gate!!.complete(Unit); settle()
        assertFalse(model.state.value.visible)
        assertTrue(model.state.value.rows.isEmpty())
    }

    @Test fun publishFailureHandlesStorageExceptionFromLocalStateWithoutCrashing() = runTest {
        val tokens = mutableMapOf("PAPA" to SpotifyCredentials("fake", "refresh", SpotifyConfig.SCOPES.split(' ').toSet(), Long.MAX_VALUE))
        var failReadsWithStorage = false
        val store = object : SpotifyCredentialStore {
            override suspend fun read(profileId: String): SpotifyCredentials? {
                if (failReadsWithStorage) throw SpotifyRequestException(SpotifyFailure.STORAGE)
                return tokens[profileId]
            }
            override suspend fun write(profileId: String, credentials: SpotifyCredentials) { tokens[profileId] = credentials }
            override suspend fun clear(profileId: String) {
                tokens.remove(profileId)
                failReadsWithStorage = true
            }
        }
        val accounts = SpotifyAccountRepository(store, object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials = error("unexpected")
            override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials =
                throw SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
            override suspend fun profile(accessToken: String): SpotifyUserProfile = error("unexpected")
            override suspend fun probe(accessToken: String): SpotifyPlaybackProbe = error("unexpected")
        })
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply {
            playbackFailure = SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
        }
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        try {
            model.open("PAPA"); settle()
            assertFalse(model.state.value.visible)
            assertEquals(1L, accounts.generation("PAPA"))
        } finally {
            model.close()
        }
    }

    @Test fun concurrentDetailRefreshDoesNotOverwriteLoadedTracks() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply {
            trackFailure = SpotifyRequestException(SpotifyFailure.FORBIDDEN)
        }
        val accounts = reconnectingAccounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        try {
            model.open("PAPA"); settle()
            model.openPlaylist(model.state.value.rows[0]!!.id); settle()
            assertTrue(model.state.value.tracks.isEmpty())

            gateway.trackFailure = null
            gateway.trackRows = List(20) { SpotifyTrackItem("2222222222222222222222", "Refreshed $it", "Artist", 90_000) }
            gateway.playbackGate = CompletableDeferred()
            gateway.playbackFailure = SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)

            model.refresh(); settle()
            assertEquals(20, model.state.value.tracks.size)
            assertFalse(model.state.value.loadingTracks)
            assertTrue(model.state.value.loading)

            gateway.playbackGate!!.complete(Unit); settle()
            assertTrue(model.state.value.visible)
            assertFalse(model.state.value.loading)
            assertFalse(model.state.value.loadingTracks)
            assertEquals(SpotifyFailure.RECONNECT_REQUIRED, model.state.value.failure)
            assertTrue(model.state.value.showAccountAction)
            assertEquals(20, model.state.value.tracks.size)
            assertEquals("Refreshed 0", model.state.value.tracks.first()?.title)
        } finally {
            model.close()
        }
    }

    @Test fun reconnectFailureDuringTrackLoadClearsLoadingTracksAndKeepsAccountActionEnabled() = runTest {
        val gateway = SpotifyLibraryRepositoryTest.Gateway()
        val accounts = reconnectingAccounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        try {
            model.open("PAPA"); settle()
            model.openPlaylist(model.state.value.rows[0]!!.id); settle()

            gateway.trackGate = CompletableDeferred()
            gateway.playbackFailure = SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
            model.refresh(); settle()

            assertFalse(model.state.value.loading)
            assertFalse(model.state.value.loadingTracks)
            assertEquals(SpotifyFailure.RECONNECT_REQUIRED, model.state.value.failure)
            assertTrue(model.state.value.showAccountAction)
            gateway.trackGate!!.complete(Unit); settle()
            assertFalse(model.state.value.loadingTracks)
            assertTrue(model.state.value.showAccountAction)
        } finally {
            model.close()
        }
    }
}
