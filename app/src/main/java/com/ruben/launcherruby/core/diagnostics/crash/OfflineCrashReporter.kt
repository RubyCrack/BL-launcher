package com.ruben.launcherruby.core.diagnostics.crash

import android.content.Context

class OfflineCrashReporter private constructor(
    context: Context,
    private val defaultHandler: Thread.UncaughtExceptionHandler? = Thread.getDefaultUncaughtExceptionHandler()
) : Thread.UncaughtExceptionHandler {

    private val appContext = context.applicationContext

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        runCatching {
            AppErrorLog.writeCrash(appContext, thread, throwable)
        }
        defaultHandler?.uncaughtException(thread, throwable)
    }

    companion object {
        @Volatile
        private var installed = false

        @Synchronized
        fun install(context: Context) {
            if (installed || Thread.getDefaultUncaughtExceptionHandler() is OfflineCrashReporter) {
                installed = true
                return
            }
            Thread.setDefaultUncaughtExceptionHandler(OfflineCrashReporter(context))
            installed = true
        }

        internal fun resetForTest() {
            installed = false
        }
    }
}
