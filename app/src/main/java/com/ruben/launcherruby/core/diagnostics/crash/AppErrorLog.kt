package com.ruben.launcherruby.core.diagnostics.crash

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lectura de los registros de error persistidos por [OfflineCrashReporter] (`crash_*`) y
 * [MainThreadWatchdog] (`anr_*`), para mostrarlos/exportarlos desde Ajustes → General.
 *
 * Solo lee y borra archivos ya escritos por esos componentes; no captura nada por sí mismo. I/O de
 * disco: el caller debe invocarlo fuera del Main Thread (Dispatchers.IO).
 */
object AppErrorLog {

    enum class Kind { CRASH, ANR }

    data class Entry(
        val file: File,
        val kind: Kind,
        val timestampMs: Long,
        val title: String
    )

    private const val CRASH_LOG_DIR = "CrashLogs"

    private fun logDir(context: Context): File = File(context.applicationContext.filesDir, CRASH_LOG_DIR)

    private fun errorFiles(context: Context): Array<File>? =
        logDir(context).listFiles { f ->
            f.isFile && (f.name.startsWith("crash_") || f.name.startsWith("anr_"))
        }

    /** Lista los registros (más reciente primero). Lista vacía si no hay carpeta o archivos. */
    fun list(context: Context): List<Entry> {
        val files = errorFiles(context) ?: return emptyList()
        val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
        return files.sortedByDescending { it.lastModified() }.map { f ->
            val kind = if (f.name.startsWith("anr_")) Kind.ANR else Kind.CRASH
            val label = if (kind == Kind.ANR) "Bloqueo (ANR)" else "Crash"
            Entry(
                file = f,
                kind = kind,
                timestampMs = f.lastModified(),
                title = "$label · ${fmt.format(Date(f.lastModified()))}"
            )
        }
    }

    fun count(context: Context): Int = errorFiles(context)?.size ?: 0

    /** Contenido completo de un registro para mostrarlo en un diálogo. */
    fun read(entry: Entry): String = runCatching { entry.file.readText() }
        .getOrElse { "No se pudo leer el registro: ${it.message ?: it.javaClass.simpleName}" }

    /** Borra todos los registros. Devuelve cuántos se borraron. */
    fun clear(context: Context): Int {
        val files = errorFiles(context) ?: return 0
        var deleted = 0
        files.forEach { if (runCatching { it.delete() }.getOrDefault(false)) deleted++ }
        return deleted
    }

    /** Vuelca todos los registros concatenados para exportar por el canal de logs CAN existente. */
    fun buildExport(context: Context): String {
        val entries = list(context)
        if (entries.isEmpty()) return "No hay registros de error."
        return buildString {
            appendLine("APP ERROR LOG EXPORT — ${entries.size} registro(s)")
            appendLine("=".repeat(48))
            entries.forEach { e ->
                appendLine()
                appendLine("### ${e.title} (${e.file.name})")
                appendLine(read(e))
                appendLine("-".repeat(48))
            }
        }
    }
}
