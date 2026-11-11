package com.ruben.launcherruby.hardware.obd

import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

internal enum class ObdConnectionKind { CLASSIC, BLE }

internal interface ObdTransport : Closeable {
    suspend fun connect()
    suspend fun write(bytes: ByteArray)
    suspend fun read(): ByteArray
}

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
    val failureReason: EcuFailureReason? = null
)

/** A bounded, explicit diagnostic session; no vehicle identifiers are requested. */
internal class ObdTrace(private val onEvent: (String) -> Unit = {}) {
    private val lines = ArrayDeque<String>()
    private var omitted = 0
    private val started = System.nanoTime()

    @Synchronized fun event(message: String) {
        if (lines.size == 120) { lines.removeFirst(); omitted++ }
        val elapsed = (System.nanoTime() - started) / 1_000_000
        val safe = message.replace(DEVICE_ADDRESS, "[device]").replace('\n', ' ').replace('\r', ' ').take(420)
        val line = "$elapsed ms $safe"
        lines += line
        onEvent(line)
    }

    fun record(direction: String, bytes: ByteArray) {
        // Each fragment is retained in full; split only its textual representation.
        bytes.toList().chunked(100).forEach { part ->
            event("$direction ${part.joinToString(" ") { "%02X".format(it.toInt() and 255) }}")
        }
    }

    @Synchronized fun snapshot(): String =
        "BL OBD adapter probe; omitted=$omitted\n" + lines.joinToString("\n") + "\n"

    private companion object {
        val DEVICE_ADDRESS = Regex("(?i)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}")
    }
}

internal object ObdProbe {
    private val identityPattern = Regex("(?i)^(ELM\\d*|STN\\d+|OBDLink|VGATE|VLINK|ICAR)\\b.*")
    // ATH0 turns CAN headers off so standard PIDs are not corrupted by CAN address headers
    private val setupCommands = listOf("ATE0", "ATL0", "ATH0", "ATSP0")

