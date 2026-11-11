package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.Manifest
import android.content.ContentUris
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import java.io.File
import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor
import java.io.IOException

private val AUXILIARY_LOG_PREFIXES = listOf("diagnostic_", "oem_logcat_", "frames_", "bl-obd-")

/** Owns destination validation, verified exports and retention; never the session writer. */
internal object DiagnosticLogStorage {
    private val providerCalls = IsolatedBlockingCallExecutor("DiagnosticProvider", threads = 2)

    suspend fun <T : Any> withProviderIo(block: () -> T): T =
        providerCalls.run(10_000L, block = block)
            ?: throw IOException("El proveedor de archivos no responde o está ocupado")

    data class TreeDestinationStatus(
        val uri: Uri,
        val available: Boolean,
        val label: String,
        val reason: String? = null
    )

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

    @WorkerThread
    fun exportDestinationLabel(context: Context): String {
        val status = preferredTreeStatus(context) ?: return DEFAULT_DESTINATION_LABEL
        return if (status.available) {
            "Carpeta elegida: ${status.label}"
        } else {
            "Carpeta elegida no accesible: ${status.label} (${status.reason ?: "sin detalle"})"
        }
    }

    suspend fun requiresLegacyWritePermission(context: Context): Boolean {
        return try {
            withProviderIo {
                Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                        PackageManager.PERMISSION_GRANTED && preferredTreeStatus(context)?.available != true
            }
        } catch (_: IOException) {
            // An inaccessible SAF URI still needs permission for the Downloads fallback.
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
        }
    }

    fun pruneOldLogs(logDir: File, protectInterrupted: Boolean = false) {
        val logs = logDir.listFiles { file ->
            file.isFile && file.name.startsWith("canbus_") && file.name.endsWith(".txt")
        } ?: return
        val byName = logs.associateBy { it.name }
        selectDiagnosticFilesToDelete(
            files = logs.map { file ->
                val protectFromPruning = if (!protectInterrupted || file.name.endsWith("_autosave.txt")) {
                    false
                } else {
                    runCatching {
                        file.useLines { lines ->
                            classifyDiagnosticSession(lines).protectsLocalCopy
                        }
                    }.getOrDefault(false)
                }
                DiagnosticLogFile(file.name, file.lastModified(), protectFromPruning)
            },
            completedLimit = MAX_LOG_FILES,
            autosaveLimit = MAX_AUTOSAVE_FILES
        ).forEach { candidate -> runCatching { byName[candidate.name]?.delete() } }
    }

