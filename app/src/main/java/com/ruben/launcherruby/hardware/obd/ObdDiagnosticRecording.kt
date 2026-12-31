package com.ruben.launcherruby.hardware.obd

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSessionContext
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSource
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticSessionAdmission
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticSessionMarkers
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticSessionRecovery
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Explicit OBD capture uses the live poller and a separate, bounded file queue. */
internal object ObdDiagnosticRecording {
    private val lock = Any()
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "obd-recording").apply { isDaemon = true } }
    private val exportExecutor = Executors.newSingleThreadExecutor { Thread(it, "obd-export").apply { isDaemon = true } }
    private val admission = DiagnosticSessionAdmission(reservedEventSlots = 4, enqueue = executor::execute)
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val scope by lazy { CoroutineScope(SupervisorJob() + DispatcherProvider.mainImmediate) }

    @Volatile var sessionId: String? = null
        private set
    @Volatile private var gapStartedAt: Long? = null
    val linkInterrupted: Boolean get() = gapStartedAt != null
    val acceptingSessionId: String?
        get() = synchronized(lock) { sessionId.takeIf { admission.isAccepting } }
    private var demand: Job? = null

    // Only the writer executor touches the file resources.
    private var output: Output? = null
    private var writerOwnerToken: Long? = null

    private class Output(val file: File, val stream: FileOutputStream) {
        val writer: BufferedWriter = stream.bufferedWriter()
        var lastFlush = SystemClock.elapsedRealtime()

        fun checkpoint() {
            writer.flush()
            stream.fd.sync()
            lastFlush = SystemClock.elapsedRealtime()
        }

        fun close() {
            try {
                writer.close()
            } finally {
                DiagnosticLogStorage.unpin(file)
            }
        }
    }

    fun start(context: Context, session: DiagnosticSessionContext, ready: (Boolean) -> Unit, failed: () -> Unit): Boolean {
        val app = context.applicationContext
        val live = ObdDashboardTelemetry.live(app)
        val accepted = synchronized(lock) {
            if (sessionId != null) return@synchronized false
            val initialFap = live.fap.current()?.let {
                fapSnapshotLine(it, observedAtMillis = System.currentTimeMillis(), cached = true)
            }
            val startedToken = admission.start { token ->
                output?.let { runCatching { it.close() } }
                output = null
                writerOwnerToken = null
                val opened = runCatching {
                    val dir = File(app.filesDir, "CanBusLogs")
                    dir.mkdirs()
                    check(dir.isDirectory) { "No se pudo crear el directorio interno de registros OBD" }
                    DiagnosticLogStorage.pruneAndEnsureCanCapacity(dir, prefix = "obd_")
                    val file = DiagnosticLogStorage.allocatePinned(dir, "obd_${session.id}")
                    val stream = try {
                        FileOutputStream(file)
                    } catch (error: Exception) {
                        DiagnosticLogStorage.unpin(file)
                        throw error
                    }
                    val openedOutput = Output(file, stream)
                    output = openedOutput
                    writerOwnerToken = token
                    openedOutput.writer.appendLine("SESSION_START schema=1 utc=${Instant.now()}")
                    openedOutput.writer.appendLine(session.reportLine())
                    initialFap?.let { openedOutput.writer.appendLine(it) }
                    openedOutput.checkpoint()
                }.isSuccess
                val failedOwnSession = !opened && closeFailedWriter(token)
                main.post {
                    var failedCleared = false
                    val started = synchronized(lock) {
                        if (opened && sessionId == session.id && admission.isAccepting) {
                            demand = scope.launch {
                                val states = live.states
                                if (DiagnosticSource.CAN in session.sources) {
                                    launch(DispatcherProvider.io) {
                                        ObdFuelComparisonCapture(app, session.id).record {
                                            states.value.pids[ObdMode01Pid.SPEED.command]
                                        }
                                    }
                                }
                                launch {
                                    JancarMcuEventMonitor.state.map { it.zlinkPowerOn }.distinctUntilChanged().collect { on ->
                                        log(session.id, "OBD_ZLINK powerOn=$on sampleElapsedMs=${SystemClock.elapsedRealtime()}")
                                    }
                                }
                                var hasLiveData = false
                                var firstStage = true
                                states.map { it.stage to it.failure }
                                    .distinctUntilChanged()
                                    .collect { (stage, failure) ->
                                        val now = SystemClock.elapsedRealtime()
                                        val zlinkPowerOn = JancarMcuEventMonitor.state.value.zlinkPowerOn
                                        // shortcut: rare race between acceptingSessionId and main.post can duplicate or miss one READING_FAP line; unify via event ID on ObdLiveState if logs show duplicates.
                                        if (firstStage || stage != ObdLiveStage.READING_FAP) {
                                            log(session.id, "OBD_STATE stage=$stage sampleElapsedMs=$now")
                                        }
                                        firstStage = false
                                        if (stage == ObdLiveStage.LIVE) {
                                            hasLiveData = true
                                            gapStartedAt?.let { started ->
                                                updateGap(session.id, null,
                                                    "OBD_GAP state=end durationMs=${now - started} zlinkPowerOn=$zlinkPowerOn sampleElapsedMs=$now")
                                            }
                                        } else if (stage == ObdLiveStage.UNAVAILABLE && gapStartedAt == null &&
                                            (hasLiveData || failure != null)
                                        ) {
                                            updateGap(session.id, now,
                                                "OBD_GAP state=start reason=${failure ?: stage} zlinkPowerOn=$zlinkPowerOn sampleElapsedMs=$now")
                                        }
                                    }
                            }
                            true
                        } else {
                            if (failedOwnSession && sessionId == session.id) {
                                sessionId = null
                                onFailure = null
                                failedCleared = true
                            }
                            false
                        }
                    }
                    if (failedCleared) DiagnosticRecordingState.refresh()
                    ready(started)
                }
            } ?: return@synchronized false
            check(startedToken > 0L)
            sessionId = session.id
            onFailure = failed
            true
        }
        if (accepted) DiagnosticRecordingState.refresh()
        return accepted
    }

    private var onFailure: (() -> Unit)? = null

    private fun updateGap(id: String, startedAt: Long?, line: String) {
        synchronized(lock) {
            if (sessionId != id || !admission.isAccepting || gapStartedAt == startedAt) return
            gapStartedAt = startedAt
            log(id, line)
        }
        DiagnosticRecordingState.refresh()
    }

    // Serialize acceptance with the header snapshot and stop, without waiting for the writer.
    internal fun recordFapAttempt(automatic: Boolean, publish: () -> C4FapSnapshot?): Boolean = synchronized(lock) {
        val snapshot = publish() ?: return@synchronized false
        acceptingSessionId?.let { log(it, fapSnapshotLine(snapshot, automatic = automatic), useReservedCapacity = true) }
        true
    }

    internal fun fapSnapshotLine(
        snapshot: C4FapSnapshot,
        observedAtMillis: Long = snapshot.atMillis,
        cached: Boolean = false,
        automatic: Boolean = false
    ): String = buildString {
        append("OBD_FAP_SNAPSHOT result=${snapshot.result.diagnosticLabel} attemptUtc=${Instant.ofEpochMilli(snapshot.atMillis)}")
        append(" source=${if (cached) "cache" else "attempt"}")
        val readingSource = when {
            snapshot.lastReading == null -> "none"
            cached || snapshot.result !is C4FapResult.Success -> "cache"
            else -> "attempt"
        }
        append(" readingSource=$readingSource")
        snapshot.lastReading?.let { reading ->
            val readAt = reading.readAtMillis.takeIf { it > 0L }
            append(" readingUtc=${readAt?.let(Instant::ofEpochMilli) ?: "--"} format=${reading.format}")
            append(" readingAgeMs=${readAt?.let { (observedAtMillis - it).coerceAtLeast(0L) } ?: "--"}")
            append(" regenerationActive=${reading.regenerationActive} distanceSinceRegenerationKm=${reading.distanceSinceRegenerationKm}")
            append(" averageRegenerationIntervalKm=${reading.averageRegenerationIntervalKm} sootGramsPerLitre=${reading.sootGramsPerLitre}")
            append(" differentialPressureMbar=${reading.differentialPressureMbar} ashPercent=${reading.ashPercent}")
            append(" estimatedReplacementDistanceKm=${reading.estimatedReplacementDistanceKm}")
        } ?: append(" readingAgeMs=--")
        val additive = snapshot.lastReading?.additive
        append(" additiveRemainingMl=${additive?.remainingMl ?: "--"} additiveCapacityMl=${additive?.capacityMl ?: "--"}")
        append(" additiveMinimumReached=${additive?.minimumReached ?: "--"}")
        val eolys = snapshot.diagnostics?.eolys
        val eolysSource = when {
            eolys == null -> "none"
            cached || automatic -> "cache"
            else -> "attempt"
        }
        append(" eolysSource=$eolysSource eolysStatus=${eolys?.status ?: "--"} eolysPercent=${eolys?.percent ?: "--"}")
        val eolysReadAt = eolys?.readAtMillis
        append(" eolysUtc=${eolysReadAt?.let(Instant::ofEpochMilli) ?: "--"}")
        append(" eolysAgeMs=${eolysReadAt?.let { (observedAtMillis - it).coerceAtLeast(0L) } ?: "--"}")
    }

    fun log(id: String?, line: String, useReservedCapacity: Boolean = false) = synchronized(lock) {
        if (id == null || id != sessionId || !admission.isAccepting) return@synchronized
        val failed = onFailure
        val safeLine = line.replace('\r', ' ').replace('\n', ' ').take(4096)
        admission.log(safeLine, expectedToken = null, useReservedCapacity = useReservedCapacity) write@{ token, event, dropped ->
            val current = if (writerOwnerToken == token) output else return@write
            if (current == null) return@write
            try {
                if (dropped > 0) current.writer.appendLine("LOGGER_BACKPRESSURE dropped=$dropped")
                current.writer.appendLine(event)
                if (SystemClock.elapsedRealtime() - current.lastFlush >= 5_000) current.checkpoint()
            } catch (_: Exception) {
                if (closeFailedWriter(token)) {
                    main.post { handleMidSessionFailure(id, failed) }
                }
            }
        }
        Unit
    }

    fun checkpointOnSleep() {
        val (token, id, failed) = synchronized(lock) {
            val currentId = sessionId ?: return
            if (!admission.isAccepting) return
            Triple(admission.activeToken, currentId, onFailure)
        }
        admission.enqueueIfAccepting(token, DiagnosticSessionAdmission.PeriodicWork.BACKUP) {
            val current = if (writerOwnerToken == token) output else return@enqueueIfAccepting
            if (current == null) return@enqueueIfAccepting
            try {
                current.writer.appendLine("OBD_POWER state=suspended sampleElapsedMs=${SystemClock.elapsedRealtime()}")
                current.checkpoint()
            } catch (_: Exception) {
                if (closeFailedWriter(token)) {
                    main.post { handleMidSessionFailure(id, failed) }
                }
            }
        }
    }

    fun stop(context: Context, id: String, result: (Boolean) -> Unit) {
        var failImmediately = false
        synchronized(lock) {
            if (sessionId != id) {
                failImmediately = true
                return@synchronized
            }
            demand?.cancel()
            demand = null
            val interruptedAt = gapStartedAt
            gapStartedAt = null
            val stoppedAt = SystemClock.elapsedRealtime()
            val app = context.applicationContext
            val queued = admission.stop { token, dropped ->
                val current = if (writerOwnerToken == token) output else null
                output = null
                writerOwnerToken = null
                val closed = current != null && try {
                    if (dropped > 0) current.writer.appendLine("LOGGER_BACKPRESSURE dropped=$dropped")
                    if (interruptedAt != null) {
                        current.writer.appendLine("OBD_GAP state=stopped durationMs=${stoppedAt - interruptedAt} sampleElapsedMs=$stoppedAt")
                    }
                    current.writer.appendLine("${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=0")
                    current.writer.appendLine("SESSION_STOP_MANUAL utc=${Instant.now()}")
                    current.checkpoint()
                    current.writer.close()
                    true
                } catch (_: Exception) {
                    runCatching { current.writer.close() }
                    false
                }
                if (current == null) {
                    main.post { finish(id, false, result) }
                } else {
                    try {
                        exportExecutor.execute {
                            val saved = try {
                                if (closed) {
                                    val export = DiagnosticSessionRecovery.publishStoppedSession(app, current.file)
                                    export.success && export.verified
                                } else {
                                    false
                                }
                            } catch (_: Throwable) {
                                false
                            } finally {
                                DiagnosticLogStorage.unpin(current.file)
                            }
                            main.post { finish(id, saved, result) }
                        }
                    } catch (_: Throwable) {
                        DiagnosticLogStorage.unpin(current.file)
                        main.post { finish(id, false, result) }
                    }
                }
            }
            if (queued == null) {
                sessionId = null
                onFailure = null
                failImmediately = true
            }
        }
        if (failImmediately) {
            DiagnosticRecordingState.refresh()
            result(false)
        }
    }

    private fun finish(id: String, saved: Boolean, result: (Boolean) -> Unit) {
        synchronized(lock) {
            if (sessionId == id) {
                sessionId = null
                onFailure = null
            }
        }
        DiagnosticRecordingState.refresh()
        result(saved)
    }

    private fun handleMidSessionFailure(id: String, failed: (() -> Unit)?) {
        val invokeFailure = synchronized(lock) {
            if (sessionId != id) return
            demand?.cancel()
            demand = null
            gapStartedAt = null
            sessionId = null
            onFailure = null
            failed
        }
        DiagnosticRecordingState.refresh()
        invokeFailure?.invoke()
    }

    private fun closeFailedWriter(token: Long): Boolean {
        val transitioned = admission.fail(token)
        if (writerOwnerToken == token) {
            output?.let { runCatching { it.close() } }
            output = null
            writerOwnerToken = null
        }
        return transitioned
    }
}
