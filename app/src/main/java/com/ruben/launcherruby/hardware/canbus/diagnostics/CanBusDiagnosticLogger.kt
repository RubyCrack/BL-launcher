package com.ruben.launcherruby.hardware.canbus.diagnostics

import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient

import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticEventCounter
import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedWriter
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

object CanBusDiagnosticLogger {

    data class SessionState(
        val active: Boolean = false,
        val fileName: String? = null,
        val exportStatus: String? = null
    )

    private data class TreeDestinationStatus(
        val uri: Uri,
        val available: Boolean,
        val label: String,
        val reason: String? = null
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CanBusDiagnosticLogger").apply { isDaemon = true }
    }
    private val backupScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "CanBusDiagnosticAutoBackup").apply { isDaemon = true }
    }
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    @Volatile
    private var acceptingEvents = false
    @Volatile
    private var sessionSerial = 0L

    @Volatile
    private var backupFuture: ScheduledFuture<*>? = null
    @Volatile
    private var healthFuture: ScheduledFuture<*>? = null
    private val initializationLock = Any()
    @Volatile
    private var initializationScheduled = false
    
    val isAcceptingEvents: Boolean get() = acceptingEvents
    val activeSessionToken: Long get() = sessionSerial

    private var appContext: Context? = null
    private var currentFile: File? = null
    private var writer: BufferedWriter? = null

    // Flush por lotes (líneas o intervalo) en vez de flush por cada línea. El flush por línea
    // generaba I/O continuo en la eMMC lenta de la radio (justo el jank que PerfProbe quiere medir).
    // Solo se tocan desde el hilo del executor, así que no necesitan sincronización.
    private var linesSinceFlush = 0
    private var lastFlushAtMs = 0L
    // Reloj monotónico de la sesión: el RTC de la unidad puede estar mal (los logs salen con fecha
    // falsa), pero elapsedRealtime nunca retrocede, así que el delta entre líneas siempre es fiable.
    private var sessionStartElapsedMs = 0L
    private val eventCounter = DiagnosticEventCounter()

    fun initialize(context: Context) {
        appContext = context.applicationContext
        synchronized(initializationLock) {
            if (initializationScheduled) return
            initializationScheduled = true
        }
        executor.execute {
            val contextApp = appContext ?: return@execute
            cleanupBackupCache(contextApp)
            recoverStoredSessions(contextApp)
        }
    }

    fun startSession(context: Context, silent: Boolean = false) {
        initialize(context)
        if (acceptingEvents) return
        sessionSerial++
        acceptingEvents = true
        appContext = context.applicationContext
        executor.execute {
            closeWriter()
            val contextApp = appContext ?: return@execute
            runCatching { openSession(contextApp, silent) }
                .onFailure { error -> handleWriterFailure(error) }
        }
    }

    private fun openSession(context: Context, silent: Boolean) {
        val logDir = File(context.filesDir, LOG_DIR)
        check((logDir.isDirectory || logDir.mkdirs()) && logDir.isDirectory) {
            "No se pudo crear el directorio interno de registros CAN"
        }
        pruneOldLogs(logDir, protectInterrupted = true)
        val file = File(logDir, "canbus_${LocalDateTime.now().format(FILE_DATE_FORMAT)}.txt")
        val newWriter = file.bufferedWriter()
        currentFile = file
        writer = newWriter
        linesSinceFlush = 0
        lastFlushAtMs = SystemClock.elapsedRealtime()
        sessionStartElapsedMs = lastFlushAtMs
        eventCounter.reset()
        JancarCanBusClient.resetDiagnosticLogGates()
        JancarCarServiceClient.resetDiagnosticLogGate()
        _state.value = SessionState(active = true, fileName = file.name)
        check(writeLine("SESSION_START")) { "No se pudo escribir el inicio de la sesión" }
        check(writeLine("SESSION_MODE passive_read_only=true rawCanWrite=false rawUartAccess=false")) {
            "No se pudo escribir el modo de la sesión"
        }
        writeSessionContext(context)
        JancarCanBusClient.captureSnapshot()
        JancarCarServiceClient.captureSnapshot()
        JancarMediaSourceClient.captureSnapshot()
        JancarRadioClient.logSnapshotToCan()
        JancarRadioClient.captureSnapshot()
        if (acceptingEvents) {
            schedulePeriodicBackups()
            if (!silent) mainHandler.post { AlertUtils.show(context, "Registro CAN Activado") }
        }
    }

    fun stopSession(silent: Boolean = false, onExport: ((Boolean) -> Unit)? = null) {
        if (!beginSessionStop(onExport)) return
        acceptingEvents = false
        cancelPeriodicBackups()
        cancelHealthSummaries()
        if (!silent) AlertUtils.show(appContext, "Registro CAN Detenido")
        executor.execute { finishSessionStop(onExport) }
    }

    private fun beginSessionStop(onExport: ((Boolean) -> Unit)?): Boolean {
        if (acceptingEvents) return true
        onExport?.let { callback -> mainHandler.post { callback(false) } }
        return false
    }

    private fun finishSessionStop(onExport: ((Boolean) -> Unit)?) {
        val locallyFinalized = writeLine("SESSION_STOP_MANUAL") &&
            writeLine(buildSessionSummary()) && closeWriter()
        val source = currentFile
        val context = appContext
        val exportResult = exportStoppedSession(context, source)
        recordStoppedSessionExport(context, source, exportResult)
        val completed = isCompleteSessionExport(locallyFinalized, exportResult)
        _state.value = SessionState(
            active = false,
            fileName = source?.name,
            exportStatus = sessionStopStatus(locallyFinalized, exportResult)
        )
        onExport?.let { callback -> mainHandler.post { callback(completed) } }
    }

    private fun exportStoppedSession(context: Context?, source: File?): DiagnosticExportResult =
        if (source != null && context != null) {
            exportToDestination(context, source)
        } else {
            DiagnosticExportResult(
                success = false,
                verified = false,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = false,
                preferredConfigured = false,
                message = "No se encontró el archivo de sesión"
            )
        }

    private fun recordStoppedSessionExport(
        context: Context?,
        source: File?,
        result: DiagnosticExportResult
    ) {
        source?.let { appendExportRoutingMarker(it, result) }
        if (source != null && context != null && result.success && result.verified) {
            deleteCheckpointCopies(context, autosaveNameFor(source.name), result)
        }
    }

    private fun sessionStopStatus(
        locallyFinalized: Boolean,
        result: DiagnosticExportResult
    ): String = if (locallyFinalized) result.message else "Cierre local incompleto; ${result.message}"

    fun setExportFolder(context: Context, treeUri: Uri) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_EXPORT_TREE_URI, treeUri.toString())
            .apply()
    }

    fun useDefaultExportFolder(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_EXPORT_TREE_URI)
            .apply()
    }

    fun exportDestinationLabel(context: Context): String {
        val status = preferredTreeStatus(context) ?: return DEFAULT_DESTINATION_LABEL
        return if (status.available) {
            "Carpeta elegida: ${status.label}"
        } else {
            "Carpeta elegida no accesible: ${status.label} (${status.reason ?: "sin detalle"})"
        }
    }

    fun requiresLegacyWritePermission(context: Context): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            // Real availability, not just a saved URI: a removed/inaccessible SAF
            // folder must fall back to the legacy Downloads path, which needs the
            // permission. Checking only preferredTreeUri != null skipped that.
            preferredTreeStatus(context)?.available != true &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED

    fun log(event: String) {
        if (!acceptingEvents) return
        executor.execute { writeLine(event) }
    }

    /**
     * Vacía a disco lo que haya en el buffer. Pensado para eventos críticos donde la radio puede
     * perder corriente de inmediato (p. ej. ACC OFF): con el flush por lotes, las últimas líneas
     * podrían quedarse en memoria y perderse en un corte. No-op si no hay sesión activa.
     */
    fun flushNow() {
        if (!acceptingEvents) return
        executor.execute { flushWriter() }
    }

    fun exportDiagnosticSnapshot(context: Context, content: String): String =
        runCatching {
            val contextApp = context.applicationContext
            val logDir = File(contextApp.filesDir, LOG_DIR).apply { mkdirs() }
            pruneOldLogs(logDir, protectInterrupted = true)
            val file = File(logDir, "diagnostic_${LocalDateTime.now().format(FILE_DATE_FORMAT)}.txt")
            file.writeText(content)
            exportToDestination(contextApp, file).message
        }.getOrElse { error ->
            "Error al exportar diagnóstico: ${error.message ?: error.javaClass.simpleName}"
        }

    /**
     * Export an already-written file to the user's chosen SAF/MediaStore/Downloads
     * destination, reusing this logger's resolved destination chain. Lets the
     * temporary PerfProbe share the USB target without duplicating export logic or
     * touching CAN's own filename/retention. Returns a human-readable status.
     */
    fun exportFileToDestination(context: Context, file: File): String =
        exportFileToDestinationResult(context, file).message

    internal fun exportFileToDestinationResult(
        context: Context,
        file: File
    ): DiagnosticExportResult = exportToDestination(context.applicationContext, file)

    private fun writeLine(event: String): Boolean {
        val currentWriter = writer ?: return false
        return runCatching {
            eventCounter.record(event)
            currentWriter.append(LocalDateTime.now().format(LINE_DATE_FORMAT))
            currentWriter.append(" +")
            currentWriter.append((SystemClock.elapsedRealtime() - sessionStartElapsedMs).toString())
            currentWriter.append("ms ")
            val limit = minOf(event.length, MAX_EVENT_LENGTH)
            for (i in 0 until limit) {
                val c = event[i]
                if (c == '\n' || c == '\r') {
                    currentWriter.append(' ')
                } else {
                    currentWriter.append(c)
                }
            }
            currentWriter.appendLine()
            maybeFlush(currentWriter)
            true
        }.getOrElse { error ->
            handleWriterFailure(error)
            false
        }
    }

    private fun maybeFlush(currentWriter: BufferedWriter) {
        linesSinceFlush++
        val now = SystemClock.elapsedRealtime()
        if (linesSinceFlush >= FLUSH_LINE_THRESHOLD ||
            now - lastFlushAtMs >= FLUSH_INTERVAL_MS
        ) {
            currentWriter.flush()
            linesSinceFlush = 0
            lastFlushAtMs = now
        }
    }

    private fun flushWriter(): Boolean {
        return runCatching {
            writer?.flush()
            linesSinceFlush = 0
            lastFlushAtMs = SystemClock.elapsedRealtime()
            true
        }.getOrElse { error ->
            handleWriterFailure(error)
            false
        }
    }

    private fun writeSessionContext(context: Context) {
        val packageInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val versionName = packageInfo?.versionName ?: "--"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo?.longVersionCode?.toString()
        } else {
            @Suppress("DEPRECATION")
            packageInfo?.versionCode?.toString()
        } ?: "--"

        writeLine(
            "SESSION_CONTEXT package=${context.packageName} versionName=$versionName " +
                "versionCode=$versionCode sdk=${Build.VERSION.SDK_INT} " +
                "manufacturer=${Build.MANUFACTURER} model=${Build.MODEL} device=${Build.DEVICE}"
        )
        writeLine(
            "SESSION_JANCAR canConnected=${JancarCanBusClient.state.value.connected} " +
                "icarConnected=${JancarCarServiceClient.state.value.connected} " +
                "mediaSource=${JancarMediaSourceClient.source.value} " +
                "mediaSourceName=${JancarMediaSourceClient.sourceName(JancarMediaSourceClient.source.value)}"
        )
        writeLine(
            "SESSION_DESTINATION value=${exportDestinationLabel(context).replace(' ', '_')}"
        )
    }

    private fun closeWriter(): Boolean {
        val currentWriter = writer
        writer = null
        val result = runCatching {
            currentWriter?.flush()
            currentWriter?.close()
        }.onFailure { error ->
            if (currentWriter != null) handleWriterFailure(error)
        }
        linesSinceFlush = 0
        lastFlushAtMs = SystemClock.elapsedRealtime()
        return result.isSuccess
    }

    private fun handleWriterFailure(error: Throwable) {
        val shouldNotify = acceptingEvents || _state.value.active
        acceptingEvents = false
        cancelPeriodicBackups()
        cancelHealthSummaries()
        val failedWriter = writer
        writer = null
        runCatching { failedWriter?.close() }
        val message = "Error de escritura CAN: ${errorMessage(error)}"
        _state.value = SessionState(
            active = false,
            fileName = currentFile?.name,
            exportStatus = message
        )
        if (shouldNotify) {
            mainHandler.post { appContext?.let { AlertUtils.show(it, message) } }
        }
    }

    private fun schedulePeriodicBackups() {
        cancelPeriodicBackups()
        scheduleHealthSummaries()
        // scheduleWithFixedDelay: el siguiente backup empieza DESPUÉS de que el anterior
        // termine, no a intervalos fijos desde el inicio. Así Android no ejecuta varias
        // copias acumuladas al salir del estado cached (scheduleAtFixedRate acumula debt).
        backupFuture = backupScheduler.scheduleWithFixedDelay(
            {
                if (!acceptingEvents) return@scheduleWithFixedDelay
                executor.execute { exportActiveSnapshot("AUTO_BACKUP") }
            },
            AUTO_BACKUP_INTERVAL_MINUTES,
            AUTO_BACKUP_INTERVAL_MINUTES,
            TimeUnit.MINUTES
        )
    }

    private fun cancelPeriodicBackups() {
        backupFuture?.cancel(false)
        backupFuture = null
    }

    private fun scheduleHealthSummaries() {
        cancelHealthSummaries()
        healthFuture = backupScheduler.scheduleWithFixedDelay(
            {
                if (!acceptingEvents) return@scheduleWithFixedDelay
                executor.execute { writeHealthSummary() }
            },
            HEALTH_SUMMARY_INTERVAL_SECONDS,
            HEALTH_SUMMARY_INTERVAL_SECONDS,
            TimeUnit.SECONDS
        )
    }

    private fun cancelHealthSummaries() {
        healthFuture?.cancel(false)
        healthFuture = null
    }

    private fun writeHealthSummary() {
        val now = SystemClock.elapsedRealtime()
        val can = JancarCanBusClient.state.value
        val icar = JancarCarServiceClient.state.value
        val radio = JancarRadioClient.snapshot.value
        val callbacks = JancarCanBusClient.callbackDiagnostics().toDiagnosticLines().joinToString(",")
        writeLine(
            "HEALTH_SUMMARY canConnected=${can.connected} dashboardAgeMs=${age(now, can.lastDashboardAtMs)} " +
                "icarConnected=${icar.connected} icarAgeMs=${age(now, icar.lastSampleAtMs)} " +
                "mediaSource=${JancarMediaSourceClient.source.value} " +
                "radioFreq=${radio.freqRaw} fileBytes=${currentFile?.length() ?: 0L} callbacks=$callbacks"
        )
        // PERF_CPU: atribución térmica sin adb — temp del SoC + top de hilos del proceso
        // (androidmapsapi-* = mapa, RenderThread = Canvas/GPU, main). Ya estamos en el
        // executor del logger, fuera del Main. Ver CpuThreadSampler.
        writeLine(com.ruben.launcherruby.core.diagnostics.performance.CpuThreadSampler.sampleLine())
    }

    private fun buildSessionSummary(): String {
        val durationMs = (SystemClock.elapsedRealtime() - sessionStartElapsedMs).coerceAtLeast(0L)
        return "SESSION_SUMMARY durationMs=$durationMs fileBytes=${currentFile?.length() ?: 0L} " +
            "events=${eventCounter.summary()}"
    }

    private fun age(nowMs: Long, eventMs: Long): String =
        if (eventMs <= 0L) "--" else (nowMs - eventMs).coerceAtLeast(0L).toString()

    private fun exportActiveSnapshot(reason: String) {
        if (!acceptingEvents) return
        val context = appContext ?: return
        val source = currentFile ?: return
        val snapshot = createBackupSnapshotFile(context, source)
        val exportResult = runCatching {
            check(writeLine(reason) && flushWriter()) {
                "No se pudo vaciar el registro activo antes del autoguardado"
            }
            source.copyTo(snapshot, overwrite = true)
            exportToDestination(context, snapshot)
        }.getOrElse { error ->
            DiagnosticExportResult(
                success = false,
                verified = false,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = false,
                preferredConfigured = preferredTreeUri(context) != null,
                message = "Error en copia automática: ${error.message ?: error.javaClass.simpleName}"
            )
        }
        writeExportRoutingMarker(exportResult)
        writeLine(
            "AUTO_BACKUP_RESULT success=${exportResult.success} verified=${exportResult.verified} " +
                "bytes=${source.length()} destination=${exportResult.destination} " +
                "fallback=${exportResult.usedFallback} status=${exportResult.message.replace(' ', '_')}"
        )
        flushWriter()
        runCatching { snapshot.delete() }
        _state.update { it.copy(exportStatus = "Copia automática: ${exportResult.message}") }
    }

    private fun createBackupSnapshotFile(context: Context, source: File): File {
        val backupDir = File(context.cacheDir, BACKUP_CACHE_DIR).apply { mkdirs() }
        return File(backupDir, autosaveNameFor(source.name))
    }

    private fun cleanupBackupCache(context: Context) {
        val backupDir = File(context.cacheDir, BACKUP_CACHE_DIR)
        backupDir.listFiles()?.forEach { file -> runCatching { file.delete() } }
        if (backupDir.exists()) runCatching { backupDir.delete() }
    }

    private fun recoverStoredSessions(context: Context) {
        val logDir = File(context.filesDir, LOG_DIR)
        if (!logDir.isDirectory) return
        val files = logDir.listFiles { file ->
            file.isFile && file.name.startsWith("canbus_") &&
                file.name.endsWith(".txt") && !file.name.endsWith("_autosave.txt")
        }?.sortedBy { it.lastModified() }.orEmpty()

        files.forEach { file ->
            val disposition = runCatching {
                file.useLines { lines -> classifyDiagnosticSession(lines) }
            }.getOrNull() ?: return@forEach
            when {
                disposition.needsInterruptionRecovery -> recoverInterruptedFile(context, file)
                disposition.needsPreferredRetry && preferredTreeStatus(context)?.available == true ->
                    retryPreferredExport(context, file)
            }
        }
        pruneOldLogs(logDir, protectInterrupted = true)
    }

    private fun recoverInterruptedFile(context: Context, file: File) {
        if (!appendRecoveryEvent(file, "SESSION_RECOVERED_AFTER_INTERRUPTION")) return
        val result = exportToDestination(context, file)
        if (result.success && result.verified) {
            appendRecoveryEvent(
                file,
                "${DiagnosticSessionMarkers.RECOVERY_EXPORTED} destination=${result.destination}"
            )
            appendExportRoutingMarker(file, result)
            deleteCheckpointCopies(context, autosaveNameFor(file.name), result)
        }
    }

    private fun retryPreferredExport(context: Context, file: File) {
        val result = exportToDestination(context, file)
        appendExportRoutingMarker(file, result)
        if (result.syncedToPreferred) {
            deleteCheckpointCopies(context, autosaveNameFor(file.name), result)
        }
    }

    private fun appendRecoveryEvent(file: File, event: String): Boolean = runCatching {
        file.appendText("${LocalDateTime.now().format(LINE_DATE_FORMAT)} +recovery $event\n")
        true
    }.getOrDefault(false)

    private fun pruneOldLogs(logDir: File, protectInterrupted: Boolean = false) {
        val logs = logDir.listFiles { file ->
            file.isFile && file.name.startsWith("canbus_") && file.name.endsWith(".txt")
        } ?: return
        val byName = logs.associateBy { it.name }
        selectDiagnosticFilesToDelete(
            files = logs.map { file ->
                val protectFromPruning = if (!protectInterrupted || file.name.endsWith("_autosave.txt")) {
                    false
                } else {
                    runCatching {
                        file.useLines { lines ->
                            classifyDiagnosticSession(lines).needsInterruptionRecovery
                        }
                    }.getOrDefault(false)
                }
                DiagnosticLogFile(file.name, file.lastModified(), protectFromPruning)
            },
            completedLimit = MAX_LOG_FILES,
            autosaveLimit = MAX_AUTOSAVE_FILES
        ).forEach { candidate -> runCatching { byName[candidate.name]?.delete() } }
    }

    private fun writeExportRoutingMarker(result: DiagnosticExportResult) {
        when {
            result.needsPreferredRetry -> writeLine(DiagnosticSessionMarkers.PREFERRED_PENDING)
            result.syncedToPreferred -> writeLine(DiagnosticSessionMarkers.PREFERRED_SYNCED)
        }
    }

    private fun appendExportRoutingMarker(source: File, result: DiagnosticExportResult) {
        val marker = when {
            result.needsPreferredRetry -> DiagnosticSessionMarkers.PREFERRED_PENDING
            result.syncedToPreferred -> DiagnosticSessionMarkers.PREFERRED_SYNCED
            else -> return
        }
        appendRecoveryEvent(source, marker)
    }

    private fun deleteCheckpointCopies(
        context: Context,
        checkpointName: String,
        finalExport: DiagnosticExportResult
    ) {
        if (finalExport.destination == DiagnosticExportDestination.PREFERRED && !finalExport.usedFallback) {
            preferredTreeStatus(context)?.takeIf { it.available }?.let { tree ->
                findTreeChild(context, tree.uri, checkpointName)?.let { uri ->
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { MediaStoreExporter.deleteByName(context, checkpointName) }
        } else if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            deleteLegacyCheckpoint(checkpointName)
        }
    }

    @Suppress("DEPRECATION", "kotlin:S5324")
    private fun deleteLegacyCheckpoint(checkpointName: String) {
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        runCatching {
            val checkpoint = File(downloadDir, "BlackBird/CanBusLogs/$checkpointName")
            if (!checkpoint.delete() && checkpoint.exists()) {
                android.util.Log.w("CanBusDiagnosticLogger", "No se pudo borrar $checkpointName")
            }
        }
    }

    private fun exportToDestination(context: Context, source: File): DiagnosticExportResult {
        val preferredTree = preferredTreeStatus(context)
        val preferredConfigured = preferredTree != null
        var preferredFailure: String? = null

        if (preferredTree?.available == true) {
            val preferredResult = runCatching {
                exportToTree(context, preferredTree.uri, source)
                DiagnosticExportResult(
                    success = true,
                    verified = true,
                    destination = DiagnosticExportDestination.PREFERRED,
                    usedFallback = false,
                    preferredConfigured = true,
                    message = "Guardado y verificado en carpeta elegida"
                )
            }
            preferredResult.getOrNull()?.let { return it }
            preferredFailure = preferredResult.exceptionOrNull()?.let(::errorMessage)
        } else if (preferredTree != null) {
            preferredFailure = preferredTree.reason ?: "destino no accesible"
            writeLine(
                "EXPORT_DESTINATION_INVALID label=${preferredTree.label} " +
                    "reason=${preferredFailure.replace(' ', '_')} fallback=downloads"
            )
        }

        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStoreExporter.exportWithMediaStore(context, source)
            } else {
                exportLegacy(context, source)
            }
            val message = if (preferredConfigured) {
                "USB no disponible (${preferredFailure ?: "error de escritura"}); " +
                    "guardado y verificado en Descargas/BlackBird/CanBusLogs"
            } else {
                "Guardado y verificado en Descargas/BlackBird/CanBusLogs"
            }
            DiagnosticExportResult(
                success = true,
                verified = true,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = preferredConfigured,
                preferredConfigured = preferredConfigured,
                message = message
            )
        }.getOrElse { error ->
            DiagnosticExportResult(
                success = false,
                verified = false,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = preferredConfigured,
                preferredConfigured = preferredConfigured,
                message = "Error al exportar: ${errorMessage(error)}"
            )
        }
    }

    private fun errorMessage(error: Throwable): String =
        error.message ?: error.javaClass.simpleName

    private fun preferredTreeUri(context: Context): Uri? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_EXPORT_TREE_URI, null)
            ?.let(Uri::parse)

    private fun preferredTreeStatus(context: Context): TreeDestinationStatus? {
        val uri = preferredTreeUri(context) ?: return null
        val fallbackLabel = uri.lastPathSegment ?: uri.toString()
        return runCatching {
            resolvePreferredTreeStatus(context.contentResolver, uri, fallbackLabel)
        }.getOrElse { error ->
            TreeDestinationStatus(
                uri = uri,
                available = false,
                label = fallbackLabel,
                reason = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun resolvePreferredTreeStatus(
        resolver: ContentResolver,
        uri: Uri,
        fallbackLabel: String
    ): TreeDestinationStatus {
        if (!resolver.hasPersistedWritePermission(uri)) {
            return TreeDestinationStatus(
                uri = uri,
                available = false,
                label = fallbackLabel,
                reason = "sin permiso persistente"
            )
        }

        val treeDocumentId = DocumentsContract.getTreeDocumentId(uri)
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(uri, treeDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        return resolver.query(documentUri, projection, null, null, null)?.use { cursor ->
            statusFromTreeCursor(cursor, uri, fallbackLabel)
        } ?: TreeDestinationStatus(
            uri = uri,
            available = false,
            label = fallbackLabel,
            reason = "sin respuesta del proveedor de archivos"
        )
    }

    private fun ContentResolver.hasPersistedWritePermission(uri: Uri): Boolean =
        persistedUriPermissions.any { permission ->
            permission.uri == uri && permission.isWritePermission
        }

    private fun statusFromTreeCursor(
        cursor: Cursor,
        uri: Uri,
        fallbackLabel: String
    ): TreeDestinationStatus {
        if (!cursor.moveToFirst()) {
            return TreeDestinationStatus(
                uri = uri,
                available = false,
                label = fallbackLabel,
                reason = "carpeta no encontrada"
            )
        }

        val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val label = if (nameIndex >= 0) cursor.getString(nameIndex) ?: fallbackLabel else fallbackLabel
        val mimeType = if (mimeIndex >= 0) cursor.getString(mimeIndex) else null
        return if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
            TreeDestinationStatus(uri = uri, available = true, label = label)
        } else {
            TreeDestinationStatus(
                uri = uri,
                available = false,
                label = label,
                reason = "el destino no es una carpeta"
            )
        }
    }

    private fun exportToTree(context: Context, treeUri: Uri, source: File) {
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId)
        val destination = findTreeChild(context, treeUri, source.name) ?: checkNotNull(
            DocumentsContract.createDocument(resolver, parentUri, "text/plain", source.name)
        ) { "No se pudo crear el archivo en la carpeta elegida" }
        checkNotNull(resolver.openOutputStream(destination, "wt")) { "No se pudo abrir el destino" }.use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
        }
        val destinationBytes = queryDocumentSize(resolver, destination)
        check(hasVerifiedByteCount(source.length(), destinationBytes)) {
            "Verificación SAF fallida: origen=${source.length()} destino=${destinationBytes ?: "desconocido"}"
        }
        // Prune only files sharing this file's prefix (canbus_, performance_, …) so each
        // category keeps its own quota. Perf keeps the agreed 10; CAN keeps MAX_LOG_FILES.
        if (source.name.startsWith("performance_")) {
            pruneTreeLogs(context, treeUri, "performance_", PERF_TREE_LOG_FILES)
        } else if (source.name.startsWith("canbus_")) {
            pruneCanTreeLogs(context, treeUri)
        }
    }

    private fun findTreeChild(context: Context, treeUri: Uri, name: String): Uri? {
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        return resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            var match: Uri? = null
            while (match == null && cursor.moveToNext()) {
                if (cursor.getString(nameColumn) == name) {
                    match = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        cursor.getString(idColumn)
                    )
                }
            }
            match
        }
    }

    private fun queryDocumentSize(resolver: ContentResolver, uri: Uri): Long? =
        resolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) null else cursor.getLong(0)
        }

    private fun pruneTreeLogs(context: Context, treeUri: Uri, prefix: String, keep: Int) {
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val logs = mutableListOf<Triple<String, String, Long>>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val modifiedColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameColumn)
                if (name.startsWith(prefix) && name.endsWith(".txt")) {
                    logs += Triple(cursor.getString(idColumn), name, cursor.getLong(modifiedColumn))
                }
            }
        }
        logs.sortedByDescending { it.third }
            .drop(keep)
            .forEach { (documentId, _, _) ->
                val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                runCatching { DocumentsContract.deleteDocument(resolver, documentUri) }
            }
    }

    private fun pruneCanTreeLogs(context: Context, treeUri: Uri) {
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val documents = mutableListOf<Triple<String, String, Long>>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val modifiedColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameColumn)
                if (name.startsWith("canbus_") && name.endsWith(".txt")) {
                    documents += Triple(cursor.getString(idColumn), name, cursor.getLong(modifiedColumn))
                }
            }
        }
        val idsByName = documents.associate { it.second to it.first }
        selectDiagnosticFilesToDelete(
            files = documents.map { DiagnosticLogFile(it.second, it.third) },
            completedLimit = MAX_LOG_FILES,
            autosaveLimit = MAX_AUTOSAVE_FILES
        ).forEach { candidate ->
            idsByName[candidate.name]?.let { documentId ->
                val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                runCatching { DocumentsContract.deleteDocument(resolver, documentUri) }
            }
        }
    }

    @Suppress("DEPRECATION", "kotlin:S5324")
    private fun exportLegacy(context: Context, source: File) {
        check(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        ) { "Falta permiso de escritura para exportar a Descargas" }

        // API 28 no ofrece MediaStore.Downloads ni scoped storage. El acceso se
        // limita a la carpeta pública de Descargas tras comprobar el permiso.
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val destinationDir = File(downloadDir, "BlackBird/CanBusLogs").apply { mkdirs() }
        check(destinationDir.isDirectory) { "No se pudo crear la carpeta de Descargas" }
        val destination = source.copyTo(File(destinationDir, source.name), overwrite = true)
        check(hasVerifiedByteCount(source.length(), destination.length())) {
            "Verificación de Descargas fallida: origen=${source.length()} destino=${destination.length()}"
        }
        pruneOldLogs(destinationDir)
    }

    private const val LOG_DIR = "CanBusLogs"
    private const val BACKUP_CACHE_DIR = "CanBusLogBackups"
    private const val MAX_LOG_FILES = 96
    private const val MAX_AUTOSAVE_FILES = 12
    private const val PERF_TREE_LOG_FILES = 10   // agreed retention for performance_* on USB
    private const val MAX_EVENT_LENGTH = 1_000
    // Flush por lotes para no hacer I/O por línea en la eMMC. NO hay temporizador: el intervalo se
    // comprueba al llegar la SIGUIENTE línea, así que una línea suelta seguida de silencio puede
    // quedar en buffer >2 s. Es aceptable porque los eventos críticos —stop, autosave y ACC OFF
    // (corte normal del coche) vía flushNow— fuerzan flush. El umbral de líneas acota la pérdida
    // por corte abrupto (40 líneas ≈ 3 KB, dentro del buffer de 8 KB).
    private const val FLUSH_LINE_THRESHOLD = 40
    private const val FLUSH_INTERVAL_MS = 2_000L
    private const val AUTO_BACKUP_INTERVAL_MINUTES = 15L
    private const val HEALTH_SUMMARY_INTERVAL_SECONDS = 60L
    private const val PREFS_NAME = "canbus_diagnostic_logger"
    private const val KEY_EXPORT_TREE_URI = "export_tree_uri"
    private const val DEFAULT_DESTINATION_LABEL = "Descargas/BlackBird/CanBusLogs"
    // DateTimeFormatter (no SimpleDateFormat): inmutable y thread-safe. FILE_DATE_FORMAT lo
    // tocan a la vez el hilo del executor (startSession/auto-backup) y el hilo que llama a
    // exportDiagnosticSnapshot; SimpleDateFormat compartido ahí podía corromper el nombre o
    // lanzar excepción (no es thread-safe).
    private val FILE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.US)
    private val LINE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.US)
}

