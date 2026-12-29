package com.ruben.launcherruby.ui.home.memory

import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class HomeMemoryOptimizerController(
    private val scope: CoroutineScope,
    private val optimizeAction: suspend (() -> Set<String>, String) -> HomeMemoryOptimizationResult,
    private val protectedPackages: () -> Set<String>,
    private val inactivityOption: () -> String = { HomeMemoryInactivityPolicy.DEFAULT_ID },
    private val beforeOptimize: () -> Unit = {},
    private val feedback: (String) -> Unit,
    private val dispatcher: CoroutineDispatcher = DispatcherProvider.io
) {
    private var cleanup: Job? = null

    @Synchronized
    fun cancel() {
        cleanup?.cancel()
    }

    fun optimize() {
        val job = synchronized(this) {
            if (cleanup?.isCompleted == false) return
            scope.launch(dispatcher, start = CoroutineStart.LAZY) {
                try {
                    beforeOptimize()
                    val result = optimizeAction(protectedPackages, inactivityOption())
                    currentCoroutineContext().ensureActive()
                    feedback(HomeMemoryOptimizationFeedback.message(result))
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    feedback(HomeMemoryOptimizationFeedback.ERROR_MESSAGE)
                }
            }.also { cleanup = it }
        }
        job.start()
    }
}

internal object HomeMemoryOptimizationFeedback {
    const val ERROR_MESSAGE = "No se pudo liberar memoria"
    private const val BYTES_PER_MB = 1024L * 1024L

    fun message(result: HomeMemoryOptimizationResult): String {
        when (result.status) {
            HomeMemoryOptimizationStatus.LOCAL_ONLY ->
                return "Caché de iconos liberada · Android limita el cierre de otras apps"
            HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED ->
                return "Concede acceso de uso para analizar aplicaciones inactivas"
            HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED ->
                return "Concede acceso a notificaciones para proteger aplicaciones activas"
            HomeMemoryOptimizationStatus.UNSUPPORTED ->
                return "La radio no permite analizar aplicaciones de forma segura"
            HomeMemoryOptimizationStatus.COMPLETED -> Unit
        }
        if (result.requestedPackageCount == 0 && result.failedRequestCount > 0) {
            return ERROR_MESSAGE
        }
        val availMb = result.memoryAfterBytes / BYTES_PER_MB
        if (result.requestedPackageCount == 0) {
            return if (availMb > 0L) {
                "Caché liberada · Sin apps inactivas para detener ($availMb MB libres)"
            } else {
                "Caché liberada · Sin apps inactivas para detener"
            }
        }
        val reqStr = when (result.requestedPackageCount) {
            1 -> "1 solicitud de detención enviada"
            else -> "${result.requestedPackageCount} solicitudes de detención enviadas"
        }
        val reclaimedMb = result.reclaimedBytes / BYTES_PER_MB
        return when {
            reclaimedMb > 0L && availMb > 0L ->
                "$reqStr · +$reclaimedMb MB liberados ($availMb MB libres)"
            reclaimedMb > 0L ->
                "$reqStr · +$reclaimedMb MB liberados"
            availMb > 0L ->
                "$reqStr · $availMb MB libres (sin cambios)"
            else ->
                reqStr
        }
    }
}

internal object HomeMemoryProtectedPackages {
    fun collect(
        dynamicPackages: Iterable<String>,
        oemPackages: Iterable<String>
    ): Set<String> = buildSet {
        // The OEM radio can replace Spotify as the active session during a source handoff.
        add("com.spotify.music")
        add("com.spotify.lite")
        for (pkg in dynamicPackages) if (pkg.isNotBlank()) add(pkg.trim())
        for (pkg in oemPackages) if (pkg.isNotBlank()) add(pkg.trim())
    }
}
