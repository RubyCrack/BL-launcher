package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.spotify.auth.*
import com.ruben.launcherruby.features.spotify.data.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeSpotifyQueueModelTest {
    private fun TestScope.settle() { runCurrent() }
    @Test fun queueExposesTheRemoteCommandDestination() = runTest {
        val fixtures = SpotifyLibraryRepositoryTest()
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply {
            context = SpotifyPlaybackContext(true, true, null, deviceName = "Móvil")
        }
        val accounts = fixtures.accounts()
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA", SpotifyLibraryTab.QUEUE); settle()
        assertEquals("Móvil", model.state.value.deviceName)
        model.close()
        assertNull(model.state.value.deviceName)
    }

    @Test fun queueIsLoadedOnlyWhenSelectedAndDoesNotPoll() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); assertEquals(0,gateway.queueCalls)
        model.switchTab(SpotifyLibraryTab.QUEUE); settle(); assertEquals(1,gateway.queueCalls)
        assertEquals("Actual",model.state.value.queue!!.current!!.title)
        model.open("PAPA",SpotifyLibraryTab.QUEUE); model.loadMore(); settle(); assertEquals(1,gateway.queueCalls)
        assertEquals(1,gateway.playbackCalls); model.close()
    }
    @Test fun emptyQueueAndMissingCurrentSongAreSuccessfulReadResults() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway().apply { queueValue=SpotifyQueue(null,emptyList()) }
        val accounts=SpotifyLibraryRepositoryTest().accounts(); val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA",SpotifyLibraryTab.QUEUE); settle()
        assertNotNull(model.state.value.queue); assertNull(model.state.value.failure); assertFalse(model.state.value.canPlay)
        model.skipNext(); settle(); assertEquals(0,gateway.skips); model.close()
    }
    @Test fun readOnlyAccountCanReadQueueButCannotSkip() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts(SpotifyConfig.READ_SCOPES)
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA",SpotifyLibraryTab.QUEUE); settle(); assertEquals(1,gateway.queueCalls)
        assertTrue(model.state.value.showAccountAction); model.skipNext(); settle(); assertEquals(0,gateway.skips); model.close()
    }
    @Test fun disconnectedAccountKeepsAccountActionWithoutNetworkCalls() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts(connected=false)
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA",SpotifyLibraryTab.QUEUE); settle()
        assertTrue(model.state.value.visible); assertTrue(model.state.value.showAccountAction)
        assertEquals(SpotifyFailure.RECONNECT_REQUIRED,model.state.value.failure); assertEquals(0,gateway.queueCalls); model.close()
    }
    @Test fun oneSkipReadsQueueOnceAndDoubleTouchDoesNotDuplicateCommand() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway().apply { skipGate=CompletableDeferred() }
        val accounts=SpotifyLibraryRepositoryTest().accounts(); val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA",SpotifyLibraryTab.QUEUE); settle(); model.skipNext(); model.skipNext(); settle()
        assertEquals(1,gateway.skips); assertTrue(model.state.value.sending)
        gateway.queueValue=SpotifyQueue(SpotifyQueueItem("Nueva","Artista"),listOf(SpotifyQueueItem("Después","Artista")))
        gateway.skipGate!!.complete(Unit); settle()
        assertEquals(2,gateway.queueCalls); assertEquals("Nueva",model.state.value.queue!!.current!!.title)
        assertTrue(model.state.value.skipAccepted); assertFalse(model.state.value.loading); model.close()
    }
    @Test fun failedReadAfterAcceptedSkipNeverResendsThatSkip() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA",SpotifyLibraryTab.QUEUE); settle(); gateway.queueFailure=SpotifyRequestException(SpotifyFailure.NETWORK)
        model.skipNext(); settle(); model.skipNext(); settle()
        assertEquals(1,gateway.skips); assertTrue(model.state.value.skipAccepted); assertTrue(model.state.value.showPreviousData)
        assertEquals("Actual",model.state.value.queue!!.current!!.title); assertFalse(model.state.value.canPlay)
        gateway.queueFailure=null; model.refresh(); settle()
        assertEquals(1,gateway.skips); assertEquals(3,gateway.queueCalls); assertNull(model.state.value.failure); model.close()
    }
    @Test fun failedSkipDoesNotClaimSuccessOrReadQueueAgain() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=SpotifyLibraryRepositoryTest().accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA",SpotifyLibraryTab.QUEUE); settle(); gateway.skipFailure=SpotifyRequestException(SpotifyFailure.NO_ACTIVE_DEVICE)
        model.skipNext(); settle(); model.skipNext(); settle()
        assertEquals(1,gateway.skips); assertEquals(1,gateway.queueCalls); assertFalse(model.state.value.skipAccepted)
        assertEquals(SpotifyFailure.NO_ACTIVE_DEVICE,model.state.value.failure); model.close()
    }
    @Test fun changingTabCancelsLateQueueWithoutClosingThePanel() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway().apply { queueGate=CompletableDeferred() }
        val accounts=SpotifyLibraryRepositoryTest().accounts(); val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA",SpotifyLibraryTab.QUEUE); settle(); model.switchTab(SpotifyLibraryTab.PLAYLISTS); settle()
        gateway.queueGate!!.complete(Unit); settle()
        assertTrue(model.state.value.visible); assertEquals(SpotifyLibraryTab.PLAYLISTS,model.state.value.tab)
        assertNull(model.state.value.queue); assertEquals(20,model.state.value.rows.size); model.close()
    }
    @Test fun closingOrChangingAccountDropsPendingQueueAndSkipResults() = runTest {
        val gateway=SpotifyLibraryRepositoryTest.Gateway().apply { skipGate=CompletableDeferred() }
        val accounts=SpotifyLibraryRepositoryTest().accounts(); val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA",SpotifyLibraryTab.QUEUE); settle(); model.skipNext(); settle(); model.close()
        gateway.skipGate!!.complete(Unit); settle(); assertFalse(model.state.value.visible); assertFalse(model.state.value.skipAccepted)
        model.open("RUBEN",SpotifyLibraryTab.QUEUE); settle(); assertEquals(2,gateway.queueCalls)
        accounts.invalidatePending("RUBEN"); settle(); assertFalse(model.state.value.visible); model.close()
    }

    @Test fun reconnectRequiredDuringReadQueueKeepsPopupOpenWithAccountAction() = runTest {
        val tokens = mutableMapOf("PAPA" to SpotifyCredentials("fake", "refresh", SpotifyConfig.SCOPES.split(' ').toSet(), Long.MAX_VALUE))
        val accounts = SpotifyAccountRepository(object : SpotifyCredentialStore {
            override suspend fun read(profileId: String) = tokens[profileId]
            override suspend fun write(profileId: String, credentials: SpotifyCredentials) { tokens[profileId] = credentials }
            override suspend fun clear(profileId: String) { tokens.remove(profileId) }
        }, object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials = error("unexpected exchange")
            override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials = throw SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
            override suspend fun profile(accessToken: String): SpotifyUserProfile = SpotifyUserProfile("test-user", "Conductor", null, null)
            override suspend fun probe(accessToken: String): SpotifyPlaybackProbe = error("unexpected probe")
        })
        val gateway = SpotifyLibraryRepositoryTest.Gateway().apply {
            queueGate = CompletableDeferred()
            playbackFailure = SpotifyRequestException(SpotifyFailure.RECONNECT_REQUIRED)
        }
        val model = HomeSpotifyLibraryModel(this, SpotifyLibraryRepository(accounts, gateway), accounts)
        model.open("PAPA", SpotifyLibraryTab.QUEUE); settle()
        assertTrue(model.state.value.visible)
        assertEquals(SpotifyFailure.RECONNECT_REQUIRED, model.state.value.failure)
        assertTrue(model.state.value.showAccountAction)
        assertFalse(model.state.value.loading)
        assertFalse(model.state.value.canPlay)
        model.close()
    }
}
