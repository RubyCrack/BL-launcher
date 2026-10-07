package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.spotify.data.*
import com.ruben.launcherruby.features.spotify.auth.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class HomeSpotifyLibraryModelTest {
    private suspend fun settle() { repeat(20) { yield() } }
    @Test fun openIsExplicitAndFiveRowPaginationReusesTwentyItems() = runBlocking {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        assertTrue(gateway.offsets.isEmpty())
        model.open("PAPA"); model.open("PAPA"); settle()
        assertEquals(5,model.state.value.rows.size); assertEquals(listOf(0),gateway.offsets)
        repeat(3) { model.next(); settle() }; assertEquals(listOf(0),gateway.offsets)
        model.next(); settle(); assertEquals(listOf(0,20),gateway.offsets); assertEquals("Playlist 20",model.state.value.rows.first()!!.name)
        model.close()
    }
    @Test fun closeAndProfileChangeDoNotPublishLateResponses() = runBlocking {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway().apply { gate=CompletableDeferred() }; val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); model.close(); gateway.gate!!.complete(Unit); settle()
        assertFalse(model.state.value.visible); assertTrue(model.state.value.rows.isEmpty())
        model.open("RUBEN"); settle(); assertEquals(5,model.state.value.rows.size); model.close()
    }
    @Test fun acceptedSelectionClosesOnceAndDoubleTouchDoesNotDuplicateCommand() = runBlocking {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); val id=model.state.value.rows.first()!!.id
        model.select(id); model.select(id); settle()
        assertEquals(1,gateway.plays); assertFalse(model.state.value.visible); assertTrue(model.state.value.selectionAccepted)
        model.close(); model.open("PAPA"); settle(); assertFalse(model.state.value.selectionAccepted); model.close()
    }
    @Test fun identityChangeClosesIdleMenuImmediately() = runBlocking {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); assertTrue(model.state.value.visible)
        accounts.invalidatePending("PAPA"); settle(); assertFalse(model.state.value.visible); model.close()
    }
    @Test fun readOnlyAccountShowsReconnectWhileKeepingReadablePlaylists() = runBlocking {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts(SpotifyConfig.READ_SCOPES)
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); assertEquals(5,model.state.value.rows.size)
        assertTrue(model.state.value.showAccountAction); assertFalse(model.state.value.canPlay)
        model.select(model.state.value.rows.first()!!.id); settle(); assertEquals(0,gateway.plays); model.close()
    }
    @Test fun failedRefreshPreservesPreviousDataAndDoesNotRetryAutomatically() = runBlocking {
        val fixtures=SpotifyLibraryRepositoryTest(); val gateway=SpotifyLibraryRepositoryTest.Gateway(); val accounts=fixtures.accounts()
        val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
        model.open("PAPA"); settle(); gateway.failure=SpotifyRequestException(SpotifyFailure.NETWORK)
        model.refresh(); model.refresh(); settle()
        assertEquals(SpotifyFailure.NETWORK,model.state.value.failure); assertTrue(model.state.value.showPreviousData)
        assertEquals(5,model.state.value.rows.size); assertFalse(model.state.value.canPlay); assertEquals(listOf(0,0),gateway.offsets); model.close()
    }
}
