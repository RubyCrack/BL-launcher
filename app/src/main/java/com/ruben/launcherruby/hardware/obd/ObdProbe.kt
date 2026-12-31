package com.ruben.launcherruby.hardware.obd

import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

internal enum class ObdConnectionKind { CLASSIC, BLE }

internal interface ObdTransport : Closeable {
    suspend fun connect()
    suspend fun write(bytes: ByteArray)
    suspend fun read(): ByteArray
    suspend fun awaitClosed() = Unit
}

internal class ObdWriteTimeoutException(command: String, cause: Throwable) : IOException("Timed out sending $command", cause)
internal class ObdIdentityException : IOException("No recognizable ELM identity")
internal class ObdUnsupportedGattException : IOException("No supported OBD UART service/properties")

internal data class ObdLiveMetrics(
    val voltage: Float? = null,
    val rpm: Int? = null,
    val speedKmh: Int? = null,
    val coolantTempC: Int? = null,
    val engineLoadPercent: Float? = null
)

internal data class ObdProbeResult(
    val identity: String,
    val ecuConnected: Boolean,
    val metrics: ObdLiveMetrics = ObdLiveMetrics(),
    val failureReason: EcuFailureReason? = null,
    val c4FapResult: C4FapResult? = null
)

internal data class ObdManualDiagnostics(
    val diagnosticValues: Map<String, String>,
    val dtcs: List<ObdDtcReport>,
    val eolys: C4EolysReport?,
    val atMillis: Long = System.currentTimeMillis()
)

/** A bounded, explicit diagnostic session; no vehicle identifiers are requested. */
internal class ObdTrace(private val maxLines: Int = 120, private val onEvent: (String) -> Unit = {}) {
    private val fapValues = linkedMapOf<String, String>()
    private val dtcs = mutableListOf<ObdDtcReport>()
    private var eolys: C4EolysReport? = null
    private val lines = ArrayDeque<String>()
    private var omitted = 0
    private val started = System.nanoTime()

    init {
        require(maxLines > 0) { "maxLines must be positive" }
    }

    @Synchronized fun putFapValue(command: String, value: String) {
        fapValues[command] = value
    }

    @Synchronized fun addDtcs(reports: List<ObdDtcReport>) { dtcs.addAll(reports) }

    @Synchronized fun setEolys(report: C4EolysReport) { eolys = report }

    @Synchronized fun diagnosticsSnapshot() = ObdManualDiagnostics(fapValues.toMap(), dtcs.toList(), eolys)

    @Synchronized fun event(message: String) {
        if (lines.size == maxLines) { lines.removeFirst(); omitted++ }
        val elapsed = (System.nanoTime() - started) / 1_000_000
        val safe = message.replace(DEVICE_ADDRESS, "[device]").replace('\n', ' ').replace('\r', ' ').take(420)
        val line = "$elapsed ms $safe"
        lines += line
        onEvent(line)
    }

    fun record(direction: String, bytes: ByteArray, length: Int = bytes.size) {
        for (offset in 0 until length step 100) {
            event(buildString {
                append(direction)
                for (index in offset until minOf(offset + 100, length)) {
                    val byte = bytes[index].toInt() and 255
                    append(' ').append(HEX[byte shr 4]).append(HEX[byte and 15])
                }
            })
        }
    }

    @Synchronized fun snapshot(): String =
        "BL OBD adapter probe; omitted=$omitted\n" + lines.joinToString("\n") + "\n"

    private companion object {
        const val HEX = "0123456789ABCDEF"
        val DEVICE_ADDRESS = Regex("(?i)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}")
    }
}

internal object ObdProbe {
    private val sessionLock = Mutex()
    private val identityPattern = Regex("(?i)^(ELM\\d*|STN\\d+|OBDLink|VGATE|VLINK|ICAR)\\b.*")
    // ATH0 turns CAN headers off so standard PIDs are not corrupted by CAN address headers
    private val setupCommands = listOf("ATE0", "ATL0", "ATH0", "ATSP0")

