package com.ruben.launcherruby.ui.home.startup

internal data class StartupOperation(
    val name: String,
    val action: () -> Unit
)

internal class StartupOperationRunner(
    private val onFailure: (name: String, error: Throwable) -> Unit
) {
    fun run(operations: List<StartupOperation>) {
        operations.forEach { operation ->
            try {
                operation.action()
            } catch (error: Throwable) {
                runCatching { onFailure(operation.name, error) }
            }
        }
    }
}