@RequiresApi(Build.VERSION_CODES.Q)
private object MediaStoreExporter {
    private const val MIME_TYPE_TEXT = "text/plain"
    private const val DOWNLOAD_RELATIVE_PATH = "Download/BlackBird/CanBusLogs"
    private const val MAX_LOG_FILES = 96

    fun exportWithMediaStore(context: Context, source: File) {
        val resolver = context.contentResolver
        deleteByName(context, source.name)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, source.name)
            put(MediaStore.Downloads.MIME_TYPE, MIME_TYPE_TEXT)
            put(MediaStore.Downloads.RELATIVE_PATH, DOWNLOAD_RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = checkNotNull(
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ) { "MediaStore no pudo crear el archivo" }

        try {
            checkNotNull(resolver.openOutputStream(uri)) { "No se pudo abrir el destino" }.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            }
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }, null, null)
            val destinationBytes = resolver.query(
                uri,
                arrayOf(MediaStore.Downloads.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst() || cursor.isNull(0)) null else cursor.getLong(0)
            }
            check(hasVerifiedByteCount(source.length(), destinationBytes)) {
                "Verificación MediaStore fallida: origen=${source.length()} " +
                    "destino=${destinationBytes ?: "desconocido"}"
            }
            pruneMediaStoreLogs(context)
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    fun deleteByName(context: Context, name: String) {
        val resolver = context.contentResolver
        val selection = "${MediaStore.Downloads.RELATIVE_PATH}=? AND " +
            "${MediaStore.Downloads.DISPLAY_NAME}=?"
        val selectionArgs = arrayOf("$DOWNLOAD_RELATIVE_PATH/", name)
        resolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, selection, selectionArgs)
    }

    private fun pruneMediaStoreLogs(context: Context) {
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.DATE_ADDED
        )
        val selection = "${MediaStore.Downloads.RELATIVE_PATH}=?"
        val selectionArgs = arrayOf("$DOWNLOAD_RELATIVE_PATH/")
        val documents = mutableListOf<Triple<Long, String, Long>>()
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Downloads.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_ADDED)
            while (cursor.moveToNext()) {
                documents += Triple(
                    cursor.getLong(idColumn),
                    cursor.getString(nameColumn),
                    cursor.getLong(dateColumn)
                )
            }
        }
        val idsByName = documents.associate { it.second to it.first }
        val canDeletes = selectDiagnosticFilesToDelete(
            files = documents.filter { it.second.startsWith("canbus_") }
                .map { DiagnosticLogFile(it.second, it.third) },
            completedLimit = MAX_LOG_FILES,
            autosaveLimit = MAX_AUTOSAVE_FILES
        )
        val perfDeletes = documents.filter { it.second.startsWith("performance_") }
            .sortedByDescending { it.third }
            .drop(MAX_PERFORMANCE_FILES)
            .map { DiagnosticLogFile(it.second, it.third) }
        (canDeletes + perfDeletes).forEach { candidate ->
            idsByName[candidate.name]?.let { id ->
                val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    .buildUpon()
                    .appendPath(id.toString())
                    .build()
                resolver.delete(uri, null, null)
            }
        }
    }

    private const val MAX_AUTOSAVE_FILES = 12
    private const val MAX_PERFORMANCE_FILES = 10
}
