package com.ruben.launcherruby.ui.main.profile

internal enum class ProfilePhotoSlot {
    PAPA,
    RUBEN
}

internal data class ProfilePhotoSource(
    val path: String,
    val modifiedMs: Long,
    val sizeBytes: Long,
    val targetPx: Int
)

internal class MainProfilePhotoRequestGate {
    class Ticket internal constructor(
        internal val slot: ProfilePhotoSlot,
        internal val generation: Long,
        internal val source: ProfilePhotoSource
    )

    private val generations = LongArray(ProfilePhotoSlot.values().size)

    fun begin(slot: ProfilePhotoSlot, source: ProfilePhotoSource): Ticket {
        val generation = ++generations[slot.ordinal]
        return Ticket(slot, generation, source)
    }

    fun cancel(slot: ProfilePhotoSlot) {
        generations[slot.ordinal]++
    }

    fun isCurrent(ticket: Ticket, currentSource: ProfilePhotoSource?): Boolean =
        generations[ticket.slot.ordinal] == ticket.generation &&
            ticket.source == currentSource
}
