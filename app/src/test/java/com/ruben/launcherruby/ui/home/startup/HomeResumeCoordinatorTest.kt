package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.features.maps.navigation.NavigationState
import com.ruben.launcherruby.ui.home.navigation.HomeNavigationPresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeResumeCoordinatorTest {
    @Test fun changedDashboardCanReplaceItsPresentationAndResumeWithoutRecreation() {
        val port = RecordingPort().apply {
            dashboardChanged = true
            replacementSucceeded = true
            profileOnDisk = "RUBEN"
        }
        assertEquals(HomeResumeResult.RESUMED, HomeResumeCoordinator(port).resume())
        assertTrue(port.calls.indexOf("manager_profile") < port.calls.indexOf("replace_dashboard"))
        assertTrue(port.calls.indexOf("replace_dashboard") < port.calls.indexOf("begin"))
        assertEquals(listOf("RUBEN", "RUBEN"), port.restoredProfiles)
        assertEquals(1, port.calls.count { it == "replace_dashboard" })
    }

    @Test fun replacedDashboardStillReadsLiveReverseBeforeRestoringMotion() {
        val port = RecordingPort().apply {
            dashboardChanged = true
            replacementSucceeded = true
            reverse = true
        }
        assertEquals(HomeResumeResult.RESUMED, HomeResumeCoordinator(port).resume())
        assertFalse(port.mapRunning)
        assertFalse("map_resume" in port.calls)
        assertTrue(port.calls.indexOf("replace_dashboard") < port.calls.indexOf("reverse_snapshot"))
        assertEquals(1, port.calls.count { it == "reverse_suppression" })
    }

    @Test
    fun restoresOnlyCompletedStages() {
        val expected = mapOf(
            HomeStartupResumeMode.INITIAL to emptyList(),
            HomeStartupResumeMode.RESTORE_ESSENTIALS to listOf("essentials"),
            HomeStartupResumeMode.RESTORE_SECONDARY to listOf("essentials", "secondary"),
            HomeStartupResumeMode.WARM to listOf("essentials", "secondary", "warm")
        )
        expected.forEach { (mode, stages) ->
            val port = RecordingPort().apply { this.mode = mode }
            assertEquals(HomeResumeResult.RESUMED, HomeResumeCoordinator(port).resume())
            assertEquals(stages, port.calls.filter { it in listOf("essentials", "secondary", "warm") })
            assertEquals(1, port.calls.count { it == "telemetry_source" })
            assertEquals(1, port.calls.count { it == "album_resume" })
            assertEquals(mode == HomeStartupResumeMode.WARM, "album_reapply" in port.calls)
        }
    }

    @Test
    fun retainedManagerUsesNewProfileBeforeRestorationAndRegistration() {
        val port = RecordingPort().apply { profileOnDisk = "RUBEN" }
        val coordinator = HomeResumeCoordinator(port)
        assertTrue(coordinator.registerTelemetryIfReady(true))
        assertEquals("RUBEN", port.registeredProfile)
        assertEquals(HomeResumeResult.RESUMED, coordinator.resume())
        assertEquals(listOf("RUBEN", "RUBEN"), port.restoredProfiles)
        assertTrue(port.calls.indexOf("manager_profile") < port.calls.indexOf("essentials"))
    }

    @Test
    fun coldStartDoesNotCreateManagersOrRegisterBeforeEssentials() {
        val port = RecordingPort()
        assertFalse(HomeResumeCoordinator(port).registerTelemetryIfReady(false))
        assertTrue(port.calls.isEmpty())
    }

    @Test
    fun unavailablePresentationReplacementReturnsBeforeResourceActivation() {
        val port = RecordingPort().apply { dashboardChanged = true }
        assertEquals(HomeResumeResult.RECREATE, HomeResumeCoordinator(port).resume())
        assertEquals(listOf("manager_profile", "dashboard", "replace_dashboard"), port.calls)
    }

    @Test
    fun unavailableHostDoesNoWork() {
        val port = RecordingPort().apply { available = false }
        val coordinator = HomeResumeCoordinator(port)
        assertEquals(HomeResumeResult.DEFERRED, coordinator.resume())
        assertFalse(coordinator.registerTelemetryIfReady(true))
        assertTrue(port.calls.isEmpty())
    }

    @Test
    fun syncFailureDefersWithoutActivationAndRetriesProfileOnNextResume() {
        val port = RecordingPort().apply { failSync = true }
        val coordinator = HomeResumeCoordinator(port)
        coordinator.markProfileRefreshPending()
        assertEquals(HomeResumeResult.DEFERRED, coordinator.resume())
        assertFalse("begin" in port.calls)
        assertFalse("map_resume" in port.calls)
        assertEquals(1, port.failures)
        port.failSync = false
        assertEquals(HomeResumeResult.RESUMED, coordinator.resume())
        assertEquals(1, port.calls.count { it == "profile_album" })
        coordinator.resume()
        assertEquals(1, port.calls.count { it == "profile_album" })
    }

    @Test
    fun registrationFailureDoesNotConnectAndCanRetry() {
        val port = RecordingPort().apply { failSync = true }
        val coordinator = HomeResumeCoordinator(port)
        assertFalse(coordinator.registerTelemetryIfReady(true))
        assertNull(port.registeredProfile)
        port.failSync = false
        assertTrue(coordinator.registerTelemetryIfReady(true))
    }

    @Test
    fun pendingProfileRefreshUsesPreferencesThenThemeThenAlbumOnceInEveryMode() {
        HomeStartupResumeMode.entries.forEach { mode ->
            val port = RecordingPort().apply { this.mode = mode }
            val coordinator = HomeResumeCoordinator(port)
            coordinator.markProfileRefreshPending()
            coordinator.resume()
            assertEquals(1, port.calls.count { it == "preferences" })
            assertEquals(1, port.calls.count { it == "theme" })
            assertEquals(1, port.calls.count { it == "profile_album" })
            assertTrue(port.calls.indexOf("preferences") < port.calls.indexOf("theme"))
            assertTrue(port.calls.indexOf("theme") < port.calls.indexOf("profile_album"))
            assertTrue(port.calls.indexOf("profile_album") < port.calls.indexOf("album_resume"))
            coordinator.resume()
            assertEquals(1, port.calls.count { it == "profile_album" })
        }
    }

    @Test
    fun failedPendingAlbumNotificationRemainsPendingForNextRealResume() {
        val port = RecordingPort().apply { failAlbumProfile = true }
        val coordinator = HomeResumeCoordinator(port)
        coordinator.markProfileRefreshPending()
        assertEquals(HomeResumeResult.DEFERRED, coordinator.resume())
        assertFalse("album_resume" in port.calls)
        port.failAlbumProfile = false
        assertEquals(HomeResumeResult.RESUMED, coordinator.resume())
        assertEquals(2, port.calls.count { it == "profile_album" })
    }

    @Test
    fun persistentReverseKeepsMapPausedInEveryModeWithoutANewEmission() {
        HomeStartupResumeMode.entries.forEach { mode ->
            val port = RecordingPort().apply { this.mode = mode; reverse = true }
            val coordinator = HomeResumeCoordinator(port)
            repeat(2) { assertEquals(HomeResumeResult.RESUMED, coordinator.resume()) }
            assertFalse(port.mapRunning)
            assertFalse("map_resume" in port.calls)
            assertEquals(2, port.calls.count { it == "reverse_suppression" })
            assertTrue(port.calls.indexOf("reverse_snapshot") < port.calls.indexOf("begin"))
        }
    }

    @Test
    fun returningAfterReverseEndsUsesLatestSignalInsteadOfCachedTransition() {
        val port = RecordingPort().apply { reverse = true }
        val coordinator = HomeResumeCoordinator(port)
        coordinator.resume()
        port.reverse = false
        coordinator.resume()
        assertTrue(port.mapRunning)
        assertEquals(1, port.calls.count { it == "map_resume" })
    }

    @Test
    fun activeNavigationSurvivesPauseWithoutStopOrNewPublication() {
        val port = RecordingPort()
        val coordinator = HomeResumeCoordinator(port)
        coordinator.resume()
        coordinator.resume()
        assertTrue(requireNotNull(port.navigationModel).cardVisible)
        assertEquals("Calle Mayor", port.navigationModel?.instruction)
        port.navigation = NavigationState.State()
        coordinator.resume()
        assertFalse(requireNotNull(port.navigationModel).cardVisible)
    }

    @Test
    fun reverseSuppressionFailureDefersAndReportsInsteadOfCrashingResume() {
        val port = RecordingPort().apply { reverse = true; failSuppression = true }
        val coordinator = HomeResumeCoordinator(port)
        assertEquals(HomeResumeResult.DEFERRED, coordinator.resume())
        assertEquals(1, port.failures)
        assertTrue(port.calls.indexOf("album_resume") < port.calls.indexOf("cancel_partial_resume"))
        assertEquals(1, port.calls.count { it == "cancel_partial_resume" })
        port.failSuppression = false
        assertEquals(HomeResumeResult.RESUMED, coordinator.resume())
        assertEquals(1, port.calls.count { it == "cancel_partial_resume" })
    }

    @Test
    fun sleepingMcuSkipsMapResumeEvenWithoutReverse() {
        val port = RecordingPort().apply {
            reverse = false
            powerAwake = false
        }
        assertEquals(HomeResumeResult.RESUMED, HomeResumeCoordinator(port).resume())
        assertFalse(port.mapRunning)
        assertFalse("map_resume" in port.calls)
    }

    private class RecordingPort : HomeResumePort {
        val calls = mutableListOf<String>()
        val restoredProfiles = mutableListOf<String>()
        var profileOnDisk = "PAPA"
        var managerProfile = "PAPA"
        var registeredProfile: String? = null
        var mode = HomeStartupResumeMode.WARM
        var available = true
        var dashboardChanged = false
        var replacementSucceeded = false
        var failSync = false
        var failAlbumProfile = false
        var failures = 0
        var failSuppression = false
        var reverse = false
        var powerAwake = true
        var mapRunning = false
        var navigation = NavigationState.State(active = true, instruction = "Calle Mayor")
        var navigationModel: HomeNavigationPresentation.Model? = null
        private val presentation = HomeNavigationPresentation().apply { bind { navigationModel = it } }
        override fun isHostAvailable() = available
        override fun hasDashboardChanged(): Boolean { calls += "dashboard"; return dashboardChanged }
        override fun replaceDashboard(): Boolean { calls += "replace_dashboard"; return replacementSucceeded }
        override fun synchronizeManagerProfile() {
            calls += "manager_profile"
            if (failSync) error("profile unavailable")
            managerProfile = profileOnDisk
        }
        override fun registerTelemetry() { synchronizeManagerProfile(); registeredProfile = managerProfile }
        override fun resumeMode() = mode
        override fun readReverseState(): Boolean { calls += "reverse_snapshot"; return reverse }
        override fun isPowerAwake(): Boolean = powerAwake
        override fun beginResume() { calls += "begin" }
        override fun resumeMap() { calls += "map_resume"; mapRunning = true }
        override fun restoreEssentials() { calls += "essentials"; refreshPreferences(); restoredProfiles += managerProfile }
        override fun restoreSecondary() { calls += "secondary"; restoredProfiles += managerProfile }
        override fun applyWarmPresentation() { calls += "warm"; applyTheme(); presentation.render(navigation) }
        override fun refreshTelemetrySource() { calls += "telemetry_source" }
        override fun refreshPreferences() { calls += "preferences" }
        override fun applyTheme() { calls += "theme" }
        override fun notifyAlbumProfile() { calls += "profile_album"; if (failAlbumProfile) error("album unavailable") }
        override fun resumeAlbum() { calls += "album_resume" }
        override fun reapplyAlbum() { calls += "album_reapply" }
        override fun suppressForReverse() { calls += "reverse_suppression"; mapRunning = false; if (failSuppression) error("suppression unavailable") }
        override fun cancelPartialResume() { calls += "cancel_partial_resume" }
        override fun onFailure(operation: String, error: Exception) { failures++ }
    }
}
