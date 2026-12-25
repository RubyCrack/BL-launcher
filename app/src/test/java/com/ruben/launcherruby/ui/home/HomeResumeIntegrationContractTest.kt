package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Compiled wiring checks complement the coordinator's behavioral sequence tests. */
class HomeResumeIntegrationContractTest {
    @Test
    fun unsuccessfulResumeAndStopBothCloseSensorsAndMap() {
        assertTrue(JavapBytecode.homePresentationMethod("protected void onResume();").contains("pauseSensorsAndMap:"))
        val stop = JavapBytecode.homePresentationMethod("protected void onStop();")
        assertTrue(stop.contains("HomeTelemetryCoordinator.stopSensors:"))
        assertTrue(stop.contains("MapManager.detener:"))
        val cleanup = JavapBytecode.method(HOME, "private final void pauseSensorsAndMap();")
        assertTrue(cleanup.contains("HomeTelemetryCoordinator.stopSensors:"))
        assertTrue(cleanup.contains(".pausar:"))
    }

    @Test
    fun restoringEssentialsRefreshesTheProfileAvatarWithoutRebindingItsControls() {
        val restore = JavapBytecode.method(JavapBytecode.HOME_STARTUP, "private final void restoreStartupEssentialsState();")
        assertTrue(restore.contains("HomeProfileSwitchController.renderAvatar:"))
        assertFalse(restore.contains("HomeProfileSwitchController.bind:"))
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
    fun mcuWakeRestartsPaletteAfterResumingArtwork() {
        val resumeCall = JavapBytecode.invocation("HomeAlbumArtController.onResume:")
        JavapBytecode.assertInOrder(
            JavapBytecode.methodContainingInvocation(
                "com.ruben.launcherruby.ui.home.music.HomeMediaCoordinator",
                "resumeArtworkIfBound",
                resumeCall
            ),
            resumeCall,
            JavapBytecode.invocation("HomeAlbumArtController.reaplicarFondoMusicalActual:")
        )
    }

    @Test
    fun unchangedThemeStillRevalidatesWallpaper() {
        val wallpaper = JavapBytecode.invocation("LauncherBackgrounds.renderWallpaper:")
        val method = JavapBytecode.methodContainingInvocation(
            "com.ruben.launcherruby.ui.home.theme.AndroidHomeThemeMotionPort",
            "renderTheme(",
            wallpaper
        )
        val instructions = JavapBytecode.instructions(method)
        val render = instructions.indexOfFirst { it.operand.contains("LauncherBackgrounds.renderWallpaper:") }
        val unchangedReturn = instructions.indexOfFirst { it.opcode == "ireturn" }
        assertTrue(render in 0 until unchangedReturn)
    }

    @Test
    fun artworkResumeSkipsWorkWhileMcuSleeps() {
        val method = JavapBytecode.method(
            "com.ruben.launcherruby.ui.home.music.HomeAlbumArtController",
            "public final void onResume();"
        )
        val instructions = JavapBytecode.instructions(method)
        val powerCheck = instructions.indexOfFirst { it.operand.contains("McuState.getPowerAwake:") }
        val resume = instructions.indexOfFirst { it.operand.contains("HomeMusicPresentationLifecycleState.resume:") }
        assertTrue(powerCheck in 0 until resume)
        assertEquals("return", instructions[powerCheck + 2].opcode)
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

    @Test
    fun onResumeGatesCardTachoMotionOnMcuPowerAwake() {
        val method = JavapBytecode.homePresentationMethod("protected void onResume();")
        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("JancarMcuEventMonitor.getState:"),
            JavapBytecode.invocation("McuState.getPowerAwake:"),
            JavapBytecode.invocation("AngularTachoView.setMotionActive:")
        )
    }

    @Test
    fun bindCardMapPanelReappliesGraphicsQualityPresentationAfterThemeAccents() {
        val method = JavapBytecode.method(HOME, "public final void bindCardMapPanel\$app();")
        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeDashboardCoordinator.applyThemeAccents\$app:"),
            JavapBytecode.invocation("HomeDashboardCoordinator.applyGraphicsQualityPresentation\$app:")
        )
    }

    @Test
    fun detachHomeRuntimeCancelsPresentationScopeBeforeDockDetach() {
        val actions = JavapBytecode.linkedLambdas(
            HOME,
            JavapBytecode.method(HOME, "public final void detachHomeRuntime\$app();")
        ).joinToString("\n")
        JavapBytecode.assertInOrder(
            actions,
            JavapBytecode.invocation("CoroutineScopeKt.cancel\$default:"),
            JavapBytecode.invocation("HomeDockController.detach:")
        )
    }

    @Test
    fun routeSystemEntrySkipsProfileRefreshWhenReusingHomeForSameProfile() {
        val method = JavapBytecode.method(HOME, "private final boolean routeSystemEntry(boolean);")
        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("LaunchProfile.getReuseHome:"),
            JavapBytecode.invocation("HomeResumeCoordinator.markProfileRefreshPending:")
        )
    }

    private companion object {
        const val HOME = "com.ruben.launcherruby.ui.activities.HomeActivity"
        const val PORT = "com.ruben.launcherruby.ui.home.startup.HomeStartupTasks\$resume\$1"
    }
}