    suspend fun run(
        port: ObdTransport,
        trace: ObdTrace,
        onLinked: () -> Unit = {},
        onIdentity: (String) -> Unit = {},
        queryEcu: Boolean = false,
        queryC4Fap: Boolean = false,
        onResult: (ObdProbeResult) -> Unit = {}
    ) {
        val result = withSession(port, trace, { onLinked() }, lockTimeoutMs = 3_000L) { identity ->
            onIdentity(identity)
            if (queryC4Fap) {
                val readiness = exchange(port, trace, "0100", 8_000L)
                val ecuConnected = ObdHexDecoder.supportedPidMask(readiness) != null
                ObdProbeResult(
                    identity,
                    ecuConnected,
                    failureReason = if (ecuConnected) null else ObdHexDecoder.detectEcuFailureReason(readiness),
                    c4FapResult = if (ecuConnected) readC4Fap(port, trace) else null
                )
            } else if (queryEcu) {
                trace.event("ELM_IDENTIFIED $identity; ELM_INITIALIZED; ECU_PROBE_START")
                readEcu(port, trace, identity)
            } else {
                trace.event("ELM_IDENTIFIED $identity; ELM_INITIALIZED; ECU_NOT_TESTED")
                ObdProbeResult(identity, ecuConnected = false)
            }
        }
        currentCoroutineContext().ensureActive()
        onResult(result)
    }

    internal suspend fun awaitSessionIdle(timeoutMs: Long = 1_500L) {
        withTimeoutOrNull(timeoutMs) { sessionLock.withLock {} }
    }

    internal suspend fun <T> withSession(
        port: ObdTransport,
        trace: ObdTrace? = null,
        onLinked: suspend () -> Unit = {},
        lockTimeoutMs: Long? = null,
        block: suspend (String) -> T
    ): T {
        var locked = false
        try {
            if (lockTimeoutMs != null) {
                withTimeout(lockTimeoutMs) {
                    sessionLock.lock()
                    locked = true
                }
            } else {
                sessionLock.lock()
                locked = true
            }
            try {
                withTimeout(15_000) { port.connect() }
                trace?.event("TRANSPORT_OPEN")
                onLinked()
                val identity = exchange(port, trace, "ATZ").lineSequence().map(String::trim).firstOrNull {
                    it.length <= 160 && identityPattern.matches(it)
                } ?: throw ObdIdentityException()
                sendSetup(port, trace, setupCommands)
                return block(identity)
            } finally {
                port.close()
                withContext(NonCancellable) { withTimeoutOrNull(2_000L) { port.awaitClosed() } }
                trace?.event("TRANSPORT_CLOSED")
            }
        } finally {
            if (locked) sessionLock.unlock()
        }
    }

    private suspend fun readEcu(port: ObdTransport, trace: ObdTrace, identity: String): ObdProbeResult {
        var metrics = ObdLiveMetrics()
        var ecuConnected = false
        var failureReason: EcuFailureReason? = null

        suspend fun readPid(mask: Int, pid: ObdMode01Pid): Number? {
            if (!ObdHexDecoder.isPidSupported(mask, pid.id)) return null
            val raw = exchange(port, trace, pid.command, 3_000)
            return pid.decode(raw).also {
                if (it == null && (failureReason == null || failureReason == EcuFailureReason.UNKNOWN)) {
                    failureReason = ObdHexDecoder.detectEcuFailureReason(raw)
                }
            }
        }

        try {
            val raw = exchange(port, trace, "0100", 8_000)
            val mask = ObdHexDecoder.supportedPidMask(raw)
            ecuConnected = mask != null
            if (ecuConnected) {
                trace.event("ECU_ONLINE Mode01 supported PIDs detected")
            } else {
                failureReason = ObdHexDecoder.detectEcuFailureReason(raw)
            }

            if (mask != null) {
                metrics = metrics.copy(rpm = readPid(mask, ObdMode01Pid.RPM)?.toInt())
                metrics = metrics.copy(coolantTempC = readPid(mask, ObdMode01Pid.COOLANT)?.toInt())
                metrics = metrics.copy(speedKmh = readPid(mask, ObdMode01Pid.SPEED)?.toInt())
                metrics = metrics.copy(engineLoadPercent = readPid(mask, ObdMode01Pid.LOAD)?.toFloat())
            }

            val voltage = ObdHexDecoder.parseVoltage(exchange(port, trace, "ATRV", 3_000))
            metrics = metrics.copy(voltage = voltage)
            if (voltage != null) trace.event("VOLTAGE_READ ${voltage}V")
        } catch (_: ObdWriteTimeoutException) {
            if (ecuConnected || failureReason == null) failureReason = EcuFailureReason.SEND_TIMEOUT
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (ecuConnected || failureReason == null) failureReason = EcuFailureReason.TIMEOUT
            if (ecuConnected) trace.event("TELEMETRY_TIMEOUT session_terminated")
        }

        if (ecuConnected) {
            trace.event("ECU_METRICS $metrics failureReason=$failureReason")
        } else {
            val stage = when {
                failureReason == EcuFailureReason.SEND_TIMEOUT -> "ADAPTER_OFFLINE"
                failureReason == EcuFailureReason.RESPONSE_PENDING -> "ECU_RESPONSE_PENDING"
                failureReason == EcuFailureReason.NEGATIVE_RESPONSE -> "ECU_REQUEST_REJECTED"
                else -> "ECU_OFFLINE"
            }
            trace.event("$stage reason=${failureReason?.name?.lowercase()}")
        }
        return ObdProbeResult(identity, ecuConnected, metrics, failureReason)
    }

