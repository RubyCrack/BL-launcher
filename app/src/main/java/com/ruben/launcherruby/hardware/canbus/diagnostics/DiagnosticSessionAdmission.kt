package com.ruben.launcherruby.hardware.canbus.diagnostics

/**
 * Serializes the public session state transition with the corresponding executor enqueue.
 *
 * The logger deliberately keeps disk work out of this lock. A command receives the generation
 * that admitted it, so a command queued before stop can drain the old session while a command
 * submitted after stop cannot be retargeted to a later session.
 */
internal class DiagnosticSessionAdmission(
    private val maxPendingEvents: Int = DEFAULT_MAX_PENDING_EVENTS,
    private val reservedEventSlots: Int = 0,
    private val enqueue: (Runnable) -> Unit
) {
    enum class PeriodicWork { BACKUP, HEALTH }
    data class Stats(val admitted: Long, val dropped: Long, val highWater: Int)

    fun stats(token: Long): Stats? = synchronized(lock) {
        generationStates[token]?.let { Stats(it.admitted, it.droppedTotal, it.highWater) }
    }

    private data class GenerationState(
        var pendingEvents: Int = 0,
        var droppedEvents: Long = 0L,
        var admitted: Long = 0L,
        var droppedTotal: Long = 0L,
        var highWater: Int = 0,
        var awaitingStop: Boolean = false
    )

    init {
        require(maxPendingEvents > 0) { "maxPendingEvents must be greater than zero" }
        require(reservedEventSlots in 0 until maxPendingEvents) { "reservedEventSlots must leave room for ordinary events" }
    }

    private val lock = Any()
    private val generationStates = mutableMapOf<Long, GenerationState>()
    private var pendingEventsTotal = 0
    private val pendingPeriodic = mutableSetOf<Pair<Long, PeriodicWork>>()

    @Volatile
    private var accepting = false

    @Volatile
    private var generation = 0L

    val isAccepting: Boolean
        get() = accepting

    val activeToken: Long
        get() = generation

    fun start(command: (Long) -> Unit): Long? = synchronized(lock) {
        if (accepting) return@synchronized null

        val token = generation + 1L
        generation = token
        accepting = true
        generationStates[token] = GenerationState()
        try {
            enqueue(Runnable { command(token) })
            token
        } catch (error: Throwable) {
            accepting = false
            generationStates.remove(token)
            throw error
        }
    }

    fun stop(command: (Long) -> Unit): Long? =
        stopWithDropped { token, _ -> command(token) }

    fun stop(command: (Long, Long) -> Unit): Long? = stopWithDropped(command = command)

    /** Stops the current generation and reports drops that were not reported by a later log. */
    fun stopWithDropped(expectedToken: Long? = null, command: (Long, Long) -> Unit): Long? = synchronized(lock) {
        if (!accepting || (expectedToken != null && generation != expectedToken)) return@synchronized null

        val token = generation
        accepting = false
        val generationState = generationStates.getOrPut(token) { GenerationState() }
        generationState.awaitingStop = true
        val droppedEvents = generationState.droppedEvents
        generationState.droppedEvents = 0L
        try {
            enqueue(
                Runnable {
                    try {
                        command(token, droppedEvents)
                    } finally {
                        synchronized(lock) {
                            generationStates[token]?.awaitingStop = false
                            discardGenerationIfDrained(token)
                        }
                    }
                }
            )
            token
        } catch (error: Throwable) {
            accepting = true
            generationState.awaitingStop = false
            generationState.droppedEvents += droppedEvents
            throw error
        }
    }

    fun log(event: String, command: (Long, String) -> Unit): Boolean =
        log(event) { token, admittedEvent, _ -> command(token, admittedEvent) }

    /**
     * Admits a log event when the generation has room. The third callback argument is the number
     * of events dropped since the previous accepted event for this generation.
     */
    fun log(event: String, command: (Long, String, Long) -> Unit): Boolean =
        log(event, expectedToken = null, command = command)

    fun log(
        event: String,
        expectedToken: Long?,
        useReservedCapacity: Boolean = false,
        command: (Long, String, Long) -> Unit
    ): Boolean {
        if (!accepting || (expectedToken != null && generation != expectedToken)) return false
        return synchronized(lock) {
            if (!accepting || (expectedToken != null && generation != expectedToken)) return@synchronized false

            val token = generation
            val generationState = generationStates.getOrPut(token) { GenerationState() }
            // Both classes share the same FIFO and hard limit. Ordinary events leave room for reserved events.
            val capacity = if (useReservedCapacity) maxPendingEvents else maxPendingEvents - reservedEventSlots
            if (pendingEventsTotal >= capacity) {
                generationState.droppedEvents++
                generationState.droppedTotal++
                return@synchronized false
            }

            val droppedEvents = generationState.droppedEvents
            generationState.droppedEvents = 0L
            generationState.pendingEvents++
            pendingEventsTotal++
            generationState.admitted++
            generationState.highWater = maxOf(generationState.highWater, pendingEventsTotal)
            try {
                enqueue(
                    Runnable {
                        try {
                            command(token, event, droppedEvents)
                        } finally {
                            completeLog(token)
                        }
                    }
                )
                true
            } catch (error: Throwable) {
                generationState.pendingEvents--
                generationState.admitted--
                pendingEventsTotal--
                generationState.droppedEvents += droppedEvents
                throw error
            }
        }
    }

    fun flush(command: (Long) -> Unit): Boolean = synchronized(lock) {
        if (!accepting) return@synchronized false

        val token = generation
        enqueue(Runnable { command(token) })
        true
    }

    /**
     * Enqueues work from a periodic callback only while its captured generation still accepts
     * events. The queued command is still responsible for validating its writer ownership.
     */
    fun enqueueIfAccepting(token: Long, kind: PeriodicWork, command: (Long) -> Unit): Boolean = synchronized(lock) {
        if (!accepting || generation != token) return@synchronized false
        val key = token to kind
        if (!pendingPeriodic.add(key)) return@synchronized false
        try {
            enqueue(Runnable {
                try {
                    command(token)
                } finally {
                    synchronized(lock) { pendingPeriodic.remove(key) }
                }
            })
            true
        } catch (error: Throwable) {
            pendingPeriodic.remove(key)
            throw error
        }
    }

    /** Marks a writer failure only when it belongs to the currently accepted generation. */
    fun fail(token: Long): Boolean = synchronized(lock) {
        if (!accepting || generation != token) return@synchronized false
        accepting = false
        generationStates[token]?.let { state ->
            state.droppedEvents = 0L
            discardGenerationIfDrained(token)
        }
        true
    }

    fun isCurrent(token: Long): Boolean = generation == token

    private fun completeLog(token: Long) = synchronized(lock) {
        val state = generationStates[token] ?: return@synchronized
        state.pendingEvents = (state.pendingEvents - 1).coerceAtLeast(0)
        pendingEventsTotal = (pendingEventsTotal - 1).coerceAtLeast(0)
        discardGenerationIfDrained(token)
    }

    private fun discardGenerationIfDrained(token: Long) = synchronized(lock) {
        val state = generationStates[token] ?: return
        if (!state.awaitingStop && (generation != token || !accepting) &&
            state.pendingEvents == 0 &&
            state.droppedEvents == 0L
        ) {
            generationStates.remove(token)
        }
    }

    private companion object {
        const val DEFAULT_MAX_PENDING_EVENTS = 256
    }
}
