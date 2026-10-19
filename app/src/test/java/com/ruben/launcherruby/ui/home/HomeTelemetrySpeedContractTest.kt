package com.ruben.launcherruby.ui.home

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTelemetrySpeedContractTest {

    @Test
    fun uiStateStartsWithUnknownSpeed() {
        val source = File("src/main/java/com/ruben/launcherruby/ui/home/HomeUiState.kt").readText()

        assertTrue(source.contains("val speed: Int? = null"))
    }

    @Test
    fun viewModelUsesResolvedSpeedSnapshotForAvailability() {
        val source = File("src/main/java/com/ruben/launcherruby/ui/home/HomeViewModel.kt").readText()

        assertTrue(source.contains("carManager.resolvedSpeedSnapshot(state)?.speedKmh"))
        val mapper = File("src/main/java/com/ruben/launcherruby/ui/home/HomeTelemetryUiMapper.kt").readText()
        assertTrue(mapper.contains("speed = speedKmh"))
        assertTrue(source.contains("HomeTelemetryUiMapper.map(state, speedKmh"))
    }

    @Test
    fun startedObserversKeepTheirSiblingOrderAndForwardTheExactState() {
        val home = File("src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt").readText()
        val telemetry = File("src/main/java/com/ruben/launcherruby/ui/home/telemetry/HomeTelemetryCoordinator.kt").readText()
        val observers = home.substringAfter("private fun observarFlujosDeDatos()")
            .substringBefore("private fun onMapSafetyStateChanged")
        val expected = listOf(
            "repeatOnLifecycle(Lifecycle.State.STARTED)",
            "mediaCoordinator.observeMusic(this)",
            "mediaCoordinator.observeNextTrack(this)",
            "viewModel.weatherUiState.collectLatest",
            "telemetryCoordinator.observeTelemetry(this)",
            "mediaCoordinator.observeArtwork(this)",
            "telemetryCoordinator.observeMcu(this)",
            "MapSafetyState.state.collectLatest",
            "NavigationState.state.collectLatest",
            "CanBusDiagnosticLogger.state.collectLatest",
            "CombinedDiagnosticRecording.state.collectLatest",
            "DiagnosticRecordingTransitions.state.collectLatest"
        )
        var previous = -1
        expected.forEach { marker ->
            val index = observers.indexOf(marker)
            assertTrue("Missing or reordered observer $marker", index > previous)
            previous = index
        }
        val media = File("src/main/java/com/ruben/launcherruby/ui/home/music/HomeMediaCoordinator.kt").readText()
        listOf("Music" to "musicManager.state", "NextTrack" to "musicManager.nextTrack", "Artwork" to "musicManager.artworkPublicationFlow").forEach { (kind, flow) ->
            val observer = media.substringAfter("fun observe$kind(scope: CoroutineScope)").substringBefore("\n    fun ")
            assertTrue("Missing scoped flow $kind", observer.contains("val state = $flow"))
            assertTrue("Missing child collection $kind", observer.contains("scope.launch"))
            assertTrue("Missing original state collection $kind", observer.contains("state.collectLatest"))
        }
        assertTrue(observers.contains("if (views.txtNextTrack != null) {\n                    mediaCoordinator.observeNextTrack(this)"))
        assertTrue(media.contains("if (!detached) onMusicStateChanged(it)"))
        assertTrue(media.contains("if (!detached) onNextTrackChanged(it)"))
        assertTrue(media.contains("albumArtController.onMusicPublication(publication)"))
        val observeTelemetry = telemetry.substringAfter("fun observeTelemetry(scope: CoroutineScope)")
            .substringBefore("fun observeMcu")
        assertTrue(observeTelemetry.contains("activity?.viewModel?.telemetryUiState ?: return"))
        assertTrue(observeTelemetry.contains("scope.launch { state.collectLatest { activity?.dashboardCoordinator?.renderTelemetryState(it) } }"))
        val observeMcu = telemetry.substringAfter("fun observeMcu(scope: CoroutineScope)")
            .substringBefore("fun bindIcons")
        assertTrue(observeMcu.contains("scope.launch { JancarMcuEventMonitor.state.collectLatest { onMcuStateChanged(it) } }"))
        val reverse = telemetry.substringAfter("private fun onMcuStateChanged(state: McuState)")
            .substringBefore("fun onMapAttached")
        val guard = reverse.indexOf("if (state.reverseActive == reverseActive) return")
        val cache = reverse.indexOf("reverseActive = state.reverseActive")
        val render = reverse.indexOf("activity?.dashboardCoordinator?.aplicarEstadoMarchaAtras(state.reverseActive)")
        assertTrue(guard >= 0 && guard < cache && cache < render)
    }

    @Test
    fun gpsFeedsTheSelectedDashboardAndRefreshesDrivingMotion() {
        val callback = JavapBytecode.methodContainingInvocation(
            JavapBytecode.HOME_DASHBOARD, "",
            JavapBytecode.invocation("HomeDashboardPresentation.onGpsSpeed:")
        )
        assertTrue(callback.contains("refreshDrivingMotion:"))
        assertFalse(callback.contains("TextView.setText:"))
        val coordinator = File("src/main/java/com/ruben/launcherruby/ui/home/telemetry/HomeTelemetryCoordinator.kt").readText()
        assertTrue(coordinator.contains("updateGpsSpeed = { activity?.dashboardCoordinator?.onGpsSpeedChanged(it) }"))
        assertTrue(coordinator.contains("updateMapPosition = { loc ->"))
        assertTrue(coordinator.contains("mapFusionController.onGpsLocation(loc)"))
        assertTrue(coordinator.contains("activity?.dashboardCoordinator?.onGpsLocationChanged(loc)"))
    }
}
