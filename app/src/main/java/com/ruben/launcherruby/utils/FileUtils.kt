package com.ruben.launcherruby.utils

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object FileUtils {

    // Scope de nivel de objeto para guardarImagenLocalAsync().
    // El lifecycle está ligado al objeto (singleton de app), correcto para IO de utilidad.
    private val ioScope = CoroutineScope(SupervisorJob() + DispatcherProvider.io)

    /** Suspend: debe llamarse desde una coroutine (launch(IO) o viewModelScope). */
    suspend fun guardarImagenLocal(
        context: Context,
        uri: Uri,
        fileName: String
    ): String? = withContext(DispatcherProvider.io) {
        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: run {
                    Log.e("FileUtils", "InputStream null — URI posiblemente revocada: $uri")
                    return@withContext null
                }

            val file = File(context.filesDir, fileName)
            inputStream.use { input ->
                FileOutputStream(file).use { output ->
                    input.copyTo(output)
                }
            }
            file.absolutePath
        } catch (e: Exception) {
            Log.e("FileUtils", "Error guardando imagen: ${e.message}")
            null
        }
    }

    /** Callback-based para Activities sin coroutine scope propio. */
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
}