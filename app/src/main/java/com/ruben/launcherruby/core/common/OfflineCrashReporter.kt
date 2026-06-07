package com.ruben.launcherruby.core.common

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class OfflineCrashReporter private constructor(context: Context) : Thread.UncaughtExceptionHandler {

    private val appContext = context.applicationContext
    private val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        runCatching {
            val logDir = File(appContext.filesDir, CRASH_LOG_DIR)
            if (!logDir.exists()) logDir.mkdirs()
            pruneOldLogs(logDir)

            val timestamp = DATE_FORMAT.format(Date())
            val logFile = File(logDir, "crash_$timestamp.txt")
            logFile.writeText(buildCrashLog(thread, throwable))
        }

        defaultHandler?.uncaughtException(thread, throwable)
    }

    private fun pruneOldLogs(logDir: File) {
        val logs = logDir.listFiles { file -> file.isFile && file.name.startsWith("crash_") }
            ?.sortedByDescending { it.lastModified() }
            ?: return

        logs.drop(MAX_LOG_FILES - 1).forEach { file ->
            runCatching { file.delete() }
        }
    }

    private fun buildCrashLog(thread: Thread, throwable: Throwable): String =
        buildString {
            appendLine("Thread: ${thread.name}")
            appendLine("Exception: ${throwable::class.java.name}")
            appendLine("Message: ${throwable.message ?: ""}")
            appendLine("Time: ${DATE_FORMAT.format(Date())}")
            appendLine()
            append(throwable.stackTraceToString())
        }

    companion object {
        private const val CRASH_LOG_DIR = "CrashLogs"
        private const val MAX_LOG_FILES = 10
        private val DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)

        fun install(context: Context) {
            if (Thread.getDefaultUncaughtExceptionHandler() !is OfflineCrashReporter) {
                Thread.setDefaultUncaughtExceptionHandler(OfflineCrashReporter(context))
            }
        }
    }
}
