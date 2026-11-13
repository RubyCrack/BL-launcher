package com.ruben.launcherruby.core.diagnostics.recording

internal class ChangedOrHeartbeatGate(private val heartbeatMs: Long) {
    data class Decision(val shouldLog: Boolean, val suppressed: Int = 0)

    private var lastSignature: String? = null
    private var lastLoggedAtMs: Long? = null
    private var suppressed = 0

    @Synchronized
    fun evaluate(signature: String, nowMs: Long, verbose: Boolean = false): Decision {
        val lastAt = lastLoggedAtMs
        val shouldLog = verbose || lastSignature != signature ||
            lastAt == null || nowMs - lastAt >= heartbeatMs
        if (!shouldLog) {
            suppressed++
            return SUPPRESSED
        }

        val decision = Decision(shouldLog = true, suppressed = suppressed)
        lastSignature = signature
        lastLoggedAtMs = nowMs
        suppressed = 0
        return decision
    }

    @Synchronized
    fun reset() {
        lastSignature = null
        lastLoggedAtMs = null
        suppressed = 0
    }

    private companion object {
        val SUPPRESSED = Decision(shouldLog = false)
    }
}
