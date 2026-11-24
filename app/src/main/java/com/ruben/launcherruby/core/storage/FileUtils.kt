package com.ruben.launcherruby.core.storage

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.util.Log
import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicReference

object FileUtils {
    private const val TAG = "FileUtils"
    internal const val MAX_IMPORT_BYTES = 25L * 1024 * 1024
    private val imageCalls = IsolatedBlockingCallExecutor("ImageImport", threads = 2)

    suspend fun guardarImagenLocal(
        context: Context,
        uri: Uri,
        fileName: String
    ): String? = withContext(DispatcherProvider.storage) {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\')) {
            Log.w(TAG, "Nombre de archivo inválido")
            return@withContext null
        }
        val baseDir = context.filesDir
        val finalFile = File(baseDir, fileName)
        val canonicalValid = runCatching {
            finalFile.canonicalFile.parentFile == baseDir.canonicalFile
        }.getOrDefault(false)
        if (!canonicalValid) {
            Log.w(TAG, "Ruta fuera de filesDir rechazada")
            return@withContext null
        }
        val tmpFile = try {
            File.createTempFile("image-", ".tmp", baseDir)
        } catch (e: IOException) {
            Log.e(TAG, "No se pudo crear el temporal de imagen", e)
            return@withContext null
        }
        val signal = CancellationSignal()
        val stream = AtomicReference<InputStream?>()
        val resolver = context.applicationContext.contentResolver
        try {
            val copied = imageCalls.run(10_000L, onCancellation = {
                signal.cancel()
                runCatching { stream.getAndSet(null)?.close() }
            }) {
                try {
                    copyUriToTempFile(resolver, uri, tmpFile, signal, stream)
                } finally {
                    stream.set(null)
                    // A provider may return after cancellation and recreate its temporary file.
                    if (signal.isCanceled) deleteTempFile(tmpFile)
                }
            }
            if (copied == null) {
                Log.w(TAG, "Importación de imagen abortada por timeout o saturación del pool")
                return@withContext null
            }
            if (!copied) return@withContext null
            currentCoroutineContext().ensureActive()
            promoteTempFile(tmpFile, finalFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando imagen: ${e.message}")
            null
        } finally {
            deleteTempFile(tmpFile)
        }
    }

    private fun copyUriToTempFile(
        resolver: android.content.ContentResolver,
        uri: Uri,
        tmpFile: File,
        signal: CancellationSignal,
        stream: AtomicReference<InputStream?>
    ): Boolean {
        signal.throwIfCanceled()
        val inputStream = resolver.openInputStream(uri)
            ?: run {
                Log.e(TAG, "InputStream null — URI posiblemente revocada: $uri")
                return false
            }

        inputStream.use { input ->
            stream.set(input)
            signal.throwIfCanceled()
            FileOutputStream(tmpFile).use { output ->
                val buffer = ByteArray(8192)
                var totalBytes = 0L
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } >= 0) {
                    signal.throwIfCanceled()
                    totalBytes += bytesRead
                    if (totalBytes > MAX_IMPORT_BYTES) {
                        Log.w(TAG, "Imagen excede límite de $MAX_IMPORT_BYTES bytes")
                        return false
                    }
                    output.write(buffer, 0, bytesRead)
                }
                signal.throwIfCanceled()
                output.fd.sync()
            }
        }
        return true
    }

    internal fun promoteTempFile(tmpFile: File, finalFile: File): String? {
        if (tmpFile.length() <= 0L) {
            deleteTempFile(tmpFile)
            return null
        }
        return try {
            try {
                Files.move(
                    tmpFile.toPath(),
                    finalFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmpFile.toPath(),
                    finalFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            finalFile.absolutePath
        } catch (e: IOException) {
            Log.e(TAG, "No se pudo mover ${tmpFile.name} a ${finalFile.name}", e)
            deleteTempFile(tmpFile)
            null
        }
    }

    private fun deleteTempFile(tmpFile: File) {
        if (!tmpFile.delete() && tmpFile.exists()) {
            Log.w(TAG, "No se pudo borrar el temporal: ${tmpFile.name}")
        }
    }
}
