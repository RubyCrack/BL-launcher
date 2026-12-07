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

    /** Invalidates callbacks from the previous connection and unlinks its recipient outside the lock. */
    fun invalidate(): Long {
        val (nextGeneration, detached) = synchronized(lock) {
            ++generationValue to clearAttachedLocked()
        }
        unlink(detached)
        return nextGeneration
    }

    /** Attaches to the current generation without holding [lock] during Binder death registration. */
    fun attach(
        binder: IBinder,
        onDeath: (BinderSessionIdentity) -> Unit
    ): BinderSessionIdentity? {
        val (identity, recipient) = synchronized(lock) {
            if (binderValue != null) return null
            val identity = BinderSessionIdentity(binder, generationValue)
            val recipient = IBinder.DeathRecipient {
                val detached = synchronized(lock) {
                    if (!isCurrentLocked(identity)) return@DeathRecipient
                    generationValue++
                    clearAttachedLocked()
                }
                unlink(detached)
                onDeath(identity)
            }
            binderValue = binder
            deathRecipient = recipient
            identity to recipient
        }

        if (runCatching { binder.linkToDeath(recipient, 0) }.isFailure) {
            val detached = synchronized(lock) {
                if (isCurrentLocked(identity)) clearAttachedLocked() else null
            }
            unlink(detached)
            return null
        }

        if (isCurrent(identity)) return identity
        runCatching { binder.unlinkToDeath(recipient, 0) }
        return null
    }

    private fun isCurrentLocked(identity: BinderSessionIdentity): Boolean =
        binderValue === identity.binder && generationValue == identity.generation

    private fun clearAttachedLocked(): Pair<IBinder, IBinder.DeathRecipient>? {
        val oldBinder = binderValue
        val oldRecipient = deathRecipient
        binderValue = null
        deathRecipient = null
        return if (oldBinder != null && oldRecipient != null) oldBinder to oldRecipient else null
    }

    internal fun detachLocked(incrementGeneration: Boolean = true): Pair<IBinder, IBinder.DeathRecipient>? {
        if (incrementGeneration) generationValue++
        return clearAttachedLocked()
    }

    internal fun unlink(detached: Pair<IBinder, IBinder.DeathRecipient>?) {
        val (oldBinder, oldRecipient) = detached ?: return
        runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
    }
}
