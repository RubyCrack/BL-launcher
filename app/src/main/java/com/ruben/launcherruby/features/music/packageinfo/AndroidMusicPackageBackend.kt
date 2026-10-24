package com.ruben.launcherruby.features.music.packageinfo

import android.content.Context
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class AndroidMusicPackageBackend(context: Context) : MusicPackageBackend {
    private val packageManager = context.applicationContext.packageManager

    override fun loadLabel(packageName: String): String? = runCatching {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    }.getOrNull()
}

internal class AndroidMusicPackageTaskRunner(
    private val scopeProvider: () -> CoroutineScope
) : MusicPackageTaskRunner {
    override fun background(task: () -> Unit) {
        val scope = scopeProvider()
        if (scope.isActive) scope.launch(DispatcherProvider.telemetry) { task() }
    }

    override fun foreground(task: () -> Unit) {
        val scope = scopeProvider()
        if (scope.isActive) scope.launch(DispatcherProvider.main) { task() }
    }
}
