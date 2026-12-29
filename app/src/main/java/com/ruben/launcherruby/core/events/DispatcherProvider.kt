package com.ruben.launcherruby.core.events

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi

/**
 * DispatcherProvider centralizado.
 * Provee los dispatchers necesarios para toda la aplicación, permitiendo
 * el desacoplamiento de Dispatchers hardcodeados y facilitando el testing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object DispatcherProvider {
    val io: CoroutineDispatcher = Dispatchers.IO
    val main: CoroutineDispatcher = Dispatchers.Main
    val mainImmediate: CoroutineDispatcher = Dispatchers.Main.immediate
    val default: CoroutineDispatcher = Dispatchers.Default

    // Shared views: creating one per caller would multiply each domain's budget.
    val storage: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    val computation: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(2)
    val artwork: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
    val network: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)
    val telemetry: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)
    val iconLoader: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)
    // Partition blocking OEM Binder IPC by target process so a wedged daemon cannot starve peers.
    val canBusIpc: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    val externCanIpc: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    val carServiceIpc: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    val oemMediaIpc: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    val oemRadioIpc: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    val oemBluetoothIpc: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    val oemSystemIpc: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    val oemSettingsIpc: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
}
