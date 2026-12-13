package com.ruben.launcherruby.hardware.apps

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.widget.FrameLayout
import com.ruben.launcherruby.R
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.ui.adapters.AppsAdapter
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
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

    @Test
    fun componentWithDefaultIconSharesPackageEntryAndClearsOnInvalidate() {
        val pkg = "com.ruben.test.alias"
        val component = ComponentName(pkg, "$pkg.MainActivity")
        var packageDecodes = 0
        val context = fakeIconContext(
            pkg = pkg,
            activityIconRes = 0,
            packageDrawableProvider = {
                packageDecodes++
                ColorDrawable(Color.CYAN)
            }
        )

        val componentLoaded = AppIconCache.load(context, component) as? ColorDrawable
        val packageLoaded = AppIconCache.load(context, pkg) as? ColorDrawable
        val syncComponent = AppIconCache[component] as? ColorDrawable
        val syncPackage = AppIconCache[pkg] as? ColorDrawable

        assertNotNull(componentLoaded)
        assertNotNull(packageLoaded)
        assertNotNull(syncComponent)
        assertNotNull(syncPackage)
        assertEquals(1, packageDecodes)
        assertEquals(Color.CYAN, syncComponent!!.color)
        assertEquals(Color.CYAN, syncPackage!!.color)
        assertNotSame(syncComponent, syncPackage)

        AppIconCache.invalidate(pkg)
        assertNull(AppIconCache[pkg])
        assertNull(AppIconCache[component])
    }

    @Test
    fun componentWithExplicitActivityIconRemainsDistinctAndClearsOnTrim() {
        val pkg = "com.ruben.test.distinct"
        val component = ComponentName(pkg, "$pkg.AltActivity")
        val context = fakeIconContext(
            pkg = pkg,
            activityIconRes = 42,
            activityDrawableProvider = { ColorDrawable(Color.MAGENTA) },
            packageDrawableProvider = { ColorDrawable(Color.BLUE) }
        )

        val componentLoaded = AppIconCache.load(context, component) as? ColorDrawable
        val packageLoaded = AppIconCache.load(context, pkg) as? ColorDrawable

        assertNotNull(componentLoaded)
        assertNotNull(packageLoaded)
        assertEquals(Color.MAGENTA, (AppIconCache[component] as ColorDrawable).color)
        assertEquals(Color.BLUE, (AppIconCache[pkg] as ColorDrawable).color)

        AppIconCache.trim()
        assertNull(AppIconCache[component])
        assertNull(AppIconCache[pkg])
    }

    private fun fakeIconContext(
        pkg: String,
        activityIconRes: Int,
        activityDrawableProvider: () -> ColorDrawable = { ColorDrawable(Color.TRANSPARENT) },
        packageDrawableProvider: () -> ColorDrawable
    ): Context {
        val app = RuntimeEnvironment.getApplication()
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            icon = 99
        }
        val activityInfo = ActivityInfo().apply {
            packageName = pkg
            name = "$pkg.MainActivity"
            icon = activityIconRes
            applicationInfo = appInfo
        }
        val mockRes = mockk<Resources>(relaxed = true) {
            @Suppress("DEPRECATION")
            every { getDrawableForDensity(activityIconRes, any(), null) } answers { activityDrawableProvider() }
            @Suppress("DEPRECATION")
            every { getDrawableForDensity(99, any(), null) } answers { packageDrawableProvider() }
        }
        val mockPm = mockk<PackageManager>(relaxed = true) {
            every { getActivityInfo(any(), any<Int>()) } returns activityInfo
            every { getApplicationInfo(pkg, any<Int>()) } returns appInfo
            every { getResourcesForApplication(any<ApplicationInfo>()) } returns mockRes
        }
        return object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getPackageManager(): PackageManager = mockPm
        }
    }
}
