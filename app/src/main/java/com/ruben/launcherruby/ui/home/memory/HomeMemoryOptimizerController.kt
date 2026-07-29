package com.ruben.launcherruby.ui.home.memory

import com.ruben.launcherruby.core.events.DispatcherProvider
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class HomeMemoryOptimizerController(
    private val scope: CoroutineScope,
    private val optimizeAction: suspend (Set<String>) -> HomeMemoryOptimizationResult,
    private val protectedPackages: () -> Set<String>,
    private val feedback: (String) -> Unit,
    private val dispatcher: CoroutineDispatcher = DispatcherProvider.io
) {
    private val running = AtomicBoolean(false)

    fun optimize() {
        if (!running.compareAndSet(false, true)) return
        scope.launch(dispatcher) {
            try {
                val result = optimizeAction(protectedPackages())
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
        val base = when (result.optimizedPackageCount) {
            0 -> "Memoria ya optimizada"
            1 -> "1 aplicación optimizada"
            else -> "${result.optimizedPackageCount} aplicaciones optimizadas"
        }
        val reclaimedMb = result.reclaimedBytes / BYTES_PER_MB
        return if (result.optimizedPackageCount > 0 && reclaimedMb > 0L) {
            "$base · +$reclaimedMb MB disponibles"
        } else {
            base
        }
    }
}