    @WorkerThread
    fun pruneAuxiliaryLogs(logDir: File, prefix: String, preserveFileName: String? = null) {
        require(prefix in AUXILIARY_LOG_PREFIXES) { "Categoría de diagnóstico auxiliar desconocida" }
        val logs = logDir.listFiles { file ->
            file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".txt")
        }?.sortedByDescending { it.lastModified() }.orEmpty()
        val preserved = (logs.take(1) + logs.filter { it.name == preserveFileName }).toSet()
        var remainingFiles = MAX_LOG_FILES - preserved.size
        var remainingBytes = MAX_AUXILIARY_BYTES - preserved.sumOf { it.length() }
        logs.filterNot { it in preserved }.forEach { file ->
            val bytes = file.length()
            if (remainingFiles > 0 && bytes <= remainingBytes) {
                remainingFiles--
                remainingBytes -= bytes
            } else {
                runCatching { file.delete() }
            }
        }
    }

    @WorkerThread
    fun ensureCanCapacity(logDir: File) {
        val protectedCount = logDir.listFiles { file ->
            file.isFile && file.name.startsWith("canbus_") && file.name.endsWith(".txt") &&
                !file.name.endsWith("_autosave.txt")
        }?.count { file ->
            runCatching { file.useLines { classifyDiagnosticSession(it).protectsLocalCopy } }.getOrDefault(true)
        } ?: 0
        check(protectedCount < MAX_LOG_FILES) {
            "Hay $protectedCount registros CAN pendientes de guardar; libera o exporta los registros antes de grabar"
        }
        check(logDir.usableSpace >= MIN_CAN_FREE_BYTES) {
            "Espacio interno insuficiente para grabar CAN; se necesitan al menos 16 MiB libres"
        }
    }

    fun deleteCheckpointCopies(
        context: Context,
        checkpointName: String,
        finalExport: DiagnosticExportResult
    ) {
        if (finalExport.destination == DiagnosticExportDestination.PREFERRED && !finalExport.usedFallback) {
            runCatching {
                preferredTreeStatus(context)?.takeIf { it.available }?.let { tree ->
                    findTreeChild(context, tree.uri, checkpointName)?.let { uri ->
                        DocumentsContract.deleteDocument(context.contentResolver, uri)
                    }
                }
            }.onFailure { android.util.Log.w("DiagnosticLogStorage", "No se pudo limpiar el checkpoint SAF", it) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { MediaStoreExporter.deleteByName(context, checkpointName) }
        } else if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            deleteLegacyCheckpoint(checkpointName)
        }
    }

    @Suppress("DEPRECATION", "kotlin:S5324")
    private fun deleteLegacyCheckpoint(checkpointName: String) {
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        runCatching {
            val checkpoint = File(downloadDir, "BlackBird/CanBusLogs/$checkpointName")
            if (!checkpoint.delete() && checkpoint.exists()) {
                android.util.Log.w("CanBusDiagnosticLogger", "No se pudo borrar $checkpointName")
            }
        }
    }

    @WorkerThread
    // Dedicated logger/export executors also enter here; a dispatcher cannot serialize those callers.
    @Synchronized
    fun export(
        context: Context,
        source: File,
        preferredTree: TreeDestinationStatus? = preferredTreeStatus(context)
    ): DiagnosticExportResult {
        val preferredConfigured = preferredTree != null
        var preferredFailure: String? = null

        if (preferredTree?.available == true) {
            val preferredResult = runCatching {
                exportToTree(context, preferredTree.uri, source)
                DiagnosticExportResult(
                    success = true,
                    verified = true,
                    destination = DiagnosticExportDestination.PREFERRED,
                    usedFallback = false,
                    preferredConfigured = true,
                    message = "Guardado y verificado en carpeta elegida: ${preferredTree.label}"
                )
            }
            preferredResult.getOrNull()?.let { return it }
            preferredFailure = preferredResult.exceptionOrNull()?.let(::errorMessage)
        } else if (preferredTree != null) {
            preferredFailure = preferredTree.reason ?: "destino no accesible"
        }

        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStoreExporter.exportWithMediaStore(context, source)
            } else {
                exportLegacy(context, source)
            }
            val message = if (preferredConfigured) {
                "USB no disponible (${preferredFailure ?: "error de escritura"}); " +
                    "guardado y verificado en Descargas/BlackBird/CanBusLogs"
            } else {
                "Guardado y verificado en Descargas/BlackBird/CanBusLogs"
            }
            DiagnosticExportResult(
                success = true,
                verified = true,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = preferredConfigured,
                preferredConfigured = preferredConfigured,
                message = message
            )
        }.getOrElse { error ->
            DiagnosticExportResult(
                success = false,
                verified = false,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = preferredConfigured,
                preferredConfigured = preferredConfigured,
                message = "Error al exportar: ${errorMessage(error)}"
            )
        }
    }

    private fun errorMessage(error: Throwable): String =
        error.message ?: error.javaClass.simpleName

    fun exportObdTrace(context: Context, traceContent: String): DiagnosticExportResult {
        val preferred = preferredTreeStatus(context)
        val preferredConfigured = preferred != null
        return try {
            val dir = File(context.filesDir, "CanBusLogs").apply { mkdirs() }
            val file = File(dir, "bl-obd-${System.currentTimeMillis()}.txt")
            file.writeText(traceContent)
            val result = export(context.applicationContext, file, preferred)
            pruneAuxiliaryLogs(dir, "bl-obd-", file.name)
            result
        } catch (error: Throwable) {
            if (error is java.util.concurrent.CancellationException) throw error
            DiagnosticExportResult(
                success = false,
                verified = false,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = preferredConfigured,
                preferredConfigured = preferredConfigured,
                message = "Error al exportar OBD: ${errorMessage(error)}"
            )
        }
    }

    fun preferredTreeUri(context: Context): Uri? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_EXPORT_TREE_URI, null)
            ?.let(Uri::parse)

    fun preferredTreeStatus(context: Context): TreeDestinationStatus? {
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
        val existing = findTreeChild(context, treeUri, source.name)
        val destination = existing ?: checkNotNull(
            DocumentsContract.createDocument(resolver, parentUri, "text/plain", source.name)
        ) { "No se pudo crear el archivo en la carpeta elegida" }
        try {
            checkNotNull(resolver.openOutputStream(destination, "wt")) { "No se pudo abrir el destino" }.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            }
            val destinationBytes = queryDocumentSize(resolver, destination)
                ?: resolver.openFileDescriptor(destination, "r")?.use { it.statSize.takeIf { size -> size >= 0L } }
            val sourceBytes = source.length()
            check(hasVerifiedByteCount(sourceBytes, destinationBytes)) {
                "Verificación SAF fallida: origen=$sourceBytes destino=${destinationBytes ?: "desconocido"}"
            }
        } catch (error: Exception) {
            if (existing == null) runCatching { DocumentsContract.deleteDocument(resolver, destination) }
            throw error
        }

        // Retention is best-effort once the copy is verified; a listing failure cannot trigger another export.
        runCatching {
            val destinationId = DocumentsContract.getDocumentId(destination)
            when {
                source.name.startsWith("performance_") -> pruneTreeLogs(context, treeUri, "performance_", PERF_TREE_LOG_FILES, destinationId)
                source.name.startsWith("canbus_") -> pruneCanTreeLogs(context, treeUri, destinationId)
                else -> AUXILIARY_LOG_PREFIXES.firstOrNull { source.name.startsWith(it) }?.let { prefix ->
                    pruneTreeLogs(context, treeUri, prefix, MAX_LOG_FILES, destinationId)
                }
            }
        }.onFailure { android.util.Log.w("DiagnosticLogStorage", "No se pudo aplicar la retención SAF", it) }
    }

    private fun findTreeChild(context: Context, treeUri: Uri, name: String): Uri? {
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        return resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            var match: Uri? = null
            while (match == null && cursor.moveToNext()) {
                if (cursor.getString(nameColumn) == name) {
                    match = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        cursor.getString(idColumn)
                    )
                }
            }
            match
        }
    }

    private fun queryDocumentSize(resolver: ContentResolver, uri: Uri): Long? =
        resolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) null else cursor.getLong(0)
        }

    private fun listTreeLogs(context: Context, treeUri: Uri, prefix: String): List<Triple<String, String, Long>> {
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val documents = mutableListOf<Triple<String, String, Long>>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val modifiedColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameColumn)
                if (name.startsWith(prefix) && name.endsWith(".txt")) {
                    documents += Triple(cursor.getString(idColumn), name, cursor.getLong(modifiedColumn))
                }
            }
        }
        return documents
    }

    private fun pruneTreeLogs(context: Context, treeUri: Uri, prefix: String, keep: Int, preserveId: String) {
        listTreeLogs(context, treeUri, prefix)
            .sortedWith(compareByDescending<Triple<String, String, Long>> { it.first == preserveId }.thenByDescending { it.third })
            .drop(keep)
            .forEach { (documentId, _, _) -> deleteTreeDocument(context, treeUri, documentId) }
    }

    private fun pruneCanTreeLogs(context: Context, treeUri: Uri, preserveId: String) {
        val documents = listTreeLogs(context, treeUri, "canbus_")
        val idsByName = documents.associate { it.second to it.first }
        selectDiagnosticFilesToDelete(
            files = documents.map { DiagnosticLogFile(it.second, it.third, it.first == preserveId) },
            completedLimit = MAX_LOG_FILES,
            autosaveLimit = MAX_AUTOSAVE_FILES
        ).forEach { candidate ->
            idsByName[candidate.name]?.takeUnless { it == preserveId }
                ?.let { deleteTreeDocument(context, treeUri, it) }
        }
    }

    private fun deleteTreeDocument(context: Context, treeUri: Uri, documentId: String) {
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, documentUri) }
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
        check(destinationDir.isDirectory) { "No se pudo crear la carpeta de Descargas" }
        val destination = source.copyTo(File(destinationDir, source.name), overwrite = true)
        check(hasVerifiedByteCount(source.length(), destination.length())) {
            "Verificación de Descargas fallida: origen=${source.length()} destino=${destination.length()}"
        }
        pruneOldLogs(destinationDir)
        AUXILIARY_LOG_PREFIXES.firstOrNull { source.name.startsWith(it) }?.let { prefix ->
            pruneAuxiliaryLogs(destinationDir, prefix, source.name)
        }
    }

    private const val MAX_LOG_FILES = 96
    private const val MAX_AUXILIARY_BYTES = 64L * 1024L * 1024L
    private const val MIN_CAN_FREE_BYTES = 16L * 1024L * 1024L
    private const val MAX_AUTOSAVE_FILES = 12
    private const val PERF_TREE_LOG_FILES = 10   // agreed retention for performance_* on USB
    private const val PREFS_NAME = "canbus_diagnostic_logger"
    private const val KEY_EXPORT_TREE_URI = "export_tree_uri"
    private const val DEFAULT_DESTINATION_LABEL = "Descargas/BlackBird/CanBusLogs"
}

