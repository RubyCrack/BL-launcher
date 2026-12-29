package com.ruben.launcherruby.core.diagnostics.crash

import android.content.Context
import android.util.Log
import java.io.File
import java.io.Reader
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Persistencia de los análisis de LeakCanary para que viajen con el diagnóstico exportable.
 *
 * Por qué existe: los leaks solo se veían en la UI de LeakCanary de la radio (fotos de
 * pantalla como único registro, 2026-07-05). Ahora cada análisis se guarda en
 * filesDir/LeakTraces y "Exportar diagnóstico" adjunta los más recientes al informe.
 *
 * Quién escribe: LeakCanaryInstaller (solo variante debug; en release es un stub no-op,
 * LeakCanary ni siquiera está en el APK). Quién lee: SettingsCanLogController al exportar.
 * Vive separado de CanBusLogs para no interferir con la retención/poda del logger CAN.
 */
object LeakTraceStore {

    internal const val MAX_FILES = 20
    private const val DIR_NAME = "LeakTraces"
    private const val REPORT_MAX_FILES = 3
    private const val REPORT_MAX_CHARS_PER_FILE = 30_000
    private val FILE_DATE_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS")

    fun dir(context: Context): File = File(context.filesDir, DIR_NAME)

    /** Llamado desde el hilo de análisis de LeakCanary (nunca Main). */
    fun record(context: Context, analysisText: String) =
        record(dir(context), analysisText, LocalDateTime.now())

    internal fun record(dir: File, analysisText: String, timestamp: LocalDateTime) {
        val target = File(dir, "leak_${timestamp.format(FILE_DATE_FORMAT)}.txt")
        runCatching {
            dir.mkdirs()
            try {
                target.writeText(analysisText)
            } catch (t: Throwable) {
                runCatching { target.delete() }
                throw t
            }
            // Conserva siempre el archivo recién escrito aunque el reloj AC8257 arranque en 2018.
            dir.listFiles { f -> f.isFile && f.name.startsWith("leak_") && f != target }
                ?.sortedByDescending { it.name }
                ?.drop((MAX_FILES - 1).coerceAtLeast(0))
                ?.forEach { file -> deleteOldTrace(file) }
        }.onFailure { error ->
            Log.w("LeakTraceStore", "No se pudo guardar la traza ${target.name}", error)
        }
    }

    private fun deleteOldTrace(file: File) {
        if (!file.delete() && file.exists()) {
            Log.w("LeakTraceStore", "No se pudo borrar la traza antigua: ${file.name}")
        }
    }

    /** Sección `[leaks]` para el informe de "Exportar diagnóstico". Llamar en Dispatchers.IO. */
    fun buildReportSection(context: Context): String = buildReportSection(dir(context))

    internal fun buildReportSection(
        dir: File,
        maxFiles: Int = REPORT_MAX_FILES,
        maxCharsPerFile: Int = REPORT_MAX_CHARS_PER_FILE
    ): String = buildString {
        require(maxCharsPerFile >= 0)
        appendLine("[leaks]")
        val traces = dir.listFiles { f -> f.isFile && f.name.startsWith("leak_") }
            ?.sortedByDescending { it.name }
            .orEmpty()
        if (traces.isEmpty()) {
            appendLine("sin leaks registrados")
            return@buildString
        }
        appendLine("registrados=${traces.size} incluidos=${minOf(traces.size, maxFiles)}")
        traces.take(maxFiles).forEach { file ->
            appendLine("--- ${file.name} ---")
            appendLine(runCatching {
                file.bufferedReader().use { readTraceText(it, maxCharsPerFile) }
            }.getOrDefault("(ilegible)"))
        }
    }

    internal fun readTraceText(reader: Reader, maxChars: Int): String = buildString {
        require(maxChars >= 0)
        val buffer = CharArray(DEFAULT_BUFFER_SIZE)
        var totalChars = 0L
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            val kept = minOf(count, maxChars - length)
            if (kept > 0) append(buffer, 0, kept)
            totalChars += count
        }
        if (totalChars > length) {
            append("\n… (truncado: ${totalChars - length} caracteres omitidos)")
        }
    }
}
