package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.core.diagnostics.DiagnosticEventCounter
import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedWriter
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

object CanBusDiagnosticLogger {

    data class SessionState(
        val active: Boolean = false,
        val fileName: String? = null,
        val exportStatus: String? = null
    )

    private data class TreeDestinationStatus(
        val uri: Uri,
        val available: Boolean,
        val label: String,
        val reason: String? = null
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CanBusDiagnosticLogger").apply { isDaemon = true }
    }
    private val backupScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "CanBusDiagnosticAutoBackup").apply { isDaemon = true }
    }
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    @Volatile
    private var acceptingEvents = false
    @Volatile
    private var sessionSerial = 0L

    @Volatile
    private var backupFuture: ScheduledFuture<*>? = null
    @Volatile
    private var healthFuture: ScheduledFuture<*>? = null
    
    val isAcceptingEvents: Boolean get() = acceptingEvents
    val activeSessionToken: Long get() = sessionSerial

    private var appContext: Context? = null
    private var currentFile: File? = null
    private var writer: BufferedWriter? = null

    // Flush por lotes (líneas o intervalo) en vez de flush por cada línea. El flush por línea
    // generaba I/O continuo en la eMMC lenta de la radio (justo el jank que PerfProbe quiere medir).
    // Solo se tocan desde el hilo del executor, así que no necesitan sincronización.
    private var linesSinceFlush = 0
    private var lastFlushAtMs = 0L
    // Reloj monotónico de la sesión: el RTC de la unidad puede estar mal (los logs salen con fecha
    // falsa), pero elapsedRealtime nunca retrocede, así que el delta entre líneas siempre es fiable.
    private var sessionStartElapsedMs = 0L
    private val eventCounter = DiagnosticEventCounter()

    fun startSession(context: Context, silent: Boolean = false) {
        if (acceptingEvents) return
        sessionSerial++
        acceptingEvents = true
        appContext = context.applicationContext
        if (!silent) {
            com.ruben.launcherruby.core.common.AlertUtils.show(appContext, "Registro CAN Activado")
        }
        executor.execute {
            closeWriter()
            val contextApp = appContext ?: return@execute
            val logDir = File(contextApp.filesDir, LOG_DIR).apply { mkdirs() }
            pruneOldLogs(logDir)
            val file = File(logDir, "canbus_${LocalDateTime.now().format(FILE_DATE_FORMAT)}.txt")
            currentFile = file
            writer = file.bufferedWriter()
            sessionStartElapsedMs = SystemClock.elapsedRealtime()
            eventCounter.reset()
            JancarCanBusClient.resetDiagnosticLogGates()
            JancarCarServiceClient.resetDiagnosticLogGate()
            _state.value = SessionState(active = true, fileName = file.name)
            writeLine("SESSION_START")
            writeLine("SESSION_MODE passive_read_only=true rawCanWrite=false rawUartAccess=false")
            writeSessionContext(contextApp)
            JancarCanBusClient.captureSnapshot()
            JancarCarServiceClient.captureSnapshot()
            JancarMediaSourceClient.captureSnapshot()
            // Una radio estable no emite cambios, así que su poll por-cambio puede no registrar
            // nada en toda la sesión. Volcamos el snapshot actual incondicionalmente al arrancar
            // y pedimos un refresco para que los cambios posteriores sí queden registrados.
            JancarRadioClient.logSnapshotToCan()
            JancarRadioClient.captureSnapshot()
            if (acceptingEvents) schedulePeriodicBackups()
        }
    }

    fun stopSession(silent: Boolean = false, onExport: ((Boolean) -> Unit)? = null) {
        if (!acceptingEvents) {
            onExport?.let { cb -> mainHandler.post { cb(false) } }
            return
        }
        acceptingEvents = false
        cancelPeriodicBackups()
        cancelHealthSummaries()
        // silent=true when stopped jointly from Home, so only one final confirmation shows.
        if (!silent) com.ruben.launcherruby.core.common.AlertUtils.show(appContext, "Registro CAN Detenido")
        executor.execute {
            writeLine("SESSION_STOP_MANUAL")
            writeLine(buildSessionSummary())
            closeWriter()
            val source = currentFile
            val context = appContext
            val exportStatus = if (source != null && context != null) {
                exportToDownloads(context, source)
            } else {
                "No se encontró el archivo de sesión"
            }
            _state.value = SessionState(
                active = false,
                fileName = source?.name,
                exportStatus = exportStatus
            )
            // Report real success so a joint caller's confirmation reflects CAN too.
            onExport?.let { cb ->
                val ok = !exportStatus.startsWith("Error") && !exportStatus.startsWith("No se")
                mainHandler.post { cb(ok) }
            }
        }
    }

    fun setExportFolder(context: Context, treeUri: Uri) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_EXPORT_TREE_URI, treeUri.toString())
            .apply()
    }

    fun useDefaultExportFolder(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_EXPORT_TREE_URI)
            .apply()
    }

    fun exportDestinationLabel(context: Context): String {
        val status = preferredTreeStatus(context) ?: return DEFAULT_DESTINATION_LABEL
        return if (status.available) {
            "Carpeta elegida: ${status.label}"
        } else {
            "Carpeta elegida no accesible: ${status.label} (${status.reason ?: "sin detalle"})"
        }
    }

    fun requiresLegacyWritePermission(context: Context): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            // Real availability, not just a saved URI: a removed/inaccessible SAF
            // folder must fall back to the legacy Downloads path, which needs the
            // permission. Checking only preferredTreeUri != null skipped that.
            preferredTreeStatus(context)?.available != true &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED

    fun log(event: String) {
        if (!acceptingEvents) return
        executor.execute { writeLine(event) }
    }

    /**
     * Vacía a disco lo que haya en el buffer. Pensado para eventos críticos donde la radio puede
     * perder corriente de inmediato (p. ej. ACC OFF): con el flush por lotes, las últimas líneas
     * podrían quedarse en memoria y perderse en un corte. No-op si no hay sesión activa.
     */
    fun flushNow() {
        if (!acceptingEvents) return
        executor.execute { flushWriter() }
    }

    fun exportDiagnosticSnapshot(context: Context, content: String): String =
        runCatching {
            val contextApp = context.applicationContext
            val logDir = File(contextApp.filesDir, LOG_DIR).apply { mkdirs() }
            pruneOldLogs(logDir)
            val file = File(logDir, "diagnostic_${LocalDateTime.now().format(FILE_DATE_FORMAT)}.txt")
            file.writeText(content)
            exportToDownloads(contextApp, file)
        }.getOrElse { error ->
            "Error al exportar diagnóstico: ${error.message ?: error.javaClass.simpleName}"
        }

    /**
     * Export an already-written file to the user's chosen SAF/MediaStore/Downloads
     * destination, reusing this logger's resolved destination chain. Lets the
     * temporary PerfProbe share the USB target without duplicating export logic or
     * touching CAN's own filename/retention. Returns a human-readable status.
     */
    fun exportFileToDestination(context: Context, file: File): String =
        exportToDownloads(context.applicationContext, file)

    private fun writeLine(event: String) {
        val currentWriter = writer ?: return
        runCatching {
            eventCounter.record(event)
            currentWriter.append(LocalDateTime.now().format(LINE_DATE_FORMAT))
            currentWriter.append(" +")
            currentWriter.append((SystemClock.elapsedRealtime() - sessionStartElapsedMs).toString())
            currentWriter.append("ms ")
            val limit = minOf(event.length, MAX_EVENT_LENGTH)
            for (i in 0 until limit) {
                val c = event[i]
                if (c == '\n' || c == '\r') {
                    currentWriter.append(' ')
                } else {
                    currentWriter.append(c)
                }
            }
            currentWriter.appendLine()
            maybeFlush(currentWriter)
        }
    }

    private fun maybeFlush(currentWriter: BufferedWriter) {
        linesSinceFlush++
        val now = SystemClock.elapsedRealtime()
        if (linesSinceFlush >= FLUSH_LINE_THRESHOLD ||
            now - lastFlushAtMs >= FLUSH_INTERVAL_MS
        ) {
            currentWriter.flush()
            linesSinceFlush = 0
            lastFlushAtMs = now
        }
    }

    private fun flushWriter() {
        runCatching { writer?.flush() }
        linesSinceFlush = 0
        lastFlushAtMs = SystemClock.elapsedRealtime()
    }

    private fun writeSessionContext(context: Context) {
        val packageInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val versionName = packageInfo?.versionName ?: "--"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo?.longVersionCode?.toString()
        } else {
            @Suppress("DEPRECATION")
            packageInfo?.versionCode?.toString()
        } ?: "--"

        writeLine(
            "SESSION_CONTEXT package=${context.packageName} versionName=$versionName " +
                "versionCode=$versionCode sdk=${Build.VERSION.SDK_INT} " +
                "manufacturer=${Build.MANUFACTURER} model=${Build.MODEL} device=${Build.DEVICE}"
        )
        writeLine(
            "SESSION_JANCAR canConnected=${JancarCanBusClient.state.value.connected} " +
                "icarConnected=${JancarCarServiceClient.state.value.connected} " +
                "mediaSource=${JancarMediaSourceClient.source.value} " +
                "mediaSourceName=${JancarMediaSourceClient.sourceName(JancarMediaSourceClient.source.value)}"
        )
        writeLine(
            "SESSION_DESTINATION value=${exportDestinationLabel(context).replace(' ', '_')}"
        )
    }

    private fun closeWriter() {
        flushWriter()
        runCatching { writer?.close() }
        writer = null
    }

    private fun schedulePeriodicBackups() {
        cancelPeriodicBackups()
        scheduleHealthSummaries()
        // scheduleWithFixedDelay: el siguiente backup empieza DESPUÉS de que el anterior
        // termine, no a intervalos fijos desde el inicio. Así Android no ejecuta varias
        // copias acumuladas al salir del estado cached (scheduleAtFixedRate acumula debt).
        backupFuture = backupScheduler.scheduleWithFixedDelay(
            {
                if (!acceptingEvents) return@scheduleWithFixedDelay
                executor.execute { exportActiveSnapshot("AUTO_BACKUP") }
            },
            AUTO_BACKUP_INTERVAL_MINUTES,
            AUTO_BACKUP_INTERVAL_MINUTES,
            TimeUnit.MINUTES
        )
    }

    private fun cancelPeriodicBackups() {
        backupFuture?.cancel(false)
        backupFuture = null
    }

    private fun scheduleHealthSummaries() {
        cancelHealthSummaries()
        healthFuture = backupScheduler.scheduleWithFixedDelay(
            {
                if (!acceptingEvents) return@scheduleWithFixedDelay
                executor.execute { writeHealthSummary() }
            },
            HEALTH_SUMMARY_INTERVAL_SECONDS,
            HEALTH_SUMMARY_INTERVAL_SECONDS,
            TimeUnit.SECONDS
        )
    }

    private fun cancelHealthSummaries() {
        healthFuture?.cancel(false)
        healthFuture = null
    }

    private fun writeHealthSummary() {
        val now = SystemClock.elapsedRealtime()
        val can = JancarCanBusClient.state.value
        val icar = JancarCarServiceClient.state.value
        val radio = JancarRadioClient.snapshot.value
        val callbacks = JancarCanBusClient.callbackDiagnostics().toDiagnosticLines().joinToString(",")
        writeLine(
            "HEALTH_SUMMARY canConnected=${can.connected} dashboardAgeMs=${age(now, can.lastDashboardAtMs)} " +
                "cabinAgeMs=${age(now, can.lastCabinAtMs)} icarConnected=${icar.connected} " +
                "icarAgeMs=${age(now, icar.lastSampleAtMs)} mediaSource=${JancarMediaSourceClient.source.value} " +
                "radioFreq=${radio.freqRaw} fileBytes=${currentFile?.length() ?: 0L} callbacks=$callbacks"
        )
    }

    private fun buildSessionSummary(): String {
        val durationMs = (SystemClock.elapsedRealtime() - sessionStartElapsedMs).coerceAtLeast(0L)
        return "SESSION_SUMMARY durationMs=$durationMs fileBytes=${currentFile?.length() ?: 0L} " +
            "events=${eventCounter.summary()}"
    }

    private fun age(nowMs: Long, eventMs: Long): String =
        if (eventMs <= 0L) "--" else (nowMs - eventMs).coerceAtLeast(0L).toString()

    private fun exportActiveSnapshot(reason: String) {
        if (!acceptingEvents) return
        val context = appContext ?: return
        val source = currentFile ?: return
        val snapshot = createBackupSnapshotFile(context, source)
        val exportStatus = runCatching {
            writeLine(reason)
            flushWriter()
            source.copyTo(snapshot, overwrite = true)
            exportToDownloads(context, snapshot)
        }.getOrElse { error ->
            "Error en copia automática: ${error.message ?: error.javaClass.simpleName}"
        }
        val success = !exportStatus.startsWith("Error", ignoreCase = true)
        writeLine(
            "AUTO_BACKUP_RESULT success=$success bytes=${source.length()} " +
                "status=${exportStatus.replace(' ', '_')}"
        )
        flushWriter()
        runCatching { snapshot.delete() }
        _state.update { it.copy(exportStatus = "Copia automática: $exportStatus") }
    }

    private fun createBackupSnapshotFile(context: Context, source: File): File {
        val backupDir = File(context.cacheDir, "CanBusLogBackups").apply { mkdirs() }
        val backupName = "${source.nameWithoutExtension}_autosave_${LocalDateTime.now().format(FILE_DATE_FORMAT)}.txt"
        return File(backupDir, backupName)
    }

    private fun pruneOldLogs(logDir: File) {
        val logs = logDir.listFiles { file ->
            file.isFile && file.name.startsWith("canbus_") && file.name.endsWith(".txt")
        }?.sortedByDescending { it.lastModified() } ?: return

        logs.drop(MAX_LOG_FILES).forEach { file ->
            runCatching { file.delete() }
        }
    }

    private fun exportToDownloads(context: Context, source: File): String =
        runCatching {
            val preferredTree = preferredTreeStatus(context)
            if (preferredTree?.available == true) {
                exportToTree(context, preferredTree.uri, source)
                return@runCatching "Guardado en carpeta elegida"
            } else if (preferredTree != null) {
                writeLine(
                    "EXPORT_DESTINATION_INVALID label=${preferredTree.label} " +
                        "reason=${preferredTree.reason ?: "unknown"} fallback=downloads"
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStoreExporter.exportWithMediaStore(context, source)
            } else {
                exportLegacy(context, source)
            }
            if (preferredTree == null) {
                "Guardado en Descargas/BlackBird/CanBusLogs"
            } else {
                "Carpeta elegida no accesible (${preferredTree.reason ?: "sin detalle"}); " +
                    "guardado en Descargas/BlackBird/CanBusLogs"
            }
        }.getOrElse { error ->
            val fallback = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStoreExporter.exportWithMediaStore(context, source)
                } else {
                    exportLegacy(context, source)
                }
                "Carpeta elegida no disponible; guardado en Descargas"
            }.getOrNull()
            fallback ?: "Error al exportar: ${error.message ?: error.javaClass.simpleName}"
        }

    private fun preferredTreeUri(context: Context): Uri? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_EXPORT_TREE_URI, null)
            ?.let(Uri::parse)

    private fun preferredTreeStatus(context: Context): TreeDestinationStatus? {
        val uri = preferredTreeUri(context) ?: return null
        val fallbackLabel = uri.lastPathSegment ?: uri.toString()
        return runCatching {
            resolvePreferredTreeStatus(context.contentResolver, uri, fallbackLabel)
        }.getOrElse { error ->
            TreeDestinationStatus(
                uri = uri,
                available = false,
                label = fallbackLabel,
                reason = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun resolvePreferredTreeStatus(
        resolver: ContentResolver,
        uri: Uri,
        fallbackLabel: String
    ): TreeDestinationStatus {
        if (!resolver.hasPersistedWritePermission(uri)) {
            return TreeDestinationStatus(
                uri = uri,
                available = false,
                label = fallbackLabel,
                reason = "sin permiso persistente"
            )
        }

        val treeDocumentId = DocumentsContract.getTreeDocumentId(uri)
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(uri, treeDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        return resolver.query(documentUri, projection, null, null, null)?.use { cursor ->
            statusFromTreeCursor(cursor, uri, fallbackLabel)
        } ?: TreeDestinationStatus(
            uri = uri,
            available = false,
            label = fallbackLabel,
            reason = "sin respuesta del proveedor de archivos"
        )
    }

    private fun ContentResolver.hasPersistedWritePermission(uri: Uri): Boolean =
        persistedUriPermissions.any { permission ->
            permission.uri == uri && permission.isWritePermission
        }

    private fun statusFromTreeCursor(
        cursor: Cursor,
        uri: Uri,
        fallbackLabel: String
    ): TreeDestinationStatus {
        if (!cursor.moveToFirst()) {
            return TreeDestinationStatus(
                uri = uri,
                available = false,
                label = fallbackLabel,
                reason = "carpeta no encontrada"
            )
        }

        val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val label = if (nameIndex >= 0) cursor.getString(nameIndex) ?: fallbackLabel else fallbackLabel
        val mimeType = if (mimeIndex >= 0) cursor.getString(mimeIndex) else null
        return if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
            TreeDestinationStatus(uri = uri, available = true, label = label)
        } else {
            TreeDestinationStatus(
                uri = uri,
                available = false,
                label = label,
                reason = "el destino no es una carpeta"
            )
        }
    }

    private fun exportToTree(context: Context, treeUri: Uri, source: File) {
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId)
        val destination = checkNotNull(
            DocumentsContract.createDocument(resolver, parentUri, "text/plain", source.name)
        ) { "No se pudo crear el archivo en la carpeta elegida" }
        checkNotNull(resolver.openOutputStream(destination)) { "No se pudo abrir el destino" }.use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
        }
        // Prune only files sharing this file's prefix (canbus_, performance_, …) so each
        // category keeps its own quota. Perf keeps the agreed 10; CAN keeps MAX_LOG_FILES.
        val keep = if (source.name.startsWith("performance_")) PERF_TREE_LOG_FILES else MAX_LOG_FILES
        pruneTreeLogs(context, treeUri, "${source.name.substringBefore('_')}_", keep)
    }

    private fun pruneTreeLogs(context: Context, treeUri: Uri, prefix: String, keep: Int) {
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val logs = mutableListOf<Triple<String, String, Long>>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val modifiedColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameColumn)
                if (name.startsWith(prefix) && name.endsWith(".txt")) {
                    logs += Triple(cursor.getString(idColumn), name, cursor.getLong(modifiedColumn))
                }
            }
        }
        logs.sortedByDescending { it.third }
            .drop(keep)
            .forEach { (documentId, _, _) ->
                val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                runCatching { DocumentsContract.deleteDocument(resolver, documentUri) }
            }
    }

    @Suppress("DEPRECATION", "kotlin:S5324")
    private fun exportLegacy(context: Context, source: File) {
        check(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        ) { "Falta permiso de escritura para exportar a Descargas" }

        // API 28 no ofrece MediaStore.Downloads ni scoped storage. El acceso se
        // limita a la carpeta pública de Descargas tras comprobar el permiso.
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val destinationDir = File(downloadDir, "BlackBird/CanBusLogs").apply { mkdirs() }
        source.copyTo(File(destinationDir, source.name), overwrite = true)
        pruneOldLogs(destinationDir)
    }

    private const val LOG_DIR = "CanBusLogs"
    private const val MAX_LOG_FILES = 96
    private const val PERF_TREE_LOG_FILES = 10   // agreed retention for performance_* on USB
    private const val MAX_EVENT_LENGTH = 1_000
    // Flush por lotes para no hacer I/O por línea en la eMMC. NO hay temporizador: el intervalo se
    // comprueba al llegar la SIGUIENTE línea, así que una línea suelta seguida de silencio puede
    // quedar en buffer >2 s. Es aceptable porque los eventos críticos —stop, autosave y ACC OFF
    // (corte normal del coche) vía flushNow— fuerzan flush. El umbral de líneas acota la pérdida
    // por corte abrupto (40 líneas ≈ 3 KB, dentro del buffer de 8 KB).
    private const val FLUSH_LINE_THRESHOLD = 40
    private const val FLUSH_INTERVAL_MS = 2_000L
    private const val AUTO_BACKUP_INTERVAL_MINUTES = 15L
    private const val HEALTH_SUMMARY_INTERVAL_SECONDS = 60L
    private const val PREFS_NAME = "canbus_diagnostic_logger"
    private const val KEY_EXPORT_TREE_URI = "export_tree_uri"
    private const val DEFAULT_DESTINATION_LABEL = "Descargas/BlackBird/CanBusLogs"
    // DateTimeFormatter (no SimpleDateFormat): inmutable y thread-safe. FILE_DATE_FORMAT lo
    // tocan a la vez el hilo del executor (startSession/auto-backup) y el hilo que llama a
    // exportDiagnosticSnapshot; SimpleDateFormat compartido ahí podía corromper el nombre o
    // lanzar excepción (no es thread-safe).
    private val FILE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.US)
    private val LINE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.US)
}

