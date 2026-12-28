package com.ruben.launcherruby.hardware.obd

internal class ObdCanReply(
    source: String?,
    service: Int,
    rows: List<String>,
    command: String? = null
) {
    private val lines = rows.map { it.trim().removeSuffix(">").trim() }
        .filterNot {
            it.isEmpty() ||
                it.equals("SEARCHING...", ignoreCase = true) ||
                (command != null && it.equals(command, ignoreCase = true))
        }
    private val fatal = ObdHexDecoder.hasFatalAdapterStatus(lines)
    private val sourceLines = if (source == null) lines
        else lines.filter { matchesSource(it, source) }.map { stripSource(it, source) }
    private val bytes = if (fatal) null else assemble(sourceLines, service)
    val payload: List<Int>? = bytes?.takeIf { it.firstOrNull() == service + 0x40 }
    val nrc: Int? = bytes?.takeIf { it.size == 3 && it[0] == 0x7F && it[1] == service }?.get(2)
    val failure: ObdDtcStatus? = when {
        payload != null -> null
        fatal -> ObdDtcStatus.INVALID
        lines.isEmpty() || lines.all { it.equals("NO DATA", ignoreCase = true) } -> ObdDtcStatus.NO_DATA
        sourceLines.isEmpty() -> ObdDtcStatus.INVALID
        sourceLines.singleOrNull().equals("NO DATA", ignoreCase = true) -> ObdDtcStatus.NO_DATA
        nrc != null -> ObdDtcStatus.REJECTED
        else -> ObdDtcStatus.INVALID
    }

    private fun assemble(rows: List<String>, service: Int): List<Int>? {
        val frames = rows.map { line ->
            if ('>' in line) return null
            ObdHexDecoder.parseHexLine(line) ?: return null
        }.dropWhile { frame ->
            frame.size in 4..8 && frame[0] == 3 && frame[1] == 0x7F && frame[2] == service && frame[3] == 0x78
        }
        return ObdHexDecoder.assembleCanPayload(frames)
    }

    companion object {
        internal fun matchesSource(line: String, source: String): Boolean {
            if (!line.startsWith(source, ignoreCase = true) || line.length <= source.length) return false
            return if (line[source.length].isWhitespace()) true
            else line.none(Char::isWhitespace) && ObdHexDecoder.parseHexLine(line.drop(source.length)) != null
        }

        internal fun stripSource(line: String, source: String): String = line.drop(source.length)
    }
}
