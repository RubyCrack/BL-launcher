package com.ruben.launcherruby.utils

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

object FileUtils {
    /**
     * Guarda una imagen desde una Uri en el almacenamiento local de la app.
     */
    fun guardarImagenLocal(context: Context, uri: Uri, fileName: String): String? = try {
        val file = File(context.filesDir, fileName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(file).use { output -> input.copyTo(output) }
        }
        file.absolutePath
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }
}