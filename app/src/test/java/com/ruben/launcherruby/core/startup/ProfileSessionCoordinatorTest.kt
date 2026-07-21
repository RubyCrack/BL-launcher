package com.ruben.launcherruby.core.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSessionCoordinatorTest {
    @Test
    fun staleBootClearsSessionAndShowsSelector() {
        val store = FakeProfileSessionStore(
            activeProfile = "PAPA",
            confirmed = true,
            bootId = "old-boot"
        )
        val coordinator = ProfileSessionCoordinator(store) { "new-boot" }

        assertEquals(
            ProfileSessionCoordinator.StartupAction.ShowSelector,
            coordinator.resolveStartup(openedFromDrawer = false, hasHomeCategory = true)
        )
        assertNull(store.activeProfile)
        assertEquals(false, store.confirmed)
        assertNull(store.bootId)
    }

    @Test
    fun homeIntentRestoresCurrentBootProfileAndReusesHome() {
        val store = FakeProfileSessionStore("RUBEN", false, "boot-1")
        val coordinator = ProfileSessionCoordinator(store) { "boot-1" }

        assertEquals(
            ProfileSessionCoordinator.StartupAction.LaunchProfile("RUBEN", reuseHome = true),
            coordinator.resolveStartup(openedFromDrawer = false, hasHomeCategory = true)
        )
    }

    @Test
    fun confirmedSessionLaunchesProfileAndConsumesConfirmation() {
        val store = FakeProfileSessionStore("PAPA", true, "boot-1")
        val coordinator = ProfileSessionCoordinator(store) { "boot-1" }

        assertEquals(
            ProfileSessionCoordinator.StartupAction.LaunchProfile("PAPA", reuseHome = false),
            coordinator.resolveStartup(openedFromDrawer = false, hasHomeCategory = false)
        )
        assertEquals(false, store.confirmed)
    }

    @Test
    fun drawerOpenClearsSessionAndShowsSelector() {
        val store = FakeProfileSessionStore("PAPA", true, "boot-1")
        val coordinator = ProfileSessionCoordinator(store) { "boot-1" }

        assertEquals(
            ProfileSessionCoordinator.StartupAction.ShowSelector,
            coordinator.resolveStartup(openedFromDrawer = true, hasHomeCategory = false)
        )
        assertNull(store.activeProfile)
        assertEquals(false, store.confirmed)
        assertNull(store.bootId)
    }

    @Test
    fun defaultProfileLaunchesWhenThereIsNoCurrentSession() {
        val coordinator = ProfileSessionCoordinator(FakeProfileSessionStore()) { "boot-1" }

        assertEquals(
            ProfileSessionCoordinator.StartupAction.LaunchProfile("RUBEN", reuseHome = false),
            coordinator.resolveStartup(
                openedFromDrawer = false,
                hasHomeCategory = true,
                defaultProfile = "RUBEN"
            )
        )
    }

    @Test
    fun drawerOpenStillShowsSelectorWhenDefaultProfileIsConfigured() {
        val coordinator = ProfileSessionCoordinator(FakeProfileSessionStore()) { "boot-1" }

        assertEquals(
            ProfileSessionCoordinator.StartupAction.ShowSelector,
            coordinator.resolveStartup(
                openedFromDrawer = true,
                hasHomeCategory = false,
                defaultProfile = "PAPA"
            )
        )
    }

    @Test
    fun disabledOrUnknownDefaultKeepsSelectorVisible() {
        val coordinator = ProfileSessionCoordinator(FakeProfileSessionStore()) { "boot-1" }

        assertEquals(
            ProfileSessionCoordinator.StartupAction.ShowSelector,
            coordinator.resolveStartup(false, true, defaultProfile = "NONE")
        )
        assertEquals(
            ProfileSessionCoordinator.StartupAction.ShowSelector,
            coordinator.resolveStartup(false, true, defaultProfile = "UNKNOWN")
        )
    }

    @Test
    fun activatePersistsProfileForCurrentBoot() {
        val store = FakeProfileSessionStore()
        val coordinator = ProfileSessionCoordinator(store) { "boot-2" }

        coordinator.activate("RUBEN")

        assertEquals("RUBEN", store.activeProfile)
        assertTrue(store.confirmed)
        assertEquals("boot-2", store.bootId)
    }

    @Test
    fun invalidStoredProfileFallsBackToValidDefault() {
        val store = FakeProfileSessionStore("UNKNOWN", true, "boot-1")
        val coordinator = ProfileSessionCoordinator(store) { "boot-1" }

        assertEquals(
            ProfileSessionCoordinator.StartupAction.LaunchProfile("RUBEN", reuseHome = false),
            coordinator.resolveStartup(false, true, defaultProfile = "RUBEN")
        )
        assertNull(store.activeProfile)
        assertEquals(false, store.confirmed)
    }

    @Test
    fun invalidStoredProfileShowsSelectorWithoutValidDefault() {
        val store = FakeProfileSessionStore("UNKNOWN", true, "boot-1")
        val coordinator = ProfileSessionCoordinator(store) { "boot-1" }

        assertEquals(
            ProfileSessionCoordinator.StartupAction.ShowSelector,
            coordinator.resolveStartup(false, true, defaultProfile = "NONE")
        )
        assertNull(store.activeProfile)
    }

    @Test
    fun invalidActivationClearsSession() {
        val store = FakeProfileSessionStore("PAPA", true, "boot-1")
        val coordinator = ProfileSessionCoordinator(store) { "boot-1" }

        coordinator.activate("UNKNOWN")

        assertNull(store.activeProfile)
        assertEquals(false, store.confirmed)
        assertNull(store.bootId)
    }

    private class FakeProfileSessionStore(
        override var activeProfile: String? = null,
        override var confirmed: Boolean = false,
        override var bootId: String? = null
    ) : ProfileSessionStore {
        override fun clear() {
            activeProfile = null
            confirmed = false
            bootId = null
        }

        override fun consumeConfirmation() {
            confirmed = false
        }

        override fun save(activeProfile: String, bootId: String?) {
            this.activeProfile = activeProfile
            confirmed = true
            this.bootId = bootId
        }
    }
}
