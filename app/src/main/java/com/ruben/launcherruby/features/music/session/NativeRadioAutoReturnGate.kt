package com.ruben.launcherruby.features.music.session

internal class NativeRadioAutoReturnGate(private val windowMs: Long) {

    data class Ready(val packageName: String, val ageMs: Long)

    private data class Pending(
        val packageName: String,
        val requestedAtMs: Long
    )

    private var pending: Pending? = null

    fun arm(packageName: String, isNativeRadio: Boolean, nowMs: Long): Boolean {
        if (!isNativeRadio || packageName.isBlank()) return false
        pending = Pending(packageName, nowMs)
        return true
    }

    fun consumeIfReady(
        radioSourceActive: Boolean,
        frequencyKnown: Boolean,
        nowMs: Long
    ): Ready? {
        val request = pending ?: return null
        val ageMs = nowMs - request.requestedAtMs
        if (ageMs !in 0L..windowMs) {
            pending = null
            return null
        }
        if (!radioSourceActive || !frequencyKnown) return null

        pending = null
        return Ready(request.packageName, ageMs)
    }

    fun clear() {
        pending = null
    }
}
