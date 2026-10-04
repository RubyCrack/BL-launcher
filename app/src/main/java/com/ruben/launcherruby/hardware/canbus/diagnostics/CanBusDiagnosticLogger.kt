package com.ruben.launcherruby.hardware.canbus.diagnostics

import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient

import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticEventCounter
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSessionContext
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkDiagnostics
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkSnapshot
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsSnapshot
import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate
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
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.time.ClockSanity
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
    private val sessionAdmission = DiagnosticSessionAdmission { command -> executor.execute(command) }
    private val backupScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "CanBusDiagnosticAutoBackup").apply { isDaemon = true }
    }
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val diagnosticGpsSampler = DiagnosticGpsSampler(
        isSessionActive = { token -> sessionAdmission.isCurrent(token) && sessionAdmission.isAccepting },
        log = { event -> log(event) }
    )
    private val dashboardSignalGapTracker = DashboardSignalGapTracker()
    private val dashboardSignalLock = Any()
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    @Volatile
    private var backupFuture: ScheduledFuture<*>? = null
    @Volatile
    private var backupFutureToken: Long? = null
    @Volatile
    private var healthFuture: ScheduledFuture<*>? = null
    @Volatile
    private var healthFutureToken: Long? = null
    @Volatile
    private var dashboardGapFuture: ScheduledFuture<*>? = null
    @Volatile
    private var dashboardGapFutureToken: Long? = null
    private val initializationLock = Any()
    @Volatile
    private var initializationScheduled = false

    val isAcceptingEvents: Boolean get() = sessionAdmission.isAccepting
    val activeSessionToken: Long get() = sessionAdmission.activeToken

    private var appContext: Context? = null
    private var sessionContext: Context? = null
    private var currentFile: File? = null
    private var currentFileOwnerToken: Long? = null
    private var writer: BufferedWriter? = null
    private var writerOwnerToken: Long? = null
    private var writerFailureReportedToken: Long? = null
    private var stateOwnerToken: Long? = null
    private val scheduleLock = Any()

    // Flush por lotes (líneas o intervalo) en vez de flush por cada línea. El flush por línea
    // generaba I/O continuo en la eMMC lenta de la radio (justo el jank que PerfProbe quiere medir).
    // Solo se tocan desde el hilo del executor, así que no necesitan sincronización.
    private var linesSinceFlush = 0
    private var lastFlushAtMs = 0L
    // Reloj monotónico de la sesión: el RTC de la unidad puede estar mal (los logs salen con fecha
    // falsa), pero elapsedRealtime nunca retrocede, así que el delta entre líneas siempre es fiable.
    private var sessionStartElapsedMs = 0L
    @Volatile private var recordingSession: DiagnosticSessionContext? = null
    @Volatile private var recordingSessionToken: Long? = null
    internal val activeRecordingContext: DiagnosticSessionContext?
        get() = recordingSession.takeIf { sessionAdmission.isAccepting && recordingSessionToken == sessionAdmission.activeToken }
    private var writerRecordingContext: DiagnosticSessionContext? = null
    private var writerFailureCallback: (() -> Unit)? = null
    private val graphicsGate = ChangedOrHeartbeatGate(60_000L)
    private var writerCost = DiagnosticWriterCost()
    private val eventCounter = DiagnosticEventCounter()
    private var cpuSampler = com.ruben.launcherruby.core.diagnostics.performance.CpuThreadSampler()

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

    fun startSession(
        context: Context,
        silent: Boolean = false,
        recording: DiagnosticSessionContext? = null,
        onStarted: ((Boolean) -> Unit)? = null,
        onFailure: (() -> Unit)? = null
    ): Boolean {
        initialize(context)
        val contextApp = context.applicationContext
        val session = recording ?: DiagnosticSessionContext(
            "${LocalDateTime.now().format(FILE_DATE_FORMAT)}_${java.util.UUID.randomUUID().toString().take(8)}",
            SystemClock.elapsedRealtime(), DiagnosticSessionContext.Mode.CAN
        )
        val accepted = synchronized(dashboardSignalLock) {
            val token = sessionAdmission.start { sessionToken ->
                val opened = runCatching {
                    openSession(sessionToken, contextApp, silent, session, onFailure)
                }.onFailure { error -> handleWriterFailure(sessionToken, error) }.isSuccess
                onStarted?.let { callback -> mainHandler.post { callback(opened) } }
            }
            if (token != null) {
                recordingSession = session
                recordingSessionToken = token
                dashboardSignalGapTracker.startSession(token, session.startedAtElapsedMs)
            }
            token != null
        }
        // Notify the common owner outside the admission lock to avoid lock inversion.
        if (accepted && session.mode != DiagnosticSessionContext.Mode.COMBINED) {
            com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording.clearCompletedResult()
        }
        return accepted
    }

    private fun openSession(
        token: Long,
        context: Context,
        silent: Boolean,
        recording: DiagnosticSessionContext,
        onFailure: (() -> Unit)?
    ) {
        // A new generation owns a fresh writer. Detach every previous reference before any
        // allocation so an open failure cannot leave the old file available for export.
        closeWriter()
        currentFile = null
        currentFileOwnerToken = null
        writerOwnerToken = null
        writerFailureReportedToken = null
        sessionContext = context
        writerRecordingContext = recording
        writerFailureCallback = onFailure
        graphicsGate.reset()
        writerCost = DiagnosticWriterCost()
        _state.value = SessionState()
        val logDir = File(context.filesDir, LOG_DIR)
        check((logDir.isDirectory || logDir.mkdirs()) && logDir.isDirectory) {
            "No se pudo crear el directorio interno de registros CAN"
        }
        pruneOldLogs(logDir, protectInterrupted = true)
        val file = DiagnosticFileAllocator.createNewFile(
            directory = logDir,
            prefix = "canbus_${recording.id}"
        )
        val newWriter = file.bufferedWriter()
        currentFile = file
        currentFileOwnerToken = token
        writer = newWriter
        writerOwnerToken = token
        linesSinceFlush = 0
        lastFlushAtMs = SystemClock.elapsedRealtime()
        sessionStartElapsedMs = recording.startedAtElapsedMs
        eventCounter.reset()
        cpuSampler = com.ruben.launcherruby.core.diagnostics.performance.CpuThreadSampler()
        JancarCanBusClient.resetDiagnosticLogGates()
        JancarCarServiceClient.resetDiagnosticLogGate()
        stateOwnerToken = token
        _state.value = SessionState(active = true, fileName = file.name)
        check(writeLine(token, "SESSION_START")) { "No se pudo escribir el inicio de la sesión" }
        check(writeLine(token, "SESSION_MODE passive_read_only=true rawCanWrite=false rawUartAccess=false")) {
            "No se pudo escribir el modo de la sesión"
        }
        check(writeLine(token, recording.reportLine())) { "No se pudo escribir el contexto de sesión" }
        writeSessionContext(token, context)
        writeGraphicsContext(token, DiagnosticGraphicsContext.capture(context))
        JancarCanBusClient.captureSnapshot()
        JancarCarServiceClient.captureSnapshot()
        JancarMediaSourceClient.captureSnapshot()
        JancarRadioClient.logSnapshotToCan()
        JancarRadioClient.captureSnapshot()
        if (sessionAdmission.isCurrent(token) && sessionAdmission.isAccepting) {
            mainHandler.post { diagnosticGpsSampler.start(context, token) }
            schedulePeriodicBackups(token)
            if (!silent) mainHandler.post { AlertUtils.show(context, "Registro CAN Activado") }
        }
    }

    fun stopSession(silent: Boolean = false, onExport: ((Boolean) -> Unit)? = null, reason: String? = null) {
        val token = synchronized(dashboardSignalLock) {
            sessionAdmission.stop { sessionToken, droppedEvents ->
                finishSessionStop(sessionToken, onExport, droppedEvents, reason)
            }.also { stoppedToken ->
                stoppedToken?.let { dashboardSignalGapTracker.stopSession(it) }
            }
        }
        if (token == null) {
            onExport?.let { callback -> mainHandler.post { callback(false) } }
            return
        }
        cancelPeriodicBackups(token)
        cancelHealthSummaries(token)
        cancelDashboardGapChecks(token)
        mainHandler.post { diagnosticGpsSampler.stop(token) }
        if (!silent) AlertUtils.show(appContext, "Registro CAN Detenido")
    }

    private fun finishSessionStop(
        token: Long,
        onExport: ((Boolean) -> Unit)?,
        droppedEvents: Long,
        reason: String?
    ) {
        // Commands admitted before stop retain their generation and drain in FIFO order. A stale
        // stop must never close or export a writer opened for a later generation.
        val ownsFile = currentFileOwnerToken == token
        val source = resourceForSession(currentFile, currentFileOwnerToken, token)
        val ownsWriter = writerOwnerToken == token
        val context = sessionContext
        val locallyFinalized = if (ownsWriter) {
            val backpressureWritten = droppedEvents == 0L ||
                writeLine(token, "LOGGER_BACKPRESSURE dropped=$droppedEvents")
            val reasonWritten = writeLine(token, "SESSION_STOP_REASON value=${sanitizeReason(reason)}")
            val stopWritten = writeLine(token, "SESSION_STOP_MANUAL")
            val summaryWritten = writeLine(token, buildSessionSummary(token))
            val queue = sessionAdmission.stats(token)
            val flushed = flushWriter(token)
            val cost = writerCost.reportLine()
            val queueWritten = writeLine(token, "LOGGER_QUEUE admitted=${queue?.admitted ?: -1} dropped=${queue?.dropped ?: -1} highWater=${queue?.highWater ?: -1} limit=256")
            val costWritten = writeLine(token, cost)
            val closed = closeWriter(token)
            backpressureWritten && reasonWritten && stopWritten && summaryWritten && flushed && queueWritten && costWritten && closed
        } else {
            false
        }
        val exportResult = exportStoppedSession(context, source, token)
        recordStoppedSessionExport(context, source, exportResult)
        val completed = isCompleteSessionExport(locallyFinalized, exportResult)
        if (ownsFile || sessionAdmission.activeToken == token) {
            _state.value = SessionState(
                active = false,
                fileName = source?.name,
                exportStatus = sessionStopStatus(locallyFinalized, exportResult)
            )
        }
        onExport?.let { callback -> mainHandler.post { callback(completed) } }
    }

    private fun exportStoppedSession(
        context: Context?,
        source: File?,
        token: Long
    ): DiagnosticExportResult =
        if (source != null && context != null) {
            exportToDestination(context, source, token)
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
        source?.let {
            if (result.success && result.verified) {
                appendExportRoutingMarker(it, result)
            } else {
                appendRecoveryEvent(it, "${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=0")
            }
        }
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
        sessionAdmission.log(event) { token, admittedEvent, droppedEvents ->
            if (droppedEvents > 0L) {
                writeLine(token, "LOGGER_BACKPRESSURE dropped=$droppedEvents")
            }
            writeLine(token, admittedEvent)
        }
    }

    internal fun recordGraphicsContext(sessionId: String, snapshot: DiagnosticGraphicsSnapshot) {
        if (activeRecordingContext?.id != sessionId) return
        sessionAdmission.log("GRAPHICS_CONTEXT") { token, _, dropped ->
            if (writerRecordingContext?.id != sessionId || writerOwnerToken != token) return@log
            if (dropped > 0) writeLine(token, "LOGGER_BACKPRESSURE dropped=$dropped")
            writeGraphicsContext(token, snapshot)
        }
    }

    private fun writeGraphicsContext(token: Long, snapshot: DiagnosticGraphicsSnapshot) {
        if (!graphicsGate.evaluate(snapshot.signature, SystemClock.elapsedRealtime()).shouldLog) return
        snapshot.lines.forEach { writeLine(token, it) }
    }

    internal fun recordMapWork(sessionId: String, snapshot: MapWorkSnapshot) {
        if (activeRecordingContext?.id != sessionId) return
        sessionAdmission.log("MAP_WORK") { token, _, dropped ->
            if (writerRecordingContext?.id != sessionId || writerOwnerToken != token) return@log
            if (dropped > 0) writeLine(token, "LOGGER_BACKPRESSURE dropped=$dropped")
            writeLine(token, snapshot.reportLine())
        }
    }

    /** Records only successfully parsed Dashboard callbacks, never initial getter snapshots. */
    fun recordDashboardCallback(callbackElapsedMs: Long) {
        synchronized(dashboardSignalLock) {
            if (!sessionAdmission.isAccepting) return
            val token = sessionAdmission.activeToken
            dashboardSignalGapTracker.onDashboardCallback(token, callbackElapsedMs).forEach(::log)
        }
    }

    /**
     * Vacía a disco lo que haya en el buffer. Pensado para eventos críticos donde la radio puede
     * perder corriente de inmediato (p. ej. ACC OFF): con el flush por lotes, las últimas líneas
     * podrían quedarse en memoria y perderse en un corte. No-op si no hay sesión activa.
     */
    fun flushNow() {
        sessionAdmission.flush { token -> flushWriter(token) }
    }

    fun exportDiagnosticSnapshot(context: Context, content: String): String =
        runCatching {
            val contextApp = context.applicationContext
            val logDir = File(contextApp.filesDir, LOG_DIR).apply { mkdirs() }
            pruneOldLogs(logDir, protectInterrupted = true)
            val file = DiagnosticFileAllocator.createNewFile(
                directory = logDir,
                prefix = "diagnostic_${LocalDateTime.now().format(FILE_DATE_FORMAT)}"
            )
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

    private fun writeLine(token: Long, event: String): Boolean {
        if (writerOwnerToken != token) return false
        val currentWriter = writer ?: return false
        return runCatching {
            val writeStarted = SystemClock.elapsedRealtimeNanos()
            eventCounter.record(event)
            val date = LocalDateTime.now().format(LINE_DATE_FORMAT)
            val elapsed = (SystemClock.elapsedRealtime() - sessionStartElapsedMs).toString()
            currentWriter.append(date)
            currentWriter.append(" +")
            currentWriter.append(elapsed)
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
            writerCost.write(date.length + 2 + elapsed.length + 3 + limit + 1, SystemClock.elapsedRealtimeNanos() - writeStarted)
            maybeFlush(currentWriter)
            true
        }.getOrElse { error ->
            handleWriterFailure(token, error)
            false
        }
    }

    private fun measuredFlush(currentWriter: BufferedWriter) {
        val started = SystemClock.elapsedRealtimeNanos()
        try { currentWriter.flush() }
        finally { writerCost.flush(SystemClock.elapsedRealtimeNanos() - started) }
    }

    private fun maybeFlush(currentWriter: BufferedWriter) {
        linesSinceFlush++
        val now = SystemClock.elapsedRealtime()
        if (linesSinceFlush >= FLUSH_LINE_THRESHOLD ||
            now - lastFlushAtMs >= FLUSH_INTERVAL_MS
        ) {
            measuredFlush(currentWriter)
            linesSinceFlush = 0
            lastFlushAtMs = now
        }
    }

    private fun flushWriter(token: Long): Boolean {
        if (writerOwnerToken != token) return false
        return runCatching {
            writer?.let(::measuredFlush)
            linesSinceFlush = 0
            lastFlushAtMs = SystemClock.elapsedRealtime()
            true
        }.getOrElse { error ->
            handleWriterFailure(token, error)
            false
        }
    }

    private fun writeSessionContext(token: Long, context: Context) {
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
            token,
            "SESSION_CONTEXT package=${context.packageName} versionName=$versionName " +
                "versionCode=$versionCode sdk=${Build.VERSION.SDK_INT} " +
                "manufacturer=${Build.MANUFACTURER} model=${Build.MODEL} device=${Build.DEVICE}"
        )
        val profilePrefs = ProfilePrefsManager(context)
        writeLine(
            token,
            "SESSION_CONFIG schema=2 profile=${sanitizeReason(profilePrefs.activeProfile)} " +
                "telemetrySource=${sanitizeReason(profilePrefs.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE))} " +
                "clockSane=${!ClockSanity.isImplausible(System.currentTimeMillis())} " +
                "uptimeMs=${SystemClock.elapsedRealtime()}"
        )
        writeLine(
            token,
            "SESSION_JANCAR canConnected=${JancarCanBusClient.state.value.connected} " +
                "icarConnected=${JancarCarServiceClient.state.value.connected} " +
                "mediaSource=${JancarMediaSourceClient.source.value} " +
                "mediaSourceName=${JancarMediaSourceClient.sourceName(JancarMediaSourceClient.source.value)}"
        )
        writeLine(
            token,
            "SESSION_DESTINATION value=${exportDestinationLabel(context).replace(' ', '_')}"
        )
    }

    private fun closeWriter(expectedToken: Long? = null): Boolean {
        val ownerToken = writerOwnerToken
        if (expectedToken != null && ownerToken != expectedToken) return false

        val currentWriter = writer
        // Detach before touching the stream. Any command that follows this one cannot accidentally
        // write through a writer whose close is still in progress.
        writer = null
        writerOwnerToken = null
        var reportedFailure: Throwable? = null
        val closed = DiagnosticWriterCloser.close(
            writer = currentWriter,
            flush = { measuredFlush(it) },
            close = { it.close() },
            reportFailure = { error -> reportedFailure = error }
        )
        linesSinceFlush = 0
        lastFlushAtMs = SystemClock.elapsedRealtime()
        reportedFailure?.let { error ->
            ownerToken?.let { token -> handleWriterFailure(token, error) }
        }
        return closed
    }

    private fun handleWriterFailure(token: Long, error: Throwable) {
        if (writerFailureReportedToken == token) return
        writerFailureReportedToken = token

        val isCurrentGeneration = sessionAdmission.isCurrent(token)
        val acceptedFailure = synchronized(dashboardSignalLock) {
            dashboardSignalGapTracker.stopSession(token)
            sessionAdmission.fail(token)
        }
        if (writerOwnerToken == token) {
            val failedWriter = writer
            writer = null
            writerOwnerToken = null
            runCatching { failedWriter?.close() }
        }
        if (acceptedFailure) {
            cancelPeriodicBackups(token)
            cancelHealthSummaries(token)
            cancelDashboardGapChecks(token)
            mainHandler.post { diagnosticGpsSampler.stop(token) }
        }
        if (!isCurrentGeneration) return

        val message = "Error de escritura CAN: ${errorMessage(error)}"
        val shouldNotify = acceptedFailure || stateOwnerToken == token
        if (acceptedFailure || stateOwnerToken == token) {
            stateOwnerToken = null
            _state.value = SessionState(
                active = false,
                fileName = resourceForSession(currentFile, currentFileOwnerToken, token)?.name,
                exportStatus = message
            )
        }
        if (acceptedFailure) {
            val failureCallback = writerFailureCallback
            mainHandler.post { failureCallback?.invoke() }
        }
        if (shouldNotify) {
            mainHandler.post { appContext?.let { AlertUtils.show(it, message) } }
        }
    }

    private fun schedulePeriodicBackups(token: Long) {
        synchronized(scheduleLock) {
            if (!sessionAdmission.isAccepting || !sessionAdmission.isCurrent(token) ||
                writerOwnerToken != token
            ) {
                return
            }
            cancelPeriodicBackupsLocked()
            scheduleHealthSummariesLocked(token)
            scheduleDashboardGapChecksLocked(token)
            // scheduleWithFixedDelay keeps scheduler callbacks from piling up; the actual export
            // remains serialized by the logger executor.
            backupFuture = backupScheduler.scheduleWithFixedDelay(
                {
                    sessionAdmission.enqueueIfAccepting(token) { sessionToken ->
                        exportActiveSnapshot(sessionToken, "AUTO_BACKUP")
                    }
                },
                AUTO_BACKUP_INTERVAL_MINUTES,
                AUTO_BACKUP_INTERVAL_MINUTES,
                TimeUnit.MINUTES
            )
            backupFutureToken = token
        }
    }

    private fun cancelPeriodicBackups(token: Long? = null) {
        synchronized(scheduleLock) {
            if (token == null || backupFutureToken == token) {
                cancelPeriodicBackupsLocked()
            }
        }
    }

    private fun cancelPeriodicBackupsLocked() {
        backupFuture?.cancel(false)
        backupFuture = null
        backupFutureToken = null
    }

    private fun scheduleHealthSummariesLocked(token: Long) {
        cancelHealthSummariesLocked()
        healthFuture = backupScheduler.scheduleWithFixedDelay(
            {
                sessionAdmission.enqueueIfAccepting(token) { sessionToken ->
                    writeHealthSummary(sessionToken)
                }
            },
            HEALTH_SUMMARY_INTERVAL_SECONDS,
            HEALTH_SUMMARY_INTERVAL_SECONDS,
            TimeUnit.SECONDS
        )
        healthFutureToken = token
    }

    private fun cancelHealthSummaries(token: Long? = null) {
        synchronized(scheduleLock) {
            if (token == null || healthFutureToken == token) {
                cancelHealthSummariesLocked()
            }
        }
    }

    private fun cancelHealthSummariesLocked() {
        healthFuture?.cancel(false)
        healthFuture = null
        healthFutureToken = null
    }

    private fun scheduleDashboardGapChecksLocked(token: Long) {
        cancelDashboardGapChecksLocked()
        dashboardGapFuture = backupScheduler.scheduleWithFixedDelay(
            { recordDashboardGapCheck(token, SystemClock.elapsedRealtime()) },
            DASHBOARD_GAP_CHECK_INTERVAL_SECONDS,
            DASHBOARD_GAP_CHECK_INTERVAL_SECONDS,
            TimeUnit.SECONDS
        )
        dashboardGapFutureToken = token
    }

    private fun recordDashboardGapCheck(token: Long, nowElapsedMs: Long) {
        synchronized(dashboardSignalLock) {
            if (!sessionAdmission.isAccepting || !sessionAdmission.isCurrent(token)) return
            dashboardSignalGapTracker.check(token, nowElapsedMs).forEach(::log)
        }
    }

    private fun cancelDashboardGapChecks(token: Long? = null) {
        synchronized(scheduleLock) {
            if (token == null || dashboardGapFutureToken == token) {
                cancelDashboardGapChecksLocked()
            }
        }
    }

    private fun cancelDashboardGapChecksLocked() {
        dashboardGapFuture?.cancel(false)
        dashboardGapFuture = null
        dashboardGapFutureToken = null
    }

    private fun writeHealthSummary(token: Long) {
        if (writerOwnerToken != token) return
        val now = SystemClock.elapsedRealtime()
        sessionContext?.let { writeGraphicsContext(token, DiagnosticGraphicsContext.capture(it)) }
        // Combined mode receives the same five-second snapshot as the performance report.
        if (writerRecordingContext?.mode != DiagnosticSessionContext.Mode.COMBINED) {
            writeLine(token, MapWorkDiagnostics.snapshot(now).reportLine())
        }
        val can = JancarCanBusClient.state.value
        val icar = JancarCarServiceClient.state.value
        val radio = JancarRadioClient.snapshot.value
        val callbacks = JancarCanBusClient.callbackDiagnostics().toDiagnosticLines().joinToString(",")
        writeLine(
            token,
            "HEALTH_SUMMARY canConnected=${can.connected} dashboardAgeMs=${age(now, can.lastDashboardAtMs)} " +
                "icarConnected=${icar.connected} icarAgeMs=${age(now, icar.lastSampleAtMs)} " +
                "mediaSource=${JancarMediaSourceClient.source.value} " +
                "radioFreq=${radio.freqRaw} fileBytes=" +
                "${resourceForSession(currentFile, currentFileOwnerToken, token)?.length() ?: 0L} " +
                "callbacks=$callbacks"
        )
        // PERF_CPU: atribución térmica sin adb — temp del SoC + top de hilos del proceso
        // (androidmapsapi-* = mapa, RenderThread = Canvas/GPU, main). Ya estamos en el
        // executor del logger, fuera del Main. Ver CpuThreadSampler.
        writeLine(token, cpuSampler.sampleLine())
    }

    private fun buildSessionSummary(token: Long): String {
        val durationMs = (SystemClock.elapsedRealtime() - sessionStartElapsedMs).coerceAtLeast(0L)
        val now = SystemClock.elapsedRealtime()
        val can = JancarCanBusClient.state.value
        val icar = JancarCarServiceClient.state.value
        return "SESSION_SUMMARY canConnected=${can.connected} canAgeMs=${age(now, can.lastDashboardAtMs)} " +
            "icarConnected=${icar.connected} icarAgeMs=${age(now, icar.lastSampleAtMs)} durationMs=" +
            "$durationMs fileBytes=${resourceForSession(currentFile, currentFileOwnerToken, token)?.length() ?: 0L} " +
            "events=${eventCounter.summary()}"
    }

    private fun sanitizeReason(value: String?): String =
        value?.replace(Regex("[^A-Za-z0-9_.:-]"), "_")?.take(80)?.ifBlank { "unspecified" } ?: "unspecified"

    private fun age(nowMs: Long, eventMs: Long): String =
        if (eventMs <= 0L) "--" else (nowMs - eventMs).coerceAtLeast(0L).toString()

    private fun exportActiveSnapshot(token: Long, reason: String) {
        if (writerOwnerToken != token) return
        val context = sessionContext ?: return
        val source = resourceForSession(currentFile, currentFileOwnerToken, token) ?: return
        val snapshot = createBackupSnapshotFile(context, source)
        val exportResult = runCatching {
            check(writeLine(token, reason) && flushWriter(token)) {
                "No se pudo vaciar el registro activo antes del autoguardado"
            }
            source.copyTo(snapshot, overwrite = true)
            exportToDestination(context, snapshot, token)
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
        writeExportRoutingMarker(token, exportResult)
        writeLine(
            token,
            "AUTO_BACKUP_RESULT success=${exportResult.success} verified=${exportResult.verified} " +
                "bytes=${source.length()} destination=${exportResult.destination} " +
                "fallback=${exportResult.usedFallback} status=${exportResult.message.replace(' ', '_')}"
        )
        flushWriter(token)
        runCatching { snapshot.delete() }
        if (stateOwnerToken == token) {
            _state.update { it.copy(exportStatus = "Copia automática: ${exportResult.message}") }
        }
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

        var generalRetryAvailable = true
        files.forEach { file ->
            val disposition = runCatching {
                file.useLines { lines -> classifyDiagnosticSession(lines) }
            }.getOrNull() ?: return@forEach
            when {
                disposition.needsInterruptionRecovery -> recoverInterruptedFile(context, file)
                disposition.needsExportRetry && generalRetryAvailable -> {
                    generalRetryAvailable = false
                    retryFinalExport(context, file, disposition.pendingExportAttempt ?: 0)
                }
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

    private fun retryFinalExport(context: Context, file: File, previousAttempt: Int) {
        val result = exportToDestination(context, file)
        if (result.success && result.verified) {
            appendRecoveryEvent(file, DiagnosticSessionMarkers.EXPORT_RETRY_SUCCEEDED)
            appendExportRoutingMarker(file, result)
            deleteCheckpointCopies(context, autosaveNameFor(file.name), result)
        } else {
            appendRecoveryEvent(
                file,
                "${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=${(previousAttempt + 1).coerceAtMost(MAX_EXPORT_RETRIES)}"
            )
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
                            classifyDiagnosticSession(lines).protectsLocalCopy
                        }
                    }.getOrDefault(false)
                }
                DiagnosticLogFile(file.name, file.lastModified(), protectFromPruning)
            },
            completedLimit = MAX_LOG_FILES,
            autosaveLimit = MAX_AUTOSAVE_FILES
        ).forEach { candidate -> runCatching { byName[candidate.name]?.delete() } }
    }

    private fun writeExportRoutingMarker(token: Long, result: DiagnosticExportResult) {
        when {
            result.needsPreferredRetry -> writeLine(token, DiagnosticSessionMarkers.PREFERRED_PENDING)
            result.syncedToPreferred -> writeLine(token, DiagnosticSessionMarkers.PREFERRED_SYNCED)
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

    private fun exportToDestination(
        context: Context,
        source: File,
        sessionToken: Long? = null
    ): DiagnosticExportResult {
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
            val diagnostic = "EXPORT_DESTINATION_INVALID label=${preferredTree.label} " +
                "reason=${preferredFailure.replace(' ', '_')} fallback=downloads"
            if (sessionToken != null) {
                writeLine(sessionToken, diagnostic)
            } else {
                sessionAdmission.log(diagnostic) { token, event -> writeLine(token, event) }
            }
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
    private const val DASHBOARD_GAP_CHECK_INTERVAL_SECONDS = 1L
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
