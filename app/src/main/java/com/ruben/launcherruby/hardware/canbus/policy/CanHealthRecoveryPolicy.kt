package com.ruben.launcherruby.hardware.canbus.policy

internal class CanHealthRecoveryPolicy(
    private val gracePeriodMs: Long,
    private val retryIntervalMs: Long,
    private val maxAttempts: Int
) {
    data class Recovery(val attempt: Int)

    private var monitoringSinceMs = NOT_MONITORING
    private var lastAttemptAtMs = NOT_MONITORING
    private var attempts = 0

    @Synchronized
    fun observeConnection(connected: Boolean, nowMs: Long) {
        if (!connected) {
            reset()
        } else if (monitoringSinceMs == NOT_MONITORING) {
            monitoringSinceMs = nowMs
        }
    }

    @Synchronized
    fun observeUsefulData(nowMs: Long) {
        monitoringSinceMs = nowMs
        lastAttemptAtMs = NOT_MONITORING
        attempts = 0
    }

    @Synchronized
    fun nextRecovery(nowMs: Long): Recovery? {
        if (monitoringSinceMs == NOT_MONITORING || attempts >= maxAttempts) return null
        if (nowMs - monitoringSinceMs < gracePeriodMs) return null
        if (lastAttemptAtMs != NOT_MONITORING && nowMs - lastAttemptAtMs < retryIntervalMs) return null

        attempts++
        lastAttemptAtMs = nowMs
        return Recovery(attempts)
    }

    @Synchronized
    fun reset() {
        monitoringSinceMs = NOT_MONITORING
        lastAttemptAtMs = NOT_MONITORING
        attempts = 0
    }

    private companion object {
        const val NOT_MONITORING = -1L
    }
}
