package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertEquals
import org.junit.Test

class StartupOperationRunnerTest {
    @Test
    fun `failed operations are reported and later operations continue in order`() {
        val attempted = mutableListOf<String>()
        val failures = mutableListOf<String>()
        val runner = StartupOperationRunner { name, error ->
            failures += "$name:${error.message}"
        }

        runner.run(
            listOf(
                StartupOperation("first") {
                    attempted += "first"
                    error("first failed")
                },
                StartupOperation("second") {
                    attempted += "second"
                },
                StartupOperation("third") {
                    attempted += "third"
                    error("third failed")
                },
                StartupOperation("fourth") {
                    attempted += "fourth"
                }
            )
        )

        assertEquals(listOf("first", "second", "third", "fourth"), attempted)
        assertEquals(
            listOf("first:first failed", "third:third failed"),
            failures
        )
    }
}
