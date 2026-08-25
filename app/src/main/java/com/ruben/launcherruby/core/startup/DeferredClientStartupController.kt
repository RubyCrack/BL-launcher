package com.ruben.launcherruby.core.startup

enum class DeferredClientStep(val reportName: String) {
    APP_REGISTRY("app_registry"),
    MEDIA_SOURCE("media_source"),
    RADIO("radio"),
    BLUETOOTH("bluetooth"),
    SYSTEM("system"),
    EXTERN_CAN("extern_can")
}

class DeferredClientStartupController(
    private val gate: DeferredStartupGate = DeferredStartupGate(),
    private val schedule: (Runnable, Long) -> Unit,
    private val execute: (DeferredClientStep) -> Unit,
    private val onMark: (DeferredClientStep, String) -> Unit,
    private val onCompleted: () -> Unit
) {
    private var nextIndex = 0
    private val nextRunnable = object : Runnable {
        override fun run() {
            val step = DeferredClientStep.values().getOrNull(nextIndex) ?: return
            onMark(step, "start")
            try {
                execute(step)
                onMark(step, "end")
            } catch (error: Exception) {
                onMark(step, "failed:${error.javaClass.simpleName}")
            }
            nextIndex++
            if (nextIndex == DeferredClientStep.values().size) {
                onCompleted()
            } else {
                schedule(this, CLIENT_DELAY_MS)
            }
        }
    }

    fun start(): Boolean {
        if (!gate.tryRelease()) return false
        schedule(nextRunnable, 0L)
        return true
    }

    private companion object {
        const val CLIENT_DELAY_MS = 150L
    }
}
