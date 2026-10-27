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
            val response = withTimeout(5_000) {
                val command = "ATI\r".toByteArray(Charsets.US_ASCII)
                trace.event("TX_ATTEMPT ATI")
                port.write(command)
                trace.record("TX", command)
                val reply = StringBuilder()
                while ('>' !in reply) {
                    val bytes = port.read()
                    if (bytes.isEmpty()) throw IOException("Transport EOF")
                    trace.record("RX", bytes)
                    if (reply.length + bytes.size > 4096) throw IOException("ELM response exceeds 4096 bytes")
                    reply.append(bytes.toString(Charsets.US_ASCII))
                }
                reply.toString().substringBefore('>')
            }
            val identity = response.split('\r', '\n').map(String::trim).firstOrNull {
                it.length <= 160 && Regex("(?i)^(ELM\\d*|STN\\d+|OBDLink|VGATE|VLINK|ICAR)\\b.*").matches(it)
            } ?: throw ObdIdentityException()
            trace.event("ELM_IDENTIFIED $identity; ECU_NOT_TESTED")
            onIdentity(identity)
            // A blocking read observes a remote disconnect without a polling timer.
            while (true) {
                val bytes = port.read()
                if (bytes.isEmpty()) throw IOException("Transport EOF")
                trace.record("RX", bytes)
            }
        } finally {
            port.close()
            trace.event("TRANSPORT_CLOSED")
        }
    }
}
