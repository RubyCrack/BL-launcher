package com.ruben.launcherruby.core.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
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
}

internal object OtaUpdater {
    private const val RELEASE_URL =
        "https://api.github.com/repos/RubyCrack/BL-launcher-releases/releases/latest"
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
    private val mutableState = MutableStateFlow(OtaState())
    val state: StateFlow<OtaState> = mutableState
    @Volatile private var activeCall: Call? = null
    @Volatile private var paused = false

    suspend fun restoreVerifiedApk(context: Context) = withContext(Dispatchers.IO) {
        if (state.value.phase != OtaState.Phase.IDLE) return@withContext
        val metadata = updateDirectory(context).listFiles()
            ?.firstOrNull { it.name.endsWith(".json") } ?: return@withContext
        try {
            val saved = JSONObject(metadata.readText())
            val release = OtaReleaseParser.validate(
                draft = false,
                prerelease = false,
                tag = saved.getString("tag"),
                notes = saved.getString("notes"),
                assets = listOf(OtaReleaseParser.Asset(
                    "update.apk", saved.getString("url"), saved.getLong("size"),
                    "sha256:${saved.getString("sha256")}"))
            )
            @Suppress("DEPRECATION")
            val installedCode = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
            val apk = readyFile(context, release)
            if (release.versionCode > installedCode && verifyFile(apk, release) &&
                verifyPackage(context, apk, release) && state.value.phase == OtaState.Phase.IDLE) {
                mutableState.value = OtaState(
                    OtaState.Phase.READY, "APK verificado. Listo para instalar.", 100, release
                )
            } else {
                metadata.delete()
            }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            metadata.delete()
        }
    }

