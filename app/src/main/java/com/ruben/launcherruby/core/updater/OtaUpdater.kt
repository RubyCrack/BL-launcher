package com.ruben.launcherruby.core.updater

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.net.LauncherHttpClients
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class OtaState(
    val phase: Phase = Phase.IDLE,
    val message: String = "Pulsa COMPROBAR para buscar una versión estable.",
    val progress: Int = 0,
    val release: OtaRelease? = null
) {
    enum class Phase { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, PAUSED, READY, ERROR }

    fun checkFailed(error: String): OtaState = when (phase) {
        Phase.READY -> copy(message = "No se pudo comprobar la versión. APK verificado disponible.")
        Phase.PAUSED -> copy(message = error)
        else -> copy(phase = Phase.ERROR, message = error)
    }
}

internal sealed class OtaInstallPlan {
    data class Launch(val intent: Intent) : OtaInstallPlan()
    data class RequireUnknownSources(val intent: Intent) : OtaInstallPlan()
    object Invalid : OtaInstallPlan()
}

internal object OtaUpdater {
    private const val STABLE_RELEASE_URL =
        "https://api.github.com/repos/RubyCrack/BL-launcher-releases/releases/latest"
    private const val BETA_RELEASES_URL =
        "https://api.github.com/repos/RubyCrack/BL-launcher-releases/releases?per_page=30&page="
    private const val CATALOG_PAGE_SIZE = 30
    private const val MAX_CATALOG_PAGES = 10
    @OptIn(ExperimentalCoroutinesApi::class)
    private val DOWNLOAD_DISPATCHER = Dispatchers.IO.limitedParallelism(1)
    private val client = LauncherHttpClients.base.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val url = chain.request().url
            val hostAllowed = url.host == "github.com" || url.host == "api.github.com" ||
                url.host.endsWith(".githubusercontent.com")
            if (url.scheme != "https" || url.port != 443 || !hostAllowed) {
                throw IOException("Redirección OTA no permitida: ${url.host}")
            }
            chain.proceed(chain.request())
        }
        .build()
    private val mutableState = MutableStateFlow(OtaState())
    val state: StateFlow<OtaState> = mutableState
    private val channelLock = Any()
    private val cacheMutex = Mutex()
    private val cacheFileName = Regex("^[0-9a-f]{64}\\.(apk|part|json|json\\.tmp)$")
    private val abandonedFileAgeMs = TimeUnit.DAYS.toMillis(1)
    private var checkInFlight = false
    private var downloadRequested = false
    @Volatile private var selectedChannel = OtaChannel.STABLE
    @Volatile private var activeCall: Call? = null
    @Volatile private var paused = false

    val channel: OtaChannel get() = selectedChannel

    fun selectChannel(channel: OtaChannel): Boolean = synchronized(channelLock) {
        if (checkInFlight || downloadRequested ||
            state.value.phase == OtaState.Phase.DOWNLOADING) return false
        if (selectedChannel == channel) return true
        selectedChannel = channel
        mutableState.value = OtaState(message = checkPrompt(channel))
        return true
    }

    suspend fun restoreVerifiedApk(context: Context) = withContext(DispatcherProvider.storage) {
        cacheMutex.withLock {
            if (state.value.phase != OtaState.Phase.IDLE) return@withLock
            val channel = selectedChannel
            try {
                val releases = cleanCache(context).filter {
                    channel == OtaChannel.BETA || !it.prerelease
                }.sortedByDescending { it.versionCode }
                var recovered: OtaState? = null
                for (release in releases) {
                    val apk = readyFile(context, release)
                    val partial = partialFile(context, release)
                    val ready = verifyApk(context, apk, release)
                    val completePartial = !ready && verifyApk(context, partial, release)
                    currentCoroutineContext().ensureActive()
                    if (ready || completePartial) {
                        if (completePartial) promotePartial(partial, apk)
                        recovered = readyState(release)
                        break
                    }
                    deleteQuietly(apk)
                    val downloaded = partial.length()
                    if (partial.isFile && downloaded in 1 until release.size) {
                        recovered = pausedState(release, downloaded)
                        break
                    }
                    // A metadata-only entry can recover a download stopped before its first byte.
                    if (!apk.exists() && (!partial.exists() || partial.isFile && downloaded == 0L)) {
                        if (recovered == null) recovered = pausedState(release, 0L)
                    } else {
                        removeCachedRelease(context, release.sha256)
                    }
                }
                synchronized(channelLock) {
                    if (recovered != null && !checkInFlight && state.value.phase == OtaState.Phase.IDLE &&
                        selectedChannel == channel) {
                        mutableState.value = recovered
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                synchronized(channelLock) {
                    if (state.value.phase == OtaState.Phase.IDLE && selectedChannel == channel) {
                        mutableState.value = state.value.copy(
                            message = "No se pudo recuperar el APK. Vuelve a comprobar la actualización."
                        )
                    }
                }
            }
        }
    }

    private fun pausedState(release: OtaRelease, downloaded: Long) = OtaState(
        OtaState.Phase.PAUSED, "Descarga pausada. Puedes reanudarla.", (downloaded * 100 / release.size).toInt(), release
    )

    private fun readyState(release: OtaRelease) =
        OtaState(OtaState.Phase.READY, "APK verificado. Listo para instalar.", 100, release)

    suspend fun check(context: Context, startupChannel: OtaChannel? = null): OtaState? = withContext(DispatcherProvider.network) {
        val requestedChannel = startupChannel ?: selectedChannel
        if (startupChannel == null && state.value.phase == OtaState.Phase.IDLE) {
            restoreVerifiedApk(context)
        }
        val start = synchronized(channelLock) {
            if (checkInFlight || downloadRequested || state.value.phase == OtaState.Phase.DOWNLOADING ||
                selectedChannel != requestedChannel ||
                (startupChannel != null && state.value.phase != OtaState.Phase.IDLE)) null
            else {
                checkInFlight = true
                val channel = selectedChannel
                val previous = state.value
                mutableState.value = OtaState(
                    OtaState.Phase.CHECKING,
                    if (channel == OtaChannel.BETA) "Buscando versiones beta y estables…"
                    else "Buscando versión estable…"
                )
                channel to previous
            }
        } ?: return@withContext null
        val (channel, previous) = start
        try {
            withContext(DispatcherProvider.storage) { cacheMutex.withLock { cleanCache(context) } }
            @Suppress("DEPRECATION")
            val installed = context.packageManager.getPackageInfo(context.packageName, 0)
            val release = if (channel == OtaChannel.BETA) {
                selectBetaRelease()
            } else {
                val json = fetchReleaseJson(STABLE_RELEASE_URL, 128 * 1024)
                OtaReleaseParser.parseStable(json, installed.versionName.orEmpty()) ?: run {
                    currentCoroutineContext().ensureActive()
                    mutableState.value = OtaState(OtaState.Phase.CURRENT, "Ya tienes la versión más reciente.")
                    return@withContext state.value
                }
            }
            val installedVersion = installed.longVersionCode
            currentCoroutineContext().ensureActive()
            if (release.versionCode <= installedVersion) {
                mutableState.value = OtaState(OtaState.Phase.CURRENT, "Ya tienes la versión más reciente.")
                return@withContext state.value
            }
            val phase = withContext(DispatcherProvider.storage) {
                cacheMutex.withLock {
                    val ready = readyFile(context, release)
                    if (verifyApk(context, ready, release)) {
                        currentCoroutineContext().ensureActive()
                        saveReleaseMetadata(context, release)
                        OtaState.Phase.READY
                    } else {
                        currentCoroutineContext().ensureActive()
                        removeCachedRelease(context, release.sha256, keepPartial = true)
                        OtaState.Phase.AVAILABLE
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            val result = if (phase == OtaState.Phase.READY) readyState(release) else OtaState(
                phase = phase,
                message = "Nueva versión ${release.versionName}${if (release.prerelease) " · Beta" else " · Estable"} disponible.",
                release = release
            )
            mutableState.value = result
            result
        } catch (failure: Exception) {
            if (failure is CancellationException) {
                mutableState.value = previous
                throw failure
            }
            val message = failure.message ?: "No se pudo consultar GitHub"
            // Startup failure must leave local recovery available when Settings opens offline.
            val result = if (startupChannel != null) previous.copy(message = message)
                else previous.checkFailed(message)
            mutableState.value = result
            result
        } finally {
            synchronized(channelLock) { checkInFlight = false }
        }
    }

    fun startDownload(context: Context) = requestDownload { release ->
        val intent = Intent(context, OtaDownloadService::class.java)
            .setAction(OtaDownloadService.ACTION_START)
            .putExtra(OtaDownloadService.EXTRA_SHA256, release.sha256)
        ContextCompat.startForegroundService(context, intent)
    }

    internal fun requestDownload(startService: (OtaRelease) -> Unit) {
        val current = synchronized(channelLock) {
            val current = state.value
            if (checkInFlight || downloadRequested ||
                current.phase !in listOf(OtaState.Phase.AVAILABLE, OtaState.Phase.PAUSED, OtaState.Phase.ERROR) ||
                current.release == null) return
            downloadRequested = true
            paused = false
            current
        }
        try {
            startService(requireNotNull(current.release))
        } catch (failure: Exception) {
            synchronized(channelLock) {
                downloadRequested = false
                if (state.value == current) {
                    mutableState.value = current.copy(
                        phase = OtaState.Phase.ERROR,
                        message = failure.message ?: "No se pudo iniciar la descarga"
                    )
                }
            }
        }
    }

    internal fun isDownloadRequested(sha256: String): Boolean = synchronized(channelLock) {
        downloadRequested && state.value.release?.sha256 == sha256
    }

    internal fun isPausedBeforeStart(sha256: String): Boolean = synchronized(channelLock) {
        paused && !downloadRequested && state.value.release?.sha256 == sha256
    }

    internal fun clearPendingDownload(sha256: String) = synchronized(channelLock) {
        if (downloadRequested && state.value.release?.sha256 == sha256) {
            downloadRequested = false
        }
    }

    fun pauseActiveDownload() = synchronized(channelLock) {
        paused = true
        if (downloadRequested) {
            downloadRequested = false
            mutableState.value = state.value.copy(
                phase = OtaState.Phase.PAUSED,
                message = "Descarga pausada. Puedes reanudarla."
            )
        }
        activeCall?.cancel()
    }

    fun reportDownloadFailure(sha256: String, message: String) = synchronized(channelLock) {
        val current = state.value
        if ((downloadRequested || current.phase == OtaState.Phase.DOWNLOADING) &&
            current.release?.sha256 == sha256) {
            downloadRequested = false
            mutableState.value = current.copy(phase = OtaState.Phase.ERROR, message = message)
        }
    }

    suspend fun download(context: Context, sha256: String, onProgress: (Int) -> Unit) =
        withContext(DOWNLOAD_DISPATCHER) {
            val release = synchronized(channelLock) {
                val release = state.value.release ?: error("Release no disponible")
                require(downloadRequested && release.sha256 == sha256) { "Release desactualizada" }
                downloadRequested = false
                val initialProgress = state.value.takeIf { it.release?.sha256 == release.sha256 }?.progress ?: 0
                mutableState.value = OtaState(OtaState.Phase.DOWNLOADING, "Descargando APK…", initialProgress, release)
                release
            }
            val partial = partialFile(context, release)
            val ready = readyFile(context, release)
            partial.parentFile?.mkdirs()
            var partialVerified = false
            var overflowed = false
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                if (it != null) activeCall?.cancel()
            }
            try {
                if (paused) error("Descarga pausada")
                val recoveredReady = withContext(DispatcherProvider.storage) {
                    cacheMutex.withLock {
                        if (verifyApk(context, ready, release)) {
                            completeDownload(context, ready, ready, release)
                            true
                        } else if (verifyApk(context, partial, release)) {
                            partialVerified = true
                            completeDownload(context, partial, ready, release)
                            true
                        } else false
                    }
                }
                if (recoveredReady) return@withContext
                var offset = partial.length().takeIf { it < release.size } ?: 0L
                if (offset == 0L) deleteQuietly(partial)
                requireDownloadSpace(partial, release.size - offset)
                withContext(DispatcherProvider.storage) {
                    cacheMutex.withLock {
                        currentCoroutineContext().ensureActive()
                        if (paused) error("Descarga pausada")
                        // A new process must be able to resume without consulting the release catalog.
                        saveReleaseMetadata(context, release)
                    }
                }
                val request = Request.Builder().url(release.apkUrl)
                    .header("User-Agent", "BL-LAUNCHER-Updater")
                    .apply { if (offset > 0L) header("Range", "bytes=$offset-") }
                    .build()
                var response = client.newCall(request).also { activeCall = it; if (paused) it.cancel() }.execute()
                val restartingPartial = offset > 0L && response.code in listOf(200, 416)
                if (restartingPartial) {
                    response.close()
                    offset = 0L
                    requireDownloadSpace(partial, release.size)
                    response = client.newCall(request.newBuilder().removeHeader("Range").build())
                        .also { activeCall = it; if (paused) it.cancel() }.execute()
                }
                response.use { result ->
                    if (offset > 0L) {
                        require(result.code == 206) { "Descarga HTTP ${result.code}" }
                        val expectedRange = "bytes $offset-${release.size - 1}/${release.size}"
                        if (result.header("Content-Range") != expectedRange) {
                            deleteQuietly(partial)
                            error("Respuesta Range no válida")
                        }
                    } else {
                        require(result.code == 200) { "Respuesta de descarga no válida" }
                    }
                    val body = result.body ?: error("Descarga vacía")
                    if (restartingPartial) {
                        // Opening the output truncates the saved bytes, so wait for replacement data first.
                        require(body.source().request(1L)) { "Descarga vacía" }
                        currentCoroutineContext().ensureActive()
                        if (paused) error("Descarga pausada")
                    }
                    val stream = body.byteStream()
                    FileOutputStream(partial, offset > 0L).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var written = offset
                        var lastPercent = -1
                        var writeFailure: Exception? = null
                        var syncFailure: IOException? = null
                        try {
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                if (paused) error("Descarga pausada")
                                val count = stream.read(buffer)
                                if (count < 0) break
                                written += count
                                if (written > release.size) {
                                    overflowed = true
                                    error("APK supera el tamaño declarado")
                                }
                                output.write(buffer, 0, count)
                                val percent = (written * 100 / release.size).toInt()
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    mutableState.value = OtaState(
                                        OtaState.Phase.DOWNLOADING,
                                        "Descargando APK: $percent %", percent, release
                                    )
                                    onProgress(percent)
                                }
                            }
                        } catch (failure: Exception) { writeFailure = failure; throw failure }
                        finally {
                            try { output.fd.sync() } catch (error: IOException) {
                                if (writeFailure != null) writeFailure.addSuppressed(error) else syncFailure = error
                            }
                        }
                        syncFailure?.let { throw it }
                    }
                }
                withContext(DispatcherProvider.storage) {
                    cacheMutex.withLock {
                        require(verifyApk(context, partial, release)) { "APK, tamaño, SHA-256 o firma no válidos" }
                        partialVerified = true
                        completeDownload(context, partial, ready, release)
                    }
                }
            } catch (failure: Exception) {
                val interrupted = paused || failure is CancellationException
                mutableState.value = state.value.copy(
                    phase = if (interrupted) OtaState.Phase.PAUSED else OtaState.Phase.ERROR,
                    message = if (interrupted) "Descarga pausada. Puedes reanudarla."
                    else failure.message ?: "Error de descarga"
                )
                if (!interrupted && !partialVerified && (overflowed || partial.length() >= release.size)) deleteQuietly(partial)
                if (failure is CancellationException) throw failure
            } finally {
                cancelHandle?.dispose()
                activeCall = null
            }
        }

    private suspend fun completeDownload(context: Context, verified: File, ready: File, release: OtaRelease) {
        currentCoroutineContext().ensureActive()
        if (paused) error("Descarga pausada")
        // Persist recovery information before consuming the only verified payload.
        saveReleaseMetadata(context, release)
        currentCoroutineContext().ensureActive()
        if (paused) error("Descarga pausada")
        if (verified != ready) promotePartial(verified, ready)
        pruneOldDownloads(context, release)
        mutableState.value = readyState(release)
    }

    suspend fun verifiedApk(context: Context): File? = withContext(DispatcherProvider.storage) {
        val current = state.value
        if (current.phase != OtaState.Phase.READY) return@withContext null
        val release = current.release ?: return@withContext null
        cacheMutex.withLock {
            val file = readyFile(context, release)
            if (verifyApk(context, file, release)) file.takeIf { isCurrentVerifiedApk(it) } else {
                deleteQuietly(file)
                synchronized(channelLock) {
                    if (state.value == current) mutableState.value = current.copy(phase = OtaState.Phase.ERROR,
                        message = "APK, tamaño, SHA-256 o firma no válidos")
                }
                null
            }
        }
    }

    fun isCurrentVerifiedApk(file: File): Boolean = synchronized(channelLock) {
        val current = state.value
        val release = current.release ?: return false
        current.phase == OtaState.Phase.READY && file.name == "${release.sha256}.apk" &&
            (selectedChannel == OtaChannel.BETA || !release.prerelease)
    }

    suspend fun prepareInstall(context: Context): OtaInstallPlan {
        val apk = verifiedApk(context)
        return when {
            apk == null || !isCurrentVerifiedApk(apk) -> OtaInstallPlan.Invalid
            !canInstall(context) -> OtaInstallPlan.RequireUnknownSources(unknownSourcesIntent(context))
            else -> OtaInstallPlan.Launch(installIntent(context, apk))
        }
    }

    fun installIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updater", file)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, false)
        }
    }

    fun unknownSourcesIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"))

    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    private fun updateDirectory(context: Context) = File(context.filesDir, "updates")
    private fun removeCachedRelease(context: Context, digest: String, keepPartial: Boolean = false) {
        val extensions = if (keepPartial) listOf("apk")
            else listOf("apk", "part", "json", "json.tmp")
        extensions.forEach { deleteQuietly(File(updateDirectory(context), "$digest.$it")) }
    }

    private suspend fun cleanCache(context: Context): List<OtaRelease> {
        @Suppress("DEPRECATION")
        val installedCode = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        currentCoroutineContext().ensureActive()
        val files = updateDirectory(context).listFiles().orEmpty()
        val retainedPayloads = HashSet<String>()
        val releases = files.filter {
            it.isFile && (it.name.endsWith(".json") ||
                (it.name.endsWith(".json.tmp") && !File(it.path.removeSuffix(".tmp")).exists()))
        }.mapNotNull { metadata ->
            currentCoroutineContext().ensureActive()
            val release = try {
                val saved = JSONObject(metadata.readText())
                OtaReleaseParser.validate(false, saved.optBoolean("prerelease"),
                    saved.getString("tag"), saved.getString("notes"),
                    listOf(OtaReleaseParser.Asset("update.apk", saved.getString("url"),
                        saved.getLong("size"), "sha256:${saved.getString("sha256")}")), OtaChannel.BETA)
                    .also { require(metadata.name.removeSuffix(".tmp") == "${it.sha256}.json") }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (failure is IOException) {
                    // Keep unreadable metadata and its payloads for a later recovery attempt.
                    val digest = metadata.name.removeSuffix(".tmp").removeSuffix(".json")
                    retainedPayloads += listOf(metadata.name, "$digest.json.tmp", "$digest.apk", "$digest.part")
                    return@mapNotNull null
                }
                deleteQuietly(metadata)
                return@mapNotNull null
            }
            if (release.versionCode <= installedCode) {
                removeCachedRelease(context, release.sha256)
                null
            } else {
                if (metadata.name.endsWith(".tmp") &&
                    !metadata.renameTo(File(metadata.path.removeSuffix(".tmp")))) {
                    val digest = metadata.name.removeSuffix(".tmp").removeSuffix(".json")
                    retainedPayloads += listOf(metadata.name, "$digest.json.tmp", "$digest.apk", "$digest.part")
                    return@mapNotNull null
                }
                release
            }
        }
        releases.flatMapTo(retainedPayloads) {
            listOf("${it.sha256}.apk", "${it.sha256}.part")
        }
        val cutoff = System.currentTimeMillis() - abandonedFileAgeMs
        files.forEach { file ->
            currentCoroutineContext().ensureActive()
            if (file.isFile && cacheFileName.matches(file.name) && !file.name.endsWith(".json") &&
                file.name !in retainedPayloads && file.lastModified() < cutoff) deleteQuietly(file)
        }
        return releases
    }

    private fun pruneOldDownloads(context: Context, release: OtaRelease) {
        updateDirectory(context).listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".apk") && cacheFileName.matches(file.name) &&
                file.name != "${release.sha256}.apk") deleteQuietly(file)
        }
    }

    private fun deleteQuietly(file: File) {
        if (!file.delete() && file.exists()) {
            android.util.Log.w("OtaUpdater", "No se pudo borrar ${file.name}")
        }
    }
    private fun requireDownloadSpace(partial: File, remaining: Long) = require(
        (partial.parentFile?.usableSpace ?: 0L) - remaining >= 128L * 1024L * 1024L
    ) { "Espacio libre insuficiente: se requieren 128 MiB de margen tras descargar el APK" }
    private fun saveReleaseMetadata(context: Context, release: OtaRelease) {
        val file = File(updateDirectory(context), "${release.sha256}.json")
        val temp = File(updateDirectory(context), "${release.sha256}.json.tmp")
        val payload = JSONObject()
            .put("tag", release.versionName)
            .put("notes", release.notes)
            .put("url", release.apkUrl)
            .put("size", release.size)
            .put("sha256", release.sha256)
            .put("prerelease", release.prerelease)
            .toString()
        FileOutputStream(temp).use { output ->
            output.write(payload.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        require(temp.renameTo(file)) { "No se pudo guardar el estado de actualización" }
        syncDirectory(file)
    }

    private fun promotePartial(partial: File, ready: File) {
        require(partial.renameTo(ready)) { "No se pudo guardar el APK verificado" }
        syncDirectory(ready)
    }

    private fun syncDirectory(file: File) {
        val directory = try {
            Os.open(file.parent, OsConstants.O_RDONLY, 0)
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.EINVAL || error.errno == OsConstants.EOPNOTSUPP) return
            throw error
        }
        try {
            Os.fsync(directory)
        } catch (error: ErrnoException) {
            if (error.errno != OsConstants.EINVAL && error.errno != OsConstants.EOPNOTSUPP) throw error
        } finally {
            Os.close(directory)
        }
    }
    private fun partialFile(context: Context, release: OtaRelease) =
        File(updateDirectory(context), "${release.sha256}.part")
    private fun readyFile(context: Context, release: OtaRelease) =
        File(updateDirectory(context), "${release.sha256}.apk")

    private suspend fun selectBetaRelease(): OtaRelease {
        var best: OtaRelease? = null
        for (page in 1..MAX_CATALOG_PAGES + 1) {
            currentCoroutineContext().ensureActive()
            val json = fetchReleaseJson("$BETA_RELEASES_URL$page", 512 * 1024)
            val count = JSONArray(json).length()
            if (page > MAX_CATALOG_PAGES) {
                if (count == 0) return best ?: error("No hay versiones verificables en el canal beta")
                error("El catálogo beta supera el límite de consulta; no se puede elegir una versión con seguridad")
            }
            val candidate = OtaReleaseParser.selectFromCatalog(json, OtaChannel.BETA)
            if (candidate != null) {
                best = OtaReleaseParser.selectBest(listOfNotNull(best, candidate))
            }
            if (count < CATALOG_PAGE_SIZE) {
                return best ?: error("No hay versiones verificables en el canal beta")
            }
        }
        error("No se pudo consultar el catálogo beta")
    }

    internal suspend fun fetchReleaseJson(
        url: String,
        maxResponseBytes: Int,
        callFactory: Call.Factory = client
    ): String = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "BL-LAUNCHER-Updater")
            .build()
        val call = callFactory.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val json = response.use {
                        if (!it.isSuccessful) error("GitHub respondió ${it.code}")
                        val input = it.body?.byteStream() ?: error("Respuesta vacía")
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        while (true) {
                            if (!continuation.isActive) throw CancellationException()
                            val count = input.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= maxResponseBytes) { "Respuesta de GitHub demasiado grande" }
                            output.write(buffer, 0, count)
                        }
                        output.toString(Charsets.UTF_8.name())
                    }
                    if (continuation.isActive) continuation.resume(json)
                } catch (failure: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(failure)
                }
            }
        })
    }

    private fun checkPrompt(channel: OtaChannel): String =
        if (channel == OtaChannel.BETA) "Pulsa COMPROBAR para buscar betas y versiones estables."
        else "Pulsa COMPROBAR para buscar una versión estable."

    private suspend fun verifyApk(context: Context, file: File, release: OtaRelease): Boolean {
        if (!verifyFile(file, release)) return false
        currentCoroutineContext().ensureActive()
        val valid = verifyPackage(context, file, release)
        currentCoroutineContext().ensureActive()
        return valid
    }

    private suspend fun verifyFile(file: File, release: OtaRelease): Boolean {
        currentCoroutineContext().ensureActive()
        if (!file.isFile || file.length() != release.size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(32 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == release.sha256
    }

    @Suppress("DEPRECATION")
    private fun verifyPackage(context: Context, file: File, release: OtaRelease): Boolean {
        val pm = context.packageManager
        // Android 9 needs the legacy flag to populate archive signingInfo as well.
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: return false
        val installed = pm.getPackageInfo(context.packageName, flags)
        val archiveSigners = archive.signingInfo?.apkContentsSigners ?: return false
        val installedSigners = installed.signingInfo?.apkContentsSigners ?: return false
        return archiveSigners.isNotEmpty() && installedSigners.isNotEmpty() &&
            archive.packageName == context.packageName &&
            archive.longVersionCode == release.versionCode &&
            archive.longVersionCode > installed.longVersionCode &&
            archiveSigners.map { it.toCharsString() }.toSet() ==
            installedSigners.map { it.toCharsString() }.toSet()
    }
}
