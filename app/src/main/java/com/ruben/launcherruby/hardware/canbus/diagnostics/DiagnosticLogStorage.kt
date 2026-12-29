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
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private val AUXILIARY_LOG_PREFIXES = listOf("diagnostic_", "oem_logcat_", "frames_", "bl-obd-")
private const val MAX_AUTOSAVE_FILES = 12

/** Owns destination validation, verified exports and retention; never the session writer. */
internal object DiagnosticLogStorage {
    private val pinnedFiles = mutableMapOf<File, Int>()
    private val publicationLock = Any()

    fun pin(file: File) = synchronized(pinnedFiles) {
        val key = file.absoluteFile
        pinnedFiles[key] = (pinnedFiles[key] ?: 0) + 1
    }

    fun unpin(file: File) = synchronized(pinnedFiles) {
        val key = file.absoluteFile
        val count = pinnedFiles[key] ?: return@synchronized
        if (count == 1) pinnedFiles.remove(key) else pinnedFiles[key] = count - 1
    }

    fun allocatePinned(directory: File, prefix: String): File = synchronized(pinnedFiles) {
        DiagnosticFileAllocator.createNewFile(directory, prefix).also { pin(it) }
    }

    internal fun isPinned(file: File): Boolean = synchronized(pinnedFiles) { file.absoluteFile in pinnedFiles }

    private fun deleteUnlessPinned(file: File) = synchronized(pinnedFiles) {
        if (file.absoluteFile !in pinnedFiles) runCatching { file.delete() }
        Unit
    }

    private val providerCalls = IsolatedBlockingCallExecutor("DiagnosticProvider", threads = 2)
    // Settings can already occupy both provider workers. Serialize SAF writes even after a timeout.
    private val treeCalls = IsolatedBlockingCallExecutor("DiagnosticTree")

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

