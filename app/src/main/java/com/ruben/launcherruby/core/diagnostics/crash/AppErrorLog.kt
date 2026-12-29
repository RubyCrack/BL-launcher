package com.ruben.launcherruby.core.diagnostics.crash

import android.content.Context
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Almacén único de registros de error (`CrashLogs`: `crash_*` de [OfflineCrashReporter] y `anr_*`
 * de MainThreadWatchdog), para persistirlos en streaming sin OOM y mostrarlos/exportarlos desde
 * Ajustes → General.
 *
 * I/O de disco en lecturas/exports: el caller debe invocarlo fuera del Main Thread.
 */
object AppErrorLog {

    data class Entry(
        val file: File,
        val title: String
    )

    internal const val MAX_FILES_PER_KIND = 10
    internal const val READ_MAX_CHARS = 30_000
    internal const val EXPORT_MAX_CHARS = 250_000

    private const val CRASH_LOG_DIR = "CrashLogs"
    private const val PREFIX_CRASH = "crash_"
    private const val PREFIX_ANR = "anr_"
    private const val SUFFIX_TXT = ".txt"
    private const val FILE_DATE_PATTERN = "yyyyMMdd_HHmmss_SSS"

    private val writeLock = Any()
    private var lastTimestamp = ""
    private var seqInTimestamp = 0

    internal fun logDir(context: Context): File = File(context.applicationContext.filesDir, CRASH_LOG_DIR)

    private fun errorFiles(dir: File): Array<File>? =
        dir.listFiles { f ->
            f.isFile && (f.name.startsWith(PREFIX_CRASH) || f.name.startsWith(PREFIX_ANR))
        }

    fun writeCrash(context: Context, thread: Thread, throwable: Throwable) {
        writeCrash(logDir(context), thread, throwable)
    }

    internal fun writeCrash(
        dir: File,
        thread: Thread,
        throwable: Throwable,
        nowMs: Long = System.currentTimeMillis()
    ): File? = writeEntry(dir, PREFIX_CRASH, nowMs) { pw, timestamp ->
        pw.println("Thread: ${thread.name}")
        pw.println("Exception: ${throwable::class.java.name}")
        pw.println("Message: ${throwable.message ?: ""}")
        pw.println("Time: $timestamp")
        pw.println()
        throwable.printStackTrace(pw)
    }

    fun writeAnr(
        context: Context,
        stallThresholdMs: Long,
        stalledTick: Long,
        mainThread: Thread,
        stack: Array<StackTraceElement>
    ) {
        writeAnr(logDir(context), stallThresholdMs, stalledTick, mainThread, stack)
    }

    internal fun writeAnr(
        dir: File,
        stallThresholdMs: Long,
        stalledTick: Long,
        mainThread: Thread,
        stack: Array<StackTraceElement>,
        nowMs: Long = System.currentTimeMillis()
    ): File? = writeEntry(dir, PREFIX_ANR, nowMs) { pw, timestamp ->
        val kind = if (stallThresholdMs >= 5_000L) " (ANR)" else " (sub-ANR jank)"
        pw.println("Type: MAIN_THREAD_STALL$kind")
        pw.println("Time: $timestamp")
        pw.println("StallThresholdMs: $stallThresholdMs")
        pw.println("Tick: $stalledTick")
        pw.println("Thread: ${mainThread.name} state=${mainThread.state}")
        pw.println()
        pw.println("Main thread stack at stall:")
        stack.forEach { pw.println("\tat $it") }
    }

    private fun openSyncedWriter(file: File): Pair<Writer, () -> Unit> {
        val fos = FileOutputStream(file)
        val bw = try {
            BufferedWriter(OutputStreamWriter(fos, Charsets.UTF_8))
        } catch (t: Throwable) {
            runCatching { fos.close() }
            throw t
        }
        return bw to {
            runCatching { fos.fd.sync() }
            Unit
        }
    }

