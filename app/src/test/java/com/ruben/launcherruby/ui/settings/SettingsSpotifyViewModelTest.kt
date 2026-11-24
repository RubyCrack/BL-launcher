package com.ruben.launcherruby.ui.settings

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.ruben.launcherruby.features.spotify.auth.*
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsSpotifyViewModelTest {
    private val user = SpotifyUserProfile("driver", "Conductor", "premium", null)
    private val store = mockk<SpotifyCredentialStore>()
    private val gateway = mockk<SpotifyAccountGateway>()
    private fun credentials(scopes: String = SpotifyConfig.SCOPES) = SpotifyCredentials("token", "refresh", scopes.split(' ').toSet(), Long.MAX_VALUE)

    @Test fun localAccountLoadsIdentityAndExplicitProbeRetainsIt() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = ViewModelStore()
        try {
            coEvery { store.read(any()) } returns credentials()
            coEvery { gateway.profile(any()) } returns user
            val probe = SpotifyPlaybackProbe("AC8257", null, true, true)
            coEvery { gateway.probe(any()) } returns probe
            val model = SettingsSpotifyViewModel(SpotifyAccountRepository(store, gateway))
            owner.put("spotify", model)
            model.loadLocal("PAPA"); advanceUntilIdle()
            assertEquals(user, (model.state.value as SpotifyConnectionState.Connected).user)
            coVerify(exactly = 0) { gateway.probe(any()) }
            model.probe("PAPA"); advanceUntilIdle()
            val checked = model.state.value as SpotifyConnectionState.Checked
            assertEquals(probe, checked.probe); assertEquals(user, checked.user)
        } finally { owner.clear(); Dispatchers.resetMain() }
    }
    @Test fun identityFailurePreservesConnectionAndOldAccountsDoNotRequestNewPermission() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = ViewModelStore()
        try {
            for (scopes in listOf(SpotifyConfig.SCOPES, SpotifyConfig.READ_SCOPES)) {
                coEvery { store.read(any()) } returns credentials(scopes)
                coEvery { gateway.profile(any()) } throws SpotifyRequestException(SpotifyFailure.NETWORK)
                val model = SettingsSpotifyViewModel(SpotifyAccountRepository(store, gateway))
                owner.put(scopes, model)
                model.loadLocal("PAPA"); advanceUntilIdle()
                assertTrue(model.state.value is SpotifyConnectionState.Connected)
                assertTrue(model.hasLocalAccount)
            }
            coVerify(exactly = 1) { gateway.profile(any()) }
        } finally { owner.clear(); Dispatchers.resetMain() }
    }
    @Test fun slowProfileKeepsLoadingUntilActionsCanRun() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = ViewModelStore()
        try {
            val gate = CompletableDeferred<SpotifyUserProfile>()
            coEvery { store.read(any()) } returns credentials()
            coEvery { gateway.profile(any()) } coAnswers { gate.await() }
            val model = SettingsSpotifyViewModel(SpotifyAccountRepository(store, gateway))
            owner.put("spotify", model)
            model.loadLocal("PAPA"); runCurrent()
            assertEquals(SpotifyConnectionState.LoadingLocal, model.state.value)
            gate.complete(user); advanceUntilIdle()
            assertEquals(user, (model.state.value as SpotifyConnectionState.Connected).user)
        } finally { owner.clear(); Dispatchers.resetMain() }
    }
    @Test fun acceptedConsentReturnsAfterFiveSecondsUnlessAlreadyResumedOrCancelled() = runBlocking {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            for (action in listOf("automatic", "resumed", "changed-profile", "cleared")) {
                val owner = ViewModelStore()
                var returns = 0
                var listener: SpotifyLoopbackCallbackServer? = null
                coEvery { store.read(any()) } returns credentials()
                coEvery { store.write(any(), any()) } just Runs
                coEvery { gateway.exchange(any()) } returns credentials()
                coEvery { gateway.profile(any()) } returns user
                val model = SettingsSpotifyViewModel(SpotifyAccountRepository(store, gateway),
                    sessionFactory = { SpotifyAuthSession(nowElapsedMs = { 1L }) },
                    serverFactory = { session -> SpotifyLoopbackCallbackServer(session, port = 0).also { listener = it } },
                    returnToSettings = { returns++ })
                owner.put("spotify", model)
                try {
                    model.connect("PAPA")
                    withTimeout(3000) {
                        while (model.state.value !is SpotifyConnectionState.AwaitingConsent) {
                            dispatcher.scheduler.runCurrent(); delay(5)
                        }
                    }
                    val awaiting = model.state.value as SpotifyConnectionState.AwaitingConsent
                    model.browserLaunchResult(awaiting.request.generation, true)
                    val state = java.net.URI(awaiting.request.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
                    withContext(Dispatchers.IO) {
                        java.net.Socket("127.0.0.1", listener!!.boundPort).use {
                            it.soTimeout = 2000
                            it.getOutputStream().write("GET /callback?$state&code=test HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray())
                            it.getInputStream().readBytes()
                        }
                    }
                    withTimeout(3000) {
                        while (model.state.value !is SpotifyConnectionState.Connected) {
                            dispatcher.scheduler.runCurrent(); delay(5)
                        }
                    }
                    dispatcher.scheduler.advanceTimeBy(4999); dispatcher.scheduler.runCurrent()
                    assertEquals(0, returns)
                    when (action) {
                        "resumed" -> model.onSettingsResumed()
                        "changed-profile" -> model.loadLocal("RUBEN")
                        "cleared" -> owner.clear()
                    }
                    dispatcher.scheduler.advanceTimeBy(1); dispatcher.scheduler.runCurrent()
                    assertEquals(action, if (action == "automatic") 1 else 0, returns)
                    dispatcher.scheduler.advanceTimeBy(5000); dispatcher.scheduler.runCurrent()
                    assertEquals(action, if (action == "automatic") 1 else 0, returns)
                } finally { owner.clear() }
            }
        } finally { Dispatchers.resetMain() }
    }
    @Test fun recoveredStorageReloadsTheSavedAccountWithoutAnotherConsent() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = ViewModelStore()
        try {
            coEvery { store.read(any()) } throws SpotifyRequestException(SpotifyFailure.STORAGE)
            val model = SettingsSpotifyViewModel(SpotifyAccountRepository(store, gateway))
            owner.put("spotify", model)
            model.loadLocal("PAPA"); advanceUntilIdle()
            assertEquals(SpotifyFailure.STORAGE, (model.state.value as SpotifyConnectionState.Failed).reason)
            coEvery { store.read(any()) } returns credentials()
            coEvery { gateway.profile(any()) } returns user
            model.loadLocal("PAPA"); advanceUntilIdle()
            assertEquals(user, (model.state.value as SpotifyConnectionState.Connected).user)
            assertTrue(model.hasLocalAccount)
            coVerify(exactly = 0) { gateway.exchange(any()) }
        } finally { owner.clear(); Dispatchers.resetMain() }
    }

    @Test fun lateIdentityCannotPublishOnAnotherProfile() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = ViewModelStore()
        try {
            val gate = CompletableDeferred<SpotifyUserProfile>()
            coEvery { store.read("PAPA") } returns credentials()
            coEvery { store.read("RUBEN") } returns null
            coEvery { gateway.profile(any()) } coAnswers { withContext(NonCancellable) { gate.await() } }
            val model = SettingsSpotifyViewModel(SpotifyAccountRepository(store, gateway))
            owner.put("spotify", model)
            model.loadLocal("PAPA"); runCurrent()
            model.loadLocal("RUBEN"); runCurrent()
            gate.complete(user); advanceUntilIdle()
            assertEquals(SpotifyConnectionState.Disconnected, model.state.value)
            assertFalse(model.hasLocalAccount)
        } finally { owner.clear(); Dispatchers.resetMain() }
    }

    @Test fun clearingWithoutConnectDoesNotInvalidateCacheOrGeneration() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = ViewModelStore()
        try {
            val invalidated = mutableListOf<String>()
            val accounts = SpotifyAccountRepository(store, gateway, onInvalidated = invalidated::add)
            coEvery { store.read(any()) } returns credentials()
            coEvery { gateway.profile(any()) } returns user
            val model = SettingsSpotifyViewModel(accounts)
            owner.put("spotify", model)
            model.loadLocal("PAPA"); advanceUntilIdle()
            val generationBeforeClear = accounts.generation("PAPA")
            owner.clear()
            assertEquals(generationBeforeClear, accounts.generation("PAPA"))
            assertTrue(invalidated.isEmpty())
        } finally { owner.clear(); Dispatchers.resetMain() }
    }

    @Test fun clearingPendingConnectInvalidatesGenerationAndClosesListener() = runBlocking {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val owner = ViewModelStore()
        var model: SettingsSpotifyViewModel? = null
        try {
            val invalidated = mutableListOf<String>()
            val accounts = SpotifyAccountRepository(store, gateway, onInvalidated = invalidated::add)
            var listener: SpotifyLoopbackCallbackServer? = null
            model = SettingsSpotifyViewModel(
                accounts,
                sessionFactory = { SpotifyAuthSession(nowElapsedMs = { 1L }) },
                serverFactory = { session -> SpotifyLoopbackCallbackServer(session, port = 0).also { listener = it } }
            )
            owner.put("spotify", model)
            model.connect("PAPA")
            withTimeout(3000) {
                while (model.state.value !is SpotifyConnectionState.AwaitingConsent) {
                    dispatcher.scheduler.runCurrent(); delay(5)
                }
            }
            val generationDuringConnect = accounts.generation("PAPA")
            invalidated.clear()
            owner.clear()
            assertEquals(generationDuringConnect + 1, accounts.generation("PAPA"))
            assertEquals(listOf("PAPA"), invalidated)
            val socket = listener!!.javaClass.getDeclaredField("listener").apply { isAccessible = true }
                .get(listener) as java.net.ServerSocket
            assertTrue(socket.isClosed)
        } finally {
            owner.clear()
            val scopeJob = model?.viewModelScope?.coroutineContext?.get(Job)
            if (scopeJob != null) {
                withTimeoutOrNull(3000) {
                    while (!scopeJob.isCompleted) {
                        dispatcher.scheduler.runCurrent()
                        delay(5)
                    }
                }
            }
            dispatcher.scheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun browserLaunchArmsReturnAndCancelOrResumeClearsIt() = runBlocking {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val owner = ViewModelStore()
        var model: SettingsSpotifyViewModel? = null
        try {
            coEvery { store.read(any()) } returns null
            val accounts = SpotifyAccountRepository(store, gateway)
            model = SettingsSpotifyViewModel(
                accounts,
                sessionFactory = { SpotifyAuthSession(nowElapsedMs = { 1L }) },
                serverFactory = { session -> SpotifyLoopbackCallbackServer(session, port = 0) }
            )
            owner.put("spotify", model)
            assertFalse(SpotifyReturnActivity.consumePendingReturn())

            model.connect("PAPA")
            withTimeout(3000) {
                while (model.state.value !is SpotifyConnectionState.AwaitingConsent) {
                    dispatcher.scheduler.runCurrent(); delay(5)
                }
            }
            val awaiting = model.state.value as SpotifyConnectionState.AwaitingConsent
            model.browserLaunchResult(awaiting.request.generation, true)
            assertTrue(SpotifyReturnActivity.consumePendingReturn())

            SpotifyReturnActivity.armPendingReturn()
            model.onSettingsResumed()
            assertFalse(SpotifyReturnActivity.consumePendingReturn())

            SpotifyReturnActivity.armPendingReturn()
            model.cancelAuthorization()
            assertFalse(SpotifyReturnActivity.consumePendingReturn())
        } finally {
            owner.clear()
            SpotifyReturnActivity.clearPendingReturn()
            val scopeJob = model?.viewModelScope?.coroutineContext?.get(Job)
            if (scopeJob != null) {
                withTimeoutOrNull(3000) {
                    while (!scopeJob.isCompleted) {
                        dispatcher.scheduler.runCurrent()
                        delay(5)
                    }
                }
            }
            dispatcher.scheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }
}
