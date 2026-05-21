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

    // FIX v2.1 — Scope de nivel de objeto para guardarImagenLocalAsync().
    // El patrón anterior creaba un CoroutineScope nuevo en cada llamada
    // que quedaba sin referencia y no podía cancelarse.
    // Con este scope el lifecycle está ligado al objeto (singleton de app),
    // que es el comportamiento correcto para una operación de IO de utilidad.
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Suspend: debe llamarse desde una coroutine (launch(IO) o viewModelScope). */
    suspend fun guardarImagenLocal(
        context: Context,
        uri: Uri,
        fileName: String
    ): String? = withContext(Dispatchers.IO) {
        try {
            val file = File(context.filesDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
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
            withContext(Dispatchers.Main) { onDone(path) }
        }
    }
}