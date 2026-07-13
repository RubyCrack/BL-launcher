package com.ruben.launcherruby.hardware.canbus.connection

internal class JancarCanBusConnectionGate {
    private val lock = Any()
    private var receiverRegistrationClaimed = false
    private var bindingClaimed = false

    fun claimReceiverRegistration(): Boolean = synchronized(lock) {
        if (receiverRegistrationClaimed) false else true.also {
            receiverRegistrationClaimed = true
        }
    }

    fun onReceiverRegistrationResult(registered: Boolean) = synchronized(lock) {
        if (!registered) receiverRegistrationClaimed = false
    }

    fun claimBinding(): Boolean = synchronized(lock) {
        if (bindingClaimed) false else true.also { bindingClaimed = true }
    }

    fun onBindResult(accepted: Boolean) = synchronized(lock) {
        if (!accepted) bindingClaimed = false
    }

    fun clearBinding(): Boolean = synchronized(lock) {
        val wasClaimed = bindingClaimed
        bindingClaimed = false
        wasClaimed
    }
}
