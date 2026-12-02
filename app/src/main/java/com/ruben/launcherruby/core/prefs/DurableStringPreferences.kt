package com.ruben.launcherruby.core.prefs

import android.content.SharedPreferences
import androidx.annotation.WorkerThread

/** Returns the replaced paths only after the new values have reached disk. */
@WorkerThread
internal fun SharedPreferences.replaceStringsSync(values: Map<String, String?>): Map<String, String?>? {
    val previous = values.mapValues { (key, _) -> getSafeNullableString(key) }
    fun write(strings: Map<String, String?>): Boolean = edit().apply {
        strings.forEach { (key, value) -> if (value == null) remove(key) else putString(key, value) }
    }.commit()
    if (write(values)) return previous
    // commit() also changes memory on failure. Restore it; callers retain both files if disk fails.
    write(previous)
    return null
}
