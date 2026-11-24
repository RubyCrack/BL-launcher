package com.ruben.launcherruby.core.diagnostics.crash

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OfflineCrashReporterTest {

    private val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

    @After
    fun restoreHandler() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        OfflineCrashReporter.resetForTest()
    }

    @Test
    fun installIsIdempotentEvenWhenWrappedByAnotherHandler() {
        val app = RuntimeEnvironment.getApplication()
        AppErrorLog.clear(app)
        OfflineCrashReporter.resetForTest()

        var delegatedCount = 0
        val baseHandler = Thread.UncaughtExceptionHandler { _, _ -> delegatedCount++ }
        Thread.setDefaultUncaughtExceptionHandler(baseHandler)

        OfflineCrashReporter.install(app)
        val installed = Thread.getDefaultUncaughtExceptionHandler()
        assertTrue(installed is OfflineCrashReporter)

        // Simulate a library wrapping OfflineCrashReporter; second install must be a no-op.
        val wrapper = Thread.UncaughtExceptionHandler { t, e -> installed?.uncaughtException(t, e) }
        Thread.setDefaultUncaughtExceptionHandler(wrapper)
        OfflineCrashReporter.install(app)
        assertSame(wrapper, Thread.getDefaultUncaughtExceptionHandler())

        val failure = IllegalStateException("offline crash probe")
        wrapper.uncaughtException(Thread.currentThread(), failure)

        assertEquals(1, delegatedCount)
        val entries = AppErrorLog.list(app)
        assertEquals(1, entries.size)
        val content = AppErrorLog.read(entries.single())
        assertTrue(content.contains("IllegalStateException"))
        assertTrue(content.contains("offline crash probe"))
    }
}
