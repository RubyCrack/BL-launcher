package com.ruben.launcherruby.hardware.jancar.media

internal class JancarMediaConnectionGate {
    private val lock = Any()
    private var bindingClaimed = false
    private var polling = false

    fun claimBinding(): Boolean = synchronized(lock) {
        if (bindingClaimed) false else true.also { bindingClaimed = true }
    }

    fun onBindResult(accepted: Boolean) = synchronized(lock) {
        if (!accepted) bindingClaimed = false
    }

    fun onConnected(): Boolean = synchronized(lock) {
        bindingClaimed = true
        if (polling) false else true.also { polling = true }
    }

    fun onConnectionLost(): Boolean = synchronized(lock) {
        val wasPolling = polling
        polling = false
        wasPolling
    }

    fun onBindingReleased(): Boolean = synchronized(lock) {
        val wasPolling = polling
        polling = false
        bindingClaimed = false
        wasPolling
    }
}
