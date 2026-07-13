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
    fun activatePersistsProfileForCurrentBoot() {
        val store = FakeProfileSessionStore()
        val coordinator = ProfileSessionCoordinator(store) { "boot-2" }

        coordinator.activate("RUBEN")

        assertEquals("RUBEN", store.activeProfile)
        assertTrue(store.confirmed)
        assertEquals("boot-2", store.bootId)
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
