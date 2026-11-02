package com.ruben.launcherruby.core.updater

import android.app.Application
import android.content.ContextWrapper
import android.system.Os
import org.robolectric.RuntimeEnvironment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Implementation
import java.io.FileDescriptor
import sun.misc.Unsafe
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, shadows = [OtaPartialRecoveryTest.DirectorySyncOs::class])
class OtaPartialRecoveryTest {
    // Directory fsync needs Android; this JVM test exercises persistence ordering and recovery.
    @Implements(Os::class)
    class DirectorySyncOs {
        companion object {
            @JvmStatic @Implementation fun open(path: String, flags: Int, mode: Int) = FileDescriptor()
            @JvmStatic @Implementation fun fsync(fd: FileDescriptor) = Unit
            @JvmStatic @Implementation fun close(fd: FileDescriptor) = Unit
        }
    }

    private val directory = Files.createTempDirectory("ota-recovery").toFile()
    private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getFilesDir() = directory
    }
    private val cache = File(directory, "updates").apply { mkdirs() }
    private val bytes = ByteArray(100_000) { it.toByte() }
    private val release = OtaRelease(99999, "v99.0.0", "versionCode: 99999",
        "https://github.com/RubyCrack/BL-launcher-releases/releases/download/v99.0.0/update.apk",
        bytes.size.toLong(), MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }, false)
    @Suppress("UNCHECKED_CAST")
    private val state = OtaUpdater.javaClass.getDeclaredField("mutableState").apply {
        isAccessible = true
    }.get(null) as MutableStateFlow<OtaState>
    private val clientField = OtaUpdater.javaClass.getDeclaredField("client").apply { isAccessible = true }
    private val originalClient = clientField.get(null) as OkHttpClient

    private fun setClient(client: OkHttpClient) {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            .get(null) as Unsafe
        unsafe.putObjectVolatile(unsafe.staticFieldBase(clientField), unsafe.staticFieldOffset(clientField), client)
    }

    @Before fun setUp() {
        state.value = OtaState()
        assertTrue(OtaUpdater.selectChannel(OtaChannel.STABLE))
    }

    @After fun tearDown() {
        OtaUpdater.pauseActiveDownload()
        state.value = OtaState()
        OtaUpdater.selectChannel(OtaChannel.STABLE)
        setClient(originalClient)
        directory.deleteRecursively()
    }

    private fun saveMetadata() {
        File(cache, "${release.sha256}.json").writeText(JSONObject()
            .put("tag", release.versionName).put("notes", release.notes).put("url", release.apkUrl)
            .put("size", release.size).put("sha256", release.sha256)
            .put("prerelease", release.prerelease).toString())
    }

    private fun rejectNetwork() {
        setClient(originalClient.newBuilder().addInterceptor {
            throw AssertionError("Restoration must not consult the network")
        }.build())
    }

    @Test fun failedAutomaticCheckStillAllowsOfflinePartialRecovery() = runBlocking {
        saveMetadata()
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(bytes.copyOf(25000)) }
        setClient(originalClient.newBuilder().addInterceptor { throw java.io.IOException("offline") }.build())
        val result = OtaUpdater.check(context, OtaChannel.STABLE)
        assertEquals(OtaState.Phase.IDLE, result!!.phase)
        assertTrue(result.message.contains("offline"))
        rejectNetwork()
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(release, state.value.release)
        assertEquals(25, state.value.progress)
        assertEquals(25000L, partial.length())
    }

    @Test fun incompletePayloadRestoresPausedOfflineWithoutBecomingInstallable() = runBlocking {
        saveMetadata()
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(bytes.copyOf(25000)) }
        rejectNetwork()
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(release, state.value.release)
        assertEquals(25, state.value.progress)
        assertEquals(25000L, partial.length())
        assertNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun interruptionBeforeFirstByteRestoresPausedAtZero() = runBlocking {
        saveMetadata()
        rejectNetwork()
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(0, state.value.progress)
        assertNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun checkingPausedReleaseKeepsItsRecoveryMetadata() = runBlocking {
        saveMetadata()
        File(cache, "${release.sha256}.part").writeBytes(bytes.copyOf(25000))
        val catalog = JSONObject().put("tag_name", release.versionName).put("body", release.notes)
            .put("draft", false).put("prerelease", false).put("assets", org.json.JSONArray().put(
                JSONObject().put("name", "update.apk").put("browser_download_url", release.apkUrl)
                    .put("size", release.size).put("digest", "sha256:${release.sha256}")))
        setClient(originalClient.newBuilder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(catalog.toString().toResponseBody()).build()
        }.build())
        OtaUpdater.restoreVerifiedApk(context)
        OtaUpdater.check(context)
        assertEquals(OtaState.Phase.AVAILABLE, state.value.phase)
        state.value = OtaState()
        rejectNetwork()
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(25, state.value.progress)
    }

    @Test fun aCompleteInvalidPayloadIsRejectedInsteadOfRestoredPaused() = runBlocking {
        saveMetadata()
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(bytes) }
        rejectNetwork()
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.IDLE, state.value.phase)
        assertFalse(partial.exists())
        assertNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun pausedDownloadPersistsItsReleaseAndResumesRangeAfterStateLoss() = runBlocking {
        val ranges = mutableListOf<String?>()
        setClient(originalClient.newBuilder().addInterceptor { chain ->
            assertTrue("Persist metadata before HTTP", File(cache, "${release.sha256}.json").isFile)
            val range = chain.request().header("Range")
            ranges.add(range)
            val offset = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (offset > 0) 206 else 200).message("fixture")
                .apply { if (offset > 0) header("Content-Range", "bytes $offset-${bytes.lastIndex}/${bytes.size}") }
                .body(bytes.copyOfRange(offset, bytes.size).toResponseBody()).build()
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { OtaUpdater.pauseActiveDownload() }
        assertEquals(state.value.message, OtaState.Phase.PAUSED, state.value.phase)
        val offset = File(cache, "${release.sha256}.part").length()
        assertTrue(offset in 1 until release.size)
        state.value = OtaState() // Model a new process: no release or progress remains in memory.
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(listOf(null, "bytes=$offset-"), ranges)
        // These bytes are not an APK: resuming never bypasses package verification.
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertNull(OtaUpdater.verifiedApk(context))
    }
}