    suspend fun run(
        port: ObdTransport,
        trace: ObdTrace,
        onLinked: () -> Unit = {},
        onIdentity: (String) -> Unit = {},
        queryEcu: Boolean = false,
        onResult: (ObdProbeResult) -> Unit = {}
    ) {
        try {
            withTimeout(15_000) { port.connect() }
            trace.event("TRANSPORT_OPEN")
            onLinked()
            val identity = exchange(port, trace, "ATZ").lineSequence().map(String::trim).firstOrNull {
                it.length <= 160 && identityPattern.matches(it)
            } ?: throw ObdIdentityException()
            for (command in setupCommands) {
                if (exchange(port, trace, command).lineSequence().none { it.trim().equals("OK", ignoreCase = true) }) {
                    throw IOException("ELM rejected $command")
                }
            }
            onIdentity(identity)

            if (!queryEcu) {
                trace.event("ELM_IDENTIFIED $identity; ELM_INITIALIZED; ECU_NOT_TESTED")
                onResult(ObdProbeResult(identity, ecuConnected = false))
                return
            }

            // Probe vehicle ECU
            trace.event("ELM_IDENTIFIED $identity; ELM_INITIALIZED; ECU_PROBE_START")
            val voltageRaw = try {
                exchange(port, trace, "ATRV", 3_000)
            } catch (_: TimeoutCancellationException) {
                trace.event("ADAPTER_OFFLINE reason=adapter_timeout")
                onResult(
                    ObdProbeResult(
                        identity = identity,
                        ecuConnected = false,
                        metrics = ObdLiveMetrics(),
                        failureReason = EcuFailureReason.ADAPTER_TIMEOUT
                    )
                )
                return
            }
            val voltage = ObdHexDecoder.parseVoltage(voltageRaw)
            if (voltage != null) {
                trace.event("VOLTAGE_READ ${voltage}V")
            }

            // Query Mode 01 Supported PIDs 01-20 (8s allowed for initial bus protocol search)
            val pids00Raw = try {
                exchange(port, trace, "0100", 8_000)
            } catch (e: TimeoutCancellationException) {
                trace.event("ECU_OFFLINE reason=timeout")
                onResult(
                    ObdProbeResult(
                        identity = identity,
                        ecuConnected = false,
                        metrics = ObdLiveMetrics(voltage = voltage),
                        failureReason = EcuFailureReason.TIMEOUT
                    )
                )
                return
            }

            val pids00Bytes = ObdHexDecoder.extractHexBytes(pids00Raw, "00", 4)
            if (pids00Bytes == null) {
                val failureReason = ObdHexDecoder.detectEcuFailureReason(pids00Raw)
                trace.event("ECU_OFFLINE reason=${failureReason.name}")
                onResult(
                    ObdProbeResult(
                        identity = identity,
                        ecuConnected = false,
                        metrics = ObdLiveMetrics(voltage = voltage),
                        failureReason = failureReason
                    )
                )
                return
            }

            trace.event("ECU_ONLINE Mode01 supported PIDs detected")

            // Query supported live telemetry signals; fatal IOExceptions are rethrown so dropped links fail immediately.
            // If any PID times out, session terminates immediately to avoid desynchronization or operating on a closed socket.
            var rpm: Int? = null
            var coolant: Int? = null
            var speed: Int? = null
            var load: Float? = null
            var pidFailureReason: EcuFailureReason? = null

            fun recordPidFailure(raw: String) {
                if (pidFailureReason == null || pidFailureReason == EcuFailureReason.UNKNOWN) {
                    pidFailureReason = ObdHexDecoder.detectEcuFailureReason(raw)
                }
            }

            try {
                if (ObdHexDecoder.isPidSupported(pids00Raw, "0C")) {
                    val raw = exchange(port, trace, "010C", 3_000)
                    rpm = ObdHexDecoder.decodeRpm(raw)
                    if (rpm == null) recordPidFailure(raw)
                }
                if (ObdHexDecoder.isPidSupported(pids00Raw, "05")) {
                    val raw = exchange(port, trace, "0105", 3_000)
                    coolant = ObdHexDecoder.decodeCoolant(raw)
                    if (coolant == null) recordPidFailure(raw)
                }
                if (ObdHexDecoder.isPidSupported(pids00Raw, "0D")) {
                    val raw = exchange(port, trace, "010D", 3_000)
                    speed = ObdHexDecoder.decodeSpeed(raw)
                    if (speed == null) recordPidFailure(raw)
                }
                if (ObdHexDecoder.isPidSupported(pids00Raw, "04")) {
                    val raw = exchange(port, trace, "0104", 3_000)
                    load = ObdHexDecoder.decodeEngineLoad(raw)
                    if (load == null) recordPidFailure(raw)
                }
            } catch (_: TimeoutCancellationException) {
                trace.event("TELEMETRY_TIMEOUT session_terminated")
                onResult(
                    ObdProbeResult(
                        identity = identity,
                        ecuConnected = true,
                        metrics = ObdLiveMetrics(
                            voltage = voltage,
                            rpm = rpm,
                            speedKmh = speed,
                            coolantTempC = coolant,
                            engineLoadPercent = load
                        ),
                        failureReason = EcuFailureReason.TIMEOUT
                    )
                )
                return
            }

            val metrics = ObdLiveMetrics(
                voltage = voltage,
                rpm = rpm,
                speedKmh = speed,
                coolantTempC = coolant,
                engineLoadPercent = load
            )

            trace.event("ECU_METRICS voltage=$voltage rpm=$rpm coolant=$coolant speed=$speed load=$load failureReason=$pidFailureReason")
            onResult(
                ObdProbeResult(
                    identity = identity,
                    ecuConnected = true,
                    metrics = metrics,
                    failureReason = pidFailureReason
                )
            )
        } finally {
            port.close()
            trace.event("TRANSPORT_CLOSED")
        }
    }

    private suspend fun exchange(port: ObdTransport, trace: ObdTrace, command: String, timeoutMs: Long = 5_000): String = withTimeout(timeoutMs) {
        val payload = "$command\r".toByteArray(Charsets.US_ASCII)
        trace.event("TX_ATTEMPT $command")
        port.write(payload)
        trace.record("TX", payload)
        val reply = StringBuilder()
        do {
            val bytes = port.read()
            if (bytes.isEmpty()) throw IOException("Transport EOF")
            trace.record("RX", bytes)
            val prompt = bytes.indexOf('>'.code.toByte())
            val length = if (prompt < 0) bytes.size else prompt
            if (reply.length + length > 4096) throw IOException("ELM response exceeds 4096 bytes")
            reply.append(String(bytes, 0, length, Charsets.US_ASCII))
        } while (prompt < 0)
        reply.toString()
    }
}
