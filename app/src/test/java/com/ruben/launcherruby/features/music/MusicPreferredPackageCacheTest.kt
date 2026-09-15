package com.ruben.launcherruby.features.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPreferredPackageCacheTest {
    @Test
    fun `reload tracks profile changes including A to B to A without writing`() {
        var stored: String? = "player.a"
        val writes = mutableListOf<String?>()
        val cache = MusicPreferredPackageCache(
            readStored = { stored },
            writeStored = { value ->
                writes += value
                stored = value
            }
        )

        stored = "player.b"
        assertTrue(cache.reload())
        assertEquals("player.b", cache.value)

        stored = "player.a"
        assertTrue(cache.reload())
        assertEquals("player.a", cache.value)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `reload normalizes blank and missing values and repeated sync does no work`() {
        var stored: String? = "player"
        val writes = mutableListOf<String?>()
        val cache = MusicPreferredPackageCache(
            readStored = { stored },
            writeStored = { value -> writes += value }
        )

        assertFalse(cache.reload())
        stored = "   "
        assertTrue(cache.reload())
        assertNull(cache.value)
        assertFalse(cache.reload())
        stored = null
        assertFalse(cache.reload())
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `setter keeps persistence semantics while cache reads stay hot`() {
        var stored: String? = null
        var reads = 0
        val writes = mutableListOf<String?>()
        val cache = MusicPreferredPackageCache(
            readStored = {
                reads++
                stored
            },
            writeStored = { value ->
                writes += value
                stored = value
            }
        )
        val readsAfterInitialization = reads

        cache.value = "player"
        cache.value = "  "
        repeat(3) { cache.value }

        assertEquals(listOf("player", null), writes)
        assertNull(cache.value)
        assertNull(stored)
        assertEquals(readsAfterInitialization, reads)
    }
}
