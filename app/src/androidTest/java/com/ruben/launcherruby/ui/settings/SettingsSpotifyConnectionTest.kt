package com.ruben.launcherruby.ui.settings

import android.graphics.drawable.BitmapDrawable
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.features.spotify.auth.*
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.TabFunctionsMusicPlaybackBinding
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.ui.common.SpotifyIconResolver
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsSpotifyConnectionTest {
    @Test fun musicConnectionPageFitsLightAndDarkThemes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val profiles = ProfilePrefsManager(instrumentation.targetContext)
        val original = profiles.getNullableString(Prefs.Key.UI_THEME)
        try {
            for (theme in listOf("Light", "Dark")) {
                profiles.putString(Prefs.Key.UI_THEME, theme)
                ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        activity.javaClass.getDeclaredMethod("mostrarSeccionFunctions", String::class.java).apply { isAccessible = true }.invoke(activity, "music")
                    }
                    androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.btnSpotifyConnect))
                        .perform(androidx.test.espresso.action.ViewActions.scrollTo())
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()))
                    scenario.onActivity { activity ->
                        for (id in listOf(R.id.btnSpotifyConnect, R.id.btnSpotifyProbe, R.id.btnSpotifyDisconnect)) {
                            val button = activity.findViewById<android.widget.TextView>(id)
                            assertTrue(button.height >= 64 * activity.resources.displayMetrics.density)
                            assertTrue(button.width > 0)
                        }
                        assertSettingsSpotifyIcon(activity, theme)
                        if (theme == "Light") {
                            val visualThemeRefresh = activity.javaClass
                                .getDeclaredMethod("applySettingsVisualTheme")
                                .apply { isAccessible = true }
                            listOf(
                                "Light", "Dark", "Sky Glass", "Rose Dusk", "Arctic Drive",
                                "Emerald Night", "Midnight Drive", "Sport Red", "Cyber Purple"
                            ).forEach { selectedTheme ->
                                profiles.putString(Prefs.Key.UI_THEME, selectedTheme)
                                visualThemeRefresh.invoke(activity)
                                assertSettingsSpotifyIcon(activity, selectedTheme)
                            }
                            profiles.putString(Prefs.Key.UI_THEME, theme)
                            visualThemeRefresh.invoke(activity)
                        }
                    }
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                        "screencap -p /sdcard/Download/BL-spotify-settings-$theme.png")).use { it.readBytes() }
                }
            }
        } finally {
            if (original == null) profiles.remove(Prefs.Key.UI_THEME) else profiles.putString(Prefs.Key.UI_THEME, original)
        }
    }

    @Test fun accountShortcutOpensMusicTabDirectlyAndSurvivesRecreation() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val intent=android.content.Intent(context,SettingsActivity::class.java)
            .putExtra("settings_section","functions").putExtra("settings_tab","music")
        ActivityScenario.launch<SettingsActivity>(intent).use { scenario ->
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.btnSpotifyConnect))
                .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()))
            scenario.recreate()
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.btnSpotifyConnect))
                .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()))
        }
    }

    private fun assertSettingsSpotifyIcon(activity: SettingsActivity, theme: String) {
        val logo = activity.findViewById<android.widget.ImageView>(R.id.imgSpotifyLogo)
        val expectedSize = (36 * activity.resources.displayMetrics.density).toInt()
        assertEquals(expectedSize, logo.width)
        assertEquals(expectedSize, logo.height)
        assertEquals(android.widget.ImageView.ScaleType.FIT_CENTER, logo.scaleType)
        assertNull(logo.imageTintList)
        assertNull(logo.colorFilter)
        val expectedResource = SpotifyIconResolver.drawableFor("com.spotify.music", theme)!!
        val expected = activity.resources.getDrawable(expectedResource, activity.theme) as BitmapDrawable
        val actual = logo.drawable as BitmapDrawable
        assertTrue(actual.bitmap.sameAs(expected.bitmap))
    }

    private class Store : SpotifyCredentialStore {
        var saved: SpotifyCredentials? = null
        override suspend fun read(profileId: String) = saved
        override suspend fun write(profileId: String, credentials: SpotifyCredentials) { saved = credentials }
        override suspend fun clear(profileId: String) { saved = null }
    }
    private class Gateway : SpotifyAccountGateway {
        var calls = 0
        override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials = error("no callback expected")
        override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials = error("no refresh expected")
        override suspend fun profile(accessToken: String): SpotifyUserProfile = SpotifyUserProfile("test-user", "Conductor", null, null)
        override suspend fun probe(accessToken: String): SpotifyPlaybackProbe { calls++; return SpotifyPlaybackProbe(null, null, false, false) }
    }
    @Test fun bindingMusicControlsStartsNoNetwork() {
        val gateway = Gateway()
        val model = SettingsSpotifyViewModel(SpotifyAccountRepository(Store(), gateway))
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val guard = DrivingActionGuard(activity)
                val controller = SettingsSpotifyController(activity, ProfilePrefsManager(activity), activity.lifecycleScope, model, guard)
                val binding = TabFunctionsMusicPlaybackBinding.inflate(activity.layoutInflater)
                controller.bind(binding)
                val collector = controller.onShow(binding)
                assertEquals(0, gateway.calls)
                assertEquals(64, (binding.btnSpotifyConnect.layoutParams.height / activity.resources.displayMetrics.density).toInt())
                collector.cancel(); controller.close(); guard.close()
            }
        }
        val owner = ViewModelStore()
        onMain { owner.put("spotify", model); owner.clear() }
    }
    @Test fun localReadsNeverQueryAndProbeIsExplicit() = runBlocking {
        val store = Store().apply { saved = SpotifyCredentials("fake", "fake-refresh", SpotifyConfig.SCOPES.split(' ').toSet(), Long.MAX_VALUE) }
        val gateway = Gateway()
        val repository = SpotifyAccountRepository(store, gateway)
        val model = SettingsSpotifyViewModel(repository)
        val owner = ViewModelStore()
        onMain { owner.put("spotify", model); model.loadLocal("PAPA") }
        try {
            withTimeout(2000) { model.state.first { it is SpotifyConnectionState.Connected } }
            assertEquals(0, gateway.calls)
            onMain { model.probe("PAPA") }
            val result = withTimeout(2000) { model.state.first { it is SpotifyConnectionState.Checked } } as SpotifyConnectionState.Checked
            assertFalse(result.probe.available)
            assertEquals(1, gateway.calls)
        } finally { onMain { owner.clear() } }
    }
    @Test fun doubleConnectNoBrowserAndFinalDestructionCloseListener() = runBlocking {
        val repo = SpotifyAccountRepository(Store(), Gateway())
        var starts = 0
        var listener: SpotifyLoopbackCallbackServer? = null
        val model = SettingsSpotifyViewModel(repo, serverFactory = { session ->
            starts++; SpotifyLoopbackCallbackServer(session, port = 0).also { listener = it }
        })
        val owner = ViewModelStore()
        onMain { owner.put("spotify", model); model.connect("RUBEN"); model.connect("RUBEN") }
        val awaiting = withTimeout(3000) { model.state.first { it is SpotifyConnectionState.AwaitingConsent } } as SpotifyConnectionState.AwaitingConsent
        assertEquals(1, starts)
        onMain { model.browserLaunchResult(awaiting.request.generation, false) }
        val result = withTimeout(2000) { model.state.first { it is SpotifyConnectionState.Failed } } as SpotifyConnectionState.Failed
        assertEquals(SpotifyFailure.NO_BROWSER, result.reason)
        val socket = listener!!.javaClass.getDeclaredField("listener").apply { isAccessible = true }
            .get(listener) as java.net.ServerSocket
        assertTrue("Cancellation closes the listener immediately", socket.isClosed)
        // Android can briefly complete a loopback handshake while the blocked accept unwinds.
        withTimeout(2000) {
            while (withContext(Dispatchers.IO) {
                runCatching {
                    java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", listener!!.boundPort), 100) }
                }.isSuccess
            }) delay(10)
        }
        onMain {
            model.loadLocal("RUBEN")
            assertEquals(SpotifyFailure.NO_BROWSER, (model.state.value as? SpotifyConnectionState.Failed)?.reason)
        }
        onMain { owner.clear() }
    }
    @Test fun consentSurvivesPauseAndRecreationWithoutReopeningBrowser() = runBlocking {
        val repo = SpotifyAccountRepository(Store(), Gateway())
        var listener: SpotifyLoopbackCallbackServer? = null
        val model = SettingsSpotifyViewModel(repo, serverFactory = { session ->
            SpotifyLoopbackCallbackServer(session, port = 0).also { listener = it }
        })
        val owner = ViewModelStore()
        onMain { owner.put("spotify", model) }
        var openings = 0
        val browserOpened = CompletableDeferred<Unit>()
        var controller: SettingsSpotifyController? = null
        var guard: DrivingActionGuard? = null
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            fun attach() = scenario.onActivity { activity ->
                val profiles = ProfilePrefsManager(activity)
                guard = DrivingActionGuard(activity)
                controller = SettingsSpotifyController(activity, profiles, activity.lifecycleScope, model, guard!!,
                    openBrowser = { openings++; browserOpened.complete(Unit); true })
                controller!!.onShow(TabFunctionsMusicPlaybackBinding.inflate(activity.layoutInflater))
            }
            try {
                attach()
                try { withTimeout(3000) { model.state.first { it == SpotifyConnectionState.Disconnected } } }
                catch (failure: TimeoutCancellationException) { throw AssertionError("local state: ${model.state.value.javaClass.simpleName}", failure) }
                scenario.onActivity { model.connect(ProfilePrefsManager(it).activeProfile) }
                withTimeout(3000) { browserOpened.await() }
                onMain { assertEquals(SpotifyConnectionState.Authorizing, model.state.value); assertEquals(1, openings) }
                scenario.onActivity { controller!!.onPause() }
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                assertEquals(SpotifyConnectionState.Authorizing, model.state.value)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                scenario.onActivity { controller!!.close(); guard!!.close() }
                scenario.recreate()
                attach()
                assertEquals(1, openings)
                assertEquals(SpotifyConnectionState.Authorizing, model.state.value)
                onMain { owner.clear() }
                val socket = listener!!.javaClass.getDeclaredField("listener").apply { isAccessible = true }
            .get(listener) as java.net.ServerSocket
        assertTrue("Cancellation closes the listener immediately", socket.isClosed)
        // Android can briefly complete a loopback handshake while the blocked accept unwinds.
        withTimeout(2000) {
            while (withContext(Dispatchers.IO) {
                runCatching {
                    java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", listener!!.boundPort), 100) }
                }.isSuccess
            }) delay(10)
        }
            } finally { scenario.onActivity { controller?.close(); guard?.close() }; onMain { owner.clear() } }
        }
    }
    @Test fun validAndroidCallbackStoresAccountWithoutProbingPlayback() = runBlocking {
        val store = Store()
        val gateway = object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials {
                assertEquals("RUBEN", callback.profileId)
                return SpotifyCredentials("new-account", "fake-refresh", SpotifyConfig.SCOPES.split(' ').toSet(), Long.MAX_VALUE)
            }
            override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials = error("unexpected refresh")
            override suspend fun profile(accessToken: String): SpotifyUserProfile = SpotifyUserProfile("test-user", "Conductor", null, null)
            override suspend fun probe(accessToken: String): SpotifyPlaybackProbe = error("automatic probe forbidden")
        }
        var listener: SpotifyLoopbackCallbackServer? = null
        val model = SettingsSpotifyViewModel(SpotifyAccountRepository(store, gateway), serverFactory = { session ->
            SpotifyLoopbackCallbackServer(session, port = 0).also { listener = it }
        })
        val owner = ViewModelStore()
        onMain { owner.put("spotify", model); model.connect("RUBEN") }
        try {
            val awaiting = withTimeout(3000) { model.state.first { it is SpotifyConnectionState.AwaitingConsent } } as SpotifyConnectionState.AwaitingConsent
            onMain { model.browserLaunchResult(awaiting.request.generation, true) }
            val state = java.net.URI(awaiting.request.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
            withContext(Dispatchers.IO) {
                java.net.Socket("127.0.0.1", listener!!.boundPort).use {
                    it.soTimeout = 2000
                    it.getOutputStream().write("GET /callback?$state&code=fake-code&scope=playlist-read-private HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray())
                    assertFalse(it.getInputStream().readBytes().toString(Charsets.UTF_8).contains("fake-code"))
                }
            }
            withTimeout(3000) { model.state.first { it is SpotifyConnectionState.Connected } }
            assertEquals("new-account", store.saved?.accessToken)
        } finally { onMain { owner.clear() } }
    }
    @Test fun acceptedConsentReturnsFromBackgroundToSettingsAfterFiveSeconds(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = Store()
        val gateway = object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted) =
                SpotifyCredentials("test", "refresh", SpotifyConfig.SCOPES.split(' ').toSet(), Long.MAX_VALUE)
            override suspend fun refresh(previous: SpotifyCredentials) = error("unexpected refresh")
            override suspend fun profile(accessToken: String) = SpotifyUserProfile("driver", "Conductor", null, null)
            override suspend fun probe(accessToken: String) = error("unexpected probe")
        }
        val owner = ViewModelStore()
        lateinit var model: SettingsSpotifyViewModel
        onMain {
            model = SettingsSpotifyViewModel.Factory(SpotifyAccountRepository(store, gateway), context)
                .create(SettingsSpotifyViewModel::class.java)
            owner.put("return", model)
        }
        val settings = android.content.Intent(context, SettingsActivity::class.java)
            .putExtra("settings_section", "functions").putExtra("settings_tab", "music")
        ActivityScenario.launch<SettingsActivity>(settings).use { scenario ->
            fun settingsResumed(): Boolean {
                var resumed = false
                onMain {
                    resumed = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).any { it is SettingsActivity }
                }
                return resumed
            }
            try {
                onMain { model.connect("RUBEN") }
                val awaiting = withTimeout(3000) { model.state.first { it is SpotifyConnectionState.AwaitingConsent } }
                    as SpotifyConnectionState.AwaitingConsent
                onMain { model.browserLaunchResult(awaiting.request.generation, true) }
                scenario.onActivity { it.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) }
                withTimeout(3000) { while (settingsResumed()) delay(20) }
                val state = java.net.URI(awaiting.request.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
                val started = android.os.SystemClock.elapsedRealtime()
                withContext(Dispatchers.IO) {
                    java.net.Socket("127.0.0.1", 8888).use {
                        it.soTimeout = 2000
                        it.getOutputStream().write("GET /callback?$state&code=test HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray())
                        it.getInputStream().readBytes()
                    }
                }
                delay(1000)
                assertFalse("Returned before the countdown", settingsResumed())
                withTimeout(10_000) { while (!settingsResumed()) delay(50) }
                assertTrue(android.os.SystemClock.elapsedRealtime() - started >= 4900)
                scenario.onActivity { assertTrue(it.findViewById<android.view.View>(R.id.btnSpotifyConnect).isShown) }
            } finally { onMain { owner.clear() } }
        }
    }
    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)
}
