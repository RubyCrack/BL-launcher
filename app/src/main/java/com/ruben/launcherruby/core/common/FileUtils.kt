package com.ruben.launcherruby.core.common

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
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
        try {
            withTimeout(10_000L) {
                val inputStream = context.contentResolver.openInputStream(uri)
                    ?: run {
                        Log.e("FileUtils", "InputStream null — URI posiblemente revocada: $uri")
                        return@withTimeout null
                    }

                val file = File(context.filesDir, fileName)
                inputStream.use { input ->
                    FileOutputStream(file).use { output ->
                        input.copyTo(output)
                    }
                }
                file.absolutePath
            }
        } catch (e: TimeoutCancellationException) {
            Log.e("FileUtils", "Timeout guardando imagen (eMMC lento): $fileName")
            null
        } catch (e: Exception) {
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
}