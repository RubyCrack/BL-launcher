package com.ruben.launcherruby.hardware.canbus.diagnostics

import java.io.File
import java.io.IOException

/** Allocates a fresh local diagnostic file without truncating an earlier same-name session. */
internal object DiagnosticFileAllocator {
    fun createNewFile(directory: File, prefix: String, extension: String = ".txt"): File {
        require(extension.startsWith('.')) { "La extensión debe comenzar por punto" }
        check(directory.isDirectory || directory.mkdirs()) {
            "No se pudo crear el directorio de diagnóstico"
        }

        val base = File(directory, "$prefix$extension")
        if (base.createNewFile()) return base

        var suffix = 1
        while (suffix < Int.MAX_VALUE) {
            val candidate = File(directory, "${prefix}_$suffix$extension")
            if (candidate.createNewFile()) return candidate
            suffix++
        }
        throw IOException("No se pudo reservar un nombre de diagnóstico único para $prefix")
    }
}
