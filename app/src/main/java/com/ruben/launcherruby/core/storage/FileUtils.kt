package com.ruben.launcherruby.core.storage

import com.ruben.launcherruby.core.events.DispatcherProvider
import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.io.File
import java.io.FileOutputStream

object FileUtils {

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
        try {
            withTimeout(10_000L) {
                if (!copyUriToTempFile(context, uri, tmpFile)) {
                    deleteTempFile(tmpFile)
                    return@withTimeout null
                }
                currentCoroutineContext().ensureActive()
                promoteTempFile(tmpFile, finalFile)
            }
        } catch (e: TimeoutCancellationException) {
            deleteTempFile(tmpFile)
            Log.e("FileUtils", "Timeout guardando imagen (eMMC lento): $fileName")
            null
        } catch (e: CancellationException) {
            deleteTempFile(tmpFile)
            throw e
        } catch (e: Exception) {
            deleteTempFile(tmpFile)
            Log.e("FileUtils", "Error guardando imagen: ${e.message}")
            null
        }
    }

    private suspend fun copyUriToTempFile(context: Context, uri: Uri, tmpFile: File): Boolean {
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: run {
                Log.e("FileUtils", "InputStream null — URI posiblemente revocada: $uri")
                return false
            }

        inputStream.use { input ->
            FileOutputStream(tmpFile).use { output ->
                val buffer = ByteArray(8192)
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } >= 0) {
                    yield()
                    output.write(buffer, 0, bytesRead)
                }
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
