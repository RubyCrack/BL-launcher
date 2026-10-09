package com.ruben.launcherruby.ui.main.profile

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.Assert.assertTrue

class MainProfileLaunchRecoveryExecutorTest {

    @Test
    fun fallbackWaitsForPersistenceBeforeWarningAndNavigation() = runBlocking {
        val committed = CompletableDeferred<Unit>()
        val effects = mutableListOf<String>()
        val executor = MainProfileLaunchRecoveryExecutor(
            persistInternalPackage = { committed.await(); effects += "persist" },
            showMissingPackageWarning = { effects += "warn" },
            launchInternalHome = { effects += "home" }
        )
        val job = launch { executor.recover("key", "missing") }
        yield()
        assertTrue(effects.isEmpty())
        committed.complete(Unit)
        job.join()
        assertEquals(listOf("persist", "warn", "home"), effects)
    }

    @Test
    fun fallbackPersistsInternalPackageWarnsAndLaunchesHomeInOrder() = runBlocking {
        val effects = mutableListOf<String>()
        val executor = MainProfileLaunchRecoveryExecutor(
            persistInternalPackage = { effects += "persist:$it" },
            showMissingPackageWarning = { effects += "warn:$it" },
            launchInternalHome = { effects += "home" }
        )

        executor.recover("profile.package.key", "missing.package")

        assertEquals(
            listOf("persist:profile.package.key", "warn:missing.package", "home"),
            effects
        )
    }
}
