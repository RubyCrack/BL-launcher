package com.ruben.launcherruby.ui.home.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeMemoryOptimizerTest {

    @Test
    fun optimizeRequestsOnlySafeCandidates() = runBlocking {
        val backend = FakeMemoryOptimizationBackend(
            processes = listOf(
                process("com.example.cached", CACHED_IMPORTANCE),
                process("com.example.visible", VISIBLE_IMPORTANCE),
                process("com.spotify.music", CACHED_IMPORTANCE)
            ),
            applications = mapOf(
                "com.example.cached" to application("com.example.cached"),
                "com.example.visible" to application("com.example.visible"),
                "com.spotify.music" to application("com.spotify.music")
            ),
            memoryReadings = listOf(100L, 160L)
        )

        val result = HomeMemoryOptimizer(backend).optimize(
            protectedPackages = setOf("com.spotify.music")
        )

        assertEquals(listOf("com.example.cached"), backend.requestedPackages)
        assertEquals(1, result.requestedPackageCount)
        assertEquals(60L, result.reclaimedBytes)
    }

    @Test
    fun packageFailureDoesNotAbortRemainingCandidates() = runBlocking {
        val backend = FakeMemoryOptimizationBackend(
            processes = listOf(
                process("com.example.first", CACHED_IMPORTANCE),
                process("com.example.second", CACHED_IMPORTANCE),
                process("com.example.third", CACHED_IMPORTANCE)
            ),
            applications = listOf(
                "com.example.first",
                "com.example.second",
                "com.example.third"
            ).associateWith(::application),
            failingPackages = setOf("com.example.second")
        )

        val result = HomeMemoryOptimizer(backend).optimize(emptySet())

        assertEquals(
            listOf("com.example.first", "com.example.second", "com.example.third"),
            backend.requestedPackages
        )
        assertEquals(2, result.requestedPackageCount)
        assertEquals(1, result.failedRequestCount)
    }

    @Test
    fun allPackageRequestFailuresAreReportedInResult() = runBlocking {
        val backend = FakeMemoryOptimizationBackend(
            processes = listOf(process("com.example.cached", CACHED_IMPORTANCE)),
            applications = mapOf(
                "com.example.cached" to application("com.example.cached")
            ),
            failingPackages = setOf("com.example.cached")
        )

        val result = HomeMemoryOptimizer(backend).optimize(emptySet())

        assertEquals(0, result.requestedPackageCount)
        assertEquals(1, result.failedRequestCount)
    }

    @Test
    fun packageThatIsNoLongerCachedIsNotRequested() = runBlocking {
        val backend = FakeMemoryOptimizationBackend(
            processes = listOf(
                process("com.example.changed", CACHED_IMPORTANCE),
                process("com.example.cached", CACHED_IMPORTANCE)
            ),
            applications = mapOf(
                "com.example.changed" to application("com.example.changed"),
                "com.example.cached" to application("com.example.cached")
            ),
            packagesStillCached = setOf("com.example.cached")
        )

        val result = HomeMemoryOptimizer(backend).optimize(emptySet())

        assertEquals(listOf("com.example.cached"), backend.requestedPackages)
        assertEquals(1, result.requestedPackageCount)
    }

    @Test(expected = IllegalStateException::class)
    fun processEnumerationFailureIsReportedToCaller() {
        runBlocking {
            val backend = FakeMemoryOptimizationBackend(
                processes = emptyList(),
                applications = emptyMap(),
                processEnumerationFailure = true
            )

            HomeMemoryOptimizer(backend).optimize(emptySet())
        }
    }

    @Test
    fun nonPositiveOrUnknownMemoryDifferenceIsNotReported() = runBlocking {
        val decreasingMemory = FakeMemoryOptimizationBackend(
            processes = listOf(process("com.example.cached", CACHED_IMPORTANCE)),
            applications = mapOf(
                "com.example.cached" to application("com.example.cached")
            ),
            memoryReadings = listOf(200L, 150L)
        )
        val unknownMemory = FakeMemoryOptimizationBackend(
            processes = listOf(process("com.example.cached", CACHED_IMPORTANCE)),
            applications = mapOf(
                "com.example.cached" to application("com.example.cached")
            ),
            memoryReadings = listOf(0L, 300L)
        )

        assertEquals(
            0L,
            HomeMemoryOptimizer(decreasingMemory).optimize(emptySet()).reclaimedBytes
        )
        assertEquals(
            0L,
            HomeMemoryOptimizer(unknownMemory).optimize(emptySet()).reclaimedBytes
        )
    }

    private class FakeMemoryOptimizationBackend(
        private val processes: List<ProcessSnapshot>,
        private val applications: Map<String, ApplicationSnapshot>,
        private val memoryReadings: List<Long> = listOf(0L, 0L),
        private val failingPackages: Set<String> = emptySet(),
        private val packagesStillCached: Set<String>? = null,
        private val processEnumerationFailure: Boolean = false
    ) : HomeMemoryOptimizationBackend {
        val requestedPackages = mutableListOf<String>()
        private var memoryIndex = 0

        override val cachedImportanceThreshold: Int = CACHED_IMPORTANCE

        override fun runningProcesses(): List<ProcessSnapshot> {
            if (processEnumerationFailure) error("processes unavailable")
            return processes
        }

        override fun application(packageName: String): ApplicationSnapshot? =
            applications[packageName]

        override fun availableMemoryBytes(): Long =
            memoryReadings.getOrElse(memoryIndex++) { memoryReadings.lastOrNull() ?: 0L }

        override fun requestCleanup(packageName: String) {
            requestedPackages += packageName
            if (packageName in failingPackages) error("cleanup failed")
        }

        override fun isPackageStillCached(packageName: String): Boolean =
            packagesStillCached?.contains(packageName) ?: true

        override suspend fun awaitReclaim() = Unit
    }

    private fun process(packageName: String, importance: Int) =
        ProcessSnapshot(listOf(packageName), importance)

    private fun application(packageName: String) =
        ApplicationSnapshot(
            packageName = packageName,
            isSystemApp = false,
            isUpdatedSystemApp = false,
            enabled = true,
            hasDeclaredServices = false
        )

    private companion object {
        const val VISIBLE_IMPORTANCE = 200
        const val CACHED_IMPORTANCE = 400
    }
}