    internal suspend fun readC4FapOnTransport(
        port: ObdTransport,
        trace: ObdTrace?,
        manual: Boolean = false,
        restoreAfter: Boolean = true,
        wallClockMs: () -> Long = System::currentTimeMillis,
        onReading: (C4FapResult) -> Unit = {}
    ): C4FapResult {
        require(!manual || trace != null) { "Manual FAP read requires a trace" }
        return withTimeout(if (manual) 45_000L else 6_000L) {
            var changedAdapterSettings = false
            var decoded: C4FapResult? = null
            fun capture(value: C4FapResult) {
                val captured = if (value is C4FapResult.Success) {
                    value.copy(reading = value.reading.copy(readAtMillis = wallClockMs()))
                } else value
                decoded = captured
                onReading(captured)
            }
            suspend fun runProbe(): C4FapResult =
                C4FapProbe.read(probeUds = manual, trace = trace, onDecoded = ::capture) { command ->
                    if (command != "ATDPN") changedAdapterSettings = true
                    when {
                        command.startsWith("22") -> exchange(port, trace, command, 750L) { partial ->
                            trace?.event("FAP_INCOMPLETE command=$command reply=${partial.trim()}")
                        }
                        manual && command == "17FF00" -> exchange(port, trace, command, 2_000L) { partial ->
                            trace?.event("DTC_INCOMPLETE command=17FF00 reply=${partial.trim()}")
                        }
                        else -> {
                            val reply = exchange(port, trace, command, 2_000L)
                            if (manual && command.startsWith("21")) {
                                trace?.event("FAP_RAW command=$command reply=${reply.trim()}")
                            }
                            reply
                        }
                    }
                }
            val result = if (manual) withTimeout(12_000L) { runProbe() } else runProbe()
            if (decoded == null) capture(result)
            // The session owner closes an unsynchronized stream before retrying.
            if (changedAdapterSettings) {
                if (manual || restoreAfter) restoreEobd(port, trace)
                if (manual) {
                    val manualTrace = requireNotNull(trace)
                    val probeEolys = manualTrace.diagnosticsSnapshot().dtcs.any {
                        it.mode == ObdDtc.MODE_PSA && it.source == ObdDtc.SOURCE_ENGINE
                    }
                    readManualDiagnostics(port, manualTrace, probeEolys, restoreAfter, wallClockMs)
                }
            }
            requireNotNull(decoded)
        }
    }

    private suspend fun restoreEobd(port: ObdTransport, trace: ObdTrace?) {
        sendSetup(port, trace, listOf("ATD") + setupCommands, " after diagnostic read", timeoutMs = 2_000L)
        if (ObdHexDecoder.supportedPidMask(exchange(port, trace, "0100")) == null) {
            throw IOException("ECU unavailable after restoring adapter settings")
        }
    }

