package com.ruben.launcherruby.ui.home.memory

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeMemoryOptimizationPolicyTest {

    @Test
    fun cachedEnabledUserApplicationIsSelected() {
        val result = HomeMemoryOptimizationPolicy.selectCandidates(
            processes = listOf(process("com.example.cached", CACHED_IMPORTANCE)),
            applications = mapOf(
                "com.example.cached" to application("com.example.cached")
            ),
            protectedPackages = emptySet(),
            cachedImportanceThreshold = CACHED_IMPORTANCE
        )

        assertEquals(linkedSetOf("com.example.cached"), result)
    }

    @Test
    fun protectedAndVendorPackagesAreNeverSelected() {
        val packages = listOf(
            "com.ruben.launcherruby",
            "com.spotify.music",
            "android",
            "com.android.settings",
            "com.jancar.services"
        )

        val result = HomeMemoryOptimizationPolicy.selectCandidates(
            processes = packages.map { process(it, CACHED_IMPORTANCE) },
            applications = packages.associateWith(::application),
            protectedPackages = setOf("com.ruben.launcherruby", "com.spotify.music"),
            cachedImportanceThreshold = CACHED_IMPORTANCE
        )

        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun importantProcessProtectsPackageEvenWhenAnotherProcessIsCached() {
        val result = HomeMemoryOptimizationPolicy.selectCandidates(
            processes = listOf(
                process("com.example.mixed", CACHED_IMPORTANCE),
                process("com.example.mixed", SERVICE_IMPORTANCE)
            ),
            applications = mapOf(
                "com.example.mixed" to application("com.example.mixed")
            ),
            protectedPackages = emptySet(),
            cachedImportanceThreshold = CACHED_IMPORTANCE
        )

        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun systemUpdatedSystemDisabledAndUnknownApplicationsAreExcluded() {
        val packages = listOf(
            "com.example.system",
            "com.example.updated",
            "com.example.disabled",
            "com.example.service",
            "com.example.unknown"
        )

        val result = HomeMemoryOptimizationPolicy.selectCandidates(
            processes = packages.map { process(it, CACHED_IMPORTANCE) },
            applications = mapOf(
                "com.example.system" to application(
                    "com.example.system",
                    isSystemApp = true
                ),
                "com.example.updated" to application(
                    "com.example.updated",
                    isUpdatedSystemApp = true
                ),
                "com.example.disabled" to application(
                    "com.example.disabled",
                    enabled = false
                ),
                "com.example.service" to application(
                    "com.example.service",
                    hasDeclaredServices = true
                )
            ),
            protectedPackages = emptySet(),
            cachedImportanceThreshold = CACHED_IMPORTANCE
        )

        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun everyPackageInSharedProcessIsExcluded() {
        val result = HomeMemoryOptimizationPolicy.selectCandidates(
            processes = listOf(
                ProcessSnapshot(
                    packageNames = listOf("com.spotify.music", "com.example.shared"),
                    importance = CACHED_IMPORTANCE
                )
            ),
            applications = mapOf(
                "com.spotify.music" to application("com.spotify.music"),
                "com.example.shared" to application("com.example.shared")
            ),
            protectedPackages = setOf("com.spotify.music"),
            cachedImportanceThreshold = CACHED_IMPORTANCE
        )

        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun blanksAndDuplicatesAreRemovedWhileOrderRemainsStable() {
        val result = HomeMemoryOptimizationPolicy.selectCandidates(
            processes = listOf(
                ProcessSnapshot(listOf("", "  ", "com.example.first"), CACHED_IMPORTANCE),
                process("com.example.second", CACHED_IMPORTANCE),
                process("com.example.first", CACHED_IMPORTANCE)
            ),
            applications = mapOf(
                "com.example.first" to application("com.example.first"),
                "com.example.second" to application("com.example.second")
            ),
            protectedPackages = emptySet(),
            cachedImportanceThreshold = CACHED_IMPORTANCE
        )

        assertEquals(linkedSetOf("com.example.first", "com.example.second"), result)
    }

    private fun process(packageName: String, importance: Int) =
        ProcessSnapshot(listOf(packageName), importance)

    private fun application(
        packageName: String,
        isSystemApp: Boolean = false,
        isUpdatedSystemApp: Boolean = false,
        enabled: Boolean = true,
        hasDeclaredServices: Boolean = false
    ) = ApplicationSnapshot(
        packageName = packageName,
        isSystemApp = isSystemApp,
        isUpdatedSystemApp = isUpdatedSystemApp,
        enabled = enabled,
        hasDeclaredServices = hasDeclaredServices
    )

    private companion object {
        const val SERVICE_IMPORTANCE = 300
        const val CACHED_IMPORTANCE = 400
    }
}
