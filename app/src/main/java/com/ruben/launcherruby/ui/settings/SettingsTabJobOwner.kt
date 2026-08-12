package com.ruben.launcherruby.ui.settings

import kotlinx.coroutines.Job

internal class SettingsTabJobOwner {
    private var currentJob: Job? = null

    fun replace(job: Job?) {
        if (currentJob !== job) {
            currentJob?.cancel()
        }
        currentJob = job
    }

    fun replaceFrom(factory: () -> Job?) {
        clear()
        currentJob = factory()
    }

    fun clear() {
        currentJob?.cancel()
        currentJob = null
    }
}
