package com.ruben.launcherruby.core.events

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * DispatcherProvider centralizado.
 * Provee los dispatchers necesarios para toda la aplicación, permitiendo
 * el desacoplamiento de Dispatchers hardcodeados y facilitando el testing.
 */
object DispatcherProvider {
    val io: CoroutineDispatcher = Dispatchers.IO
    val main: CoroutineDispatcher = Dispatchers.Main
    val mainImmediate: CoroutineDispatcher = Dispatchers.Main.immediate
    val default: CoroutineDispatcher = Dispatchers.Default
}
