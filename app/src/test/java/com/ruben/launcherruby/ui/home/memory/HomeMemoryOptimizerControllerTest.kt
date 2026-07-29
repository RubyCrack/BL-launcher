package com.ruben.launcherruby.ui.home.memory

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeMemoryOptimizerControllerTest {

    @Test
    fun overlappingTapsStartOnlyOneOptimization() {
        val releaseOptimization = CompletableDeferred<Unit>()
        val protectedSnapshots = mutableListOf<Set<String>>()
        val feedback = mutableListOf<String>()
        val controller = controller(
            optimize = { protected ->
                protectedSnapshots += protected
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
        assertEquals(listOf("1 aplicación optimizada"), feedback)
    }

    @Test
    fun protectedPackagesAreReadAgainForEachCompletedRun() {
        var activeMusic = "music.first"
        val protectedSnapshots = mutableListOf<Set<String>>()
        val controller = controller(
            optimize = { protected ->
                protectedSnapshots += protected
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
    fun feedbackReportsOnlyPositiveMeasuredMemory() {
        assertEquals(
            "2 aplicaciones optimizadas · +3 MB disponibles",
            HomeMemoryOptimizationFeedback.message(
                HomeMemoryOptimizationResult(
                    optimizedPackageCount = 2,
                    reclaimedBytes = 3L * BYTES_PER_MB
                )
            )
        )
        assertEquals(
            "Memoria ya optimizada",
            HomeMemoryOptimizationFeedback.message(
                HomeMemoryOptimizationResult(0, 0L)
            )
        )
    }

    private fun controller(
        optimize: suspend (Set<String>) -> HomeMemoryOptimizationResult,
        protectedPackages: () -> Set<String>,
        feedback: (String) -> Unit
    ) = HomeMemoryOptimizerController(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        dispatcher = Dispatchers.Unconfined,
        optimizeAction = optimize,
        protectedPackages = protectedPackages,
        feedback = feedback
    )

    private companion object {
        const val BYTES_PER_MB = 1024L * 1024L
    }
}
