package com.ruben.launcherruby.features.music

/** Keeps the preferred music package hot while allowing retained owners to reload it. */
internal class MusicPreferredPackageCache(
    private val readStored: () -> String?,
    private val writeStored: (String?) -> Unit
) {
    @Volatile
    private var cached: String? = normalize(readStored())

    var value: String?
        get() = cached
        set(newValue) {
            val normalized = normalize(newValue)
            cached = normalized
            writeStored(normalized)
        }

    /** Reloads the backing preference without writing it; returns whether the cached value changed. */
    fun reload(): Boolean {
        val normalized = normalize(readStored())
        if (normalized == cached) return false
        cached = normalized
        return true
    }

    private companion object {
        fun normalize(value: String?): String? = value?.takeIf { it.isNotBlank() }
    }
}
