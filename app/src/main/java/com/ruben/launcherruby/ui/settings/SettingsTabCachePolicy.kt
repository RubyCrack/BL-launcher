package com.ruben.launcherruby.ui.settings

internal class SettingsTabCachePolicy(private val capacity: Int) {
    private val keys = LinkedHashMap<String, Unit>(capacity, 0.75f, true)

    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    fun recordAccess(key: String): String? {
        keys[key] = Unit
        if (keys.size <= capacity) return null
        return keys.entries.iterator().next().key.also(keys::remove)
    }

    fun remove(key: String) {
        keys.remove(key)
    }

    fun clear() {
        keys.clear()
    }
}
