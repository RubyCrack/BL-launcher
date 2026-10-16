package com.ruben.launcherruby.ui.home.startup

internal data class StartupOperation(
    val name: String,
    val action: () -> Unit
)

internal class StartupOperationRunner(
    private val onFailure: (name: String, error: Exception) -> Unit
) {
    fun run(operations: List<StartupOperation>) {
        operations.forEach { run(it.name, it.action) }
    }

    fun run(name: String, action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            try {
                onFailure(name, error)
            } catch (_: Exception) {
                // Reporting must not prevent the remaining recoverable operations.
            }
        }
    }
}
