package com.ruben.launcherruby.hardware.obd

import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.withTimeout

internal enum class ObdConnectionKind { CLASSIC, BLE }

internal interface ObdTransport : Closeable {
    suspend fun connect()
    suspend fun write(bytes: ByteArray)
    suspend fun read(): ByteArray
}

internal class ObdIdentityException : IOException("No recognizable ELM identity")
internal class ObdUnsupportedGattException : IOException("No supported OBD UART service/properties")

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
    private val setupCommands = listOf("ATE0", "ATL0", "ATSP0")

    suspend fun run(
        port: ObdTransport,
        trace: ObdTrace,
        onLinked: () -> Unit,
        onIdentity: (String) -> Unit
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
            trace.event("ELM_IDENTIFIED $identity; ELM_INITIALIZED; ECU_NOT_TESTED")
            onIdentity(identity)
        } finally {
            port.close()
            trace.event("TRANSPORT_CLOSED")
        }
    }

    private suspend fun exchange(port: ObdTransport, trace: ObdTrace, command: String): String = withTimeout(5_000) {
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
