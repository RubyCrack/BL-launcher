package com.ruben.launcherruby.features.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAppLaunchCoordinatorTest {

    @Test fun manualOpen_launchesWithoutArmingAutoResume() {
        val selectedPackages = mutableListOf<String>()
        val autoResumePackages = mutableListOf<String>()
        val cancelledPackages = mutableListOf<String>()
        val coordinator = MusicAppLaunchCoordinator(
            selectPackage = { selectedPackages.add(it) },
            launchPackage = { true },
            armAutoResume = { autoResumePackages.add(it) },
            cancelAutoResume = { cancelledPackages.add("all") }
        )

        val launched = coordinator.launch("com.spotify.music", MusicAppLaunchMode.MANUAL_OPEN)

        assertTrue(launched)
        assertEquals(listOf("com.spotify.music"), selectedPackages)
        assertTrue(autoResumePackages.isEmpty())
        assertEquals(listOf("all"), cancelledPackages)
    }

    @Test fun manualChoiceCancelsOldRequestsBeforeSelectionEvenIfLaunchFails() {
        for (success in listOf(true, false)) {
            val pending = com.ruben.launcherruby.features.music.session.MusicAutoResumeCoordinator(30_000, 3_000, 5)
            pending.mark("A", 1L)
            val launch = MusicAppLaunchCoordinator(
                selectPackage = { assertFalse(pending.hasPendingRequests()) },
                launchPackage = { success }, armAutoResume = {}, cancelAutoResume = { pending.clear() })
            assertEquals(success, launch.launch("B", MusicAppLaunchMode.MANUAL_OPEN))
            assertEquals(com.ruben.launcherruby.features.music.session.MusicAutoResumeCoordinator.Action.WAIT,
                pending.evaluate("A", false, true, 3_000).action)
        }
    }

    @Test fun automaticOpen_armsAutoResumeAfterSuccessfulLaunch() {
        val autoResumePackages = mutableListOf<String>()
        val coordinator = MusicAppLaunchCoordinator(
            selectPackage = {},
            launchPackage = { true },
            armAutoResume = { autoResumePackages.add(it) },
            cancelAutoResume = {}
        )

        val launched = coordinator.launch("com.spotify.music", MusicAppLaunchMode.AUTO_RESUME)

        assertTrue(launched)
        assertEquals(listOf("com.spotify.music"), autoResumePackages)
    }

    @Test fun failedAutomaticOpen_doesNotArmAutoResume() {
        val autoResumePackages = mutableListOf<String>()
        val coordinator = MusicAppLaunchCoordinator(
            selectPackage = {},
            launchPackage = { false },
            armAutoResume = { autoResumePackages.add(it) },
            cancelAutoResume = {}
        )

        val launched = coordinator.launch("missing.app", MusicAppLaunchMode.AUTO_RESUME)

        assertFalse(launched)
        assertTrue(autoResumePackages.isEmpty())
    }
}
