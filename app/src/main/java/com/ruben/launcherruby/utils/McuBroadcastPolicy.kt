package com.ruben.launcherruby.utils

/** Reglas puras para broadcasts OEM recibidos por el monitor MCU exportado. */
object McuBroadcastPolicy {

    fun applyPowerSignal(state: McuState, awake: Boolean): McuState {
        if (state.powerAwake == awake) return state
        return state.copy(
            powerAwake = awake,
            powerRevision = state.powerRevision + if (awake) 0 else 1
        )
    }

    const val MAX_EXTRA_ENTRIES = 8
    const val MAX_EXTRA_VALUE_CHARS = 96

    fun compactExtras(extras: Map<String, String?>, totalEntries: Int = extras.size): String {
        if (extras.isEmpty()) return "no_extras"
        val visible = extras.entries.take(MAX_EXTRA_ENTRIES).joinToString(", ") { (key, value) ->
            "$key=${value.orEmpty().take(MAX_EXTRA_VALUE_CHARS)}${if (value.orEmpty().length > MAX_EXTRA_VALUE_CHARS) "..." else ""}"
        }
        val omitted = totalEntries - extras.size.coerceAtMost(MAX_EXTRA_ENTRIES)
        return if (omitted > 0) "$visible, +${omitted}_more" else visible
    }

    fun shouldMarkRegistered(registerSucceeded: Boolean): Boolean = registerSucceeded
}
