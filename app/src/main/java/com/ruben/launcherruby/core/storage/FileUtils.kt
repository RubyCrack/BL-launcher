package com.ruben.launcherruby.core.storage

import com.ruben.launcherruby.core.events.DispatcherProvider
import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.util.Log
import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference

object FileUtils {
    private val imageCalls = IsolatedBlockingCallExecutor("ImageImport", threads = 2)

    suspend fun guardarImagenLocal(
        context: Context,
        uri: Uri,
        fileName: String
    ): String? = withContext(DispatcherProvider.storage) {
        val finalFile = File(context.filesDir, fileName)
        val tmpFile = try {
            File.createTempFile("image-", ".tmp", context.filesDir)
        } catch (e: java.io.IOException) {
            Log.e("FileUtils", "No se pudo crear el temporal de imagen", e)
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
            if (copied != true) return@withContext null
            currentCoroutineContext().ensureActive()
            promoteTempFile(tmpFile, finalFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FileUtils", "Error guardando imagen: ${e.message}")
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
                Log.e("FileUtils", "InputStream null — URI posiblemente revocada: $uri")
                return false
            }

        inputStream.use { input ->
            stream.set(input)
            signal.throwIfCanceled()
            FileOutputStream(tmpFile).use { output ->
                val buffer = ByteArray(8192)
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } >= 0) {
                    signal.throwIfCanceled()
                    output.write(buffer, 0, bytesRead)
                }
                signal.throwIfCanceled()
                output.fd.sync()
            }
        }
        return true
    }

    private fun promoteTempFile(tmpFile: File, finalFile: File): String? =
        if (tmpFile.length() > 0L && tmpFile.renameTo(finalFile)) {
            finalFile.absolutePath
        } else {
            deleteTempFile(tmpFile)
            null
        }

    private fun deleteTempFile(tmpFile: File) {
        if (!tmpFile.delete() && tmpFile.exists()) {
            Log.w("FileUtils", "No se pudo borrar el temporal: ${tmpFile.name}")
        }
    }
}