    internal fun writeEntry(
        dir: File,
        prefix: String,
        nowMs: Long,
        writerFactory: (File) -> Pair<Writer, () -> Unit> = ::openSyncedWriter,
        writeBody: (PrintWriter, String) -> Unit
    ): File? = synchronized(writeLock) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val timestamp = SimpleDateFormat(FILE_DATE_PATTERN, Locale.US).format(Date(nowMs))
            val file = allocateUniqueFile(dir, prefix, timestamp)
            try {
                val (writer, sync) = writerFactory(file)
                writer.use { w ->
                    val pw = PrintWriter(w)
                    writeBody(pw, timestamp)
                    // PrintWriter.checkError() flushes internally once when out != null.
                    if (pw.checkError()) {
                        throw IOException("Failed writing $prefix log")
                    }
                    sync()
                }
            } catch (t: Throwable) {
                runCatching { file.delete() }
                throw t
            }
            pruneOldLogs(dir, prefix, keepFile = file)
            file
        }.getOrNull()
    }

    private fun allocateUniqueFile(dir: File, prefix: String, timestamp: String): File {
        if (timestamp == lastTimestamp) {
            seqInTimestamp++
        } else {
            lastTimestamp = timestamp
            seqInTimestamp = 0
        }
        while (true) {
            val suffix = if (seqInTimestamp == 0) "" else "_${String.format(Locale.US, "%04d", seqInTimestamp)}"
            val candidate = File(dir, "$prefix$timestamp$suffix$SUFFIX_TXT")
            if (candidate.createNewFile()) return candidate
            seqInTimestamp++
        }
    }

    private fun pruneOldLogs(dir: File, prefix: String, keepFile: File) {
        val logs = dir.listFiles { file -> file.isFile && file.name.startsWith(prefix) && file != keepFile }
            ?.sortedByDescending { it.name }
            ?: return
        logs.drop((MAX_FILES_PER_KIND - 1).coerceAtLeast(0)).forEach { file ->
            runCatching { file.delete() }
        }
    }

    /** Lista los registros (más reciente primero). Lista vacía si no hay carpeta o archivos. */
    fun list(context: Context): List<Entry> = list(logDir(context))

    internal fun list(dir: File): List<Entry> {
        val files = errorFiles(dir) ?: return emptyList()
        val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
        return files.sortedByDescending(::sortKey).map { f ->
            val label = if (f.name.startsWith(PREFIX_ANR)) "Bloqueo (ANR)" else "Crash"
            Entry(
                file = f,
                title = "$label · ${fmt.format(Date(f.lastModified()))}"
            )
        }
    }

    private fun sortKey(file: File): String =
        file.name.removePrefix(PREFIX_CRASH).removePrefix(PREFIX_ANR).removeSuffix(SUFFIX_TXT)

    fun count(context: Context): Int = count(logDir(context))

    internal fun count(dir: File): Int = errorFiles(dir)?.size ?: 0

    /** Contenido acotado de un registro para mostrarlo en un diálogo sin riesgo de OOM / Binder. */
    fun read(entry: Entry): String = read(entry, READ_MAX_CHARS)

    internal fun read(entry: Entry, maxChars: Int = READ_MAX_CHARS): String = runCatching {
        entry.file.bufferedReader().use { LeakTraceStore.readTraceText(it, maxChars) }
    }.getOrElse { "No se pudo leer el registro: ${it.message ?: it.javaClass.simpleName}" }

    /** Borra todos los registros. Devuelve cuántos se borraron. */
    fun clear(context: Context): Int = clear(logDir(context))

    internal fun clear(dir: File): Int =
        errorFiles(dir)?.count { runCatching { it.delete() }.getOrDefault(false) } ?: 0

    /** Vuelca todos los registros concatenados (acotados) para exportar por el canal de logs CAN. */
    fun buildExport(context: Context): String = buildExport(logDir(context))

    internal fun buildExport(
        dir: File,
        maxCharsPerFile: Int = READ_MAX_CHARS,
        maxTotalChars: Int = EXPORT_MAX_CHARS
    ): String {
        val entries = list(dir)
        if (entries.isEmpty()) return "No hay registros de error."
        return buildString {
            appendLine("APP ERROR LOG EXPORT — ${entries.size} registro(s)")
            appendLine("=".repeat(48))
            for ((index, e) in entries.withIndex()) {
                if (length >= maxTotalChars) {
                    appendLine()
                    appendLine("… (exportación truncada: ${entries.size - index} registro(s) omitido(s))")
                    break
                }
                appendLine()
                appendLine("### ${e.title} (${e.file.name})")
                val remaining = (maxTotalChars - length).coerceAtLeast(0)
                appendLine(read(e, minOf(maxCharsPerFile, remaining)))
                appendLine("-".repeat(48))
            }
        }
    }
}
