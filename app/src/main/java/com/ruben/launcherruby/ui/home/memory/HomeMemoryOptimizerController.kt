package com.ruben.launcherruby.ui.home.memory

import com.ruben.launcherruby.core.events.DispatcherProvider
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class HomeMemoryOptimizerController(
    private val scope: CoroutineScope,
    private val optimizeAction: suspend (() -> Set<String>, String) -> HomeMemoryOptimizationResult,
    private val protectedPackages: () -> Set<String>,
    private val inactivityOption: () -> String = { HomeMemoryInactivityPolicy.DEFAULT_ID },
    private val beforeOptimize: () -> Unit = {},
    private val feedback: (String) -> Unit,
    private val dispatcher: CoroutineDispatcher = DispatcherProvider.io
) {
    private val running = AtomicBoolean(false)

    fun optimize() {
        if (!running.compareAndSet(false, true)) return
        scope.launch(dispatcher) {
            try {
                beforeOptimize()
                val result = optimizeAction(protectedPackages, inactivityOption())
                feedback(HomeMemoryOptimizationFeedback.message(result))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                feedback(HomeMemoryOptimizationFeedback.ERROR_MESSAGE)
            } finally {
                running.set(false)
            }
        }
    }
}

internal object HomeMemoryOptimizationFeedback {
    const val ERROR_MESSAGE = "No se pudo optimizar la memoria"
    private const val BYTES_PER_MB = 1024L * 1024L

    fun message(result: HomeMemoryOptimizationResult): String {
        when (result.status) {
            HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED ->
                return "Concede acceso de uso para optimizar aplicaciones inactivas"
            HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED ->
                return "Concede acceso a notificaciones para proteger aplicaciones activas"
            HomeMemoryOptimizationStatus.UNSUPPORTED ->
                return "La radio no permite analizar aplicaciones de forma segura"
            HomeMemoryOptimizationStatus.COMPLETED -> Unit
        }
        if (result.requestedPackageCount == 0 && result.failedRequestCount > 0) {
            return ERROR_MESSAGE
        }
        val base = when (result.requestedPackageCount) {
            0 -> "No hay aplicaciones en caché para optimizar"
            1 -> "Optimización solicitada para 1 aplicación"
            else -> "Optimización solicitada para ${result.requestedPackageCount} aplicaciones"
        }
        val reclaimedMb = result.reclaimedBytes / BYTES_PER_MB
        return if (result.requestedPackageCount > 0 && reclaimedMb > 0L) {
            "$base · +$reclaimedMb MB disponibles"
        } else {
            base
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
