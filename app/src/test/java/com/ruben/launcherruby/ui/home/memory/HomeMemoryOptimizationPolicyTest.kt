package com.ruben.launcherruby.ui.home.memory

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeMemoryOptimizationPolicyTest {

    @Test fun individualRevalidationKeepsEveryExclusionRule() {
        val base = MemoryEvaluationContext(
            processes = listOf(ProcessSnapshot(listOf(PACKAGE), 400)),
            applications = mapOf(PACKAGE to application(PACKAGE)),
            lastUsedByPackage = mapOf(PACKAGE to 1_000L),
            nowEpochMs = NOW,
            inactivityThresholdMs = THRESHOLD
        )
        val cases = listOf(
            base to null,
            base.copy(protectedPackages = setOf(" $PACKAGE ")) to MemoryExclusionReason.PROTECTED,
            base.copy(activeNotificationPackages = setOf(" $PACKAGE ")) to MemoryExclusionReason.ACTIVE_NOTIFICATION,
            base.copy(applications = mapOf(PACKAGE to application(PACKAGE, system = true))) to MemoryExclusionReason.VENDOR_OR_SYSTEM,
            base.copy(applications = emptyMap()) to MemoryExclusionReason.DISABLED,
            base.copy(lastUsedByPackage = mapOf(PACKAGE to NOW)) to MemoryExclusionReason.RECENTLY_USED,
            base.copy(processes = emptyList()) to MemoryExclusionReason.NOT_CACHED_PROCESS,
            base.copy(processes = listOf(ProcessSnapshot(listOf(PACKAGE, "com.example.host"), 400))) to MemoryExclusionReason.NOT_CACHED_PROCESS,
            base.copy(processes = listOf(ProcessSnapshot(listOf(PACKAGE), 300))) to MemoryExclusionReason.NOT_CACHED_PROCESS,
            base.copy(processes = emptyList(), mode = MemoryDiscoveryMode.LIMITED_COMPATIBILITY) to null
        )

        cases.forEach { (context, expectedReason) ->
            assertEquals(expectedReason, HomeMemoryOptimizationPolicy.exclusionReason(PACKAGE, context))
        }
    }

    @Test fun staleCachedUserAppIsSelectedInStrictMode() {
        assertEquals(linkedSetOf(PACKAGE), selectSingleUserPackage(400, 1_000L))
    }

    @Test fun serviceImportanceAndRecentCachedAppAreRejected() {
        assertEquals(emptySet<String>(), selectSingleUserPackage(300, 1_000L))
        assertEquals(emptySet<String>(), selectSingleUserPackage(400, 3_999_500L))
    }

    @Test fun missingLastUseIsStale() {
        assertEquals(linkedSetOf(PACKAGE), selectSingleUserPackage(400, null))
    }

    @Test fun sharedProcessIsRejected() {
        assertEquals(
            emptySet<String>(),
            select(
                processes = listOf(ProcessSnapshot(listOf(PACKAGE, "com.example.host"), 400)),
                applications = mapOf(PACKAGE to application(PACKAGE))
            )
        )
    }

    @Test fun protectedAndNotifyingPackagesAreRejected() {
        assertEquals(emptySet<String>(), selectSingleUserPackage(400, 1_000L, protected = true))
        assertEquals(emptySet<String>(), selectSingleUserPackage(400, 1_000L, notifying = true))
    }

    @Test fun systemUpdatedSystemDisabledAndUnknownPackagesAreRejected() {
        assertEquals(emptySet<String>(), selectSingleUserPackage(400, 1_000L, system = true))
        assertEquals(emptySet<String>(), selectSingleUserPackage(400, 1_000L, updatedSystem = true))
        assertEquals(emptySet<String>(), selectSingleUserPackage(400, 1_000L, enabled = false))
        assertEquals(
            emptySet<String>(),
            select(listOf(ProcessSnapshot(listOf(PACKAGE), 400)), emptyMap())
        )
    }

    @Test fun importantSiblingProcessProtectsPackage() {
        assertEquals(
            emptySet<String>(),
            select(
                processes = listOf(
                    ProcessSnapshot(listOf(PACKAGE), 400),
                    ProcessSnapshot(listOf(PACKAGE), 300)
                ),
                applications = mapOf(PACKAGE to application(PACKAGE))
            )
        )
    }

    @Test fun limitedModeSelectsOnlyStaleInstalledUserApps() {
        val applications = linkedMapOf(
            "com.example.old" to application("com.example.old"),
            "com.example.recent" to application("com.example.recent"),
            "com.example.system" to application("com.example.system", system = true)
        )
        val result = HomeMemoryOptimizationPolicy.selectCandidates(
            MemoryEvaluationContext(
                processes = emptyList(),
                applications = applications,
                lastUsedByPackage = mapOf("com.example.old" to 1_000L, "com.example.recent" to 3_999_500L),
                protectedPackages = emptySet(),
                activeNotificationPackages = emptySet(),
                cachedImportanceThreshold = 400,
                nowEpochMs = NOW,
                inactivityThresholdMs = THRESHOLD,
                mode = MemoryDiscoveryMode.LIMITED_COMPATIBILITY
            )
        )
        assertEquals(linkedSetOf("com.example.old"), result)
    }

    @Test fun evaluateReturnsDetailedExclusions() {
        val applications = linkedMapOf(
            "com.example.old" to application("com.example.old"),
            "com.example.recent" to application("com.example.recent"),
            "com.example.system" to application("com.example.system", system = true),
            "com.example.protected" to application("com.example.protected"),
            "com.example.notifying" to application("com.example.notifying")
        )
        val evaluation = HomeMemoryOptimizationPolicy.evaluate(
            MemoryEvaluationContext(
                processes = emptyList(),
                applications = applications,
                lastUsedByPackage = mapOf(
                    "com.example.old" to 1_000L,
                    "com.example.recent" to 3_999_500L,
                    "com.example.system" to 1_000L,
                    "com.example.protected" to 1_000L,
                    "com.example.notifying" to 1_000L
                ),
                protectedPackages = setOf("com.example.protected"),
                activeNotificationPackages = setOf("com.example.notifying"),
                cachedImportanceThreshold = 400,
                nowEpochMs = NOW,
                inactivityThresholdMs = THRESHOLD,
                mode = MemoryDiscoveryMode.LIMITED_COMPATIBILITY
            )
        )

        assertEquals(linkedSetOf("com.example.old"), evaluation.candidates)
        assertEquals(5, evaluation.totalAnalyzed)
        assertEquals(MemoryExclusionReason.PROTECTED, evaluation.exclusions["com.example.protected"])
        assertEquals(MemoryExclusionReason.ACTIVE_NOTIFICATION, evaluation.exclusions["com.example.notifying"])
        assertEquals(MemoryExclusionReason.VENDOR_OR_SYSTEM, evaluation.exclusions["com.example.system"])
        assertEquals(MemoryExclusionReason.RECENTLY_USED, evaluation.exclusions["com.example.recent"])
    }

    private fun selectSingleUserPackage(
        importance: Int,
        lastUsedEpochMs: Long?,
        protected: Boolean = false,
        notifying: Boolean = false,
        system: Boolean = false,
        updatedSystem: Boolean = false,
        enabled: Boolean = true
    ): Set<String> = HomeMemoryOptimizationPolicy.selectCandidates(
        MemoryEvaluationContext(
            processes = listOf(ProcessSnapshot(listOf(PACKAGE), importance)),
            applications = mapOf(PACKAGE to application(PACKAGE, system, updatedSystem, enabled)),
            lastUsedByPackage = lastUsedEpochMs?.let { mapOf(PACKAGE to it) }.orEmpty(),
            protectedPackages = if (protected) setOf(PACKAGE) else emptySet(),
            activeNotificationPackages = if (notifying) setOf(PACKAGE) else emptySet(),
            cachedImportanceThreshold = 400,
            nowEpochMs = NOW,
            inactivityThresholdMs = THRESHOLD,
            mode = MemoryDiscoveryMode.STRICT_PROCESS
        )
    )

    private fun select(
        processes: List<ProcessSnapshot>,
        applications: Map<String, ApplicationSnapshot>
    ) = HomeMemoryOptimizationPolicy.selectCandidates(
        MemoryEvaluationContext(
            processes = processes,
            applications = applications,
            lastUsedByPackage = mapOf(PACKAGE to 1_000L),
            protectedPackages = emptySet(),
            activeNotificationPackages = emptySet(),
            cachedImportanceThreshold = 400,
            nowEpochMs = NOW,
            inactivityThresholdMs = THRESHOLD,
            mode = MemoryDiscoveryMode.STRICT_PROCESS
        )
    )

    private fun application(
        packageName: String,
        system: Boolean = false,
        updatedSystem: Boolean = false,
        enabled: Boolean = true
    ) = ApplicationSnapshot(packageName, system, updatedSystem, enabled)

    private companion object {
        const val PACKAGE = "com.example.old"
        const val NOW = 4_000_000L
        const val THRESHOLD = 900_000L
    }
}
