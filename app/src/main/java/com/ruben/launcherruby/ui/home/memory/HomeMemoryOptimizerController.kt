package com.ruben.launcherruby.ui.home.memory

import com.ruben.launcherruby.core.events.DispatcherProvider
import java.util.concurrent.atomic.AtomicBoolean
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
    private val dispatcher: CoroutineDispatcher = DispatcherProvider.telemetry
) {
    private val running = AtomicBoolean(false)

    fun optimize() {
        if (!running.compareAndSet(false, true)) return
        scope.launch(dispatcher) {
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
            } finally {
                running.set(false)
            }
        }
    }
}

internal object HomeMemoryOptimizationFeedback {
    const val ERROR_MESSAGE = "No se pudo liberar memoria"
    private const val BYTES_PER_MB = 1024L * 1024L

    fun message(result: HomeMemoryOptimizationResult): String {
        when (result.status) {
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
        dynamicPackages
            .mapTo(this) { packageName -> packageName.trim() }
        oemPackages
            .mapTo(this) { packageName -> packageName.trim() }
    }.filterTo(linkedSetOf()) { packageName -> packageName.isNotBlank() }
}
