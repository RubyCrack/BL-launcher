package com.ruben.launcherruby.hardware.jancar.connection

import android.os.IBinder

internal data class BinderSessionIdentity(val binder: IBinder, val generation: Long)

/** Owns one Binder identity, its generation, and the matching death recipient. */
internal class BinderSession(private val lock: Any = Any()) {
    private var generationValue = 0L
    private var binderValue: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null

    val binder: IBinder?
        get() = synchronized(lock) { binderValue }

    val generation: Long
        get() = synchronized(lock) { generationValue }

    fun current(): BinderSessionIdentity? = synchronized(lock) {
        binderValue?.let { BinderSessionIdentity(it, generationValue) }
    }

    fun isCurrent(identity: BinderSessionIdentity): Boolean = synchronized(lock) {
        isCurrentLocked(identity)
    }

    fun isCurrent(binder: IBinder, generation: Long): Boolean = synchronized(lock) {
        binderValue === binder && generationValue == generation
    }

    /** Invalidates callbacks from the previous connection and unlinks its recipient. */
    fun invalidate(): Long = synchronized(lock) {
        detachLocked(incrementGeneration = true)
        generationValue
    }

    /** Attaches to the generation already opened by the caller with [invalidate]. */
    fun attach(
        binder: IBinder,
        onDeath: (BinderSessionIdentity) -> Unit
    ): BinderSessionIdentity? {
        val (identity, recipient) = synchronized(lock) {
            if (binderValue != null) return null
            val identity = BinderSessionIdentity(binder, generationValue)
            val recipient = IBinder.DeathRecipient {
                synchronized(lock) {
                    if (!isCurrentLocked(identity)) return@synchronized
                    detachLocked(incrementGeneration = true)
                    onDeath(identity)
                }
            }
            binderValue = binder
            deathRecipient = recipient
            identity to recipient
        }

        if (runCatching { binder.linkToDeath(recipient, 0) }.isFailure) {
            synchronized(lock) {
                if (isCurrentLocked(identity)) detachLocked(incrementGeneration = false)
            }
            return null
        }

        if (isCurrent(identity)) return identity
        runCatching { binder.unlinkToDeath(recipient, 0) }
        return null
    }

    private fun isCurrentLocked(identity: BinderSessionIdentity): Boolean =
        binderValue === identity.binder && generationValue == identity.generation

    private fun detachLocked(incrementGeneration: Boolean) {
        val oldBinder = binderValue
        val oldRecipient = deathRecipient
        binderValue = null
        deathRecipient = null
        if (incrementGeneration) generationValue++
        if (oldBinder != null && oldRecipient != null) {
            runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
        }
    }
}
