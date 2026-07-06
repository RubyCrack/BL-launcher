package com.ruben.launcherruby.core.storage

import com.ruben.launcherruby.core.events.DispatcherProvider
import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.io.File
import java.io.FileOutputStream

object FileUtils {

    private val ioScope = CoroutineScope(SupervisorJob() + DispatcherProvider.io)

    // FIX: withTimeout(10_000L) alrededor de la operación de copia.
    // En eMMC lento (caso real en AC8257) copyTo() puede bloquearse
    // indefinidamente, reteniendo el Context y la coroutine sin fin.
    // 10 s es generoso para cualquier imagen de carátula o foto de perfil.
    suspend fun guardarImagenLocal(
        context: Context,
        uri: Uri,
        fileName: String
    ): String? = withContext(DispatcherProvider.io) {
        // Escritura atómica: se copia a `<nombre>.tmp` y solo se reemplaza el destino final con
        // renameTo cuando la copia terminó completa. Así un timeout/cancelación/error a mitad NO
        // trunca la imagen anterior (contrato: conservar la previa si falla).
        val finalFile = File(context.filesDir, fileName)
        val tmpFile = File(context.filesDir, "$fileName.tmp")
        try {
            withTimeout(10_000L) {
                if (!copyUriToTempFile(context, uri, tmpFile)) {
                    deleteTempFile(tmpFile)
                    return@withTimeout null
                }
                promoteTempFile(tmpFile, finalFile)
            }
        } catch (e: TimeoutCancellationException) {
            deleteTempFile(tmpFile)
            Log.e("FileUtils", "Timeout guardando imagen (eMMC lento): $fileName")
            null
        } catch (e: Exception) {
            deleteTempFile(tmpFile)
            Log.e("FileUtils", "Error guardando imagen: ${e.message}")
            null
        }
    }

    fun guardarImagenLocalAsync(
        context: Context,
        uri: Uri,
        fileName: String,
        onDone: (String?) -> Unit
    ) {
        ioScope.launch {
            val path = guardarImagenLocal(context, uri, fileName)
            withContext(DispatcherProvider.main) { onDone(path) }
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
