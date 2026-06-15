package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.core.common.AlertUtils
import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

object CanBusDiagnosticLogger {

    data class SessionState(
        val active: Boolean = false,
        val fileName: String? = null,
        val exportStatus: String? = null
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CanBusDiagnosticLogger").apply { isDaemon = true }
    }
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    @Volatile
    private var acceptingEvents = false
    
    val isAcceptingEvents: Boolean get() = acceptingEvents

    private var appContext: Context? = null
    private var currentFile: File? = null
    private var writer: BufferedWriter? = null

    fun startSession(context: Context, silent: Boolean = false) {
        if (acceptingEvents) return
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
            val file = File(logDir, "canbus_${FILE_DATE_FORMAT.format(Date())}.txt")
            currentFile = file
            writer = file.bufferedWriter()
            _state.value = SessionState(active = true, fileName = file.name)
            writeLine("SESSION_START")
            writeLine("SESSION_MODE passive_read_only=true rawCanWrite=false rawUartAccess=false")
            writeSessionContext(contextApp)
            JancarCanBusClient.captureSnapshot()
            JancarCarServiceClient.captureSnapshot()
            JancarMediaSourceClient.captureSnapshot()
        }
    }

    fun stopSession() {
        if (!acceptingEvents) return
        acceptingEvents = false
        com.ruben.launcherruby.core.common.AlertUtils.show(appContext, "Registro CAN Detenido")
        executor.execute {
            writeLine("SESSION_STOP_MANUAL")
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
        val uri = preferredTreeUri(context) ?: return DEFAULT_DESTINATION_LABEL
        return "Carpeta elegida: ${uri.lastPathSegment ?: uri}"
    }

    fun requiresLegacyWritePermission(context: Context): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            preferredTreeUri(context) == null &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED

    fun log(event: String) {
        if (!acceptingEvents) return
        executor.execute { writeLine(event) }
    }

    fun exportDiagnosticSnapshot(context: Context, content: String): String =
        runCatching {
            val contextApp = context.applicationContext
            val logDir = File(contextApp.filesDir, LOG_DIR).apply { mkdirs() }
            pruneOldLogs(logDir)
            val file = File(logDir, "diagnostic_${FILE_DATE_FORMAT.format(Date())}.txt")
            file.writeText(content)
            exportToDownloads(contextApp, file)
        }.getOrElse { error ->
            "Error al exportar diagnóstico: ${error.message ?: error.javaClass.simpleName}"
        }

    private fun writeLine(event: String) {
        val currentWriter = writer ?: return
        runCatching {
            currentWriter.append(LINE_DATE_FORMAT.format(Date()))
            currentWriter.append(' ')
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
            currentWriter.flush()
        }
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
    }

    private fun closeWriter() {
        runCatching { writer?.flush() }
        runCatching { writer?.close() }
        writer = null
    }

    private fun pruneOldLogs(logDir: File) {
        val logs = logDir.listFiles { file ->
            file.isFile && file.name.startsWith("canbus_") && file.name.endsWith(".txt")
        }?.sortedByDescending { it.lastModified() } ?: return

        logs.drop(MAX_LOG_FILES - 1).forEach { file ->
            runCatching { file.delete() }
        }
    }

    private fun exportToDownloads(context: Context, source: File): String =
        runCatching {
            val preferredTree = preferredTreeUri(context)
            if (preferredTree != null) {
                exportToTree(context, preferredTree, source)
                return@runCatching "Guardado en carpeta elegida"
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStoreExporter.exportWithMediaStore(context, source)
            } else {
                exportLegacy(context, source)
            }
            "Guardado en Descargas/BlackBird/CanBusLogs"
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
        pruneTreeLogs(context, treeUri)
    }

    private fun pruneTreeLogs(context: Context, treeUri: Uri) {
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
                if (name.startsWith("canbus_") && name.endsWith(".txt")) {
                    logs += Triple(cursor.getString(idColumn), name, cursor.getLong(modifiedColumn))
                }
            }
        }
        logs.sortedByDescending { it.third }
            .drop(MAX_LOG_FILES)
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
    private const val MAX_LOG_FILES = 10
    private const val MAX_EVENT_LENGTH = 1_000
    private const val PREFS_NAME = "canbus_diagnostic_logger"
    private const val KEY_EXPORT_TREE_URI = "export_tree_uri"
    private const val DEFAULT_DESTINATION_LABEL = "Descargas/BlackBird/CanBusLogs"
    private val FILE_DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
    private val LINE_DATE_FORMAT = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
}

@RequiresApi(Build.VERSION_CODES.Q)
private object MediaStoreExporter {
    private const val MIME_TYPE_TEXT = "text/plain"
    private const val DOWNLOAD_RELATIVE_PATH = "Download/BlackBird/CanBusLogs"
    private const val MAX_LOG_FILES = 10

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
