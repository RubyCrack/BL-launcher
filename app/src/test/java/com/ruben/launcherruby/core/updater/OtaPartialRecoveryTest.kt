package com.ruben.launcherruby.core.updater

import android.app.Application
import android.content.ContextWrapper
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.system.Os
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import org.robolectric.RuntimeEnvironment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CancellationException
import com.ruben.launcherruby.ui.home.JavapBytecode
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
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
            var failOnSync = 0
            var onSync: (() -> Unit)? = null
            @JvmStatic @Implementation fun fsync(fd: FileDescriptor) {
                onSync?.invoke()
                if (failOnSync > 0 && --failOnSync == 0) throw java.io.IOException("directory sync failed")
            }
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
        "https://github.com/RubyCrack/BL-launcher/releases/download/v99.0.0/update.apk",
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

    private fun saveMetadata(release: OtaRelease = this.release) {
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

    @Test fun betaPaginationCountsInvalidEntriesAndPrefersStableAcrossPages() = runBlocking {
        fun candidate(beta: Boolean) = JSONObject()
            .put("tag_name", release.versionName).put("body", release.notes)
            .put("draft", false).put("prerelease", beta)
            .put("assets", JSONArray().put(JSONObject().put("name", "update.apk")
                .put("browser_download_url", release.apkUrl).put("size", release.size)
                .put("digest", "sha256:${release.sha256}")))
        val first = JSONArray().put(candidate(true))
        repeat(29) { first.put(JSONObject()) }
        val second = JSONArray().put(candidate(false))
        val pages = mutableListOf<String>()
        setClient(originalClient.newBuilder().addInterceptor { chain ->
            val page = requireNotNull(chain.request().url.queryParameter("page"))
            pages += page
            val body = when (page) {
                "1" -> first
                "2" -> second
                else -> error("Unexpected page $page")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(body.toString().toResponseBody()).build()
        }.build())

        assertTrue(OtaUpdater.selectChannel(OtaChannel.BETA))
        val result = requireNotNull(OtaUpdater.check(context))
        assertEquals(listOf("1", "2"), pages)
        assertEquals(OtaState.Phase.AVAILABLE, result.phase)
        assertEquals(release, result.release)
    }

    @Test fun accOffAfterReservationPausesBeforeTheWorkerOpensHttp() = runBlocking {
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        rejectNetwork()
        mockkObject(JancarMcuEventMonitor)
        every { JancarMcuEventMonitor.state } returns MutableStateFlow(McuState(accActive = false))
        try {
            OtaUpdater.download(context, release.sha256) { }
            assertEquals(OtaState.Phase.PAUSED, state.value.phase)
            assertFalse(OtaUpdater.isDownloadRequested(release.sha256))
        } finally {
            unmockkObject(JancarMcuEventMonitor)
        }
    }

    @Test fun obsoleteWorkerCannotConsumeNewReservationForSameRelease() = runBlocking {
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        val generations = mutableListOf<Long>()
        OtaUpdater.requestDownloadWithGeneration { _, generation -> generations += generation }
        OtaUpdater.pauseActiveDownload()
        OtaUpdater.requestDownloadWithGeneration { _, generation -> generations += generation }

        try {
            OtaUpdater.download(context, release.sha256, generations[0]) { }
            fail("Obsolete attempt must not consume the current reservation")
        } catch (_: IllegalArgumentException) {
            assertTrue(OtaUpdater.isDownloadRequested(release.sha256))
            assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        }
    }

    @Test fun recoveryWithActualBytesTakesPriorityOverMetadataAlone() = runBlocking {
        saveMetadata()
        saveMetadata(release.copy(sha256 = "b".repeat(64), notes = "versionCode: 100000"))
        File(cache, "${release.sha256}.part").writeBytes(bytes.copyOf(25000))
        rejectNetwork()

        OtaUpdater.restoreVerifiedApk(context)

        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(release, state.value.release)
        assertEquals(25, state.value.progress)
    }

    @Test fun restoresPartialFromAlternateRepositoryWhileOffline() = runBlocking {
        val alternate = release.copy(apkUrl = release.apkUrl.replace("BL-launcher", "BL-launcher-releases"))
        saveMetadata(alternate)
        File(cache, "${alternate.sha256}.part").writeBytes(bytes.copyOf(25_000))
        rejectNetwork()

        OtaUpdater.restoreVerifiedApk(context)

        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(alternate, state.value.release)
        assertEquals(25, state.value.progress)
    }

    @Test fun failedPromotionSyncKeepsPreviousApkAndRetryUsesTheMovedPayload() = runBlocking {
        val signers = mockk<SigningInfo> {
            every { apkContentsSigners } returns arrayOf(Signature(byteArrayOf(42)))
        }
        val installed = PackageInfo().apply { longVersionCode = 1; signingInfo = signers }
        val archive = PackageInfo().apply {
            packageName = context.packageName
            longVersionCode = release.versionCode
            signingInfo = signers
        }
        val pm = mockk<PackageManager> {
            every { getPackageInfo(context.packageName, any<Int>()) } returns installed
            every { getPackageArchiveInfo(any(), any<Int>()) } returns archive
        }
        val signedContext = object : ContextWrapper(context) {
            override fun getPackageManager() = pm
        }
        val ready = File(cache, "${release.sha256}.apk")
        val previous = File(cache, "${"b".repeat(64)}.apk").apply { writeText("previous APK") }
        File(cache, "${release.sha256}.part").writeBytes(bytes)
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        rejectNetwork()

        DirectorySyncOs.failOnSync = 2 // Persist metadata, then fail to persist the payload rename.
        try {
            OtaUpdater.requestDownload { }
            OtaUpdater.download(signedContext, release.sha256) { }
            assertEquals(OtaState.Phase.ERROR, state.value.phase)
            assertTrue(previous.isFile)
            assertArrayEquals(bytes, ready.readBytes())
        } finally {
            DirectorySyncOs.failOnSync = 0
        }

        // A pause during promotion must not prune a previously verified APK.
        assertTrue(ready.renameTo(File(cache, "${release.sha256}.part")))
        var generation = 0L
        var syncs = 0
        OtaUpdater.requestDownloadWithGeneration { _, value -> generation = value }
        DirectorySyncOs.onSync = {
            if (++syncs == 2) OtaUpdater.pauseActiveDownload(release.sha256, generation)
        }
        try {
            OtaUpdater.download(signedContext, release.sha256, generation) { }
            assertEquals(OtaState.Phase.PAUSED, state.value.phase)
            assertTrue(previous.isFile)
        } finally {
            DirectorySyncOs.onSync = null
        }
        assertTrue(ready.renameTo(File(cache, "${release.sha256}.part")))
        syncs = 0
        OtaUpdater.requestDownload { }
        DirectorySyncOs.onSync = {
            if (++syncs == 2) OtaUpdater.pauseActiveDownload()
        }
        try {
            OtaUpdater.download(signedContext, release.sha256) { }
            assertEquals(OtaState.Phase.PAUSED, state.value.phase)
            assertTrue(previous.isFile)
        } finally {
            DirectorySyncOs.onSync = null
        }
        OtaUpdater.requestDownload { }
        OtaUpdater.download(signedContext, release.sha256) { }
        assertEquals(OtaState.Phase.READY, state.value.phase)
        assertEquals(ready, OtaUpdater.verifiedApk(signedContext))
        assertFalse(previous.exists())
    }

    @Test fun projectedFreeSpaceBelow128MiBRejectsBeforeMetadataOrHttp() = runTest {
        val large = release.copy(size = cache.usableSpace - 64L * 1024 * 1024)
        var calls = 0
        setClient(originalClient.newBuilder().addInterceptor { calls++; throw java.io.IOException("unexpected HTTP") }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = large)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, large.sha256) { }
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertTrue(state.value.message.contains("Espacio libre"))
        assertEquals(0, calls)
        assertFalse(File(cache, "${large.sha256}.json").exists())
        assertFalse(File(cache, "${large.sha256}.part").exists())
    }

    @Test fun transientServerFailureKeepsTheResumablePartial() = runTest {
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(bytes.copyOf(25000)) }
        val ranges = mutableListOf<String?>()
        setClient(originalClient.newBuilder().addInterceptor { chain ->
            ranges += chain.request().header("Range")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(503)
                .message("offline").body(ByteArray(0).toResponseBody()).build()
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(listOf("bytes=25000-"), ranges)
        assertArrayEquals(bytes.copyOf(25000), partial.readBytes())
    }

    @Test fun pauseDoesNotAllowResumeUntilInterruptedDownloadPublishesPaused() = runTest {
        var calls = 0
        setClient(originalClient.newBuilder().addInterceptor { chain ->
            calls++
            val offset = chain.request().header("Range")?.removePrefix("bytes=")
                ?.removeSuffix("-")?.toInt() ?: 0
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (offset > 0) 206 else 200).message("fixture")
                .apply { if (offset > 0) header("Content-Range", "bytes $offset-${bytes.lastIndex}/${bytes.size}") }
                .body(bytes.copyOfRange(offset, bytes.size).toResponseBody()).build()
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        var earlyStarts = 0

        OtaUpdater.download(context, release.sha256) {
            OtaUpdater.pauseActiveDownload()
            OtaUpdater.requestDownload { earlyStarts++ }
            throw java.io.IOException("cancelled call")
        }

        assertEquals(0, earlyStarts)
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        var resumes = 0
        OtaUpdater.requestDownload { resumes++ }
        assertEquals(1, resumes)
        OtaUpdater.download(context, release.sha256) { OtaUpdater.pauseActiveDownload() }
        assertEquals(2, calls)
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
    }

    @Test fun rangeResetRechecksSpaceWithoutDeletingThePartial() = runTest {
        val large = release.copy(size = cache.usableSpace - 64L * 1024 * 1024)
        val partial = File(cache, "${large.sha256}.part")
        java.io.RandomAccessFile(partial, "rw").use { it.setLength(large.size - 1024) }
        var calls = 0
        setClient(originalClient.newBuilder().addInterceptor { chain ->
            calls++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(416)
                .message("range expired").body(ByteArray(0).toResponseBody()).build()
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = large)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, large.sha256) { }
        assertEquals(1, calls)
        assertTrue(state.value.message.contains("Espacio libre"))
        assertEquals(large.size - 1024, partial.length())
    }

    @Test fun unsuccessfulRangeResetKeepsThePartialUntilReplacementBytesArrive() = runTest {
        val saved = bytes.copyOf(25000)
        for ((firstStatus, emptyReplacement) in listOf(200 to false, 206 to false, 206 to true, 416 to false, 416 to true)) {
            val partial = File(cache, "${release.sha256}.part").apply { writeBytes(saved) }
            val ranges = mutableListOf<String?>()
            setClient(originalClient.newBuilder().addInterceptor { chain ->
                ranges += chain.request().header("Range")
                if (ranges.size == 2 && !emptyReplacement) throw java.io.IOException("offline")
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(if (ranges.size == 1) firstStatus else 200).message("fixture")
                    .apply {
                        if (ranges.size == 1 && firstStatus == 206 && !emptyReplacement) {
                            header("Content-Range", "bytes 0-99999/100000")
                        }
                    }
                    .body(ByteArray(0).toResponseBody()).build()
            }.build())
            state.value = OtaState(OtaState.Phase.PAUSED, release = release)

            OtaUpdater.requestDownload { }
            OtaUpdater.download(context, release.sha256) { }

            assertEquals(listOf("bytes=25000-", null), ranges)
            assertEquals(OtaState.Phase.ERROR, state.value.phase)
            assertTrue("Partial must survive reset status=$firstStatus, empty=$emptyReplacement", partial.isFile)
            assertArrayEquals(saved, partial.readBytes())
        }
    }

    @Test fun range416DiscardsOldPartialAndRetriesExactlyOnceAtZero() = runTest {
        File(cache, "${release.sha256}.part").writeBytes(bytes.copyOf(25000))
        val ranges = mutableListOf<String?>()
        setClient(originalClient.newBuilder().addInterceptor { chain ->
            ranges += chain.request().header("Range")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (ranges.size == 1) 416 else 200).message("fixture")
                .body((if (ranges.size == 1) ByteArray(0) else bytes).toResponseBody()).build()
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { OtaUpdater.pauseActiveDownload() }
        assertEquals(listOf("bytes=25000-", null), ranges)
        val written = File(cache, "${release.sha256}.part").readBytes()
        assertTrue(written.size in 1 until bytes.size)
        assertArrayEquals(bytes.copyOf(written.size), written)
    }

    @Test fun cancellationAndIoFailureSyncThePartialBeforeClosing() = runTest {
        // Bootstrap-class constructor mocks are unstable across Robolectric sandboxes.
        val writer = JavapBytecode.method("com.ruben.launcherruby.core.updater.OtaUpdater\$download\$4", "public final java.lang.Object invokeSuspend(java.lang.Object);")
        assertEquals("Both normal and exceptional exits must sync before closing", 2,
            Regex("FileDescriptor\\.sync:").findAll(writer).count())
        for (failure in listOf(CancellationException("ACC_OFF"), java.io.IOException("socket closed"))) {
            File(cache, "${release.sha256}.part").delete()
            setClient(originalClient.newBuilder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                    .message("fixture").body(bytes.toResponseBody()).build()
            }.build())
            state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
            OtaUpdater.requestDownload { }
            run {
                try { OtaUpdater.download(context, release.sha256) { throw failure } }
                catch (cancelled: CancellationException) {
                    assertEquals(failure.javaClass, cancelled.javaClass)
                    assertEquals(failure.message, cancelled.message)
                }
                val written = File(cache, "${release.sha256}.part").readBytes()
                assertTrue(written.size in 1 until bytes.size)
                assertArrayEquals(bytes.copyOf(written.size), written)
            }
        }
    }

    @Test fun invalidReadyApkIsPurgedAfterVerificationFailure() = runTest {
        val apk = File(cache, "${release.sha256}.apk").apply { writeBytes(bytes) }
        state.value = OtaState(OtaState.Phase.READY, release = release)
        assertNull(OtaUpdater.verifiedApk(context))
        assertFalse(apk.exists())
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
    }

    @Test fun invalidReadyPayloadIsRemovedWithoutDeletingItsResumablePartial() = runTest {
        saveMetadata()
        val apk = File(cache, "${release.sha256}.apk").apply { writeBytes(bytes) }
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(bytes.copyOf(25000)) }
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertFalse(apk.exists())
        assertEquals(25000L, partial.length())
    }

    @Test fun automaticCheckPurgesAlreadyInstalledPayloadBeforeNetwork() = runTest {
        saveMetadata()
        val metadata = File(cache, "${release.sha256}.json")
        metadata.writeText(JSONObject(metadata.readText()).put("notes", "versionCode: 1").toString())
        val apk = File(cache, "${release.sha256}.apk").apply { writeBytes(bytes) }
        setClient(originalClient.newBuilder().addInterceptor { throw java.io.IOException("offline") }.build())
        OtaUpdater.check(context, OtaChannel.STABLE)
        assertFalse(apk.exists())
        assertFalse(metadata.exists())
    }

    @Test fun pruningOldApksKeepsOtherResumablePayloadsAndMetadata() {
        val digest = "b".repeat(64)
        val partial = File(cache, "$digest.part").apply { writeBytes(bytes.copyOf(100)) }
        val metadata = File(cache, "$digest.json").apply { writeText("retained") }
        val apk = File(cache, "$digest.apk").apply { writeBytes(bytes) }
        OtaUpdater.javaClass.getDeclaredMethod("pruneOldDownloads", android.content.Context::class.java,
            OtaRelease::class.java).apply { isAccessible = true }.invoke(OtaUpdater, context, release)
        assertFalse(apk.exists())
        assertTrue(partial.exists())
        assertTrue(metadata.exists())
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

    @Test fun failedManualCheckKeepsOfflineRecoveryAvailableOnFirstCheck() = runBlocking {
        saveMetadata()
        val saved = bytes.copyOf(25000)
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(saved) }
        setClient(originalClient.newBuilder().addInterceptor { throw java.io.IOException("offline") }.build())

        val result = requireNotNull(OtaUpdater.check(context))

        assertEquals(OtaState.Phase.PAUSED, result.phase)
        assertEquals(release, result.release)
        assertEquals(25, result.progress)
        assertTrue(result.message.contains("offline"))
        assertArrayEquals(saved, partial.readBytes())
    }

    @Test fun brokenMetadataFallsBackToValidTemporaryBeforeExpiringThePayload() = runBlocking {
        saveMetadata()
        val metadata = File(cache, "${release.sha256}.json")
        val temporary = metadata.copyTo(File(cache, "${release.sha256}.json.tmp"))
        metadata.writeText("{")
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(bytes.copyOf(25000)) }
        val old = System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(2)
        assertTrue(temporary.setLastModified(old))
        assertTrue(partial.setLastModified(old))
        rejectNetwork()

        OtaUpdater.restoreVerifiedApk(context)

        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(release, state.value.release)
        assertEquals(25, state.value.progress)
        assertArrayEquals(bytes.copyOf(25000), partial.readBytes())
        assertTrue(metadata.isFile)
        assertFalse(temporary.exists())
        assertNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun validPublishedMetadataIsPreservedOverStaleTemporaryCopy() = runBlocking {
        saveMetadata()
        val metadata = File(cache, "${release.sha256}.json")
        val publishedContent = metadata.readText()
        val temporary = File(cache, "${release.sha256}.json.tmp").apply { writeText("{\"tag\":\"stale\"}") }
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(bytes.copyOf(25000)) }
        rejectNetwork()

        OtaUpdater.restoreVerifiedApk(context)

        assertEquals(publishedContent, metadata.readText())
        assertTrue(temporary.exists())
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertArrayEquals(bytes.copyOf(25000), partial.readBytes())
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

    @Test fun resumeErrorBeforeFirstBytePreservesPreviousProgress() = runTest {
        File(cache, "${release.sha256}.part").writeBytes(bytes.copyOf(60_000))
        setClient(originalClient.newBuilder().addInterceptor { throw java.io.IOException("offline") }.build())
        state.value = OtaState(OtaState.Phase.PAUSED, progress = 60, release = release)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertEquals(60, state.value.progress)
    }

    @Test fun oversizedDownloadDeletesPoisonedPartialEvenWhenDetectedBeforeWrite() = runTest {
        val partial = File(cache, "${release.sha256}.part")
        setClient(originalClient.newBuilder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture")
                .body(ByteArray(bytes.size + 40_000) { 1 }.toResponseBody()).build()
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertFalse(partial.exists())
    }

    @Test fun staleServiceIntentSatisfiesApi28ForegroundContractWithoutDeadlocking() {
        val controller = org.robolectric.Robolectric.buildService(OtaDownloadService::class.java).create()
        val service = controller.get()
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        val intent = android.content.Intent(RuntimeEnvironment.getApplication(), OtaDownloadService::class.java)
            .setAction(OtaDownloadService.ACTION_START)
            .putExtra(OtaDownloadService.EXTRA_SHA256, "b".repeat(64))
        service.onStartCommand(intent, 0, 1)
        val shadow = org.robolectric.Shadows.shadowOf(service)
        assertTrue(shadow.isLastForegroundNotificationAttached || shadow.isForegroundStopped)
        assertTrue(shadow.isForegroundStopped)
        assertTrue(shadow.isStoppedBySelf)
        assertFalse(OtaUpdater.isDownloadRequested(release.sha256))
        controller.destroy()
    }

    @Test fun restoreVerifiedApkPreservesExplicitVersionCodeBeyond4000CharNotes() = runTest {
        val longNotesRelease = OtaReleaseParser.validate(
            draft = false, prerelease = false, tag = release.versionName,
            notes = "n".repeat(4500) + "\nversionCode: 99999",
            assets = listOf(OtaReleaseParser.Asset("update.apk", release.apkUrl, release.size, "sha256:${release.sha256}"))
        )
        assertEquals(4000, longNotesRelease.notes.length)
        assertFalse(longNotesRelease.notes.contains("versionCode"))
        setClient(originalClient.newBuilder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(bytes.toResponseBody()).build()
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = longNotesRelease)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, longNotesRelease.sha256) { OtaUpdater.pauseActiveDownload() }
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        state.value = OtaState()

        OtaUpdater.restoreVerifiedApk(context)

        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(longNotesRelease.versionCode, state.value.release?.versionCode)
    }
}
