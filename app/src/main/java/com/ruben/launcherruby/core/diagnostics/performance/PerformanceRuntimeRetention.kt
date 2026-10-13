package com.ruben.launcherruby.core.diagnostics.performance

import java.io.File

/** Keeps related runtime/report files together so interrupted captures cannot grow without bound. */
internal object PerformanceRuntimeRetention {
    private val fileName = Regex("^performance_(.+)\\.(runtime|txt|txt\\.verified)$")

    fun prune(directory: File, protectedIds: Set<String>, maxGroups: Int) {
        val filesBySession = directory.listFiles()
            ?.filter(File::isFile)
            ?.mapNotNull { file -> fileName.matchEntire(file.name)?.groupValues?.get(1)?.let { it to file } }
            ?.groupBy({ it.first }, { it.second })
            ?: return
        val groups = filesBySession
            .map { (id, files) -> id to files.maxOf(File::lastModified) }
            .sortedByDescending { it.second }
        groups.drop(maxGroups).forEach { (id, _) ->
            if (id !in protectedIds) {
                val files = filesBySession.getValue(id)
                val report = files.firstOrNull { it.name.endsWith(".txt") }
                if (report != null && !report.delete()) return@forEach
                files.filterNot { it == report }.forEach(File::delete)
            }
        }
    }
}
