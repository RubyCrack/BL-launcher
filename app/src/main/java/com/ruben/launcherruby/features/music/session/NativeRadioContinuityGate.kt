package com.ruben.launcherruby.features.music.session

/**
 * Autoriza como máximo dos recuperaciones cuando la Activity OEM apaga la radio al cerrarse.
 * Una fuente distinta de RADIO/NONE expresa una elección real del usuario y cancela el intento.
 */
internal class NativeRadioContinuityGate(private val windowMs: Long) {

    data class Recovery(val packageName: String, val ageMs: Long, val attempt: Int = 1)

    private data class Pending(
        val packageName: String,
        val requestedAtMs: Long,
        var radioObserved: Boolean = false,
        var attempts: Int = 0,
        var activeRecovery: Recovery? = null,
        var retryAtMs: Long = 0L
    )

    private var pending: Pending? = null

    fun arm(packageName: String, isNativeRadio: Boolean, nowMs: Long): Boolean {
        if (!isNativeRadio || packageName.isBlank()) return false
        pending = Pending(packageName, nowMs)
        return true
    }

    fun evaluate(
        homeForeground: Boolean,
        radioActive: Boolean,
        noMediaActive: Boolean,
        nowMs: Long
    ): Recovery? {
        val request = pending ?: return null
        val ageMs = nowMs - request.requestedAtMs
        if (ageMs !in 0L..windowMs) {
            pending = null
            return null
        }

        if (radioActive) {
            request.radioObserved = true
            return null
        }

        if (!request.radioObserved) return null

        if (!noMediaActive) {
            pending = null
            return null
        }

        if (!homeForeground || request.activeRecovery != null || nowMs < request.retryAtMs) return null
        request.attempts++
        return Recovery(request.packageName, ageMs, request.attempts).also { request.activeRecovery = it }
    }

    fun recheckDelayMs(nowMs: Long): Long? = pending?.takeIf {
        it.attempts > 0 && it.activeRecovery == null
    }?.let { (it.retryAtMs - nowMs).coerceAtLeast(0L) }

    fun isCurrent(recovery: Recovery): Boolean = pending?.activeRecovery === recovery

    fun abandon(recovery: Recovery) {
        val request = pending ?: return
        if (request.activeRecovery !== recovery) return
        request.activeRecovery = null
        request.attempts--
    }

    fun completed(recovery: Recovery, reopened: Boolean, nowMs: Long): Long? {
        val request = pending ?: return null
        if (request.activeRecovery !== recovery) return null
        request.activeRecovery = null
        if (request.attempts >= 2) {
            pending = null
            return null
        }
        val delayMs = if (reopened) 1_500L else 500L
        request.retryAtMs = nowMs + delayMs
        return delayMs
    }

    fun clear() {
        pending = null
    }
}
