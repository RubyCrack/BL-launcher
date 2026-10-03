package com.ruben.launcherruby.hardware.canbus.diagnostics

/** Writer-thread accumulators; characters are UTF-16 code units, not persisted bytes. */
internal class DiagnosticWriterCost {
    var lines = 0L; private set
    var characters = 0L; private set
    private var writeNs = 0L
    private var flushNs = 0L
    private var flushes = 0L
    fun write(characters: Int, nanos: Long) {
        lines++; this.characters += characters; writeNs += nanos.coerceAtLeast(0)
    }
    fun flush(nanos: Long) { flushes++; flushNs += nanos.coerceAtLeast(0) }
    fun reportLine(): String = "LOGGER_COST scope=before_footer lines=$lines utf16Chars=$characters " +
        "writeMs=${writeNs / 1_000_000} flushMs=${flushNs / 1_000_000} flushes=$flushes " +
        "writeIncludesFlush=false includesExport=false"
}
