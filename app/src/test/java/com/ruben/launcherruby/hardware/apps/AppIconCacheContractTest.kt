package com.ruben.launcherruby.hardware.apps

import android.app.Application
import android.content.ComponentName
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.widget.FrameLayout
import com.ruben.launcherruby.R
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.ui.adapters.AppsAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppIconCacheContractTest {

    @After
    fun tearDown() {
        AppIconCache.trim()
    }

    @Test
    fun appIconCacheGuaranteesDefensiveMutationPerLookup() {
        val key = "com.ruben.test.cache"

        val loaded = AppIconCache.loadCached(key) { ColorDrawable(Color.RED) }
        val first = AppIconCache[key] as? ColorDrawable
        val second = AppIconCache[key] as? ColorDrawable

        assertNotNull(loaded)
        assertNotNull(first)
        assertNotNull(second)
        assertNotSame(first, second)

        first!!.color = Color.BLUE
        assertEquals(Color.RED, second!!.color)
    }

    @Test
    fun adaptersBindCachedDrawablesSynchronouslyWithoutReDecoding() {
        val context = RuntimeEnvironment.getApplication().apply {
            setTheme(R.style.Theme_LauncherRuby)
        }
        val pkg = "com.ruben.test.selection"
        val component = ComponentName("com.ruben.test.apps", "com.ruben.test.apps.MainActivity")

        var pkgLoads = 0
        var componentLoads = 0
        AppIconCache.loadCached(pkg) {
            pkgLoads++
            ColorDrawable(Color.GREEN)
        }
        AppIconCache.loadCached(component.flattenToString()) {
            componentLoads++
            ColorDrawable(Color.YELLOW)
        }

        val parent = FrameLayout(context)
        val selectionAdapter = AppSelectionAdapter(listOf("Demo" to pkg)) { _, _ -> }
        val selectionHolder = selectionAdapter.onCreateViewHolder(parent, 0)
        selectionAdapter.onBindViewHolder(selectionHolder, 0)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val appsAdapter = AppsAdapter(
                listOf(AppInfo("AppsDemo", component.packageName, component.className)),
                scope,
                onAppClick = {}
            )
            val appsHolder = appsAdapter.onCreateViewHolder(parent, 0)
            appsAdapter.onBindViewHolder(appsHolder, 0)

            assertEquals(1, pkgLoads)
            assertEquals(1, componentLoads)
            val selectionDrawable = selectionHolder.icon.drawable as? ColorDrawable
            val appsDrawable = appsHolder.icon.drawable as? ColorDrawable
            assertNotNull(selectionDrawable)
            assertNotNull(appsDrawable)
            assertEquals(Color.GREEN, selectionDrawable!!.color)
            assertEquals(Color.YELLOW, appsDrawable!!.color)

            selectionDrawable.color = Color.BLACK
            assertEquals(Color.GREEN, (AppIconCache[pkg] as ColorDrawable).color)
        } finally {
            scope.cancel()
        }
    }
}