    fun configuredDestinationLabel(context: Context): String =
        preferredTreeUri(context)?.let { "Carpeta elegida: ${it.lastPathSegment ?: it}" }
            ?: DEFAULT_DESTINATION_LABEL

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
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return try {
            withProviderIo { preferredTreeStatus(context)?.available != true }
        } catch (_: IOException) {
            // An inaccessible SAF URI still needs permission for the Downloads fallback.
            true
        }
    }

    @WorkerThread
    fun pruneAndEnsureCanCapacity(logDir: File, prefix: String = "canbus_") {
        val protectedByFile = hashMapOf<String, Boolean>()
        pruneOldLogs(logDir, protectInterrupted = true, protectionCache = protectedByFile, prefix = prefix)
        ensureCanCapacity(logDir, protectionCache = protectedByFile, prefix = prefix)
    }

    fun pruneOldLogs(
        logDir: File,
        protectInterrupted: Boolean = false,
        preserveFileName: String? = null,
        protectionCache: MutableMap<String, Boolean>? = null,
        prefix: String = "canbus_"
    ) {
        val logs = logDir.listFiles { file ->
            file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".txt")
        } ?: return
        val byName = logs.associateBy { it.name }
        selectDiagnosticFilesToDelete(
            files = logs.map { file ->
                val sessionProtected = protectInterrupted && !file.name.endsWith("_autosave.txt") &&
                    isProtectedCanLog(file, protectionCache)
                val protectFromPruning = file.name == preserveFileName || isPinned(file) || sessionProtected
                DiagnosticLogFile(file.name, file.lastModified(), protectFromPruning)
            },
            completedLimit = MAX_LOG_FILES,
            autosaveLimit = MAX_AUTOSAVE_FILES
        ).forEach { candidate -> byName[candidate.name]?.let(::deleteUnlessPinned) }
    }

    @WorkerThread
    fun pruneAuxiliaryLogs(logDir: File, prefix: String, preserveFileName: String? = null) {
        require(prefix in AUXILIARY_LOG_PREFIXES) { "Categoría de diagnóstico auxiliar desconocida" }
        val logs = logDir.listFiles { file ->
            file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".txt")
        }?.sortedByDescending { it.lastModified() }.orEmpty()
        val preserved = (logs.take(1) + logs.filter { it.name == preserveFileName || isPinned(it) }).toSet()
        var remainingFiles = MAX_LOG_FILES - preserved.size
        var remainingBytes = MAX_AUXILIARY_BYTES - preserved.sumOf { it.length() }
        logs.filterNot { it in preserved }.forEach { file ->
            val bytes = file.length()
            if (remainingFiles > 0 && bytes <= remainingBytes) {
                remainingFiles--
                remainingBytes -= bytes
            } else {
                deleteUnlessPinned(file)
            }
        }
    }

    @WorkerThread
    fun ensureCanCapacity(logDir: File, protectionCache: MutableMap<String, Boolean>? = null, prefix: String = "canbus_") {
        val source = if (prefix == "obd_") "OBD" else "CAN"
        val protectedCount = logDir.listFiles { file ->
            file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".txt") &&
                !file.name.endsWith("_autosave.txt")
        }?.count { file ->
            isProtectedCanLog(file, protectionCache)
        } ?: 0
        check(protectedCount < MAX_LOG_FILES) {
            "Hay $protectedCount registros $source pendientes guardados localmente; reintenta su exportación o libera " +
                "espacio antes de grabar. Las copias locales se conservan"
        }
        check(logDir.usableSpace >= MIN_CAN_FREE_BYTES) {
            "Espacio interno insuficiente para grabar $source; se necesitan al menos 16 MiB libres"
        }
    }

    private fun isProtectedCanLog(file: File, cache: MutableMap<String, Boolean>?): Boolean =
        cache?.get(file.name) ?: runCatching {
            file.useLines { classifyDiagnosticSession(it).protectsLocalCopy }
        }.onSuccess { cache?.put(file.name, it) }.getOrDefault(true)

    fun deleteCheckpointCopies(
        context: Context,
        checkpointName: String,
        finalExport: DiagnosticExportResult
    ) = synchronized(publicationLock) {
        if (finalExport.destination == DiagnosticExportDestination.PREFERRED && !finalExport.usedFallback) {
            runCatching {
                val tree = preferredTreeUri(context) ?: return@runCatching
                runBlocking {
                    treeCalls.run<Unit>(10_000L) {
                        if (context.contentResolver.hasPersistedWritePermission(tree)) {
                            findTreeChild(context, tree, checkpointName)?.let { uri ->
                                DocumentsContract.deleteDocument(context.contentResolver, uri)
                            }
                        }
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
    // Serialize publication with checkpoint cleanup across callers on different executors.
    fun export(
        context: Context,
        source: File,
        preferredTree: TreeDestinationStatus?
    ): DiagnosticExportResult = withPinnedSource(source) {
        synchronized(publicationLock) { exportPinned(context, source, preferredTree) }
    }

    fun export(context: Context, source: File): DiagnosticExportResult = withPinnedSource(source) {
        val preferredTree = preferredTreeStatus(context)
        synchronized(publicationLock) { exportPinned(context, source, preferredTree) }
    }

    inline fun <T> withPinnedSource(source: File, block: () -> T): T {
        pin(source)
        return try { block() } finally { unpin(source) }
    }

    private fun exportPinned(context: Context, source: File, preferredTree: TreeDestinationStatus?): DiagnosticExportResult {
        val preferredConfigured = preferredTree != null
        var preferredFailure: String? = null

        if (preferredTree?.available == true) {
            val preferredResult = runCatching {
                val expired = AtomicBoolean()
                runBlocking {
                    treeCalls.run(30_000L, onCancellation = { expired.set(true) }) {
                        withPinnedSource(source) {
                            exportToTree(context, preferredTree.uri, source, expired)
                        }
                    }
                } ?: throw IOException("Tiempo de espera agotado al exportar a la carpeta elegida")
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
            val failure = preferredResult.exceptionOrNull()
            if (failure is InterruptedException) throw failure
            preferredFailure = failure?.let(::errorMessage)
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
            val file = allocatePinned(dir, "bl-obd-${System.currentTimeMillis()}")
            try {
                file.writeText(traceContent)
                val result = export(context.applicationContext, file, preferred)
                pruneAuxiliaryLogs(dir, "bl-obd-", file.name)
                result
            } finally {
                unpin(file)
            }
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

    fun exportObdTraceToUri(appContext: Context, uri: Uri, traceContent: String): Boolean =
        try {
            val stream = appContext.contentResolver.openOutputStream(uri, "wt")
                ?: throw IOException("No export stream")
            stream.bufferedWriter(Charsets.UTF_8).use { it.write(traceContent) }
            true
        } catch (error: Throwable) {
            if (error is java.util.concurrent.CancellationException) throw error
            false
        }

    fun preferredTreeUri(context: Context): Uri? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_EXPORT_TREE_URI, null)
            ?.let(Uri::parse)

    fun preferredTreeStatus(context: Context): TreeDestinationStatus? {
        val uri = preferredTreeUri(context) ?: return null
        val fallbackLabel = uri.lastPathSegment ?: uri.toString()
        return runCatching {
            runBlocking {
                treeCalls.run(10_000L) { resolvePreferredTreeStatus(context.contentResolver, uri, fallbackLabel) }
            } ?: throw IOException("El proveedor de archivos no responde o está ocupado")
        }.getOrElse { error ->
            if (error is InterruptedException) throw error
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

    private fun exportToTree(context: Context, treeUri: Uri, source: File, expired: AtomicBoolean) {
        fun requireActive() = check(!expired.get()) { "Exportación SAF caducada" }
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId)
        val existing = findTreeChild(context, treeUri, source.name)
        requireActive()
        val staged = checkNotNull(
            DocumentsContract.createDocument(
                resolver, parentUri, "text/plain",
                if (existing == null) source.name else exportCopyName("pending", source.name)
            )
        ) { "No se pudo crear el archivo en la carpeta elegida" }
        val destination = publishDiagnosticCopy(
            staged = staged,
            previous = existing,
            name = source.name,
            prepare = { uri ->
                requireActive()
                writeDiagnosticCopy(resolver, source, uri)
                val bytes = queryDocumentSize(resolver, uri) ?: readableFileSize(resolver, uri)
                verifyDiagnosticCopy(source, bytes, "SAF")
                requireActive()
            },
            rename = { uri, name -> renameTreeCopy(resolver, uri, name) },
            publish = { uri ->
                requireActive()
                if (existing == null) uri else renameTreeCopy(resolver, uri, source.name)
            },
            verifyPublished = { uri ->
                check(queryString(resolver, uri, DocumentsContract.Document.COLUMN_DISPLAY_NAME) == source.name) {
                    "El proveedor SAF no publicó el nombre solicitado"
                }
                requireActive()
            },
            delete = { uri ->
                check(DocumentsContract.deleteDocument(resolver, uri)) { "No se pudo borrar la copia SAF" }
            }
        )

        // Retention is best-effort once the copy is verified; a listing failure cannot trigger another export.
        runCatching {
            val destinationId = DocumentsContract.getDocumentId(destination)
            when {
                source.name.startsWith("performance_") -> pruneTreeLogs(context, treeUri, "performance_", MAX_PERFORMANCE_FILES, destinationId)
                source.name.startsWith("canbus_") -> pruneCanTreeLogs(context, treeUri, destinationId)
                source.name.startsWith("obd_") -> pruneCanTreeLogs(context, treeUri, destinationId, prefix = "obd_")
                else -> AUXILIARY_LOG_PREFIXES.firstOrNull { source.name.startsWith(it) }?.let { prefix ->
                    pruneTreeLogs(context, treeUri, prefix, MAX_LOG_FILES, destinationId)
                }
            }
        }.onFailure { android.util.Log.w("DiagnosticLogStorage", "No se pudo aplicar la retención SAF", it) }
    }

    private fun renameTreeCopy(resolver: ContentResolver, uri: Uri, name: String): Uri =
        checkNotNull(DocumentsContract.renameDocument(resolver, uri, name)) {
            "No se pudo renombrar el archivo en la carpeta elegida"
        }

    private fun findTreeChild(context: Context, treeUri: Uri, name: String): Uri? {
        val resolver = context.contentResolver
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        return resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeTypeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (idColumn < 0 || nameColumn < 0 || mimeTypeColumn < 0) return@use null
            var match: Uri? = null
            while (match == null && cursor.moveToNext()) {
                if (cursor.getString(nameColumn) == name) {
                    check(cursor.getString(mimeTypeColumn) != DocumentsContract.Document.MIME_TYPE_DIR) {
                        "El destino SAF ya existe como carpeta"
                    }
                    val docId = cursor.getString(idColumn) ?: continue
                    match = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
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
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val documents = mutableListOf<Triple<String, String, Long>>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val modifiedColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val mimeTypeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (idColumn < 0 || nameColumn < 0 || modifiedColumn < 0 || mimeTypeColumn < 0) return@use
            while (cursor.moveToNext()) {
                val id = cursor.getString(idColumn) ?: continue
                val name = cursor.getString(nameColumn) ?: continue
                if (cursor.getString(mimeTypeColumn) != DocumentsContract.Document.MIME_TYPE_DIR &&
                    name.startsWith(prefix) && name.endsWith(".txt")
                ) {
                    documents += Triple(id, name, cursor.getLong(modifiedColumn))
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

    private fun pruneCanTreeLogs(context: Context, treeUri: Uri, preserveId: String, prefix: String = "canbus_") {
        val documents = listTreeLogs(context, treeUri, prefix)
        selectDiagnosticFilesToDelete(
            files = documents.map { DiagnosticLogFile(it.second, it.third, it.first == preserveId, it.first.toString()) },
            completedLimit = MAX_LOG_FILES,
            autosaveLimit = MAX_AUTOSAVE_FILES
        ).forEach { candidate ->
            candidate.id?.takeUnless { it == preserveId }?.let { deleteTreeDocument(context, treeUri, it) }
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
        val staged = File.createTempFile(".blackbird-", ".tmp", destinationDir)
        try {
            source.inputStream().use { input ->
                staged.outputStream().use { output ->
                    input.copyTo(output)
                    output.flush()
                    output.fd.sync()
                }
            }
            val sourceBytes = source.length()
            val stagedBytes = staged.length()
            check(hasVerifiedByteCount(sourceBytes, stagedBytes)) {
                "Verificación de Descargas fallida: origen=$sourceBytes destino=$stagedBytes"
            }
            val targetPath = File(destinationDir, source.name).toPath()
            try {
                Files.move(
                    staged.toPath(),
                    targetPath,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(staged.toPath(), targetPath, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (!staged.delete() && staged.exists()) {
                android.util.Log.w("DiagnosticLogStorage", "No se pudo borrar el archivo temporal de Descargas")
            }
        }
        when {
            source.name.startsWith("canbus_") -> pruneOldLogs(destinationDir, preserveFileName = source.name)
            source.name.startsWith("obd_") -> pruneOldLogs(destinationDir, preserveFileName = source.name, prefix = "obd_")
            source.name.startsWith("performance_") -> prunePerformanceLegacyLogs(destinationDir, source.name)
            else -> AUXILIARY_LOG_PREFIXES.firstOrNull { source.name.startsWith(it) }?.let { prefix ->
                pruneAuxiliaryLogs(destinationDir, prefix, source.name)
            }
        }
    }

    private fun prunePerformanceLegacyLogs(destinationDir: File, preserveFileName: String) {
        val logs = destinationDir.listFiles { file ->
            file.isFile && file.name.startsWith("performance_") && file.name.endsWith(".txt")
        } ?: return
        logs.sortedWith(
            compareByDescending<File> { it.name == preserveFileName || isPinned(it) }
                .thenByDescending { it.lastModified() }
        ).drop(MAX_PERFORMANCE_FILES).forEach(::deleteUnlessPinned)
    }

    internal const val MAX_LOG_FILES = 96
    internal const val MAX_PERFORMANCE_FILES = 10   // agreed retention for performance_* logs
    private const val MAX_AUXILIARY_BYTES = 64L * 1024L * 1024L
    private const val MIN_CAN_FREE_BYTES = 16L * 1024L * 1024L
    private const val PREFS_NAME = "canbus_diagnostic_logger"
    private const val KEY_EXPORT_TREE_URI = "export_tree_uri"
    private const val DEFAULT_DESTINATION_LABEL = "Descargas/BlackBird/CanBusLogs"
}

private fun exportCopyName(stage: String, name: String): String = "blackbird-$stage-${UUID.randomUUID()}-$name"

private fun writeDiagnosticCopy(resolver: ContentResolver, source: File, destination: Uri) {
    checkNotNull(resolver.openOutputStream(destination, "wt")) { "No se pudo abrir el destino" }.use { output ->
        source.inputStream().use { input -> input.copyTo(output) }
        output.flush()
        if (output is java.io.FileOutputStream) {
            runCatching { output.fd.sync() }
        }
    }
}

private fun readableFileSize(resolver: ContentResolver, uri: Uri): Long? =
    resolver.openFileDescriptor(uri, "r")?.use { it.statSize.takeIf { size -> size >= 0L } }

private fun verifyDiagnosticCopy(source: File, destinationBytes: Long?, provider: String) {
    val sourceBytes = source.length()
    check(hasVerifiedByteCount(sourceBytes, destinationBytes)) {
        "Verificación $provider fallida: origen=$sourceBytes destino=${destinationBytes ?: "desconocido"}"
    }
}

private fun queryString(resolver: ContentResolver, uri: Uri, column: String): String? =
    resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }

// shortcut: interruption between moves can leave a named backup; add recovery if field logs show orphaned copies.
private inline fun publishDiagnosticCopy(
    staged: Uri,
    previous: Uri?,
    name: String,
    prepare: (Uri) -> Unit,
    rename: (Uri, String) -> Uri,
    publish: (Uri) -> Uri,
    verifyPublished: (Uri) -> Unit,
    delete: (Uri) -> Unit
): Uri {
    var candidate = staged
    var backup: Uri? = null
    try {
        prepare(staged)
        if (previous != null) backup = rename(previous, exportCopyName("backup", name))
        candidate = publish(candidate)
        verifyPublished(candidate)
    } catch (failure: Exception) {
        runCatching { delete(candidate) }.onFailure { failure.addSuppressed(it) }
        backup?.let { uri ->
            runCatching { rename(uri, name) }.onFailure {
                failure.addSuppressed(it)
                android.util.Log.w("DiagnosticLogStorage", "La copia anterior sigue en $uri", it)
            }
        }
        throw failure
    }

    backup?.let { uri ->
        runCatching { delete(uri) }
            .onFailure { android.util.Log.w("DiagnosticLogStorage", "No se pudo limpiar la copia anterior", it) }
    }
    return candidate
}

@RequiresApi(Build.VERSION_CODES.Q)
private object MediaStoreExporter {
    private const val MIME_TYPE_TEXT = "text/plain"
    private const val DOWNLOAD_RELATIVE_PATH = "Download/BlackBird/CanBusLogs"

    fun exportWithMediaStore(context: Context, source: File) {
        val resolver = context.contentResolver
        val previous = findByName(resolver, source.name)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, exportCopyName("pending", source.name))
            put(MediaStore.Downloads.MIME_TYPE, MIME_TYPE_TEXT)
            put(MediaStore.Downloads.RELATIVE_PATH, DOWNLOAD_RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val staged = checkNotNull(
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ) { "MediaStore no pudo crear el archivo" }

        val destination = publishDiagnosticCopy(
            staged = staged,
            previous = previous,
            name = source.name,
            prepare = { uri ->
                writeDiagnosticCopy(resolver, source, uri)
                verifyDiagnosticCopy(source, readableFileSize(resolver, uri), "MediaStore")
            },
            rename = { uri, name ->
                setName(resolver, uri, name, publish = false)
                uri
            },
            publish = { uri ->
                setName(resolver, uri, source.name, publish = true)
                uri
            },
            verifyPublished = { uri -> verifyPublication(resolver, uri, source.name) },
            delete = { uri ->
                check(resolver.delete(uri, null, null) == 1) { "MediaStore no pudo borrar la copia" }
            }
        )
        runCatching { pruneMediaStoreLogs(context, ContentUris.parseId(destination)) }
            .onFailure { android.util.Log.w("DiagnosticLogStorage", "No se pudo aplicar la retención MediaStore", it) }
    }

    private fun setName(resolver: ContentResolver, uri: Uri, name: String, publish: Boolean) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            if (publish) put(MediaStore.Downloads.IS_PENDING, 0)
        }
        check(resolver.update(uri, values, null, null) == 1) { "MediaStore no pudo publicar el archivo" }
    }

    private fun verifyPublication(resolver: ContentResolver, uri: Uri, name: String) {
        val published = resolver.query(
            uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.IS_PENDING), null, null, null
        )?.use { cursor ->
            cursor.moveToFirst() && cursor.getString(0) == name && !cursor.isNull(1) && cursor.getInt(1) == 0
        }
        check(published == true) { "MediaStore no publicó el archivo con el nombre solicitado" }
    }

    private fun findByName(resolver: ContentResolver, name: String): Uri? =
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.RELATIVE_PATH}=? AND ${MediaStore.Downloads.DISPLAY_NAME}=?",
            arrayOf("$DOWNLOAD_RELATIVE_PATH/", name),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(0))
            else null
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
            val idColumn = cursor.getColumnIndex(MediaStore.Downloads._ID)
            val nameColumn = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
            val dateColumn = cursor.getColumnIndex(MediaStore.Downloads.DATE_ADDED)
            if (idColumn < 0 || nameColumn < 0 || dateColumn < 0) return@use
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameColumn) ?: continue
                documents += Triple(
                    cursor.getLong(idColumn),
                    name,
                    cursor.getLong(dateColumn)
                )
            }
        }
        val canDeletes = listOf("canbus_", "obd_").flatMap { prefix ->
            selectDiagnosticFilesToDelete(
                files = documents.filter { it.second.startsWith(prefix) }
                    .map { DiagnosticLogFile(it.second, it.third, it.first == preserveId, it.first.toString()) },
                completedLimit = DiagnosticLogStorage.MAX_LOG_FILES,
                autosaveLimit = MAX_AUTOSAVE_FILES
            )
        }
        val perfDeletes = documents.filter { it.second.startsWith("performance_") }
            .sortedWith(compareByDescending<Triple<Long, String, Long>> { it.first == preserveId }.thenByDescending { it.third })
            .drop(DiagnosticLogStorage.MAX_PERFORMANCE_FILES)
            .map { DiagnosticLogFile(it.second, it.third, id = it.first.toString()) }
        val auxiliaryDeletes = AUXILIARY_LOG_PREFIXES.flatMap { prefix ->
            documents.filter { it.second.startsWith(prefix) && it.second.endsWith(".txt") }
                .sortedWith(compareByDescending<Triple<Long, String, Long>> { it.first == preserveId }.thenByDescending { it.third })
                .drop(DiagnosticLogStorage.MAX_LOG_FILES)
                .map { DiagnosticLogFile(it.second, it.third, id = it.first.toString()) }
        }
        (canDeletes + perfDeletes + auxiliaryDeletes).forEach { candidate ->
            val id = candidate.id?.toLongOrNull()
            if (id != null && id != preserveId) {
                val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    .buildUpon()
                    .appendPath(id.toString())
                    .build()
                resolver.delete(uri, null, null)
            }
        }
    }
}
