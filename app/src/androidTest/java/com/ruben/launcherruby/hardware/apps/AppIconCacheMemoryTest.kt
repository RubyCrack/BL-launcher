package com.ruben.launcherruby.hardware.apps

import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppIconCacheMemoryTest {
    @Suppress("UNCHECKED_CAST")
    private fun cache(): LruCache<String, Drawable> =
        AppIconCache::class.java.getDeclaredField("cache")
            .apply { isAccessible = true }.get(null) as LruCache<String, Drawable>

    @Test fun drawablesWithoutIntrinsicSizeHaveNonzeroCacheWeight() {
        val cache = cache()
        AppIconCache.trim()
        try {
            cache.put("test.tiny", ColorDrawable(0xFF123456.toInt()))
            assertEquals(1, cache.size())
            assertNotNull(cache["test.tiny"])
        } finally {
            AppIconCache.trim()
        }
    }

    private class SizedDrawable(private val side: Int) : ColorDrawable() {
        override fun getIntrinsicWidth() = side
        override fun getIntrinsicHeight() = side
    }

    @Test fun fractionalKilobytesRoundUpAndNormalIconsKeepTheirWeight() {
        val cache = cache()
        AppIconCache.trim()
        try {
            cache.put("test.16px", SizedDrawable(16))
            assertEquals(1, cache.size())
            cache.put("test.17px", SizedDrawable(17))
            assertEquals(3, cache.size())
            cache.put("test.128px", SizedDrawable(128))
            assertEquals(67, cache.size())
        } finally {
            AppIconCache.trim()
        }
    }

    @Test fun hugeIntrinsicDimensionsCannotOverflowOrCreateNegativeCacheSize() {
        val cache = cache()
        AppIconCache.trim()
        try {
            for (size in listOf(32768, Int.MAX_VALUE)) {
                cache.put("test.existing", SizedDrawable(16))
                assertEquals(1, cache.size())
                cache.put("test.huge", SizedDrawable(size))
                assertEquals(0, cache.size())
                assertNull(cache["test.huge"])
            }
        } finally {
            AppIconCache.trim()
        }
    }

    @Test fun smallIconsCannotBypassTheEvictionBudget() {
        val cache = cache()
        AppIconCache.trim()
        try {
            repeat(cache.maxSize() + 5) { index ->
                cache.put("test.tiny.$index", ColorDrawable(index))
            }
            assertEquals(cache.maxSize(), cache.size())
            assertEquals(cache.maxSize(), cache.snapshot().size)
            assertNull(cache["test.tiny.0"])
            assertNotNull(cache["test.tiny.${cache.maxSize() + 4}"])
        } finally {
            AppIconCache.trim()
        }
    }
}
