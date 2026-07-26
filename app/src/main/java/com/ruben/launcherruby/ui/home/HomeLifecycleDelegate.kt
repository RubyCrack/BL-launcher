package com.ruben.launcherruby.ui.home

internal class HomeLifecycleDelegate(
    private val stopBeforeSuper: () -> Unit,
    private val pauseBeforeSuper: () -> Unit,
    private val pauseAfterSuper: () -> Unit,
    private val destroyBeforeSuper: () -> Unit,
    private val destroyAfterSuper: () -> Unit,
    private val memoryPressure: () -> Unit,
    private val releaseUiResources: () -> Unit
) {
    fun onStop(callSuper: () -> Unit) {
        stopBeforeSuper()
        callSuper()
    }

    fun onPause(callSuper: () -> Unit) {
        pauseBeforeSuper()
        callSuper()
        pauseAfterSuper()
    }

    fun onDestroy(callSuper: () -> Unit) {
        destroyBeforeSuper()
        callSuper()
        destroyAfterSuper()
    }

    fun onTrimMemory(releaseUiResources: Boolean, callSuper: () -> Unit) {
        callSuper()
        memoryPressure()
        if (releaseUiResources) this.releaseUiResources()
    }

    fun onLowMemory(callSuper: () -> Unit) {
        callSuper()
        memoryPressure()
        releaseUiResources()
    }
}