@RequiresApi(Build.VERSION_CODES.Q)
private object MediaStoreExporter {
    private const val MIME_TYPE_TEXT = "text/plain"
    private const val DOWNLOAD_RELATIVE_PATH = "Download/BlackBird/CanBusLogs"
    private const val MAX_LOG_FILES = 96

    fun exportWithMediaStore(context: Context, source: File) {
        val resolver = context.contentResolver
        deleteByName(context, source.name)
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
            val destinationBytes = resolver.query(
                uri,
                arrayOf(MediaStore.Downloads.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst() || cursor.isNull(0)) null else cursor.getLong(0)
            }
            check(hasVerifiedByteCount(source.length(), destinationBytes)) {
                "Verificación MediaStore fallida: origen=${source.length()} " +
                    "destino=${destinationBytes ?: "desconocido"}"
            }
            pruneMediaStoreLogs(context, ContentUris.parseId(uri))
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    fun deleteByName(context: Context, name: String) {
        val resolver = context.contentResolver
        val selection = "${MediaStore.Downloads.RELATIVE_PATH}=? AND " +
            "${MediaStore.Downloads.DISPLAY_NAME}=?"
        val selectionArgs = arrayOf("$DOWNLOAD_RELATIVE_PATH/", name)
        resolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, selection, selectionArgs)
    }