@RequiresApi(Build.VERSION_CODES.Q)
private object MediaStoreExporter {
    private const val MIME_TYPE_TEXT = "text/plain"
    private const val DOWNLOAD_RELATIVE_PATH = "Download/BlackBird/CanBusLogs"
    private const val MAX_LOG_FILES = 96

    fun exportWithMediaStore(context: Context, source: File) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, source.name)
            put(MediaStore.Downloads.MIME_TYPE, MIME_TYPE_TEXT)
            put(MediaStore.Downloads.RELATIVE_PATH, DOWNLOAD_RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = checkNotNull(
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ) { "MediaStore no pudo crear el archivo" }

        try {
            checkNotNull(resolver.openOutputStream(uri)) { "No se pudo abrir el destino" }.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            }
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }, null, null)
            pruneMediaStoreLogs(context)
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    private fun pruneMediaStoreLogs(context: Context) {
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DATE_ADDED
        )
        val selection = "${MediaStore.Downloads.RELATIVE_PATH}=?"
        val selectionArgs = arrayOf("$DOWNLOAD_RELATIVE_PATH/")
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Downloads.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
            var index = 0
            while (cursor.moveToNext()) {
                if (index++ < MAX_LOG_FILES) continue
                val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    .buildUpon()
                    .appendPath(cursor.getLong(idColumn).toString())
                    .build()
                resolver.delete(uri, null, null)
            }
        }
    }
}
