package com.ruben.launcherruby.core.diagnostics.recording

/** Fixed-size counters: no SDK/View references, per-frame strings, timers or event queue. */
internal enum class MapWorkEvent(val field: String) {
    LOCATION_INPUT("locationInputs"),
    CAMERA_FOLLOW("cameraFollow"),
    CAMERA_PROFILE("cameraProfile"),
    CAMERA_CENTER("cameraCenter"),
    CAMERA_MANUAL("cameraManual"),
    MARKER_POSITION("markerPositionWrites"),
    MARKER_ROTATION("markerRotationWrites"),
    MARKER_ANIMATION_START("markerAnimationStarts"),
    RIPPLE_FRAME("rippleFrames")
}

internal data class MapWorkSnapshot(
    val token: Long,
    val created: Boolean,
    val attached: Boolean,
    val resumed: Boolean,
    val calm: Boolean,
    val autoCenterPaused: Boolean,
    val rippleActive: Boolean,
    val observedAtMs: Long,
    val counts: List<Long>
) {
    fun reportLine(): String =
        "MAP_WORK mapToken=$token observedAtMs=$observedAtMs created=$created attached=$attached " +
            "resumed=$resumed calm=$calm autoCenterPaused=$autoCenterPaused rippleActive=$rippleActive " +
            "counterScope=map_instance_totals " + MapWorkEvent.entries.joinToString(" ") {
                "${it.field}=${counts[it.ordinal]}"
            }
}

internal class MapWorkRegistry {
    private var token = 0L
    private var created = false
    private var attached = false
    private var resumed = false
    private var calm = false
    private var autoCenterPaused = false
    private var rippleActive = false
    private val counts = LongArray(MapWorkEvent.entries.size)

    @Synchronized fun register(): MapWorkHandle {
        token++
        created = true
        attached = false
        resumed = false
        calm = false
        autoCenterPaused = false
        rippleActive = false
        counts.fill(0L)
        return MapWorkHandle(this, token)
    }

    @Synchronized fun record(owner: Long, event: MapWorkEvent) {
        if (created && owner == token) counts[event.ordinal]++
    }

    @Synchronized fun update(
        owner: Long, attached: Boolean? = null, resumed: Boolean? = null,
        calm: Boolean? = null, autoCenterPaused: Boolean? = null, rippleActive: Boolean? = null
    ) {
        if (!created || owner != token) return
        attached?.let { this.attached = it }
        resumed?.let { this.resumed = it }
        calm?.let { this.calm = it }
        autoCenterPaused?.let { this.autoCenterPaused = it }
        rippleActive?.let { this.rippleActive = it }
    }

    @Synchronized fun release(owner: Long) {
        if (owner != token) return
        created = false
        attached = false
        resumed = false
        rippleActive = false
    }

    @Synchronized fun snapshot(nowMs: Long): MapWorkSnapshot = MapWorkSnapshot(
        token, created, attached, resumed, calm, autoCenterPaused, rippleActive, nowMs, counts.toList()
    )
}

internal class MapWorkHandle(private val registry: MapWorkRegistry, private val token: Long) {
    fun record(event: MapWorkEvent) = registry.record(token, event)
    fun update(
        attached: Boolean? = null, resumed: Boolean? = null, calm: Boolean? = null,
        autoCenterPaused: Boolean? = null, rippleActive: Boolean? = null
    ) = registry.update(token, attached, resumed, calm, autoCenterPaused, rippleActive)
    fun release() = registry.release(token)
}

internal object MapWorkDiagnostics {
    private val registry = MapWorkRegistry()
    fun register(): MapWorkHandle = registry.register()
    fun snapshot(nowMs: Long): MapWorkSnapshot = registry.snapshot(nowMs)
}
