package com.ruben.launcherruby.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manager para la telemetría del Citroën C4 II (Arquitectura PSA).
 * Intercepta los Broadcast Intents de XYAuto (AC8227L) — API 28 strict.
 */
class CarTelemetryManager(private val context: Context) {

    // ─── Cambio 2: Sealed class para tipado consistente de datos opcionales ────
    sealed class Dato<out T> {
        object Desconocido : Dato<Nothing>()
        data class Valor<T>(val v: T) : Dato<T>()
    }

    data class CarState(
        val lucesEncendidas: Dato<Boolean> = Dato.Desconocido,
        val temperaturaExterior: Dato<Int> = Dato.Desconocido,
        val puertaAbierta: Dato<Boolean> = Dato.Desconocido,
        val timeout: Boolean = false,
        val rpm: Int = 0,
        val velocidad: Int = 0   // Cambio 7: velocidad del vehículo
    )

    private val _state = MutableStateFlow(CarState())
    val state: StateFlow<CarState> = _state.asStateFlow()

    // Cambio 3: Dispatchers.Default — el timeout no necesita el hilo principal
    private var scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var timeoutJob: Job? = null
    private var receptorRegistrado = false

    // ⚠️ ACTIONs NO VERIFICADAS — confirmar con:
    // adb shell dumpsys activity broadcasts | grep -i "light\|lamp\|door\|temp\|xyauto\|canbus"
    private val CAN_ACTIONS = arrayOf(
        "com.xyauto.canbus.COMMON_INFO",
        "com.xyauto.canbus.PSA_INFO",
        "com.xyauto.canbus.CANBOX_INFO"
    )

    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return

            // Cambio 6: Sniffer solo en builds de debug
            val MODO_BUSQUEDA = false

            if (MODO_BUSQUEDA) {
                intent.extras?.let { bundle ->
                    bundle.keySet().forEach { key ->
                        Log.d("CarSniffer", "Action=$action | key=$key | value=${bundle.get(key)}")
                    }
                }
            }

            procesarDatos(intent)
        }
    }

    // ─── Cambio 5: Extractores individuales por campo ────────────────────────

    private fun extraerLuces(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> =
        if (intent.hasExtra("headlight"))
            Dato.Valor(intent.getIntExtra("headlight", 0) == 1)
        else fallback

    // Cambio 4: hasExtra en vez de Float.MIN_VALUE como centinela
    private fun extraerTemperatura(intent: Intent, fallback: Dato<Int>): Dato<Int> =
        if (intent.hasExtra("out_temp")) {
            val t = intent.getFloatExtra("out_temp", 0f)
            if (t > -50f) Dato.Valor(t.toInt()) else fallback
        } else fallback

    private fun extraerPuertas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> =
        if (intent.hasExtra("door_all"))
            Dato.Valor(intent.getIntExtra("door_all", 0) > 0)
        else fallback

    private fun extraerRpm(intent: Intent, fallback: Int): Int =
        if (intent.hasExtra("engine_rpm"))
            intent.getIntExtra("engine_rpm", 0)
        else fallback

    // Cambio 7: extractor de velocidad
    private fun extraerVelocidad(intent: Intent, fallback: Int): Int =
        if (intent.hasExtra("vehicle_speed"))
            intent.getIntExtra("vehicle_speed", 0)
        else fallback

    // ─────────────────────────────────────────────────────────────────────────

    private fun procesarDatos(intent: Intent) {
        val old = _state.value

        val new = old.copy(
            lucesEncendidas   = extraerLuces(intent, old.lucesEncendidas),
            temperaturaExterior = extraerTemperatura(intent, old.temperaturaExterior),
            puertaAbierta     = extraerPuertas(intent, old.puertaAbierta),
            rpm               = extraerRpm(intent, old.rpm),
            velocidad         = extraerVelocidad(intent, old.velocidad),
            timeout           = false
        )

        // Solo emite si hay cambio real — evita recomposiciones innecesarias en UI
        if (new != old) _state.value = new

        // Cambio 1: Watchdog continuo — reinicia el timeout en cada dato recibido
        reiniciarWatchdog()
    }

    fun registrar() {
        if (receptorRegistrado) return

        if (!scope.isActive) {
            scope = CoroutineScope(Dispatchers.Default + SupervisorJob())  // Cambio 3
        }

        val filter = IntentFilter().apply {
            CAN_ACTIONS.forEach { addAction(it) }
        }
        // API 28: registerReceiver sin flags — RECEIVER_NOT_EXPORTED es API 33+
        context.applicationContext.registerReceiver(carReceiver, filter)
        receptorRegistrado = true
        Log.i("CarTelemetry", "Receiver registrado — PSA/XYAuto")

        reiniciarWatchdog()
    }

    fun desregistrar() {
        if (!receptorRegistrado) return

        cancelarWatchdog()
        scope.cancel()
        receptorRegistrado = false

        try {
            context.applicationContext.unregisterReceiver(carReceiver)
            Log.i("CarTelemetry", "Receiver desregistrado")
        } catch (e: IllegalArgumentException) {
            Log.w("CarTelemetry", "unregisterReceiver: ya estaba desregistrado")
        }
    }

    // Cambio 1: Watchdog continuo — se relanza en cada dato recibido.
    // Así detecta tanto el arranque sin señal como la pérdida posterior.
    private fun reiniciarWatchdog() {
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(10_000L)
            _state.value = _state.value.copy(timeout = true)
            Log.w("BBird_Telemetry", "TIMEOUT: Sin datos CANbus tras 10s — ¿MCU inicializado?")
        }
    }

    private fun cancelarWatchdog() {
        timeoutJob?.cancel()
        timeoutJob = null
    }

    fun dumpTelemetryState() {
        val s = _state.value
        // Helper local para mostrar Dato<T> de forma legible
        fun <T> Dato<T>.display() = when (this) {
            is Dato.Desconocido -> "UNKNOWN"
            is Dato.Valor       -> v.toString()
        }
        Log.d("BBird_Telemetry", buildString {
            append("=== CarTelemetry Dump ===\n")
            append("Luces    : ${s.lucesEncendidas.display()}\n")
            append("Temp ext : ${s.temperaturaExterior.display()}°\n")
            append("Puertas  : ${s.puertaAbierta.display()}\n")
            append("RPM      : ${s.rpm}\n")
            append("Velocidad: ${s.velocidad} km/h\n")
            append("Timeout  : ${s.timeout}\n")
            append("========================")
        })
    }
}