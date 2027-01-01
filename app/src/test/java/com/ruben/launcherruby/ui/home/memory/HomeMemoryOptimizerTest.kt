package com.ruben.launcherruby.ui.home.memory

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class HomeMemoryOptimizerTest {

    @Test fun serviceStartedDuringUsageQueryIsProtectedWithoutExtraProcessScans() = runTest {
        val pkg = "com.example.player"
        val source = strictBackend(pkg)
        var importance = 400
        var scans = 0
        var queries = 0
        source.afterUsageRead = { if (++queries == 2) importance = 300 }
        val backend = object : HomeMemoryOptimizationBackend by source {
            override fun runningProcesses(): List<ProcessSnapshot> {
                scans++
                return listOf(ProcessSnapshot(listOf(pkg), importance))
            }
        }
        HomeMemoryOptimizer(backend).optimize(emptySet())
        assertEquals(2, queries)
        assertEquals(2, scans)
        assertEquals(emptyList<String>(), source.requestedPackages)
    }

    @Test fun newlyVisibleProcessesKeepStrictChecksForTheRestOfTheRun() = runTest {
        val first = "com.example.first"
        val second = "com.example.second"
        val backend = FakeMemoryOptimizationBackend(
            processReads = mutableListOf(
                emptyList(),
                listOf(ProcessSnapshot(listOf(first), 400), ProcessSnapshot(listOf(second), 300)),
                emptyList()
            ),
            applications = listOf(first, second).associateWith(::application),
            lastUsed = mapOf(first to 1_000L, second to 1_000L)
        )
        HomeMemoryOptimizer(backend).optimize(emptySet())
        assertEquals(listOf(first), backend.requestedPackages)
    }

    @Test fun notificationAppearingDuringDynamicProtectionLookupBlocksCleanup() = runTest {
        val pkg = "com.example.player"
        val backend = staleLimitedBackend(pkg)
        var reads = 0
        HomeMemoryOptimizer(backend).optimize({
            if (++reads == 2) backend.notificationPackages = setOf(pkg)
            emptySet()
        }, "5m")
        assertEquals(2, reads)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun revokingNotificationAccessDuringProtectionLookupStopsLimitedMode() = runTest {
        val backend = staleLimitedBackend("com.example.player")
        var reads = 0
        val result = HomeMemoryOptimizer(backend).optimize({
            if (++reads == 2) backend.hasNotificationAccess = false
            emptySet()
        }, "5m")
        assertEquals(HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun failedOrSkippedRequestsDoNotClaimUnrelatedFreeMemory() = runTest {
        for (fail in listOf(false, true)) {
            val pkg = "com.example.old"
            val backend = staleLimitedBackend(pkg)
            backend.memoryReadings = listOf(100L, 160L)
            if (fail) backend.failingPackages = setOf(pkg) else backend.notificationPackages = setOf(pkg)
            val result = HomeMemoryOptimizer(backend).optimize(emptySet())
            assertEquals(0, result.requestedPackageCount)
            assertEquals(0L, result.reclaimedBytes)
        }
    }

    @Test fun carPlaySpotifyAndObdHostSurviveWithNoVisibleMusicSessionOrNotifications() = runTest {
        val packages = listOf(LAUNCHER_PACKAGE, "com.spotify.music", "com.spotify.lite", "com.zjinnova.zlink", "stale.app")
        for (strict in listOf(false, true)) {
            val backend = FakeMemoryOptimizationBackend(
                processReads = mutableListOf(if (strict) packages.map { ProcessSnapshot(listOf(it), 400) } else emptyList()),
                applications = packages.associateWith(::application),
                lastUsed = packages.associateWith { 1_000L }
            )
            HomeMemoryOptimizer(backend).optimize({
                HomeMemoryProtectedPackages.collect(
                    listOf(LAUNCHER_PACKAGE, "com.jancar.radio"),
                    com.ruben.launcherruby.hardware.apps.JancarAppCatalog.memoryProtectedPackages
                )
            }, "1m")
            assertEquals(listOf("stale.app"), backend.requestedPackages)
        }
    }

    @Test fun android14SkipsProcessDiscoveryAndThirdPartyRequests() = runTest {
        val backend = staleLimitedBackend("stale.app")
        backend.apiLevel = 34
        var queries = 0
        backend.afterUsageRead = { queries++ }
        val result = HomeMemoryOptimizer(backend).optimize(emptySet())
        assertEquals(0, queries)
        assertEquals(HomeMemoryOptimizationStatus.LOCAL_ONLY, result.status)
        assertEquals(0, result.requestedPackageCount)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun strictDiscoveryLooksUpEachNonblankPackageOnlyOnce() = runTest {
        val pkg = "com.example.cached"
        val source = strictBackend(pkg)
        val calls = mutableListOf<String>()
        val backend = object : HomeMemoryOptimizationBackend by source {
            override fun runningProcesses() = listOf(ProcessSnapshot(listOf("  ", " $pkg ", pkg), 400))
            override fun application(packageName: String): ApplicationSnapshot? {
                calls += packageName
                return source.application(packageName)
            }
        }
        HomeMemoryOptimizer(backend).optimize(emptySet())
        assertEquals(listOf(pkg), calls)
        assertEquals(listOf(pkg), source.requestedPackages)
    }

    @Test fun cancellationDuringProtectionStopsTheFinalProcessScanAndCleanup() = runTest {
        val source = strictBackend("com.example.cached")
        var scans = 0
        var protections = 0
        val backend = object : HomeMemoryOptimizationBackend by source {
            override fun runningProcesses() = source.runningProcesses().also { scans++ }
        }
        val job = launch {
            HomeMemoryOptimizer(backend).optimize({
                if (++protections == 2) cancel()
                emptySet()
            }, "5m")
        }
        job.join()
        assertEquals(true, job.isCancelled)
        assertEquals(1, scans)
        assertEquals(emptyList<String>(), source.requestedPackages)
    }

    @Test fun missingUsageAccessStopsBeforeThirdPartyRequests() = runTest {
        val backend = FakeMemoryOptimizationBackend(hasUsageAccess = false)
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun restrictedVisibilityUsesLimitedMode() = runTest {
        val backend = staleLimitedBackend("com.example.old")
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(MemoryDiscoveryMode.LIMITED_COMPATIBILITY, result.mode)
        assertEquals(listOf("com.example.old"), backend.requestedPackages)
    }

    @Test fun missingNotificationAccessStopsLimitedMode() = runTest {
        val backend = staleLimitedBackend("com.example.old", hasNotificationAccess = false)
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun strictModeCanUseProcessSafetyWithoutNotificationAccess() = runTest {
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

    @Test fun strictModeStopsWhenNotificationAccessThrowsInitially() = runTest {
        val packageName = "com.example.old"
        val backend = strictBackend(packageName).apply {
            failNotificationAccessReadAt = 1
        }

        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")

        assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun strictModeStopsWhenNotificationAccessThrowsDuringRevalidation() = runTest {
        val packageName = "com.example.old"
        val backend = strictBackend(packageName).apply {
            failNotificationAccessReadAt = 2
        }

        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")

        assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun strictModeStopsWhenNotificationSnapshotFailsBeforeSelection() = runTest {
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

    @Test fun strictModeStopsWhenNotificationSnapshotFailsDuringRevalidation() = runTest {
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

    @Test fun unreadableUsageDataFailsClosed() = runTest {
        val backend = staleLimitedBackend("com.example.old")
        backend.usageReadable = false
        val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun dynamicProtectionIsReadBeforeEveryRequest() = runTest {
        val backend = staleLimitedBackend("com.example.first", "com.example.second")
        var protectedApps = emptySet<String>()
        backend.afterRequest = { protectedApps = setOf("com.example.second") }
        HomeMemoryOptimizer(backend).optimize({ protectedApps }, "1h")
        assertEquals(listOf("com.example.first"), backend.requestedPackages)
    }

    @Test fun strictRevalidationSkipsPackageThatBecomesService() = runTest {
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

    @Test fun notifyingPackageIsNeverRequested() = runTest {
        val backend = staleLimitedBackend("com.example.notifying")
        backend.notificationPackages = setOf("com.example.notifying")
        HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun requestFailuresDoNotAbortAndMemoryGainIsMeasured() = runTest {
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

    @Test fun exclusionBreakdownRecordsCorrectReasons() = runTest {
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
                recentPkg to NOW - 100_000L, // Used recently (< 1h threshold)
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

    @Test fun cancellationAfterFirstRequestPreventsTheSecondRequest() = runTest {
        val backend = staleLimitedBackend("com.example.first", "com.example.second")
        lateinit var job: Deferred<HomeMemoryOptimizationResult>
        backend.afterRequest = { job.cancel() }
        job = async(start = CoroutineStart.LAZY) { HomeMemoryOptimizer(backend).optimize(emptySet()) }
        job.start()
        try { job.await(); fail("cancelled optimizer returned") } catch (_: CancellationException) { }
        assertEquals(listOf("com.example.first"), backend.requestedPackages)
    }

    @Test fun cancellationDuringUsageQueryPreventsAllCleanupRequests() = runTest {
        val backend = staleLimitedBackend("com.example.first")
        lateinit var job: Deferred<HomeMemoryOptimizationResult>
        backend.afterUsageRead = { job.cancel() }
        job = async(start = CoroutineStart.LAZY) { HomeMemoryOptimizer(backend).optimize(emptySet()) }
        job.start()
        try { job.await(); fail("cancelled optimizer returned") } catch (_: CancellationException) { }
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun cancellationDuringApplicationLookupStopsDiscoveryImmediately() = runTest {
        for (lookupFails in listOf(false, true)) {
            val packages = listOf("com.example.first", "com.example.second", "com.example.third")
            val source = FakeMemoryOptimizationBackend(
                processReads = mutableListOf(listOf(ProcessSnapshot(packages, 400))),
                applications = packages.associateWith(::application),
                lastUsed = packages.associateWith { 1_000L }
            )
            val calls = mutableListOf<String>()
            lateinit var job: Deferred<HomeMemoryOptimizationResult>
            val backend = object : HomeMemoryOptimizationBackend by source {
                override fun application(packageName: String): ApplicationSnapshot? {
                    calls += "application:$packageName"
                    job.cancel()
                    if (lookupFails) error("Lookup failed after owner destruction")
                    return source.application(packageName)
                }
                override fun lastUsedByPackage(startEpochMs: Long, endEpochMs: Long): Map<String, Long>? {
                    calls += "usage"
                    return source.lastUsedByPackage(startEpochMs, endEpochMs)
                }
            }
            job = async(start = CoroutineStart.LAZY) { HomeMemoryOptimizer(backend).optimize(emptySet()) }
            job.start()
            try { job.await(); fail("cancelled optimizer returned") } catch (_: CancellationException) { }
            assertEquals(listOf("application:com.example.first"), calls)
            assertEquals(emptyList<String>(), source.requestedPackages)
        }
    }

    @Test fun cancelledUsageQueriesDoNotStartFurtherSafetyQueries() = runTest {
        for (cancelAtQuery in 1..2) {
            val source = staleLimitedBackend("com.example.first")
            var usageReads = 0
            var notificationAccessReads = 0
            var notificationReads = 0
            lateinit var job: Deferred<HomeMemoryOptimizationResult>
            val backend = object : HomeMemoryOptimizationBackend by source {
                override fun lastUsedByPackage(startEpochMs: Long, endEpochMs: Long): Map<String, Long>? =
                    source.lastUsedByPackage(startEpochMs, endEpochMs).also {
                        if (++usageReads == cancelAtQuery) job.cancel()
                    }
                override fun hasNotificationAccess(): Boolean {
                    notificationAccessReads++
                    return source.hasNotificationAccess()
                }
                override fun activeNotificationPackages(): Set<String> {
                    notificationReads++
                    return source.activeNotificationPackages()
                }
            }
            job = async(start = CoroutineStart.LAZY) { HomeMemoryOptimizer(backend).optimize(emptySet()) }
            job.start()
            try { job.await(); fail("cancelled optimizer returned") } catch (_: CancellationException) { }
            assertEquals(cancelAtQuery, usageReads)
            assertEquals(1, notificationAccessReads)
            assertEquals(cancelAtQuery - 1, notificationReads)
            assertEquals(emptyList<String>(), source.requestedPackages)
        }
    }

    @Test fun revokedUsageAccessDuringQueryStopsBeforeCleanup() = runTest {
        val backend = staleLimitedBackend("com.example.first")
        backend.afterUsageRead = { backend.hasUsageAccess = false }
        val result = HomeMemoryOptimizer(backend).optimize(emptySet())
        assertEquals(HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED, result.status)
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun revokedUsageAccessBetweenRequestsStopsRemainingCleanup() = runTest {
        val backend = staleLimitedBackend("com.example.first", "com.example.second")
        backend.afterRequest = { backend.hasUsageAccess = false; backend.lastUsed = emptyMap() }
        val result = HomeMemoryOptimizer(backend).optimize(emptySet())
        assertEquals(HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED, result.status)
        assertEquals(listOf("com.example.first"), backend.requestedPackages)
    }

    @Test fun emptyUsageHistoryInitiallyOrBetweenRequestsStopsCleanup() = runTest {
        for (initially in listOf(true, false)) {
            val backend = staleLimitedBackend("com.example.first", "com.example.second")
            if (initially) backend.lastUsed = emptyMap() else backend.afterRequest = { backend.lastUsed = emptyMap() }
            val result = HomeMemoryOptimizer(backend).optimize(emptySet())
            assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
            assertEquals(if (initially) emptyList<String>() else listOf("com.example.first"), backend.requestedPackages)
        }
    }

    @Test fun notificationOrRecentUsageAfterFirstRequestProtectsNextCandidate() = runTest {
        for (recentUse in listOf(false, true)) {
            val backend = staleLimitedBackend("com.example.first", "com.example.second")
            backend.afterRequest = {
                if (recentUse) {
                    backend.lastUsed = mapOf("com.example.first" to 1_000L, "com.example.second" to NOW)
                } else {
                    backend.notificationPackages = setOf("com.example.second")
                }
            }
            val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
            assertEquals(HomeMemoryOptimizationStatus.COMPLETED, result.status)
            assertEquals(listOf("com.example.first"), backend.requestedPackages)
        }
    }

    @Test fun strictModeKeepsStrictProtectionAndSkipsUnverifiedCandidatesWhenForeignProcessesVanish() = runTest {
        val pkg = "com.example.old"
        for (notificationAccess in listOf(true, false)) {
            val backend = FakeMemoryOptimizationBackend(
                processReads = mutableListOf(
                    listOf(ProcessSnapshot(listOf(pkg), 400)),
                    listOf(ProcessSnapshot(listOf(LAUNCHER_PACKAGE), 100))
                ),
                applications = mapOf(pkg to application(pkg)),
                lastUsed = mapOf(pkg to 1_000L),
                hasNotificationAccess = notificationAccess
            )
            val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
            assertEquals(MemoryDiscoveryMode.STRICT_PROCESS, result.mode)
            assertEquals(HomeMemoryOptimizationStatus.COMPLETED, result.status)
            assertEquals(emptyList<String>(), backend.requestedPackages)
        }
    }

    @Test fun invalidClockInitiallyOrBetweenRequestsStopsCleanup() = runTest {
        for (initially in listOf(true, false)) {
            val backend = staleLimitedBackend("com.example.first", "com.example.second")
            if (initially) backend.now = 1_528_012_800_000L else backend.afterRequest = { backend.now = 1_528_012_800_000L }
            val result = HomeMemoryOptimizer(backend).optimize(emptySet())
            assertEquals(HomeMemoryOptimizationStatus.UNSUPPORTED, result.status)
            assertEquals(if (initially) emptyList<String>() else listOf("com.example.first"), backend.requestedPackages)
        }
    }

    @Test fun limitedModeUsesNewlyVisibleProcessesToProtectActiveServices() = runTest {
        val pkg = "com.example.old"
        val backend = FakeMemoryOptimizationBackend(
            processReads = mutableListOf(listOf(ProcessSnapshot(listOf(LAUNCHER_PACKAGE), 100)), listOf(ProcessSnapshot(listOf(pkg), 300))),
            applications = mapOf(pkg to application(pkg)), lastUsed = mapOf(pkg to 1_000L)
        )
        HomeMemoryOptimizer(backend).optimize(emptySet())
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun unknownIndividualUsageRemainsEligibleWhenGlobalHistoryIsReadable() = runTest {
        val backend = staleLimitedBackend("com.example.unrecorded")
        backend.lastUsed = mapOf(LAUNCHER_PACKAGE to NOW)
        val result = HomeMemoryOptimizer(backend).optimize(emptySet())
        assertEquals(HomeMemoryOptimizationStatus.COMPLETED, result.status)
        assertEquals(listOf("com.example.unrecorded"), backend.requestedPackages)
    }

    @Test fun lateProcessVisibilityStillAllowsCachedPackagesAndRejectsSharedProcesses() = runTest {
        val pkg = "com.example.old"
        for (shared in listOf(false, true)) {
            val backend = FakeMemoryOptimizationBackend(
                processReads = mutableListOf(
                    listOf(ProcessSnapshot(listOf(LAUNCHER_PACKAGE), 100)),
                    listOf(ProcessSnapshot(if (shared) listOf(pkg, "com.example.host") else listOf(pkg), 400))
                ),
                applications = mapOf(pkg to application(pkg)), lastUsed = mapOf(pkg to 1_000L)
            )
            HomeMemoryOptimizer(backend).optimize(emptySet())
            assertEquals(if (shared) emptyList<String>() else listOf(pkg), backend.requestedPackages)
        }
    }

    @Test fun cancellationExceptionFromBackendIsPropagated() = runTest {
        val backend = staleLimitedBackend("com.example.first")
        backend.afterUsageRead = { throw CancellationException("query cancelled") }
        try {
            HomeMemoryOptimizer(backend).optimize(emptySet())
            fail("cancellation swallowed")
        } catch (_: CancellationException) { }
        assertEquals(emptyList<String>(), backend.requestedPackages)
    }

    @Test fun clockOrPermissionChangedByFinalProtectionReadStopsCleanup() = runTest {
        for (badClock in listOf(false, true)) {
            val backend = staleLimitedBackend("com.example.first")
            var reads = 0
            val result = HomeMemoryOptimizer(backend).optimize({
                if (++reads == 2) {
                    if (badClock) backend.now = 1_528_012_800_000L else backend.hasUsageAccess = false
                }
                emptySet()
            }, "5m")
            assertEquals(if (badClock) HomeMemoryOptimizationStatus.UNSUPPORTED else HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED, result.status)
            assertEquals(emptyList<String>(), backend.requestedPackages)
        }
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
        var lastUsed: Map<String, Long> = emptyMap(),
        var hasUsageAccess: Boolean = true,
        var hasNotificationAccess: Boolean = true
    ) : HomeMemoryOptimizationBackend {
        val requestedPackages = mutableListOf<String>()
        var notificationPackages: Set<String> = emptySet()
        var failNotificationAccessReadAt: Int? = null
        var failNotificationPackageReadAt: Int? = null
        var failingPackages: Set<String> = emptySet()
        var usageReadable = true
        var memoryReadings: List<Long> = listOf(0L, 0L)
        var afterRequest: () -> Unit = {}
        var afterUsageRead: () -> Unit = {}
        var now: Long = NOW
        private var processIndex = 0
        private var notificationAccessReadCount = 0
        private var notificationReadCount = 0
        private var memoryIndex = 0

        override val cachedImportanceThreshold = 400
        override val launcherPackageName = LAUNCHER_PACKAGE
        override var apiLevel = 28
        override val securityPatch = "2020-01-01"

        override fun runningProcesses(): List<ProcessSnapshot> =
            processReads.getOrElse(processIndex++) { processReads.lastOrNull().orEmpty() }

        override fun application(packageName: String) = applications[packageName]
        override fun installedApplications() = applications.values.toList()
        override fun lastUsedByPackage(startEpochMs: Long, endEpochMs: Long): Map<String, Long>? {
            val result = lastUsed.takeIf { usageReadable }
            afterUsageRead()
            return result
        }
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
        override fun nowEpochMs() = now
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
        const val NOW = 1_791_547_200_000L

        fun application(packageName: String) =
            ApplicationSnapshot(packageName, false, false, true)
    }
}