    private fun pruneMediaStoreLogs(context: Context, preserveId: Long) {
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.DATE_ADDED
        )
        val selection = "${MediaStore.Downloads.RELATIVE_PATH}=?"
        val selectionArgs = arrayOf("$DOWNLOAD_RELATIVE_PATH/")
        val documents = mutableListOf<Triple<Long, String, Long>>()
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Downloads.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_ADDED)
            while (cursor.moveToNext()) {
                documents += Triple(
                    cursor.getLong(idColumn),
                    cursor.getString(nameColumn),
                    cursor.getLong(dateColumn)
                )
            }
        }
        val idsByName = documents.associate { it.second to it.first }
        val canDeletes = selectDiagnosticFilesToDelete(
            files = documents.filter { it.second.startsWith("canbus_") }
                .map { DiagnosticLogFile(it.second, it.third, it.first == preserveId) },
            completedLimit = MAX_LOG_FILES,
            autosaveLimit = MAX_AUTOSAVE_FILES
        )
        val perfDeletes = documents.filter { it.second.startsWith("performance_") }
            .sortedWith(compareByDescending<Triple<Long, String, Long>> { it.first == preserveId }.thenByDescending { it.third })
            .drop(MAX_PERFORMANCE_FILES)
            .map { DiagnosticLogFile(it.second, it.third) }
        val auxiliaryDeletes = AUXILIARY_LOG_PREFIXES.flatMap { prefix ->
            documents.filter { it.second.startsWith(prefix) && it.second.endsWith(".txt") }
                .sortedWith(compareByDescending<Triple<Long, String, Long>> { it.first == preserveId }.thenByDescending { it.third })
                .drop(MAX_LOG_FILES)
                .map { DiagnosticLogFile(it.second, it.third) }
        }
        (canDeletes + perfDeletes + auxiliaryDeletes).forEach { candidate ->
            idsByName[candidate.name]?.takeUnless { it == preserveId }?.let { id ->
                val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    .buildUpon()
                    .appendPath(id.toString())
                    .build()
                resolver.delete(uri, null, null)
            }
        }
    }

    private const val MAX_AUTOSAVE_FILES = 12
    private const val MAX_PERFORMANCE_FILES = 10
}
