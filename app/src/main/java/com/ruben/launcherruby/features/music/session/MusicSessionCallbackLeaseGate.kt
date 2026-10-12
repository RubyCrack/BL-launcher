package com.ruben.launcherruby.features.music.session

/** Rejects callbacks posted by a controller that no longer owns the active session. */
internal class MusicSessionCallbackLeaseGate<T> {
    data class Lease<T>(internal val generation: Long, internal val owner: T)

    private var generation = 0L
    private var activeOwner: T? = null

    fun claim(owner: T): Lease<T> {
        activeOwner = owner
        return Lease(generation = ++generation, owner = owner)
    }

    fun leaseFor(owner: T): Lease<T>? =
        if (activeOwner == owner) Lease(generation, owner) else null

    fun release() {
        ++generation
        activeOwner = null
    }

    fun isCurrent(lease: Lease<T>, owner: T): Boolean =
        lease.generation == generation && lease.owner == owner && activeOwner == owner
}
