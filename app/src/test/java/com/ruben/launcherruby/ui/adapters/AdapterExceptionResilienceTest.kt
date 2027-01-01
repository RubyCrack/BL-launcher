package com.ruben.launcherruby.ui.adapters

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import android.widget.FrameLayout
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.models.AppInfo
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AdapterExceptionResilienceTest {

    @After
    fun tearDown() {
        unmockkObject(AppIconCache)
        AppIconCache.trim()
    }

    @Test
    fun appsAdapterSurvivesIconLoadFailureWithoutCrashing() {
        val context = RuntimeEnvironment.getApplication().apply { setTheme(R.style.Theme_LauncherRuby) }
        val app = AppInfo("Broken", "com.example.broken", "com.example.broken.Main")
        val component = ComponentName(app.packageName, app.activityName)
        mockkObject(AppIconCache)
        every { AppIconCache.load(any(), any<ComponentName>()) } throws RuntimeException("PM dead")

        val uncaught = mutableListOf<Throwable>()
        val handler = CoroutineExceptionHandler { _, error -> uncaught += error }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + handler)
        try {
            val adapter = AppsAdapter(listOf(app), scope) {}
            val holder = adapter.onCreateViewHolder(FrameLayout(context), 0)
            adapter.onBindViewHolder(holder, 0)
            val job = holder.loadJob!!
            val deadlineNs = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
            while (!job.isCompleted) {
                check(System.nanoTime() < deadlineNs) { "Timed out waiting for AppsAdapter loadJob" }
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue(uncaught.isEmpty())
            verify(exactly = 1) { AppIconCache.load(any(), component) }
            assertNotNull(holder.icon.drawable)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun appSelectionIconsLoadEvenWhenTelemetryIsBusy() {
        val context = RuntimeEnvironment.getApplication().apply { setTheme(R.style.Theme_LauncherRuby) }
        val pkg = "com.example.selector"
        val icons = StandardTestDispatcher()
        val telemetry = StandardTestDispatcher()
        val adapter = AppSelectionAdapter(listOf("Selector" to pkg)) { _, _ -> }
        mockkObject(DispatcherProvider, AppIconCache)
        try {
            every { DispatcherProvider.telemetry } returns telemetry
            every { DispatcherProvider.iconLoader } returns icons
            every { AppIconCache.load(any(), pkg) } returns null
            val holder = adapter.onCreateViewHolder(FrameLayout(context), 0)
            adapter.onBindViewHolder(holder, 0)
            icons.scheduler.runCurrent()
            verify(exactly = 1) { AppIconCache.load(any(), pkg) }
        } finally {
            adapter.onDetachedFromRecyclerView(androidx.recyclerview.widget.RecyclerView(context))
            telemetry.scheduler.runCurrent()
            unmockkObject(DispatcherProvider)
        }
    }

    @Test
    fun appSelectionAdapterRethrowsCancellationExceptionInsteadOfSwallowingIt() = runBlocking {
        val context = RuntimeEnvironment.getApplication().apply { setTheme(R.style.Theme_LauncherRuby) }
        val pkg = "com.example.cancelled"
        mockkObject(AppIconCache)
        every { AppIconCache.load(any(), any<String>()) } throws CancellationException("cancelled")

        val adapter = AppSelectionAdapter(listOf("Cancelled" to pkg)) { _, _ -> }
        val adapterScope = AppSelectionAdapter::class.java.getDeclaredField("adapterScope")
            .apply { isAccessible = true }.get(adapter) as CoroutineScope
        try {
            val holder = adapter.onCreateViewHolder(FrameLayout(context), 0)
            adapter.onBindViewHolder(holder, 0)
            withTimeout(5_000L) { holder.loadJob!!.join() }

            assertTrue(holder.loadJob!!.isCancelled)
            assertTrue(adapterScope.coroutineContext.job.isActive)
        } finally {
            adapterScope.cancel()
        }
    }
}
