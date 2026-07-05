package com.ruben.launcherruby.features.music.session

/**
 * Autoriza una única recuperación cuando la Activity OEM apaga la radio al cerrarse.
 * Una fuente distinta de RADIO/NONE expresa una elección real del usuario y cancela el intento.
 */
internal class NativeRadioContinuityGate(private val windowMs: Long) {

    data class Recovery(val packageName: String, val ageMs: Long)

    private data class Pending(
        val packageName: String,
        val requestedAtMs: Long,
        var radioObserved: Boolean = false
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

        if (!homeForeground) return null
        pending = null
        return Recovery(request.packageName, ageMs)
    }

    fun clear() {
        pending = null
    }
}
