package com.ruben.launcherruby.core.updater

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class OtaRecoveryTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(target.filesDir, "updates/ota-${UUID.randomUUID()}")
    private val context = object : ContextWrapper(target) {
        override fun getFilesDir() = directory
    }
    private val cache get() = File(directory, "updates").apply { mkdirs() }
    private val installed get() = target.packageManager.getPackageInfo(target.packageName, 0)
    private val stateField = OtaUpdater.javaClass.getDeclaredField("mutableState").apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    private val state = stateField.get(null) as MutableStateFlow<OtaState>
    private val clientField = OtaUpdater.javaClass.getDeclaredField("client").apply { isAccessible = true }
    private lateinit var originalClient: OkHttpClient
    private lateinit var originalState: OtaState
    private lateinit var originalChannel: OtaChannel

    @Before fun setUp() {
        originalState = state.value
        originalChannel = OtaUpdater.channel
        assertFalse(originalState.phase == OtaState.Phase.DOWNLOADING)
        state.value = OtaState()
        assertTrue(OtaUpdater.selectChannel(OtaChannel.STABLE))
        originalClient = clientField.get(null) as OkHttpClient
        directory.mkdirs()
    }

    @After fun tearDown() {
        clientField.set(null, originalClient)
        state.value = OtaState()
        OtaUpdater.selectChannel(originalChannel)
        state.value = originalState
        directory.deleteRecursively()
    }

    private fun release(bytes: ByteArray, code: Long = installed.longVersionCode + 1, tag: String = "v99.0.0") =
        OtaRelease(code, tag, "versionCode: $code\nCambios",
            "https://github.com/RubyCrack/BL-launcher-releases/releases/download/$tag/update.apk",
            bytes.size.toLong(), MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }, false)

    private fun metadata(release: OtaRelease): File = File(cache, "${release.sha256}.json").apply {
        writeText(JSONObject().put("tag", release.versionName).put("notes", release.notes)
            .put("url", release.apkUrl).put("size", release.size).put("sha256", release.sha256)
            .put("prerelease", release.prerelease).toString())
    }

    private fun catalog(release: OtaRelease) = JSONObject().put("tag_name", release.versionName)
        .put("body", release.notes).put("draft", false).put("prerelease", false)
        .put("assets", JSONArray().put(JSONObject().put("name", "update.apk")
            .put("browser_download_url", release.apkUrl).put("size", release.size)
            .put("digest", "sha256:${release.sha256}"))).toString()

    private fun serve(json: String) {
        clientField.set(null, originalClient.newBuilder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(json.toResponseBody()).build()
        }.build())
    }

    private fun signedUpdate(): ByteArray {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets
            .open("ota-update.apk").use { it.readBytes() }
        val fixture = File(directory, "fixture.apk").apply { writeBytes(bytes) }
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val archive = requireNotNull(target.packageManager.getPackageArchiveInfo(fixture.path, flags)) {
            "Android must parse the signed OTA fixture"
        }
        assertEquals(target.packageName, archive.packageName)
        assertEquals(installed.longVersionCode + 1, archive.longVersionCode)
        assertEquals(target.packageManager.getPackageInfo(target.packageName, flags).signingInfo!!
            .apkContentsSigners.map { it.toCharsString() },
            archive.signingInfo!!.apkContentsSigners.map { it.toCharsString() })
        fixture.delete()
        return bytes
    }

    @Test fun signedUpdateDownloadsRestoresAndProducesAReadableInstallerIntent() = runBlocking {
        val bytes = signedUpdate()
        val release = release(bytes)
        var requests = 0
        clientField.set(null, originalClient.newBuilder().addInterceptor { chain ->
            requests++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture")
                .body(if (chain.request().url.toString() == release.apkUrl) bytes.toResponseBody()
                    else catalog(release).toResponseBody()).build()
        }.build())
        OtaUpdater.check(context)
        assertEquals(OtaState.Phase.AVAILABLE, state.value.phase)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(state.value.message, OtaState.Phase.READY, state.value.phase)
        assertEquals(100, state.value.progress)
        assertEquals(2, requests)
        assertFalse(File(cache, "${release.sha256}.part").exists())
        assertTrue(File(cache, "${release.sha256}.json").isFile)

        state.value = OtaState()
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.READY, state.value.phase)
        assertEquals(2, requests)
        val apk = requireNotNull(OtaUpdater.verifiedApk(context))
        val intent = OtaUpdater.installIntent(target, apk)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals("${target.packageName}.updater", intent.data?.authority)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertArrayEquals(bytes, target.contentResolver.openInputStream(requireNotNull(intent.data))!!.use {
            it.readBytes()
        })
    }

    @Test fun failedMetadataWriteKeepsTheVerifiedPartialForAnOfflineRetry() = runBlocking {
        val bytes = signedUpdate()
        val release = release(bytes)
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(bytes) }
        val blockedMetadata = File(cache, "${release.sha256}.json.tmp").apply { mkdir() }
        clientField.set(null, originalClient.newBuilder().addInterceptor {
            throw AssertionError("A complete verified partial must not be downloaded again")
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertArrayEquals(bytes, partial.readBytes())
        assertFalse(File(cache, "${release.sha256}.apk").exists())
        assertTrue(blockedMetadata.delete())

        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(OtaState.Phase.READY, state.value.phase)
        assertNotNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun interruptedPromotionRecoversAnOldCompletePartial() = runBlocking {
        val bytes = signedUpdate()
        val release = release(bytes)
        metadata(release)
        val partial = File(cache, "${release.sha256}.part").apply {
            writeBytes(bytes)
            assertTrue(setLastModified(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2)))
        }
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.READY, state.value.phase)
        assertFalse(partial.exists())
        assertNotNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun failedApkRenameKeepsMetadataAndTheVerifiedPartialForRecovery() = runBlocking {
        val bytes = signedUpdate()
        val release = release(bytes)
        val partial = File(cache, "${release.sha256}.part").apply { writeBytes(bytes) }
        val blockedApk = File(cache, "${release.sha256}.apk").apply { mkdir() }
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertArrayEquals(bytes, partial.readBytes())
        assertTrue(File(cache, "${release.sha256}.json").isFile)

        assertTrue(blockedApk.delete())
        state.value = OtaState()
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.READY, state.value.phase)
        assertNotNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun interruptedMetadataRenameRecoversTheSignedPartial() = runBlocking {
        val bytes = signedUpdate()
        val release = release(bytes)
        val saved = metadata(release)
        assertTrue(saved.renameTo(File(cache, "${release.sha256}.json.tmp")))
        File(cache, "${release.sha256}.part").writeBytes(bytes)
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.READY, state.value.phase)
        assertTrue(saved.isFile)
        assertNotNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun recoveryStillRejectsACorruptedCompletePartial() = runBlocking {
        val bytes = signedUpdate()
        val release = release(bytes)
        metadata(release)
        File(cache, "${release.sha256}.part").writeBytes(bytes.apply { this[0] = (this[0] + 1).toByte() })
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.IDLE, state.value.phase)
        assertNull(OtaUpdater.verifiedApk(context))
        assertFalse(File(cache, "${release.sha256}.apk").exists())
    }

    @Test fun matchingHashCannotMakeAnInvalidPackageReady() = runBlocking {
        val bytes = "not an APK".toByteArray()
        val release = release(bytes)
        File(cache, "${release.sha256}.apk").writeBytes(bytes)
        serve(catalog(release))
        OtaUpdater.check(context)
        assertEquals(OtaState.Phase.AVAILABLE, state.value.phase)
        assertFalse(File(cache, "${release.sha256}.apk").exists())
    }

    @Test fun aLowerTagCannotHideAHigherVersionCode() = runBlocking {
        val release = release(byteArrayOf(1), tag = "v0.0.1")
        serve(catalog(release))
        OtaUpdater.check(context)
        assertEquals(OtaState.Phase.AVAILABLE, state.value.phase)
        assertEquals(release.versionCode, state.value.release?.versionCode)
    }

    @Test fun checkingAnotherReleaseKeepsThePreviousVerifiedFiles() = runBlocking {
        val previous = release(byteArrayOf(1))
        val previousApk = File(cache, "${previous.sha256}.apk").apply { writeBytes(byteArrayOf(1)) }
        val previousMetadata = metadata(previous)
        state.value = OtaState(OtaState.Phase.READY, release = previous)
        serve(catalog(release(byteArrayOf(2), installed.longVersionCode + 2)))
        OtaUpdater.check(context)
        assertTrue(previousApk.exists())
        assertTrue(previousMetadata.exists())
    }

    @Test fun installedReleaseAndItsCompanionFilesAreRemovedTogether() = runBlocking {
        val release = release(byteArrayOf(1), installed.longVersionCode)
        metadata(release)
        val companions = listOf("apk", "part", "json.tmp").map { extension ->
            File(cache, "${release.sha256}.$extension").apply { writeText("old") }
        }
        OtaUpdater.restoreVerifiedApk(context)
        assertTrue(companions.none { it.exists() })
    }

    @Test fun abandonedFilesExpireButRecentOrphansSurviveForRecovery() = runBlocking {
        val old = listOf("part", "apk", "json.tmp").mapIndexed { index, extension ->
            File(cache, "${index.toString().repeat(64)}.$extension").apply {
                writeText("interrupted")
                assertTrue(setLastModified(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2)))
            }
        }
        val recent = File(cache, "${"f".repeat(64)}.apk").apply { writeText("recent") }
        OtaUpdater.restoreVerifiedApk(context)
        assertTrue(old.none { it.exists() })
        assertTrue(recent.exists())
    }

    @Test fun aRealApkWithTheWrongVersionCodeIsRejected() = runBlocking {
        val bytes = File(target.applicationInfo.sourceDir).readBytes()
        val release = release(bytes)
        File(cache, "${release.sha256}.apk").writeBytes(bytes)
        serve(catalog(release))
        OtaUpdater.check(context)
        assertEquals(OtaState.Phase.AVAILABLE, state.value.phase)
        assertFalse(File(cache, "${release.sha256}.apk").exists())
    }

    @Test fun legacyTagsStillWorkButMalformedVersionMetadataFailsClosed() = runBlocking {
        serve(JSONObject().put("tag_name", "v0.0.1").put("body", "Old release").toString())
        OtaUpdater.check(context)
        assertEquals(OtaState.Phase.CURRENT, state.value.phase)
        serve(JSONObject().put("tag_name", "v0.0.1").put("body", "versionCode: invalid").toString())
        OtaUpdater.check(context)
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
    }

    @Test fun alternateRepositorySignedDownloadRestoresOfflineAndResumesWithoutCatalog() = runBlocking {
        val bytes = signedUpdate()
        val canonical = release(bytes)
        val release = canonical.copy(apkUrl = canonical.apkUrl.replace("BL-launcher-releases", "BL-launcher"))
        val offset = bytes.size / 2
        metadata(release)
        File(cache, "${release.sha256}.part").writeBytes(bytes.copyOf(offset))
        var requests = 0
        clientField.set(null, originalClient.newBuilder().addInterceptor { chain ->
            requests++
            assertEquals(release.apkUrl, chain.request().url.toString())
            assertEquals("bytes=$offset-", chain.request().header("Range"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(206).message("fixture")
                .header("Content-Range", "bytes $offset-${bytes.lastIndex}/${bytes.size}")
                .body(bytes.copyOfRange(offset, bytes.size).toResponseBody()).build()
        }.build())
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(0, requests)
        assertNull(OtaUpdater.verifiedApk(context))
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(1, requests)
        assertEquals(state.value.message, OtaState.Phase.READY, state.value.phase)
        assertNotNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun readyBuildWinsOverDifferentPartialOfTheSameVersion() = runBlocking {
        val bytes = signedUpdate()
        val canonical = release(bytes)
        val partial = canonical.copy(sha256 = "0".repeat(64))
        val ready = canonical.copy(apkUrl = canonical.apkUrl.replace("BL-launcher-releases", "BL-launcher"))
        metadata(partial)
        File(cache, "${partial.sha256}.part").writeBytes(bytes.copyOf(bytes.size / 2))
        metadata(ready)
        File(cache, "${ready.sha256}.apk").writeBytes(bytes)

        OtaUpdater.restoreVerifiedApk(context)

        assertEquals(OtaState.Phase.READY, state.value.phase)
        assertEquals(ready, state.value.release)
    }

    @Test fun newerPartialPreventsFallingBackToOlderReadyBuild() = runBlocking {
        val bytes = signedUpdate()
        val olderReady = release(bytes, installed.longVersionCode + 1)
        val newerPartial = release(bytes, installed.longVersionCode + 2).copy(sha256 = "c".repeat(64))
        metadata(olderReady)
        File(cache, "${olderReady.sha256}.apk").writeBytes(bytes)
        metadata(newerPartial)
        File(cache, "${newerPartial.sha256}.part").writeBytes(bytes.copyOf(bytes.size / 2))

        OtaUpdater.restoreVerifiedApk(context)

        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertEquals(newerPartial, state.value.release)
        assertNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun pauseKeepsProgressAndResumeUsesTheSavedByteOffset() = runBlocking {
        val bytes = ByteArray(100_000) { it.toByte() }
        val release = release(bytes)
        val ranges = mutableListOf<String?>()
        clientField.set(null, originalClient.newBuilder().addInterceptor { chain ->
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
        assertEquals(OtaState.Phase.PAUSED, state.value.phase)
        assertTrue(state.value.progress in 1..99)
        val offset = File(cache, "${release.sha256}.part").length()
        assertTrue(offset in 1 until release.size)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(listOf(null, "bytes=$offset-"), ranges)
        // The complete payload deliberately fails package validation, never becoming installable.
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertFalse(File(cache, "${release.sha256}.part").exists())
        assertFalse(File(cache, "${release.sha256}.apk").exists())
    }

    @Test fun ignoredRangeRestartsOnceWithoutAppendingTheFullResponse() = runBlocking {
        val bytes = ByteArray(50_000) { it.toByte() }
        val release = release(bytes)
        File(cache, "${release.sha256}.part").writeBytes(bytes.copyOfRange(0, 1234))
        val ranges = mutableListOf<String?>()
        clientField.set(null, originalClient.newBuilder().addInterceptor { chain ->
            ranges.add(chain.request().header("Range"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(bytes.toResponseBody()).build()
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(context, release.sha256) { }
        assertEquals(listOf("bytes=1234-", null), ranges)
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertEquals("APK, tamaño, SHA-256 o firma no válidos", state.value.message)
        assertFalse(File(cache, "${release.sha256}.part").exists())
    }

    @Test fun completedPartialIsPackageVerifiedBeforeAnyNewDownloadAndInvalidVersionIsRejected() = runBlocking {
        val bytes = File(target.applicationInfo.sourceDir).readBytes()
        val release = release(bytes)
        File(cache, "${release.sha256}.part").writeBytes(bytes)
        var packageChecks = 0
        var requests = 0
        val checkedContext = object : ContextWrapper(context) {
            override fun getPackageName(): String {
                packageChecks++
                return super.getPackageName()
            }
        }
        clientField.set(null, originalClient.newBuilder().addInterceptor { chain ->
            requests++
            assertTrue("Verify the completed partial before opening HTTP", packageChecks > 0)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(503).message("fixture").body("".toResponseBody()).build()
        }.build())
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        OtaUpdater.requestDownload { }
        OtaUpdater.download(checkedContext, release.sha256) { }
        assertEquals(1, requests)
        // Same signature/package but installed version: it must never become an update.
        assertEquals(OtaState.Phase.ERROR, state.value.phase)
        assertFalse(File(cache, "${release.sha256}.apk").exists())
    }

    @Test fun automaticOfflineFailureDoesNotHideASignedReadyApk() = runBlocking {
        val bytes = signedUpdate()
        val update = release(bytes)
        metadata(update)
        File(cache, "${update.sha256}.apk").writeBytes(bytes)
        clientField.set(null, originalClient.newBuilder().addInterceptor { throw java.io.IOException("offline") }.build())
        val result = OtaUpdater.check(context, OtaChannel.STABLE)
        assertEquals(OtaState.Phase.IDLE, result!!.phase)
        OtaUpdater.restoreVerifiedApk(context)
        assertEquals(OtaState.Phase.READY, state.value.phase)
        assertEquals(update, state.value.release)
        assertNotNull(OtaUpdater.verifiedApk(context))
    }

    @Test fun unreadableMetadataKeepsItsFilesAndDoesNotBlockAnotherPartial() = runBlocking {
        val good = release(ByteArray(1000) { 1 })
        val bad = release(ByteArray(1000) { 2 }, installed.longVersionCode + 2)
        metadata(good)
        File(cache, "${good.sha256}.part").writeBytes(ByteArray(100))
        val unreadable = metadata(bad)
        val retainedPartial = File(cache, "${bad.sha256}.part").apply { writeBytes(ByteArray(100)) }
        val retainedTemporary = File(cache, "${bad.sha256}.json.tmp").apply { writeText("unfinished metadata") }
        val old = System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(2)
        listOf(unreadable, retainedPartial, retainedTemporary).forEach { assertTrue(it.setLastModified(old)) }
        assertTrue(unreadable.setReadable(false, false))
        try {
            assertFalse(unreadable.canRead())
            OtaUpdater.restoreVerifiedApk(context)
            assertEquals(OtaState.Phase.PAUSED, state.value.phase)
            assertEquals(good.sha256, state.value.release!!.sha256)
            assertEquals(10, state.value.progress)
            assertTrue(unreadable.isFile)
            assertEquals(100L, retainedPartial.length())
            assertTrue(retainedTemporary.isFile)
        } finally {
            unreadable.setReadable(true, true)
        }
    }

    @Test fun cancelledRestoreDoesNotDeleteOrPublishItsUnfinishedVerification() = runBlocking {
        val bytes = "not an APK".toByteArray()
        val release = release(bytes)
        val saved = metadata(release)
        File(cache, "${release.sha256}.apk").writeBytes(bytes)
        val entered = CountDownLatch(1)
        val continueRead = CountDownLatch(1)
        val blockedContext = object : ContextWrapper(context) {
            override fun getPackageManager(): PackageManager {
                entered.countDown()
                check(continueRead.await(5, TimeUnit.SECONDS))
                return target.packageManager
            }
        }
        val job = launch(Dispatchers.Default) { OtaUpdater.restoreVerifiedApk(blockedContext) }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            job.cancel()
        } finally { continueRead.countDown() }
        job.join()
        assertTrue(saved.exists())
        assertEquals(OtaState.Phase.IDLE, state.value.phase)
    }
}
