package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Compiled wiring checks complement the coordinator's behavioral sequence tests. */
class HomeResumeIntegrationContractTest {
    @Test
    fun unsuccessfulResumeAndPauseBothCloseSensorsAndMap() {
        for (method in listOf("protected void onResume();", "protected void onPause();")) {
            assertTrue(JavapBytecode.homePresentationMethod(method).contains("pauseSensorsAndMap:"))
        }
        val cleanup = JavapBytecode.method(HOME, "private final void pauseSensorsAndMap();")
        assertTrue(cleanup.contains("HomeTelemetryCoordinator.stopSensors:"))
        assertTrue(cleanup.contains(".pausar:"))
    }

    @Test
    fun warmResumeRefreshesTheProfileAvatarWithoutRebindingItsControls() {
        val warmResume = JavapBytecode.homePresentationMethod("private final void applyWarmResumeState();")
        assertTrue(warmResume.contains("HomeProfileSwitchController.renderAvatar:"))
        assertFalse(warmResume.contains("HomeProfileSwitchController.bind:"))
    }

    @Test
    fun albumResumeDoesNotOverwriteThePreservedArtworkAccent() {
        val resumeAlbum = JavapBytecode.method(PORT, "public void resumeAlbum();")
        assertTrue(resumeAlbum.contains("HomeAlbumArtController.onResume:"))
        assertFalse(resumeAlbum.contains("applyThemeAccents:"))
        assertFalse(
            JavapBytecode.homePresentationMethod("protected void onResume();")
                .contains("applyThemeAccents:")
        )
    }

    @Test
    fun registrationSynchronizesRetainedProfileBeforeReadingTelemetryPreferences() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method("com.ruben.launcherruby.ui.home.HomeViewModel", "public final void registrarTelemetria();"),
            JavapBytecode.invocation("synchronizeActiveProfile:"),
            JavapBytecode.invocation("CarTelemetryManager.registrar:")
        )
    }

    @Test
    fun warmNavigationRendersThePublishedSnapshot() {
        JavapBytecode.assertInOrder(
            JavapBytecode.homePresentationMethod("private final void applyWarmResumeState();"),
            JavapBytecode.invocation("NavigationState.getState:"),
            JavapBytecode.invocation("StateFlow.getValue:"),
            JavapBytecode.invocation("HomeNavigationController.render:")
        )
    }

    @Test
    fun retainedManagerSynchronizationActuallyRefreshesItsPreferenceIdentity() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method("com.ruben.launcherruby.ui.home.HomeViewModel", "public final java.lang.String synchronizeActiveProfile();"),
            JavapBytecode.invocation("ProfilePrefsManager.getActiveProfile:")
        )
    }

    @Test
    fun retainedManagerSynchronizationRefreshesMusicPreferredPackageCache() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method("com.ruben.launcherruby.ui.home.HomeViewModel", "public final java.lang.String synchronizeActiveProfile();"),
            JavapBytecode.invocation("ProfilePrefsManager.getActiveProfile:"),
            JavapBytecode.invocation("MusicManager.synchronizeActiveProfile:")
        )
    }

    @Test
    fun unsuccessfulResumeDeactivatesScheduledColdWork() {
        JavapBytecode.assertInOrder(
            JavapBytecode.homePresentationMethod("protected void onResume();"),
            JavapBytecode.invocation("HomeResumeCoordinator.resume:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:")
        )
    }

    @Test
    fun startDelegatesRegistrationReadinessWithoutInstallingObservers() {
        val method = JavapBytecode.homePresentationMethod("protected void onStart();")
        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeStagedStartupController.getHasCompletedEssentials:"),
            JavapBytecode.invocation("HomeResumeCoordinator.registerTelemetryIfReady:")
        )
        assertFalse(method.contains("observarFlujosDeDatos:"))
    }

    @Test
    fun incomingProfileOnlyQueuesRefreshUntilResume() {
        val method = JavapBytecode.method(HOME, "private final boolean routeSystemEntry(boolean);")
        JavapBytecode.assertInOrder(method, JavapBytecode.invocation("HomeStartupTasks.getResume:"),
            JavapBytecode.invocation("HomeResumeCoordinator.markProfileRefreshPending:"))
        assertFalse(method.contains("HomeAlbumArtController.onActiveProfileChanged:"))
        assertFalse(method.contains("HomeThemeMotionController.applyTheme"))
    }

    @Test
    fun reverseSnapshotReadsLiveMcuAndUpdatesThePresentationCache() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(PORT, "public boolean readReverseState();"),
            JavapBytecode.invocation("JancarMcuEventMonitor.getState:"),
            JavapBytecode.invocation("StateFlow.getValue:"),
            JavapBytecode.invocation("McuState.getReverseActive:"),
            JavapBytecode.invocation("HomeTelemetryCoordinator.updateReverseSnapshot:")
        )
    }

    @Test
    fun resumePortSynchronizesTheRetainedViewModel() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(PORT, "public void synchronizeManagerProfile();"),
            JavapBytecode.invocation("HomeViewModel.synchronizeActiveProfile:")
        )
    }

    @Test
    fun lateMapInflationSkipsResumeWhenReverseIsActive() {
        val instructions = JavapBytecode.instructions(
            JavapBytecode.homePresentationMethod("private final boolean inicializarMapaPostLaunch(android.os.Bundle);")
        )
        val readReverse = instructions.indexOfFirst { it.operand.contains("McuState.getReverseActive:") }
        assertTrue("Late inflation must check the live reverse signal", readReverse >= 0)
        val branch = instructions[readReverse + 1]
        assertEquals("ifne", branch.opcode)
        val resume = instructions.drop(readReverse + 2).first { it.operand.contains("MapManager.reanudar:") }
        assertTrue("Reverse=true must jump past MapView resume", requireNotNull(branch.branchTarget) > resume.offset)
    }

    private companion object {
        const val HOME = "com.ruben.launcherruby.ui.activities.HomeActivity"
        const val PORT = "com.ruben.launcherruby.ui.home.startup.HomeStartupTasks\$resume\$1"
    }
}
