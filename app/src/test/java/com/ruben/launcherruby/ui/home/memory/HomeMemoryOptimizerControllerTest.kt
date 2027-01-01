package com.ruben.launcherruby.ui.home.memory

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class HomeMemoryOptimizerControllerTest {

    @Test
    fun overlappingTapsStartOnlyOneOptimization() {
        val releaseOptimization = CompletableDeferred<Unit>()
        val protectedSnapshots = mutableListOf<Set<String>>()
        val feedback = mutableListOf<String>()
        val controller = controller(
            optimize = { readProtected ->
                protectedSnapshots += readProtected()
                releaseOptimization.await()
                HomeMemoryOptimizationResult(1, 0L)
            },
            protectedPackages = { setOf("launcher", "music") },
            feedback = feedback::add
        )

        controller.optimize()
        controller.optimize()

        assertEquals(listOf(setOf("launcher", "music")), protectedSnapshots)
        releaseOptimization.complete(Unit)
        assertEquals(listOf("1 solicitud de detención enviada"), feedback)
    }

    @Test
    fun protectedPackagesAreReadAgainForEachCompletedRun() {
        var activeMusic = "music.first"
        val protectedSnapshots = mutableListOf<Set<String>>()
        val controller = controller(
            optimize = { readProtected ->
                protectedSnapshots += readProtected()
                HomeMemoryOptimizationResult(0, 0L)
            },
            protectedPackages = { setOf("launcher", activeMusic) },
            feedback = {}
        )

        controller.optimize()
        activeMusic = "music.second"
        controller.optimize()

        assertEquals(
            listOf(
                setOf("launcher", "music.first"),
                setOf("launcher", "music.second")
            ),
            protectedSnapshots
        )
    }

    @Test
    fun missingBaselineOrFallingAvailableMemoryDoesNotClaimUnchangedMemory() {
        for (beforeMb in listOf(0L, 130L)) {
            val result = HomeMemoryOptimizationResult(
                requestedPackageCount = 1,
                reclaimedBytes = 0L,
                memoryBeforeBytes = beforeMb * BYTES_PER_MB,
                memoryAfterBytes = 100L * BYTES_PER_MB
            )
            assertEquals("1 solicitud de detención enviada · 100 MB libres",
                HomeMemoryOptimizationFeedback.message(result))
        }
    }

    @Test
    fun feedbackReportsOnlyPositiveMeasuredMemory() {
        assertEquals(
            "2 solicitudes de detención enviadas · 100 MB libres (+3 MB)",
            HomeMemoryOptimizationFeedback.message(
                HomeMemoryOptimizationResult(
                    requestedPackageCount = 2,
                    reclaimedBytes = 3L * BYTES_PER_MB,
                    memoryBeforeBytes = 97L * BYTES_PER_MB,
                    failedRequestCount = 0,
                    memoryAfterBytes = 100L * BYTES_PER_MB
                )
            )
        )
        assertEquals(
            "2 solicitudes de detención enviadas · 100 MB libres (sin cambios)",
            HomeMemoryOptimizationFeedback.message(
                HomeMemoryOptimizationResult(
                    requestedPackageCount = 2,
                    reclaimedBytes = 0L,
                    memoryBeforeBytes = 100L * BYTES_PER_MB,
                    failedRequestCount = 0,
                    memoryAfterBytes = 100L * BYTES_PER_MB
                )
            )
        )
        assertEquals(
            "Caché liberada · Sin apps inactivas para detener (100 MB libres)",
            HomeMemoryOptimizationFeedback.message(
                HomeMemoryOptimizationResult(0, 0L, 0, memoryAfterBytes = 100L * BYTES_PER_MB)
            )
        )
        assertEquals(
            "Caché liberada · Sin apps inactivas para detener",
            HomeMemoryOptimizationFeedback.message(
                HomeMemoryOptimizationResult(0, 0L, 0, memoryAfterBytes = 0L)
            )
        )
        assertEquals(
            HomeMemoryOptimizationFeedback.ERROR_MESSAGE,
            HomeMemoryOptimizationFeedback.message(
                HomeMemoryOptimizationResult(0, 0L, 1)
            )
        )
    }

    @Test fun localTrimRunsBeforeOptimizerAndThresholdIsReadPerRun() {
        val events = mutableListOf<String>()
        var option = "30m"
        val controller = HomeMemoryOptimizerController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            dispatcher = Dispatchers.Unconfined,
            optimizeAction = { _, selected ->
                events += "optimize:$selected"
                HomeMemoryOptimizationResult(0, 0L)
            },
            protectedPackages = { emptySet() },
            inactivityOption = { option },
            beforeOptimize = { events += "trim" },
            feedback = {}
        )
        controller.optimize()
        option = "2h"
        controller.optimize()
        assertEquals(listOf("trim", "optimize:30m", "trim", "optimize:2h"), events)
    }

    @Test fun feedbackNeverClaimsConfirmedClosure() {
        val message = HomeMemoryOptimizationFeedback.message(
            HomeMemoryOptimizationResult(1, 0L, 0, HomeMemoryOptimizationStatus.COMPLETED)
        )
        assertTrue(message.contains("solicitud") || message.contains("solicitudes"))
        assertFalse(message.contains("cerrada"))
    }

    @Test fun leavingHomeStopsCleanupWithoutCancellingOtherWorkAndAllowsNextTap() {
        val gate = CompletableDeferred<Unit>()
        var attempts = 0
        val feedback = mutableListOf<String>()
        val controller = controller(
            optimize = {
                if (++attempts == 1) gate.await()
                HomeMemoryOptimizationResult(1, 0L)
            },
            protectedPackages = { emptySet() },
            feedback = feedback::add
        )
        controller.optimize()
        controller.cancel()
        assertTrue(gate.isActive)
        gate.complete(Unit)
        assertTrue(feedback.isEmpty())
        controller.optimize()
        assertEquals(2, attempts)
        assertEquals(1, feedback.size)
    }

    @Test fun cancelledRunStillUnwindingBlocksOverlappingTapUntilCompleted() {
        val unwinding = CompletableDeferred<Unit>()
        var attempts = 0
        val controller = controller(
            optimize = {
                val run = ++attempts
                try {
                    if (run == 1) kotlinx.coroutines.awaitCancellation()
                    HomeMemoryOptimizationResult(1, 0L)
                } finally {
                    if (run == 1) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { unwinding.await() }
                }
            },
            protectedPackages = { emptySet() },
            feedback = {}
        )
        controller.optimize()
        controller.cancel()
        controller.optimize()
        assertEquals(1, attempts)
        unwinding.complete(Unit)
        controller.optimize()
        assertEquals(2, attempts)
    }

    @Test fun cancellationProducesNoFeedback() {
        val feedback = mutableListOf<String>()
        val controller = controller(
            optimize = { throw CancellationException() },
            protectedPackages = { emptySet() },
            feedback = feedback::add
        )
        controller.optimize()
        assertEquals(emptyList<String>(), feedback)
    }

    @Test fun ownerCancellationAfterSynchronousWorkProducesNoSuccessOrErrorFeedback() {
        for (throwError in listOf(false, true)) {
            val owner = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val feedback = mutableListOf<String>()
            val controller = HomeMemoryOptimizerController(
                scope = owner,
                dispatcher = Dispatchers.Unconfined,
                optimizeAction = { _, _ ->
                    owner.cancel()
                    if (throwError) error("operation failed after destruction")
                    HomeMemoryOptimizationResult(0, 0L)
                },
                protectedPackages = { emptySet() },
                feedback = feedback::add
            )
            controller.optimize()
            assertEquals(emptyList<String>(), feedback)
        }
    }

    @Test
    fun protectedPackageCollectorKeepsEveryDynamicSource() {
        val result = HomeMemoryProtectedPackages.collect(
            dynamicPackages = listOf(
                "launcher",
                "active.music",
                "preferred.music",
                "navigation",
                "phone",
                "search",
                "",
                "  "
            ),
            oemPackages = setOf("com.can.activity", "com.autochips.carplayapp")
        )

        assertEquals(
            linkedSetOf(
                "com.spotify.music",
                "com.spotify.lite",
                "launcher",
                "active.music",
                "preferred.music",
                "navigation",
                "phone",
                "search",
                "com.can.activity",
                "com.autochips.carplayapp"
            ),
            result
        )
    }

    @Test
    fun jancarCatalogProtectsNonJancarOemAliases() {
        assertTrue(
            JancarAppCatalog.memoryProtectedPackages.containsAll(
                setOf(
                    "com.can.activity",
                    "com.autochips.carplayapp",
                    "com.google.android.projection.sink",
                    "com.zjinnova.zlink",
                    "net.easyconn"
                )
            )
        )
    }

    private fun controller(
        optimize: suspend (() -> Set<String>) -> HomeMemoryOptimizationResult,
        protectedPackages: () -> Set<String>,
        feedback: (String) -> Unit
    ) = HomeMemoryOptimizerController(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        dispatcher = Dispatchers.Unconfined,
        optimizeAction = { readProtected, _ -> optimize(readProtected) },
        protectedPackages = protectedPackages,
        feedback = feedback
    )

    private companion object {
        const val BYTES_PER_MB = 1024L * 1024L
    }
}
