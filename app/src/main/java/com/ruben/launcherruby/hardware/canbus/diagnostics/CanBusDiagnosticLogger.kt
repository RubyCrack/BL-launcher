package com.ruben.launcherruby.hardware.canbus.diagnostics

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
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
import android.content.Context
import android.os.SystemClock
import android.os.Build
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.time.ClockSanity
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

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CanBusDiagnosticLogger").apply { isDaemon = true }
    }
    private val exportExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CanBusDiagnosticExport").apply { isDaemon = true }
    }
    private val backupInFlight = java.util.concurrent.atomic.AtomicBoolean()
    @Volatile private var pendingExportRetryInFlight = false
    val isRetryingPendingExports: Boolean get() = pendingExportRetryInFlight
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

    @Volatile
    private var appContext: Context? = null
    private var sessionContext: Context? = null
    private var currentFile: File? = null
    private var currentFileOwnerToken: Long? = null
    private var writer: BufferedWriter? = null
    private var writerStream: java.io.FileOutputStream? = null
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
            val token = if (pendingExportRetryInFlight) null else sessionAdmission.start { sessionToken ->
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
        if (!accepted && pendingExportRetryInFlight) {
            mainHandler.post { AlertUtils.show(contextApp, "Espera a que termine el reintento de registros CAN") }
        }
        return accepted
    }

    /** Reintenta una vez cada exportación pendiente sin tocar sesiones activas ni copias locales. */
    fun retryPendingExports(context: Context): Boolean {
        val contextApp = context.applicationContext
        val accepted = synchronized(dashboardSignalLock) {
            if (pendingExportRetryInFlight || sessionAdmission.isAccepting || _state.value.active) {
                false
            } else {
                pendingExportRetryInFlight = true
                true
            }
        }
        if (!accepted) {
            val message = if (pendingExportRetryInFlight) {
                "Ya se están reintentando las exportaciones CAN"
            } else {
                "Detén el registro CAN antes de reintentar exportaciones locales"
            }
            mainHandler.post { AlertUtils.show(contextApp, message) }
            return false
        }

        appContext = contextApp
        _state.update { it.copy(exportStatus = "Reintentando exportaciones CAN locales…") }
        exportExecutor.execute {
            val message = runCatching { retryPendingLocalExports(contextApp) }
                .getOrElse { error ->
                    "No se pudieron reintentar los registros CAN: ${error.message ?: error.javaClass.simpleName}. " +
                        "Las copias locales se conservan"
                }
            synchronized(dashboardSignalLock) { pendingExportRetryInFlight = false }
            _state.update { it.copy(exportStatus = message) }
            mainHandler.post { AlertUtils.show(contextApp, message) }
        }
        return true
    }

    private fun retryPendingLocalExports(context: Context): String {
        val logDir = File(context.filesDir, LOG_DIR)
        val files = logDir.listFiles { file ->
            file.isFile && file.name.startsWith("canbus_") &&
                file.name.endsWith(".txt") && !file.name.endsWith("_autosave.txt")
        }?.sortedBy { it.lastModified() }.orEmpty()
        var attempted = 0
        var verified = 0
        val unreadableFiles = hashSetOf<String>()
        val filesByName = files.associateBy { it.name }
        val retryCandidates = files.map { file ->
            val disposition = runCatching {
                file.useLines { lines -> classifyDiagnosticSession(lines) }
            }.getOrNull()
            if (disposition == null) {
                unreadableFiles.add(file.name)
                DiagnosticLogFile(name = file.name, modifiedAt = file.lastModified())
            } else {
                DiagnosticLogFile(
                    name = file.name,
                    modifiedAt = file.lastModified(),
                    pendingExportAttempt = disposition.pendingExportAttempt.takeIf {
                        disposition.needsManualExportRetry
                    }
                )
            }
        }
        val retryCursor = context.getSharedPreferences(MANUAL_EXPORT_RETRY_PREFS, Context.MODE_PRIVATE)
        val lastVisitedFile = retryCursor.getString(MANUAL_EXPORT_RETRY_CURSOR, null)

        selectDiagnosticManualExportRetryCandidates(
            retryCandidates,
            DiagnosticLogStorage.MAX_LOG_FILES,
            afterName = lastVisitedFile
        ).forEach { candidate ->
            val file = filesByName[candidate.name] ?: return@forEach
            DiagnosticLogStorage.withPinnedSource(file) {
                val before = runCatching {
                    file.useLines { lines -> classifyDiagnosticSession(lines) }
                }.getOrNull()
                if (before == null) {
                    unreadableFiles.add(file.name)
                    return@withPinnedSource
                }
                if (!before.needsManualExportRetry) return@withPinnedSource

                attempted++
                retryFinalExport(context, file, before.pendingExportAttempt ?: 0)
                val after = runCatching {
                    file.useLines { lines -> classifyDiagnosticSession(lines) }
                }.getOrNull()
                if (after == null) unreadableFiles.add(file.name) else unreadableFiles.remove(file.name)
                if (after != null && !after.needsManualExportRetry) verified++
            }
            retryCursor.edit().putString(MANUAL_EXPORT_RETRY_CURSOR, candidate.name).apply()
        }

        var remaining = 0
        files.forEach { file ->
            val disposition = runCatching { file.useLines { lines -> classifyDiagnosticSession(lines) } }
                .getOrNull()
            if (disposition == null) {
                unreadableFiles.add(file.name)
            } else {
                unreadableFiles.remove(file.name)
                if (disposition.needsManualExportRetry) remaining++
            }
        }
        if (attempted == 0) {
            return if (remaining == 0 && unreadableFiles.isEmpty()) {
                "No hay registros CAN pendientes de exportar"
            } else if (remaining == 0) {
                val count = unreadableFiles.size
                if (count == 1) {
                    "No se pudo leer 1 registro CAN; su copia local se conserva"
                } else {
                    "No se pudieron leer $count registros CAN; las copias locales se conservan"
                }
            } else {
                val unreadable = if (unreadableFiles.isEmpty()) "" else "; ${unreadableFiles.size} no se pudieron leer"
                val pending = if (remaining == 1) "1 registro pendiente sigue local" else
                    "$remaining registros pendientes siguen locales"
                "No se reintentaron exportaciones; $pending$unreadable"
            }
        }
        val unreadableMessage = when (unreadableFiles.size) {
            0 -> ""
            1 -> "; 1 archivo no se pudo leer, su copia local se conserva"
            else -> "; ${unreadableFiles.size} archivos no se pudieron leer, sus copias locales se conservan"
        }
        return if (remaining == 0) {
            (if (verified == 1) "1 registro CAN exportado y verificado" else "$verified registros CAN exportados y verificados") +
                unreadableMessage
        } else {
            val remainingMessage = if (remaining == 1) {
                "1 registro pendiente se conserva localmente"
            } else {
                "$remaining registros pendientes se conservan localmente"
            }
            "Reintento CAN: $verified de $attempted copias verificadas; " +
                remainingMessage + unreadableMessage
        }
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
        DiagnosticLogStorage.pruneAndEnsureCanCapacity(logDir)
        val file = DiagnosticLogStorage.allocatePinned(logDir, "canbus_${recording.id}")
        val newStream = try { java.io.FileOutputStream(file) } catch (error: Throwable) {
            DiagnosticLogStorage.unpin(file)
            throw error
        }
        val newWriter = try { newStream.bufferedWriter() } catch (error: Throwable) {
            runCatching { newStream.close() }
            DiagnosticLogStorage.unpin(file)
            throw error
        }
        currentFile = file
        currentFileOwnerToken = token
        writerStream = newStream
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
                finishSessionStop(sessionToken, silent, onExport, droppedEvents, reason)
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
    }

    private fun finishSessionStop(
        token: Long,
        silent: Boolean,
        onExport: ((Boolean) -> Unit)?,
        droppedEvents: Long,
        reason: String?
    ) {
        // Commands admitted before stop retain their generation and drain in FIFO order. A stale
        // stop must never close or export a writer opened for a later generation.
        val source = resourceForSession(currentFile, currentFileOwnerToken, token)
        val ownsWriter = writerOwnerToken == token
        val context = sessionContext
        val locallyFinalized = if (ownsWriter) {
            val backpressureWritten = droppedEvents == 0L ||
                writeLine(token, "LOGGER_BACKPRESSURE dropped=$droppedEvents")
            val reasonWritten = writeLine(token, "SESSION_STOP_REASON value=${sanitizeReason(reason)}")
            val exportIntentWritten = writeLine(token, "${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=0")
            val stopWritten = writeLine(token, "SESSION_STOP_MANUAL")
            JancarCanBusClient.callbackDiagnostics().outcomeLines().forEach { writeLine(token, it) }
            writeCanSignals(token, SystemClock.elapsedRealtime())
            val summaryWritten = writeLine(token, buildSessionSummary(token))
            val queue = sessionAdmission.stats(token)
            val flushed = flushWriter(token)
            val cost = writerCost.reportLine()
            val queueWritten = writeLine(token, "LOGGER_QUEUE admitted=${queue?.admitted ?: -1} dropped=${queue?.dropped ?: -1} highWater=${queue?.highWater ?: -1} limit=256")
            val costWritten = writeLine(token, cost)
            val closed = closeWriter(token)
            backpressureWritten && reasonWritten && exportIntentWritten && stopWritten && summaryWritten && flushed && queueWritten && costWritten && closed
        } else {
            false
        }
        exportExecutor.execute {
            val exportResult = try {
                exportStoppedSession(context, source).also { recordStoppedSessionExport(context, source, it) }
            } finally {
                source?.let(DiagnosticLogStorage::unpin)
            }
            val completed = isCompleteSessionExport(locallyFinalized, exportResult)
            val statusMessage = sessionStopStatus(locallyFinalized, exportResult)
            executor.execute {
                if (sessionAdmission.isCurrent(token)) {
                    _state.value = SessionState(
                        active = false,
                        fileName = source?.name,
                        exportStatus = statusMessage
                    )
                }
                if (onExport != null) {
                    mainHandler.post { onExport(completed) }
                } else if (!silent) {
                    mainHandler.post { AlertUtils.show(appContext, statusMessage) }
                }
            }
        }
    }

    private fun exportStoppedSession(context: Context?, source: File?): DiagnosticExportResult =
        if (source != null && context != null) {
            DiagnosticLogStorage.export(context, source)
        } else {
            DiagnosticExportResult(
                success = false, verified = false,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = false, preferredConfigured = false,
                message = "No se encontró el archivo de sesión"
            )
        }

    private fun recordStoppedSessionExport(
        context: Context?,
        source: File?,
        result: DiagnosticExportResult
    ) {
        val verified = source?.let {
            if (result.success && result.verified) {
                markVerifiedExport(it, result)
            } else {
                appendRecoveryEvent(it, "${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=0")
                false
            }
        } ?: false
        if (source != null && context != null && verified) {
            DiagnosticLogStorage.deleteCheckpointCopies(context, autosaveNameFor(source.name), result)
        }
    }

    private fun sessionStopStatus(
        locallyFinalized: Boolean,
        result: DiagnosticExportResult
    ): String = if (locallyFinalized) result.message else "Cierre local incompleto; ${result.message}"

    fun log(event: String) {
        val admittedAtMs = SystemClock.elapsedRealtime()
        sessionAdmission.log(event) { token, admittedEvent, droppedEvents ->
            if (droppedEvents > 0L) {
                writeLine(token, "LOGGER_BACKPRESSURE dropped=$droppedEvents")
            }
            writeLine(token, admittedEvent, admittedAtMs)
        }
    }

    fun logObd(event: String) {
        if (!isAcceptingEvents) return
        val context = appContext ?: return
        val enabled = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            .getBoolean(Prefs.Key.OBD_ENABLED, Prefs.Default.OBD_ENABLED)
        if (enabled) log("OBD $event")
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

    /** Combined capture owns CPU sampling in PerfProbe; CAN only persists that exact sample. */
    internal fun recordPerformanceCpu(sessionId: String, elapsedMs: Long, line: String) {
        if (activeRecordingContext?.id != sessionId) return
        sessionAdmission.log("PERF_CPU") { token, _, dropped ->
            if (writerRecordingContext?.id != sessionId || writerOwnerToken != token) return@log
            if (dropped > 0) writeLine(token, "LOGGER_BACKPRESSURE dropped=$dropped")
            val occurredAtMs = (writerRecordingContext?.startedAtElapsedMs ?: SystemClock.elapsedRealtime()) + elapsedMs
            writeLine(token, "PERF_CPU_SAMPLE sampleElapsedMs=$elapsedMs $line", occurredAtMs)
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
        sessionAdmission.flush { token -> flushWriter(token, syncToDisk = true) }
    }

    fun exportDiagnosticSnapshot(context: Context, content: String): String =
        runCatching {
            val contextApp = context.applicationContext
            val logDir = File(contextApp.filesDir, LOG_DIR).apply { mkdirs() }
            val file = DiagnosticLogStorage.allocatePinned(logDir, "diagnostic_${LocalDateTime.now().format(FILE_DATE_FORMAT)}")
            try {
                file.writeText(content)
                val result = exportToDestination(contextApp, file)
                DiagnosticLogStorage.pruneAuxiliaryLogs(logDir, "diagnostic_", file.name)
                result.message
            } finally {
                DiagnosticLogStorage.unpin(file)
            }
        }.getOrElse { error ->
            "Error al exportar diagnóstico: ${error.message ?: error.javaClass.simpleName}"
        }

    private fun writeLine(token: Long, event: String, occurredAtMs: Long = SystemClock.elapsedRealtime()): Boolean {
        if (writerOwnerToken != token) return false
        val currentWriter = writer ?: return false
        return runCatching {
            val writeStarted = SystemClock.elapsedRealtimeNanos()
            eventCounter.record(event)
            val date = LocalDateTime.now().format(LINE_DATE_FORMAT)
            val elapsed = (occurredAtMs - sessionStartElapsedMs).coerceAtLeast(0L).toString()
            val queueDelayMs = (SystemClock.elapsedRealtime() - occurredAtMs).coerceAtLeast(0L)
            currentWriter.append(date)
            currentWriter.append(" +")
            currentWriter.append(elapsed)
            currentWriter.append("ms queueDelayMs=")
            currentWriter.append(queueDelayMs.toString())
            currentWriter.append(' ')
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
            writerCost.write(date.length + 2 + elapsed.length + "ms queueDelayMs=".length + queueDelayMs.toString().length + 1 + limit + 1, SystemClock.elapsedRealtimeNanos() - writeStarted)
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

    private fun flushWriter(token: Long, syncToDisk: Boolean = false): Boolean {
        if (writerOwnerToken != token) return false
        return runCatching {
            writer?.let(::measuredFlush)
            if (syncToDisk) writerStream?.fd?.sync()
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
        writeLine(token, "FUEL_CONTRACT ${fuelContractLog(JancarCanBusClient.state.value.fuelUnit)}")
        val profilePrefs = ProfilePrefsManager(context)
        writeLine(
            token,
            "SESSION_CONFIG schema=3 profile=${sanitizeReason(profilePrefs.activeProfile)} " +
                "telemetrySource=${sanitizeReason(CarTelemetryManager.normalizeTelemetrySource(profilePrefs.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE)))} " +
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
            "SESSION_DESTINATION value=${DiagnosticLogStorage.configuredDestinationLabel(context).replace(' ', '_')}"
        )
    }

    private fun closeWriter(expectedToken: Long? = null): Boolean {
        val ownerToken = writerOwnerToken
        if (expectedToken != null && ownerToken != expectedToken) return false

        val currentWriter = writer
        val currentStream = writerStream
        // Detach before touching the stream. Any command that follows this one cannot accidentally
        // write through a writer whose close is still in progress.
        writer = null
        writerStream = null
        writerOwnerToken = null
        var reportedFailure: Throwable? = null
        val closed = DiagnosticWriterCloser.close(
            writer = currentWriter,
            flush = {
                measuredFlush(it)
                currentStream?.fd?.sync()
            },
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
            writerStream = null
            writerOwnerToken = null
            runCatching { failedWriter?.close() }
        }
        if (acceptedFailure) {
            resourceForSession(currentFile, currentFileOwnerToken, token)?.let(DiagnosticLogStorage::unpin)
            cancelPeriodicBackups(token)
            cancelHealthSummaries(token)
            cancelDashboardGapChecks(token)
            mainHandler.post { diagnosticGpsSampler.stop(token) }
        }
        if (!isCurrentGeneration) return

        val message = "Error de escritura CAN: ${error.message ?: error.javaClass.simpleName}"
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
            // Admission coalesces pending backups while the writer is busy with storage.
            backupFuture = backupScheduler.scheduleWithFixedDelay(
                {
                    sessionAdmission.enqueueIfAccepting(token, DiagnosticSessionAdmission.PeriodicWork.BACKUP) { sessionToken ->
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
                sessionAdmission.enqueueIfAccepting(token, DiagnosticSessionAdmission.PeriodicWork.HEALTH) { sessionToken ->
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
        val callbackDiagnostics = JancarCanBusClient.callbackDiagnostics()
        val callbacks = callbackDiagnostics.toDiagnosticLines().joinToString(",")
        writeLine(
            token,
            "HEALTH_SUMMARY canConnected=${can.connected} dashboardAgeMs=${diagnosticAge(now, can.lastDashboardAtMs)} " +
                "icarConnected=${icar.connected} icarAgeMs=${diagnosticAge(now, icar.lastSampleAtMs)} " +
                "mediaSource=${JancarMediaSourceClient.source.value} " +
                "radioFreq=${radio.freqRaw} fileBytes=" +
                "${resourceForSession(currentFile, currentFileOwnerToken, token)?.length() ?: 0L} " +
                "callbacks=$callbacks"
        )
        callbackDiagnostics.outcomeLines().forEach { writeLine(token, it) }
        writeCanSignals(token, now)
        // PERF_CPU: atribución térmica sin adb — temp del SoC + top de hilos del proceso
        // (androidmapsapi-* = mapa, RenderThread = Canvas/GPU, main). Ya estamos en el
        // executor del logger, fuera del Main. Ver CpuThreadSampler.
        if (writerRecordingContext?.mode != DiagnosticSessionContext.Mode.COMBINED) {
            writeLine(token, cpuSampler.sampleLine())
        }
    }

    private fun buildSessionSummary(token: Long): String {
        val durationMs = (SystemClock.elapsedRealtime() - sessionStartElapsedMs).coerceAtLeast(0L)
        val now = SystemClock.elapsedRealtime()
        val can = JancarCanBusClient.state.value
        val icar = JancarCarServiceClient.state.value
        return "SESSION_SUMMARY canConnected=${can.connected} canAgeMs=${diagnosticAge(now, can.lastDashboardAtMs)} " +
            "icarConnected=${icar.connected} icarAgeMs=${diagnosticAge(now, icar.lastSampleAtMs)} durationMs=" +
            "$durationMs fileBytes=${resourceForSession(currentFile, currentFileOwnerToken, token)?.length() ?: 0L} " +
            "events=${eventCounter.summary()}"
    }

    private fun sanitizeReason(value: String?): String =
        value?.replace(Regex("[^A-Za-z0-9_.:-]"), "_")?.take(80)?.ifBlank { "unspecified" } ?: "unspecified"

    private fun exportActiveSnapshot(token: Long, reason: String) {
        if (writerOwnerToken != token) return
        val context = sessionContext ?: return
        val source = resourceForSession(currentFile, currentFileOwnerToken, token) ?: return
        if (!backupInFlight.compareAndSet(false, true)) return
        var snapshot: File? = null
        try {
            val backup = createBackupSnapshotFile(context, source)
            snapshot = backup
            check(writeLine(token, reason) && flushWriter(token)) {
                "No se pudo vaciar el registro activo antes del autoguardado"
            }
            source.copyTo(backup, overwrite = true)
            val snapshotBytes = backup.length()
            // Serialize checkpoint export before final export; the writer can keep draining CAN.
            exportExecutor.execute {
                val result = try {
                    DiagnosticLogStorage.export(context, backup)
                } finally {
                    runCatching { backup.delete() }
                    backupInFlight.set(false)
                }
                executor.execute completion@{
                    if (writerOwnerToken != token) return@completion
                    writeExportRoutingMarker(token, result)
                    writeLine(token, "AUTO_BACKUP_RESULT success=${result.success} verified=${result.verified} " +
                        "bytes=$snapshotBytes destination=${result.destination} fallback=${result.usedFallback} " +
                        "status=${result.message.replace(' ', '_')}")
                    flushWriter(token)
                    if (stateOwnerToken == token) {
                        _state.update { it.copy(exportStatus = "Copia automática: ${result.message}") }
                    }
                }
            }
        } catch (error: Exception) {
            runCatching { snapshot?.delete() }
            backupInFlight.set(false)
            writeLine(token, "AUTO_BACKUP_RESULT success=false verified=false error=${sanitizeReason(error.message)}")
        }
    }

    private fun writeCanSignals(token: Long, now: Long) {
        signalDiagnosticLines(JancarCanBusClient.state.value, JancarCarServiceClient.state.value, now)
            .forEach { writeLine(token, it) }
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

        exportExecutor.execute {
            var generalRetryAvailable = true
            files.forEach { file ->
                DiagnosticLogStorage.withPinnedSource(file) {
                    val disposition = runCatching {
                        file.useLines { lines -> classifyDiagnosticSession(lines) }
                    }.getOrNull() ?: return@forEach
                    when {
                        disposition.needsInterruptionRecovery -> recoverInterruptedFile(context, file)
                        disposition.needsExportRetry && generalRetryAvailable -> {
                            generalRetryAvailable = false
                            retryFinalExport(context, file, disposition.pendingExportAttempt ?: 0)
                        }
                        disposition.needsPreferredRetry && DiagnosticLogStorage.preferredTreeStatus(context)?.available == true ->
                            retryPreferredExport(context, file)
                    }
                }
            }
            executor.execute { DiagnosticLogStorage.pruneOldLogs(logDir, protectInterrupted = true) }
        }
    }

    private fun recoverInterruptedFile(context: Context, file: File) {
        if (!appendRecoveryEvent(file, "SESSION_RECOVERED_AFTER_INTERRUPTION")) return
        val result = exportToDestination(context, file)
        if (markVerifiedExport(file, result)) {
            appendRecoveryEvent(
                file,
                "${DiagnosticSessionMarkers.RECOVERY_EXPORTED} destination=${result.destination}"
            )
            DiagnosticLogStorage.deleteCheckpointCopies(context, autosaveNameFor(file.name), result)
        }
    }

    private fun retryPreferredExport(context: Context, file: File) {
        val result = exportToDestination(context, file)
        if (markVerifiedExport(file, result) && result.syncedToPreferred) {
            DiagnosticLogStorage.deleteCheckpointCopies(context, autosaveNameFor(file.name), result)
        }
    }

    private fun retryFinalExport(context: Context, file: File, previousAttempt: Int) {
        val result = exportToDestination(context, file)
        if (result.success && result.verified) {
            if (markVerifiedExport(file, result)) {
                DiagnosticLogStorage.deleteCheckpointCopies(context, autosaveNameFor(file.name), result)
            }
        } else if (!isMissingLegacyWritePermission(context, result)) {
            appendRecoveryEvent(
                file,
                "${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=${(previousAttempt + 1).coerceAtMost(MAX_EXPORT_RETRIES)}"
            )
        }
    }

    private fun isMissingLegacyWritePermission(context: Context, result: DiagnosticExportResult): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            result.destination == DiagnosticExportDestination.DOWNLOADS &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun appendRecoveryEvent(file: File, event: String): Boolean = runCatching {
        val line = "${LocalDateTime.now().format(LINE_DATE_FORMAT)} +recovery $event\n"
        java.io.FileOutputStream(file, true).use { stream ->
            stream.write(line.toByteArray(Charsets.UTF_8))
            stream.flush()
            runCatching { stream.fd.sync() }
        }
        true
    }.getOrDefault(false)

    private fun writeExportRoutingMarker(token: Long, result: DiagnosticExportResult) {
        when {
            result.needsPreferredRetry -> writeLine(token, DiagnosticSessionMarkers.PREFERRED_PENDING)
            result.syncedToPreferred -> writeLine(token, DiagnosticSessionMarkers.PREFERRED_SYNCED)
        }
    }

    private fun markVerifiedExport(source: File, result: DiagnosticExportResult): Boolean {
        if (!result.success || !result.verified) return false
        // Persist fallback routing before clearing the general retry, including after a power cut.
        if (!appendExportRoutingMarker(source, result)) return false
        return appendRecoveryEvent(source, DiagnosticSessionMarkers.EXPORT_RETRY_SUCCEEDED)
    }

    private fun appendExportRoutingMarker(source: File, result: DiagnosticExportResult): Boolean {
        val marker = when {
            result.needsPreferredRetry -> DiagnosticSessionMarkers.PREFERRED_PENDING
            result.syncedToPreferred -> DiagnosticSessionMarkers.PREFERRED_SYNCED
            else -> return true
        }
        return appendRecoveryEvent(source, marker)
    }

    private fun exportToDestination(context: Context, source: File, sessionToken: Long? = null): DiagnosticExportResult {
        val preferred = DiagnosticLogStorage.preferredTreeStatus(context)
        if (preferred != null && !preferred.available) {
            val reason = preferred.reason ?: "destino no accesible"
            val event = "EXPORT_DESTINATION_INVALID label=${preferred.label} reason=${reason.replace(' ', '_')} fallback=downloads"
            if (sessionToken != null) writeLine(sessionToken, event) else log(event)
        }
        return DiagnosticLogStorage.export(context, source, preferred)
    }

    private const val LOG_DIR = "CanBusLogs"
    private const val BACKUP_CACHE_DIR = "CanBusLogBackups"
    // Keep capped manual retry batches moving even when every destination attempt fails.
    private const val MANUAL_EXPORT_RETRY_PREFS = "canbus_export_recovery"
    private const val MANUAL_EXPORT_RETRY_CURSOR = "manual_export_retry_cursor"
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
    // DateTimeFormatter (no SimpleDateFormat): inmutable y thread-safe. FILE_DATE_FORMAT lo
    // tocan a la vez el hilo del executor (startSession/auto-backup) y el hilo que llama a
    // exportDiagnosticSnapshot; SimpleDateFormat compartido ahí podía corromper el nombre o
    // lanzar excepción (no es thread-safe).
    private val FILE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.US)
    private val LINE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.US)
}
