package com.ruben.launcherruby.core.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherBackgroundCachePolicyTest {

    @Test
    fun matchingLiveEntryCanRenderInShell() {
        assertTrue(
            LauncherBackgroundCachePolicy.canRender(
                requestedKey = "wallpaper|10",
                cachedKey = "wallpaper|10",
                cachedBitmapRecycled = false
            )
        )
    }

    @Test
    fun staleOrRecycledEntryCannotRenderInShell() {
        assertFalse(
            LauncherBackgroundCachePolicy.canRender(
                requestedKey = "wallpaper|11",
                cachedKey = "wallpaper|10",
                cachedBitmapRecycled = false
            )
        )
        assertFalse(
            LauncherBackgroundCachePolicy.canRender(
                requestedKey = "wallpaper|10",
                cachedKey = "wallpaper|10",
                cachedBitmapRecycled = true
            )
        )
    }
}