    private suspend fun readManualDiagnostics(
        port: ObdTransport,
        trace: ObdTrace,
        probeEolys: Boolean,
        restoreAfter: Boolean,
        wallClockMs: () -> Long
    ) {
        // ATSP0 can rediscover a different protocol. Only decode 11-bit CAN replies with headers.
        if (!ObdHexDecoder.isCan11BitProtocol(exchange(port, trace, "ATDPN", 1_000L))) return
        val headers = ObdHexDecoder.isOkReply(exchange(port, trace, "ATH1", 1_000L))
        if (headers) {
            for (mode in ObdDtc.modes) {
                val reply = exchange(port, trace, mode, 1_500L) { partial ->
                    trace.event("DTC_INCOMPLETE mode=$mode reply=${partial.trim()}")
                }
                trace.addDtcs(ObdDtc.decode(mode, reply))
            }
        }
        // A missing prompt aborts the stream before any further writes.
        if (!headers) return
        if (!probeEolys) {
            sendSetup(port, trace, listOf("ATH0"), " after DTC read", timeoutMs = 2_000L)
            return
        }
        trace.setEolys(C4EolysReport(status = ObdDtcStatus.NO_DATA))
        val report = C4EolysProbe.read(onReading = trace::setEolys, wallClockMs = wallClockMs) { command ->
            exchange(port, trace, command, 1_500L) { partial ->
                trace.event("EOLYS_INCOMPLETE command=$command reply=${partial.trim()}")
            }
        }
        trace.setEolys(report)
        if (restoreAfter) restoreEobd(port, trace)
    }

    private suspend fun readC4Fap(port: ObdTransport, trace: ObdTrace): C4FapResult {
        var decoded: C4FapResult? = null
        val outcome = try {
            readC4FapOnTransport(port, trace, manual = true, restoreAfter = false) { decoded = it }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            C4FapResult.TimedOut
        } catch (_: ObdWriteTimeoutException) {
            C4FapResult.TimedOut
        } catch (failure: IOException) {
            trace.event("C4_FAP_IO_ERROR ${failure.diagnosticObdType()}")
            C4FapResult.Unavailable
        }
        if (outcome == C4FapResult.TimedOut) trace.event("C4_FAP_TIMEOUT")
        val reading = (decoded as? C4FapResult.Success) ?: (decoded as? C4FapResult.Unvalidated) ?: outcome
        trace.event(if (reading is C4FapResult.Success) "C4_FAP_READ" else "C4_FAP_UNAVAILABLE")
        return reading
    }

    private suspend fun sendSetup(
        port: ObdTransport, trace: ObdTrace?, commands: List<String>, errorSuffix: String = "",
        timeoutMs: Long = 5_000L
    ) {
        for (command in commands) {
            if (!ObdHexDecoder.isOkReply(exchange(port, trace, command, timeoutMs))) {
                throw IOException("ELM rejected $command$errorSuffix")
            }
        }
    }

    internal suspend fun exchange(
        port: ObdTransport, trace: ObdTrace?, command: String, timeoutMs: Long = 5_000,
        onPartialReply: ((String) -> Unit)? = null
    ): String {
        var sent = false
        var completed = false
        val reply = StringBuilder()
        try {
            return withTimeout(timeoutMs) {
                val payload = "$command\r".toByteArray(Charsets.US_ASCII)
                trace?.event("TX_ATTEMPT $command")
                port.write(payload)
                sent = true
                trace?.record("TX", payload)
                do {
                    val bytes = port.read()
                    if (bytes.isEmpty()) throw IOException("Transport EOF")
                    val prompt = bytes.indexOf('>'.code.toByte())
                    val length = if (prompt < 0) bytes.size else prompt
                    if (length > 4096 - reply.length) {
                        trace?.event("RX_LIMIT command=$command limit=4096")
                        throw IOException("ELM response exceeds 4096 bytes")
                    }
                    trace?.record("RX", bytes, if (prompt < 0) length else length + 1)
                    reply.append(String(bytes, 0, length, Charsets.US_ASCII))
                } while (prompt < 0)
                completed = true
                reply.toString()
            }
        } catch (timeout: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (sent) throw timeout
            trace?.event("TX_TIMEOUT command=$command")
            throw ObdWriteTimeoutException(command, timeout)
        } finally {
            if (!completed) onPartialReply?.invoke(reply.toString())
        }
    }
}

internal fun IOException.diagnosticObdType(): String = when (this) {
    is ObdWriteTimeoutException -> "ObdWriteTimeoutException"
    is ObdIdentityException -> "ObdIdentityException"
    is ObdUnsupportedGattException -> "ObdUnsupportedGattException"
    else -> javaClass.simpleName
}
