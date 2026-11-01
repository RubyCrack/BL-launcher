package com.ruben.launcherruby.features.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicManagerAutoResumeDelegationContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt"
    ).readText()

    @Test
    fun `manager delegates auto resume decisions to controller`() {
        assertTrue(source.contains("private val autoResumeController = MusicAutoResumeController("))
        assertTrue(source.contains("autoResumeController.mark(packageName)"))
        assertTrue(source.contains("autoResumeController.evaluate(autoResumeSession("))
        assertTrue(source.contains("private val autoResumeWaitController = MusicAutoResumeWaitController("))
        assertTrue(source.contains("scopeProvider = { scope }"))
        assertTrue(source.contains("currentSession = { autoResumeSession(controladorActivo) }"))
        assertTrue(source.contains("autoResumeWaitController.ensureRunning()"))
        assertTrue(source.substringAfter("cancelAutoResume = {").substringBefore("\n        }").contains("autoResumeWaitController.clear()"))
        assertTrue(source.contains("autoResumeWaitController.discard(packageName)"))
        assertTrue(source.contains("autoResumeWaitController.clear()"))
        assertFalse(source.contains("autoResumeWaitJob"))
        assertFalse(source.contains("ensureAutoResumeWaitJob"))
        assertFalse(source.contains("cancelAutoResumeRequest"))

        assertFalse(source.contains("private val autoResumeCoordinator"))
        assertFalse(source.contains("private val autoResumeLogGate"))
        assertFalse(source.contains("private fun intentarAutoResume"))
    }
}
