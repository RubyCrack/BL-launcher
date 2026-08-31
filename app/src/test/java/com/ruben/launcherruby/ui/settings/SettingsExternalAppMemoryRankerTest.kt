package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsExternalAppMemoryRankerTest {

    @Test
    fun aggregatesProcessesAndReturnsThreeLargestExternalApps() {
        val result = SettingsExternalAppMemoryRanker.rank(
            samples = listOf(
                SettingsProcessMemorySample("com.spotify.music", listOf("com.spotify.music"), 90_000L),
                SettingsProcessMemorySample("com.spotify.music:service", listOf("com.spotify.music"), 30_000L),
                SettingsProcessMemorySample("com.google.android.apps.maps", listOf("com.google.android.apps.maps"), 100_000L),
                SettingsProcessMemorySample("org.prowl.torque", listOf("org.prowl.torque"), 80_000L),
                SettingsProcessMemorySample("com.fourth", listOf("com.fourth"), 70_000L)
            ),
            launcherPackageName = "com.ruben.launcherruby",
            labelsByPackage = mapOf("com.spotify.music" to "Spotify")
        )

        assertEquals(
            listOf("com.spotify.music", "com.google.android.apps.maps", "org.prowl.torque"),
            result.map { it.packageName }
        )
        assertEquals(120_000L, result.first().pssKb)
        assertEquals("Spotify", result.first().label)
    }

    @Test
    fun excludesLauncherPackage() {
        val result = SettingsExternalAppMemoryRanker.rank(
            samples = listOf(
                SettingsProcessMemorySample("launcher", listOf("launcher"), 500_000L),
                SettingsProcessMemorySample("external.app", listOf("external.app"), 1_000L)
            ),
            launcherPackageName = "launcher",
            labelsByPackage = emptyMap()
        )

        assertEquals(listOf("external.app"), result.map { it.packageName })
    }

    @Test
    fun resolvesProcessNamePackageWhenPresent() {
        val result = SettingsExternalAppMemoryRanker.rank(
            listOf(SettingsProcessMemorySample("one.app:worker", listOf("one.app", "other.app"), 10L)),
            launcherPackageName = "launcher",
            labelsByPackage = emptyMap()
        )

        assertEquals("one.app", result.single().packageName)
    }

    @Test
    fun resolvesSinglePackageWhenProcessNamePackageIsAbsent() {
        val result = SettingsExternalAppMemoryRanker.rank(
            listOf(SettingsProcessMemorySample("process", listOf("one.app"), 10L)),
            launcherPackageName = "launcher",
            labelsByPackage = emptyMap()
        )

        assertEquals("one.app", result.single().packageName)
    }

    @Test
    fun ignoresAmbiguousSharedProcess() {
        val result = SettingsExternalAppMemoryRanker.rank(
            listOf(SettingsProcessMemorySample("shared", listOf("one.app", "two.app"), 90_000L)),
            launcherPackageName = "launcher",
            labelsByPackage = emptyMap()
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun ignoresNonPositivePss() {
        val result = SettingsExternalAppMemoryRanker.rank(
            samples = listOf(
                SettingsProcessMemorySample("zero", listOf("zero.app"), 0L),
                SettingsProcessMemorySample("negative", listOf("negative.app"), -1L)
            ),
            launcherPackageName = "launcher",
            labelsByPackage = emptyMap()
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun breaksEqualPssTiesByPackageName() {
        val result = SettingsExternalAppMemoryRanker.rank(
            samples = listOf(
                SettingsProcessMemorySample("z", listOf("z.app"), 10L),
                SettingsProcessMemorySample("a", listOf("a.app"), 10L)
            ),
            launcherPackageName = "launcher",
            labelsByPackage = emptyMap()
        )

        assertEquals(listOf("a.app", "z.app"), result.map { it.packageName })
    }

    @Test
    fun usesPackageNameWhenLabelIsMissing() {
        val result = SettingsExternalAppMemoryRanker.rank(
            listOf(SettingsProcessMemorySample("one", listOf("one.app"), 10L)),
            launcherPackageName = "launcher",
            labelsByPackage = emptyMap()
        )

        assertEquals(SettingsExternalAppMemoryEntry("one.app", "one.app", 10L), result.single())
    }

    @Test
    fun coercesNegativeLimitToZero() {
        val result = SettingsExternalAppMemoryRanker.rank(
            listOf(SettingsProcessMemorySample("one", listOf("one.app"), 10L)),
            launcherPackageName = "launcher",
            labelsByPackage = emptyMap(),
            limit = -1
        )

        assertTrue(result.isEmpty())
    }
}