    suspend fun check(context: Context) = withContext(Dispatchers.IO) {
        if (state.value.phase == OtaState.Phase.DOWNLOADING) return@withContext
        val previous = state.value
        mutableState.value = OtaState(OtaState.Phase.CHECKING, "Buscando versión estable…")
        try {
            val request = Request.Builder().url(RELEASE_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "BL-LAUNCHER-Updater")
                .build()
            val body = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("GitHub respondió ${response.code}")
                response.body?.byteStream()?.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= 128 * 1024) { "Respuesta de GitHub demasiado grande" }
                        output.write(buffer, 0, count)
                    }
                    output.toString(Charsets.UTF_8.name())
                }
            }
            val json = body ?: error("Respuesta vacía")
            @Suppress("DEPRECATION")
            val installed = context.packageManager.getPackageInfo(context.packageName, 0)
            // Older public releases predate the OTA metadata. A strict three-part tag can
            // establish that they are already behind this installation without trusting an APK.
            val remoteTag = JSONObject(json).optString("tag_name")
            if (OtaReleaseParser.isOlderStableTag(remoteTag, installed.versionName.orEmpty())) {
                mutableState.value = OtaState(OtaState.Phase.CURRENT, "Ya tienes la versión más reciente.")
                return@withContext
            }
            val release = OtaReleaseParser.parse(json)
            val installedVersion = installed.longVersionCode
            if (release.versionCode <= installedVersion) {
                mutableState.value = OtaState(OtaState.Phase.CURRENT, "Ya tienes la versión más reciente.")
                return@withContext
            }
            pruneOldDownloads(context, release)
            val ready = readyFile(context, release)
            val phase = if (ready.exists() && verifyFile(ready, release)) OtaState.Phase.READY
                else OtaState.Phase.AVAILABLE
            mutableState.value = OtaState(
                phase,
                if (phase == OtaState.Phase.READY) "APK verificado. Listo para instalar."
                else "Nueva versión ${release.versionName} disponible.",
                if (phase == OtaState.Phase.READY) 100 else 0,
                release
            )
        } catch (failure: Exception) {
            if (failure is CancellationException) {
                mutableState.value = previous
                throw failure
            }
            mutableState.value = if (previous.phase == OtaState.Phase.READY) {
                previous.copy(message = "Sin conexión. APK verificado disponible.")
            } else {
                OtaState(OtaState.Phase.ERROR, failure.message ?: "No se pudo consultar GitHub")
            }
        }
    }

    fun startDownload(context: Context) {
        val current = state.value
        if (current.phase != OtaState.Phase.AVAILABLE &&
            current.phase != OtaState.Phase.PAUSED && current.phase != OtaState.Phase.ERROR
        ) return
        val release = current.release ?: return
        paused = false
        val intent = Intent(context, OtaDownloadService::class.java)
            .setAction(OtaDownloadService.ACTION_START)
            .putExtra(OtaDownloadService.EXTRA_SHA256, release.sha256)
        ContextCompat.startForegroundService(context, intent)
    }

    fun pauseDownload(context: Context) {
        pauseActiveDownload()
        context.startService(Intent(context, OtaDownloadService::class.java)
            .setAction(OtaDownloadService.ACTION_PAUSE))
    }

    fun pauseActiveDownload() {
        paused = true
        activeCall?.cancel()
        val current = state.value
        if (current.phase == OtaState.Phase.DOWNLOADING) {
            mutableState.value = current.copy(
                phase = OtaState.Phase.PAUSED,
                message = "Descarga pausada. Puedes reanudarla."
            )
        }
    }

    fun reportDownloadFailure(message: String) {
        val current = state.value
        if (current.phase != OtaState.Phase.PAUSED) {
            mutableState.value = current.copy(phase = OtaState.Phase.ERROR, message = message)
        }
    }

    suspend fun download(context: Context, sha256: String, onProgress: (Int) -> Unit) =
        withContext(Dispatchers.IO) {
            val release = state.value.release ?: error("Release no disponible")
            require(release.sha256 == sha256) { "Release desactualizada" }
            mutableState.value = OtaState(OtaState.Phase.DOWNLOADING, "Descargando APK…", 0, release)
            val partial = partialFile(context, release)
            val ready = readyFile(context, release)
            partial.parentFile?.mkdirs()
            try {
                var offset = partial.length().takeIf { it < release.size } ?: 0L
                if (offset == 0L) partial.delete()
                require(partial.parentFile?.usableSpace ?: 0L >= release.size - offset + 32L * 1024L * 1024L) {
                    "Espacio libre insuficiente para descargar el APK"
                }
                var request = Request.Builder().url(release.apkUrl)
                    .header("User-Agent", "BL-LAUNCHER-Updater")
                    .apply { if (offset > 0L) header("Range", "bytes=$offset-") }
                    .build()
                var call = client.newCall(request)
                activeCall = call
                var response = call.execute()
                if (offset > 0L && response.code != 206) {
                    response.close()
                    offset = 0L
                    partial.delete()
                    request = request.newBuilder().removeHeader("Range").build()
                    call = client.newCall(request)
                    activeCall = call
                    response = call.execute()
                }
                response.use { result ->
                    require(result.isSuccessful) { "Descarga HTTP ${result.code}" }
                    if (offset > 0L) {
                        val range = result.header("Content-Range")
                        if (range?.startsWith("bytes $offset-") != true ||
                            !range.endsWith("/${release.size}")) {
                            partial.delete()
                            error("Respuesta Range no válida")
                        }
                    } else {
                        require(result.code == 200) { "Respuesta de descarga no válida" }
                    }
                    val stream = result.body?.byteStream() ?: error("Descarga vacía")
                    FileOutputStream(partial, offset > 0L).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var written = offset
                        var lastPercent = -1
                        while (true) {
                            if (paused) error("Descarga pausada")
                            val count = stream.read(buffer)
                            if (count < 0) break
                            written += count
                            require(written <= release.size) { "APK supera el tamaño declarado" }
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
                        output.fd.sync()
                    }
                }
                require(verifyFile(partial, release)) { "SHA-256 o tamaño no coinciden" }
                ready.delete()
                require(partial.renameTo(ready)) { "No se pudo guardar el APK verificado" }
                if (!verifyPackage(context, ready, release)) {
                    ready.delete()
                    error("APK o firma no coinciden con esta aplicación")
                }
                saveVerifiedMetadata(context, release)
                mutableState.value = OtaState(OtaState.Phase.READY, "APK verificado. Listo para instalar.", 100, release)
            } catch (failure: Exception) {
                mutableState.value = OtaState(
                    if (paused) OtaState.Phase.PAUSED else OtaState.Phase.ERROR,
                    if (paused) "Descarga pausada. Puedes reanudarla."
                    else failure.message ?: "Error de descarga",
                    release = release
                )
                if (!paused && partial.length() >= release.size) partial.delete()
            } finally {
                activeCall = null
            }
        }

    suspend fun verifiedApk(context: Context): File? = withContext(Dispatchers.IO) {
        val release = state.value.release ?: return@withContext null
        val file = readyFile(context, release)
        if (verifyFile(file, release) && verifyPackage(context, file, release)) file else null
    }

    fun installIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updater", file)
        return Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, false)
        }
    }

    fun unknownSourcesIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"))

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    private fun updateDirectory(context: Context) = File(context.filesDir, "updates")
    private fun pruneOldDownloads(context: Context, release: OtaRelease) {
        updateDirectory(context).listFiles()?.forEach { file ->
            if (file.name != "${release.sha256}.part" && file.name != "${release.sha256}.apk" &&
                file.name != "${release.sha256}.json") {
                file.delete()
            }
        }
    }
    private fun saveVerifiedMetadata(context: Context, release: OtaRelease) {
        val file = File(updateDirectory(context), "${release.sha256}.json")
        val temp = File(updateDirectory(context), "${release.sha256}.json.tmp")
        val payload = JSONObject()
            .put("tag", release.versionName)
            .put("notes", release.notes)
            .put("url", release.apkUrl)
            .put("size", release.size)
            .put("sha256", release.sha256)
            .toString()
        FileOutputStream(temp).use { output ->
            output.write(payload.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        require(temp.renameTo(file)) { "No se pudo guardar el estado de actualización" }
    }
    private fun partialFile(context: Context, release: OtaRelease) =
        File(updateDirectory(context), "${release.sha256}.part")
    private fun readyFile(context: Context, release: OtaRelease) =
        File(updateDirectory(context), "${release.sha256}.apk")

    private fun verifyFile(file: File, release: OtaRelease): Boolean {
        if (!file.isFile || file.length() != release.size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(32 * 1024)
            while (true) {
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
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: return false
        val installed = pm.getPackageInfo(context.packageName, flags)
        val archiveSigners = archive.signingInfo?.apkContentsSigners ?: return false
        val installedSigners = installed.signingInfo?.apkContentsSigners ?: return false
        return archive.packageName == context.packageName &&
            archive.longVersionCode == release.versionCode &&
            archive.longVersionCode > installed.longVersionCode &&
            archiveSigners.map { it.toCharsString() }.toSet() ==
            installedSigners.map { it.toCharsString() }.toSet()
    }
}
