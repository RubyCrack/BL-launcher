package com.ruben.launcherruby.core.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DurableStringPreferencesTest {
    @Test fun successfulWritesReturnThePreviousValuesAndFailedWritesRestoreThem() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "durable-paths-${UUID.randomUUID()}"
        val stored = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            assertTrue(stored.edit().putString("original", "old").putString("prepared", "old-fb").commit())
            assertEquals(mapOf("original" to "old", "prepared" to "old-fb"),
                stored.replaceStringsSync(mapOf("original" to "new", "prepared" to null)))
            assertFalse(stored.contains("prepared"))
            val failing = object : SharedPreferences by stored {
                override fun edit(): SharedPreferences.Editor {
                    val editor = stored.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun commit(): Boolean { editor.commit(); return false }
                    }
                }
            }
            assertNull(failing.replaceStringsSync(mapOf("original" to "bad", "prepared" to "bad-fb")))
            assertEquals("new", stored.getString("original", null))
            assertFalse(stored.contains("prepared"))
        } finally { context.deleteSharedPreferences(name) }
    }
}
