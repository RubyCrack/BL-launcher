package com.ruben.launcherruby.core.updater

import android.app.Application
import android.content.ContextWrapper
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaCacheIsolationTest {
    @Test fun nonFileMetadataDoesNotBlockAnotherRecoverableDownload() = runBlocking {
        val directory = Files.createTempDirectory("ota-metadata-isolation").toFile()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir() = directory
        }
        val cache = File(directory, "updates").apply { mkdirs() }
        @Suppress("UNCHECKED_CAST")
        val state = OtaUpdater.javaClass.getDeclaredField("mutableState").apply { isAccessible = true }
            .get(null) as MutableStateFlow<OtaState>
        val previousState = state.value
        val previousChannel = OtaUpdater.channel
        val digest = "a".repeat(64)
        File(cache, "$digest.json").writeText(JSONObject()
            .put("tag", "v99.0.0").put("notes", "versionCode: 99999")
            .put("url", "https://github.com/RubyCrack/BL-launcher-releases/releases/download/v99.0.0/update.apk")
            .put("size", 1000).put("sha256", digest).put("prerelease", false).toString())
        File(cache, "$digest.part").writeBytes(ByteArray(100))
        val unreadableEntry = File(cache, "${"b".repeat(64)}.json").apply { mkdirs() }
        try {
            state.value = OtaState()
            assertTrue(OtaUpdater.selectChannel(OtaChannel.STABLE))
            OtaUpdater.restoreVerifiedApk(context)
            assertTrue(unreadableEntry.isDirectory)
            assertEquals(OtaState.Phase.PAUSED, state.value.phase)
            assertEquals(digest, state.value.release!!.sha256)
            assertEquals(10, state.value.progress)
        } finally {
            state.value = OtaState()
            OtaUpdater.selectChannel(previousChannel)
            state.value = previousState
            directory.deleteRecursively()
        }
    }
}
