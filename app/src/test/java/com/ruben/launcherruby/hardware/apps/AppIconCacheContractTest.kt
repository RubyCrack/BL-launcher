package com.ruben.launcherruby.hardware.apps

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconCacheContractTest {

    @Test
    fun appIconCacheGuaranteesDefensiveMutation() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/hardware/apps/AppIconCache.kt"
        ).readText()

        assertTrue(source.contains("drawable.constantState?.newDrawable()?.mutate() ?: drawable"))
        assertTrue(source.contains("operator fun get(packageName: String): Drawable? = peek(packageName)?.let(::copia)"))
        assertTrue(source.contains("fun load(context: Context, packageName: String): Drawable?"))
        assertTrue(source.contains("fun trim() = synchronized(lock) { cache.evictAll() }"))
    }

    @Test
    fun appSelectionAdapterDelegatesToAppIconCacheWithoutDuplicateLruCache() {
        val adapterSource = File(
            "src/main/java/com/ruben/launcherruby/ui/adapters/AppSelectionAdapter.kt"
        ).readText()

        assertTrue(adapterSource.contains("AppIconCache[pkg]"))
        assertTrue(adapterSource.contains("AppIconCache.load(appContext, pkg)"))
        assertFalse(adapterSource.contains("LruCache<String, Drawable>"))
        assertFalse(adapterSource.contains("iconCacheLock"))
    }

    @Test
    fun appsAdapterDelegatesToAppIconCache() {
        val appsAdapterSource = File(
            "src/main/java/com/ruben/launcherruby/ui/adapters/AppsAdapter.kt"
        ).readText()

        assertTrue(appsAdapterSource.contains("ComponentName(app.packageName, app.activityName)"))
        assertTrue(appsAdapterSource.contains("AppIconCache[component]"))
        assertTrue(appsAdapterSource.contains("AppIconCache.load(appContext, component)"))
    }
}
