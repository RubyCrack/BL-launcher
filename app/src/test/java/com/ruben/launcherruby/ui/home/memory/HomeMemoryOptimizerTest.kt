package com.ruben.launcherruby.ui.home.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeMemoryOptimizerTest {

    @Test fun missingUsageAccessStopsBeforeThirdPartyRequests() = runBlocking {
        val backend = FakeMemoryOptimizationBackend(hasUsageAccess = false)
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun restrictedVisibilityUsesLimitedMode() = runBlocking {
        val backend = staleLimitedBackend("com.example.old")
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(MemoryDiscoveryMode.LIMITED_COMPATIBILITY, result.mode)
        assertEquals(listOf("com.example.old"), backend.requestedPackages)
    }

    @Test fun missingNotificationAccessStopsLimitedMode() = runBlocking {
        val backend = staleLimitedBackend("com.example.old", hasNotificationAccess = false)
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun strictModeCanUseProcessSafetyWithoutNotificationAccess() = runBlocking {
        val packageName = "com.example.old"
        val backend = FakeMemoryOptimizationBackend(
            processReads = mutableListOf(listOf(ProcessSnapshot(listOf(packageName), 400))),
            applications = mapOf(packageName to application(packageName)),
            lastUsed = mapOf(packageName to 1_000L),
            hasNotificationAccess = false
        )
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(HomeMemoryOptimizationStatus.COMPLETED, result.status)
        assertEquals(listOf(packageName), backend.requestedPackages)
    }

    @Test fun strictModeStopsWhenNotificationAccessThrowsInitially() = runBlocking {
        val packageName = "com.example.old"
        val backend = strictBackend(packageName).apply {
            failNotificationAccessReadAt = 1
        }

        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")

        assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun strictModeStopsWhenNotificationAccessThrowsDuringRevalidation() = runBlocking {
        val packageName = "com.example.old"
        val backend = strictBackend(packageName).apply {
            failNotificationAccessReadAt = 2
        }

        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")

        assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun strictModeStopsWhenNotificationSnapshotFailsBeforeSelection() = runBlocking {
        val packageName = "com.example.old"
        val backend = FakeMemoryOptimizationBackend(
            processReads = mutableListOf(listOf(ProcessSnapshot(listOf(packageName), 400))),
            applications = mapOf(packageName to application(packageName)),
            lastUsed = mapOf(packageName to 1_000L)
        ).apply {
            failNotificationPackageReadAt = 1
        }

        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")

        assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun strictModeStopsWhenNotificationSnapshotFailsDuringRevalidation() = runBlocking {
        val packageName = "com.example.old"
        val backend = FakeMemoryOptimizationBackend(
            processReads = mutableListOf(
                listOf(ProcessSnapshot(listOf(packageName), 400)),
                listOf(ProcessSnapshot(listOf(packageName), 400))
            ),
            applications = mapOf(packageName to application(packageName)),
            lastUsed = mapOf(packageName to 1_000L)
        ).apply {
            failNotificationPackageReadAt = 2
        }

        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")

        assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun unreadableUsageDataFailsClosed() = runBlocking {
        val backend = staleLimitedBackend("com.example.old")
        backend.usageReadable = false
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun dynamicProtectionIsReadBeforeEveryRequest() = runBlocking {
        val backend = staleLimitedBackend("com.example.first", "com.example.second")
        var protected = emptySet<String>()
        backend.afterRequest = { protected = setOf("com.example.second") }
        HomeMemoryOptimizer(backend).optimize({ protected }, "1h")
        assertEquals(listOf("com.example.first"), backend.requestedPackages)
    }

    @Test fun strictRevalidationSkipsPackageThatBecomesService() = runBlocking {
        val packageName = "com.example.old"
        val backend = FakeMemoryOptimizationBackend(
            processReads = mutableListOf(
                listOf(ProcessSnapshot(listOf(packageName), 400)),
                listOf(ProcessSnapshot(listOf(packageName), 300))
            ),
            applications = linkedMapOf(packageName to application(packageName)),
            lastUsed = mapOf(packageName to 1_000L)
        )
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(MemoryDiscoveryMode.STRICT_PROCESS, result.mode)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun notifyingPackageIsNeverRequested() = runBlocking {
        val backend = staleLimitedBackend("com.example.notifying")
        backend.notificationPackages = setOf("com.example.notifying")
        HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun requestFailuresDoNotAbortAndMemoryGainIsMeasured() = runBlocking {
        val backend = staleLimitedBackend("com.example.first", "com.example.second")
        backend.failingPackages = setOf("com.example.first")
        backend.memoryReadings = listOf(100L, 160L)
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(listOf("com.example.first", "com.example.second"), backend.requestedPackages)
        assertEquals(1, result.requestedPackageCount)
        assertEquals(1, result.failedRequestCount)
        assertEquals(60L, result.reclaimedBytes)
        assertEquals(100L, result.memoryBeforeBytes)
        assertEquals(160L, result.memoryAfterBytes)
    }

    @Test fun limitedModeDoesNotRequestCleanupForAppsWithDeclaredServices() = runBlocking {
        val packageName = "com.example.withservice"
        val backend = FakeMemoryOptimizationBackend(
            processReads = mutableListOf(
                listOf(ProcessSnapshot(listOf(LAUNCHER_PACKAGE), 100))
            ),
            applications = mapOf(
                packageName to ApplicationSnapshot(
                    packageName = packageName,
                    isSystemApp = false,
                    isUpdatedSystemApp = false,
                    enabled = true,
                    hasDeclaredServices = true
                )
            ),
            lastUsed = mapOf(packageName to 1_000L),
            hasNotificationAccess = true
        )
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(emptyList<String>(), backend.requestedPackages)
        assertEquals(0, result.requestedPackageCount)
        assertEquals(0, result.candidateCount)
    }

    @Test fun exclusionBreakdownRecordsCorrectReasons() = runBlocking {
        val protectedPkg = "com.example.protected"
        val notifyingPkg = "com.example.notifying"
        val vendorPkg = "com.jancar.service"
        val recentPkg = "com.example.recent"
        val candidatePkg = "com.example.stale"

        val backend = FakeMemoryOptimizationBackend(
            processReads = mutableListOf(
                listOf(ProcessSnapshot(listOf(LAUNCHER_PACKAGE), 100))
            ),
            applications = mapOf(
                protectedPkg to application(protectedPkg),
                notifyingPkg to application(notifyingPkg),
                vendorPkg to application(vendorPkg),
                recentPkg to application(recentPkg),
                candidatePkg to application(candidatePkg)
            ),
            lastUsed = mapOf(
                protectedPkg to 1_000L,
                notifyingPkg to 1_000L,
                vendorPkg to 1_000L,
                recentPkg to 3_900_000L, // Used recently (< 1h threshold from 4_000_000L)
                candidatePkg to 1_000L
            ),
            hasNotificationAccess = true
        ).apply {
            notificationPackages = setOf(notifyingPkg)
        }

        val result = HomeMemoryOptimizer(backend).optimize({ setOf(protectedPkg) }, "1h")

        assertEquals(listOf(candidatePkg), backend.requestedPackages)
        assertEquals(5, result.totalAnalyzedCount)
        assertEquals(1, result.candidateCount)
        assertEquals(1, result.protectedCount)
        assertEquals(1, result.activeNotificationCount)
        assertEquals(1, result.vendorSystemCount)
        assertEquals(1, result.recentlyUsedCount)
        assertEquals("PROTECTED", result.exclusionBreakdown[protectedPkg])
        assertEquals("ACTIVE_NOTIFICATION", result.exclusionBreakdown[notifyingPkg])
        assertEquals("VENDOR_OR_SYSTEM", result.exclusionBreakdown[vendorPkg])
        assertEquals("RECENTLY_USED", result.exclusionBreakdown[recentPkg])
    }

    private fun staleLimitedBackend(
        vararg packageNames: String,
        hasNotificationAccess: Boolean = true
    ) = FakeMemoryOptimizationBackend(
        processReads = mutableListOf(
            listOf(ProcessSnapshot(listOf(LAUNCHER_PACKAGE), 100))
        ),
        applications = packageNames.associateWithTo(linkedMapOf(), ::application),
        lastUsed = packageNames.associateWith { 1_000L },
        hasNotificationAccess = hasNotificationAccess
    )

    private fun strictBackend(packageName: String) = FakeMemoryOptimizationBackend(
        processReads = mutableListOf(
            listOf(ProcessSnapshot(listOf(packageName), 400)),
            listOf(ProcessSnapshot(listOf(packageName), 400))
        ),
        applications = mapOf(packageName to application(packageName)),
        lastUsed = mapOf(packageName to 1_000L)
    )

    private class FakeMemoryOptimizationBackend(
        private val processReads: MutableList<List<ProcessSnapshot>> = mutableListOf(),
        private val applications: Map<String, ApplicationSnapshot> = emptyMap(),
        private val lastUsed: Map<String, Long> = emptyMap(),
        private val hasUsageAccess: Boolean = true,
        private val hasNotificationAccess: Boolean = true
    ) : HomeMemoryOptimizationBackend {
        val requestedPackages = mutableListOf<String>()
        var notificationPackages: Set<String> = emptySet()
        var failNotificationAccessReadAt: Int? = null
        var failNotificationPackageReadAt: Int? = null
        var failingPackages: Set<String> = emptySet()
        var usageReadable = true
        var memoryReadings: List<Long> = listOf(0L, 0L)
        var afterRequest: () -> Unit = {}
        private var processIndex = 0
        private var notificationAccessReadCount = 0
        private var notificationReadCount = 0
        private var memoryIndex = 0

        override val cachedImportanceThreshold = 400
        override val launcherPackageName = LAUNCHER_PACKAGE
        override val apiLevel = 28
        override val securityPatch = "2020-01-01"

        override fun runningProcesses(): List<ProcessSnapshot> =
            processReads.getOrElse(processIndex++) { processReads.lastOrNull().orEmpty() }

        override fun application(packageName: String) = applications[packageName]
        override fun installedApplications() = applications.values.toList()
        override fun lastUsedByPackage(startEpochMs: Long, endEpochMs: Long) =
            lastUsed.takeIf { usageReadable }
        override fun hasUsageAccess() = hasUsageAccess
        override fun hasNotificationAccess(): Boolean {
            notificationAccessReadCount += 1
            check(notificationAccessReadCount != failNotificationAccessReadAt) {
                "Notification access lookup failed"
            }
            return hasNotificationAccess
        }
        override fun activeNotificationPackages(): Set<String> {
            notificationReadCount += 1
            check(notificationReadCount != failNotificationPackageReadAt) {
                "Notification snapshot is disconnected"
            }
            return notificationPackages
        }
        override fun nowEpochMs() = NOW
        override fun availableMemoryBytes() =
            memoryReadings.getOrElse(memoryIndex++) { memoryReadings.lastOrNull() ?: 0L }

        override fun requestCleanup(packageName: String) {
            requestedPackages += packageName
            afterRequest()
            if (packageName in failingPackages) error("cleanup failed")
        }

        override suspend fun awaitReclaim() = Unit
    }

    private companion object {
        const val LAUNCHER_PACKAGE = "com.ruben.launcherruby"
        const val NOW = 4_000_000L

        fun application(packageName: String) =
            ApplicationSnapshot(packageName, false, false, true)
    }
}
