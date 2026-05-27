package com.ruben.launcherruby.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import com.ruben.launcherruby.utils.DispatcherProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * CarTelemetryManager — BlackBird Launcher
 *
 * Escucha los Intents del sistema Jancar/SYU (CanBusService) y expone el
 * estado del vehículo como un StateFlow inmutable para la UI.
 *
 * ARQUITECTURA DEL SISTEMA DETECTADO EN EL LOGCAT:
 * ─────────────────────────────────────────────────
 *  • Proceso emisor : UID 1000 / PID 1535  →  com.jancar.canbus  (CanBusService)
 *  • Clase de luces : Carinfo.sendSpeedAndRotation2Launcher  (Carinfo.java:111)
 *  • Clase de HVAC  : HvacInfo.popWindContentEquals          (HvacInfo.java:1953)
 *  • Protocolo CAN  : RePsaProtocol  (PSA/Citroën) — parsePsaTripComputer
 *
 * CANALES BROADCAST CONFIGURADOS (prioridad descendente):
 *  1. com.jancar.canbus.carinfo   — velocidad, RPM, luces (sendSpeedAndRotation2Launcher)
 *  2. com.jancar.canbus.hvacinfo  — HVAC, temperatura exterior
 *  3. com.jancar.carinfo          — alias alternativo observado en firmwares SYU
 *  4. com.syu.carinfo             — radios con firmware SYU puro
 *
 * ⚠ MODO SNIFFER ACTIVO (MODO_BUSQUEDA = true):
 *   Mientras no conozcas las Keys exactas de Jancar, déjalo en 'true'.
 *   Filtra en logcat con: adb logcat -s BBird_Sniffer
 *   Una vez identificadas todas las Keys, ponlo en 'false' para producción.
 */
class CarTelemetryManager(context: Context) {

    // applicationContext evita retener la Activity (memory leak)
    private val appContext: Context = context.applicationContext

    // ─────────────────────────────────────────────────────────────────────
    // Tipos de datos — Dato<T> diferencia "valor conocido" de "aún sin datos"
    // ─────────────────────────────────────────────────────────────────────

    sealed class Dato<out T> {
        /** Todavía no se ha recibido ningún frame CAN con este campo. */
        object Desconocido : Dato<Nothing>()
        /** El campo llegó con un valor válido. */
        data class Valor<T>(val v: T) : Dato<T>()
    }

    // ─────────────────────────────────────────────────────────────────────
    // Estado del coche (inmutable, thread-safe vía StateFlow)
    // ─────────────────────────────────────────────────────────────────────

    data class CarState(
        val lucesEncendidas:     Dato<Boolean> = Dato.Desconocido,
        val lucesLargasActivas:  Dato<Boolean> = Dato.Desconocido,
        val frenoActivo:         Dato<Boolean> = Dato.Desconocido,
        val temperaturaExterior: Dato<Int>     = Dato.Desconocido,
        val puertaAbierta:       Dato<Boolean> = Dato.Desconocido,
        val rpm:                 Int           = 0,
        val velocidad:           Int           = 0,
        // HVAC — rellenado por el canal hvacinfo si existe por separado
        val tempHvacConductor:   Dato<Float>   = Dato.Desconocido,
        val timeout:             Boolean       = false
    )

    private val _state = MutableStateFlow(CarState())
    val state: StateFlow<CarState> = _state.asStateFlow()

    // ─────────────────────────────────────────────────────────────────────
    // Coroutine scope — SupervisorJob para que un fallo no cancele el resto
    // ─────────────────────────────────────────────────────────────────────

    private var scope = CoroutineScope(DispatcherProvider.default + SupervisorJob())
    private var timeoutJob: Job? = null
    private var receptorRegistrado = false

    // FIX #3 — Timestamp del último frame CAN procesado.
    // reiniciarWatchdog() se llama en cada procesarCarinfo/Hvac; sin este guard
    // lanzaba un cancel+launch de coroutine por cada trama recibida (hasta 10/s
    // en ciudad). Con el debounce de 2 s solo se recrea el Job cuando hay un
    // silencio real, eliminando la presión sobre el scheduler del Cortex-A53.
    // El watchdog sigue siendo de 10 s — el debounce no cambia esa ventana.
    private var lastCanFrameMs = 0L

    // ─────────────────────────────────────────────────────────────────────
    // 🔧 MODO SNIFFER — CRÍTICO PARA DEPURACIÓN EN HARDWARE REAL
    //
    //   true  → imprime TODAS las keys/valores de cada Intent recibido.
    //            Usa: adb logcat -s BBird_Sniffer
    //   false → producción: solo procesa los campos conocidos.
    // ─────────────────────────────────────────────────────────────────────
    // Producción: Sniffer desactivado para ahorrar CPU/I/O
    private val MODO_BUSQUEDA = false

    // ─────────────────────────────────────────────────────────────────────
    // Acciones de Broadcast — Jancar/SYU (PSA/Citroën firmware)
    //
    // RAZONAMIENTO basado en el Logcat:
    //  • El proceso canbus llama a  Carinfo.sendSpeedAndRotation2Launcher
    //    → lo más probable es que emita una acción con "carinfo" en el nombre.
    //  • HvacInfo emite el HVAC por separado  → acción con "hvacinfo".
    //  • Se añaden variantes con prefijo "com.syu" y "com.jancar" porque
    //    los firmwares varían entre fabricantes que usan la misma plataforma.
    //
    // 📋 PASOS PARA CONFIRMAR:
    //   1. Instala la app "Broadcast Receiver" de F-Droid o usa:
    //      adb shell am broadcast -a android.intent.action.BOOT_COMPLETED
    //   2. Con MODO_BUSQUEDA=true verás en BBird_Sniffer qué action llega.
    //   3. Actualiza CAN_ACTIONS con solo las acciones confirmadas.
    // ─────────────────────────────────────────────────────────────────────
    private val CAN_ACTIONS = arrayOf(
        // ── Canal principal (velocidad, RPM, luces) ───────────────────────
        "com.jancar.canbus.carinfo",        // candidato principal
        "com.jancar.carinfo",               // alias sin "canbus"
        "com.syu.carinfo",                  // plataforma SYU pura
        "android.intent.action.CAR_INFO",   // genérico Android Automotive lite

        // ── Canal HVAC (temperatura, climatizador) ────────────────────────
        "com.jancar.canbus.hvacinfo",
        "com.jancar.hvacinfo",
        "com.syu.hvacinfo",

        // ── Canal combinado (algunos firmwares lo mandan todo junto) ──────
        "com.jancar.canbus.common",
        "com.syu.common_info"
    )

    // ─────────────────────────────────────────────────────────────────────
    // BroadcastReceiver
    // ─────────────────────────────────────────────────────────────────────

    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return

            if (MODO_BUSQUEDA) {
                snifferDump(action, intent.extras)
            }

            // Distingue canal de carrocería vs HVAC para parsear con el
            // extractor correcto (evita confundir keys con el mismo nombre).
            when {
                action.contains("hvac", ignoreCase = true) -> procesarHvac(intent)
                else                                        -> procesarCarinfo(intent)
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // SNIFFER — imprime todo el bundle de un Intent recibido
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Vuelca en logcat TODAS las keys y valores del bundle.
     * Filtra con:  adb logcat -s BBird_Sniffer
     *
     * Ejemplo de salida esperada (una vez el coche envíe datos reales):
     *   BBird_Sniffer: ════ ACTION: com.jancar.canbus.carinfo ════
     *   BBird_Sniffer:   [int]   speed          = 87
     *   BBird_Sniffer:   [int]   engine_rpm     = 2100
     *   BBird_Sniffer:   [int]   light_near     = 1
     *   BBird_Sniffer:   [float] out_temp       = 22.0
     */
    private fun snifferDump(action: String, extras: Bundle?) {
        val sb = StringBuilder()
        sb.appendLine("════ ACTION: $action ════")

        if (extras == null || extras.isEmpty) {
            sb.appendLine("  (bundle vacío — el Intent llegó sin extras)")
        } else {
            extras.keySet().forEach { key ->
                // Usar getString o similar sería más seguro, pero para un sniffer
                // genérico necesitamos el objeto bruto. Al menos evitamos get() directo sin contexto.
                @Suppress("DEPRECATION")
                val value = extras.get(key)
                val tipo  = value?.javaClass?.simpleName ?: "null"
                sb.appendLine("  [$tipo]\t$key\t= $value")
            }
        }

        // Un solo Log.d por Intent para no saturar el buffer de logcat
        Log.d("BBird_Sniffer", sb.toString())
    }

    // ─────────────────────────────────────────────────────────────────────
    // ── Extractores — canal Carinfo (velocidad, RPM, luces, puertas)
    // ─────────────────────────────────────────────────────────────────────

    private fun extraerVelocidad(intent: Intent, fallback: Int): Int {
        // Candidatos: "speed", "vehicle_speed", "car_speed", "Speed"
        return when {
            intent.hasExtra("speed")         -> intent.getIntExtra("speed", 0)
            intent.hasExtra("vehicle_speed") -> intent.getIntExtra("vehicle_speed", 0)
            intent.hasExtra("car_speed")     -> intent.getIntExtra("car_speed", 0)
            // Algunos firmwares lo envían como float (km/h con decimales)
            intent.hasExtra("speedFloat")    -> intent.getFloatExtra("speedFloat", 0f).toInt()
            else                             -> fallback
        }
    }

    private fun extraerRpm(intent: Intent, fallback: Int): Int {
        // Candidatos: "rpm", "engine_rpm", "engineRpm", "Rpm"
        return when {
            intent.hasExtra("rpm")        -> intent.getIntExtra("rpm", 0)
            intent.hasExtra("engine_rpm") -> intent.getIntExtra("engine_rpm", 0)
            intent.hasExtra("engineRpm")  -> intent.getIntExtra("engineRpm", 0)
            else                          -> fallback
        }
    }

    /**
     * Luces cortas (近光灯 en el logcat).
     */
    private fun extraerLucesCortas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("light_near") -> Dato.Valor(intent.getIntExtra("light_near", 0) == 1)
            intent.hasExtra("headlight")  -> Dato.Valor(intent.getIntExtra("headlight", 0) == 1)
            intent.hasExtra("nearLight")  -> Dato.Valor(intent.getIntExtra("nearLight", 0) == 1)
            intent.hasExtra("LowBeam")    -> Dato.Valor(intent.getIntExtra("LowBeam", 0) == 1)
            else                          -> fallback
        }
    }

    /**
     * Luces largas (远光灯 en el logcat).
     * Candidatos: "light_far", "highBeam", "HighBeam", "FarLight"
     */
    private fun extraerLucesLargas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("light_far") -> Dato.Valor(intent.getIntExtra("light_far", 0) == 1)
            intent.hasExtra("highBeam")  -> Dato.Valor(intent.getIntExtra("highBeam", 0) == 1)
            intent.hasExtra("HighBeam")  -> Dato.Valor(intent.getIntExtra("HighBeam", 0) == 1)
            else                         -> fallback
        }
    }

    /**
     * Freno (刹车灯 en el logcat).
     * Candidatos: "brake", "brakeLight", "BrakeLight"
     */
    private fun extraerFreno(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("brake")      -> Dato.Valor(intent.getIntExtra("brake", 0) == 1)
            intent.hasExtra("brakeLight") -> Dato.Valor(intent.getIntExtra("brakeLight", 0) == 1)
            else                          -> fallback
        }
    }

    private fun extraerPuertas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        // Candidatos: "door", "door_all", "doorStatus", "DoorOpen"
        return when {
            intent.hasExtra("door")       -> Dato.Valor(intent.getIntExtra("door", 0) > 0)
            intent.hasExtra("door_all")   -> Dato.Valor(intent.getIntExtra("door_all", 0) > 0)
            intent.hasExtra("doorStatus") -> Dato.Valor(intent.getIntExtra("doorStatus", 0) > 0)
            else                          -> fallback
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Extractores — canal HvacInfo (temperatura exterior, climatizador)
    //
    // El logcat muestra rearRightTemp = -2.14748365E9 (Integer.MIN_VALUE como
    // float → sensor desconectado). Hay que filtrar ese valor centinela.
    // ─────────────────────────────────────────────────────────────────────

    /** Valor centinela que Jancar usa para indicar "sensor no disponible". */
    private val TEMP_CENTINELA = Int.MIN_VALUE.toFloat()   // ≈ -2.147e9

    private fun extraerTemperaturaExterior(intent: Intent, fallback: Dato<Int>): Dato<Int> {
        // Candidatos: "out_temp", "outTemp", "exterior_temp", "ambientTemp"
        val raw: Float? = when {
            intent.hasExtra("out_temp")      -> intent.getFloatExtra("out_temp", TEMP_CENTINELA)
            intent.hasExtra("outTemp")       -> intent.getFloatExtra("outTemp", TEMP_CENTINELA)
            intent.hasExtra("exterior_temp") -> intent.getFloatExtra("exterior_temp", TEMP_CENTINELA)
            intent.hasExtra("ambientTemp")   -> intent.getFloatExtra("ambientTemp", TEMP_CENTINELA)
            else                             -> null
        }
        return when {
            raw == null             -> fallback
            raw <= -500f            -> fallback  // sensor desconectado (centinela)
            raw > -50f && raw < 80f -> Dato.Valor(raw.toInt())  // rango físicamente válido
            else                    -> fallback
        }
    }

    private fun extraerTempHvacConductor(intent: Intent, fallback: Dato<Float>): Dato<Float> {
        // Candidatos: "driver_temp", "driverTemp", "hvac_temp_l", "frontLeftTemp"
        val raw: Float? = when {
            intent.hasExtra("driver_temp")   -> intent.getFloatExtra("driver_temp", TEMP_CENTINELA)
            intent.hasExtra("driverTemp")    -> intent.getFloatExtra("driverTemp", TEMP_CENTINELA)
            intent.hasExtra("hvac_temp_l")   -> intent.getFloatExtra("hvac_temp_l", TEMP_CENTINELA)
            intent.hasExtra("frontLeftTemp") -> intent.getFloatExtra("frontLeftTemp", TEMP_CENTINELA)
            else                             -> null
        }
        return when {
            raw == null  -> fallback
            raw <= -500f -> fallback
            else         -> Dato.Valor(raw)
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Procesadores de Intent
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Procesa el canal principal (velocidad, RPM, luces, puertas).
     * Mantiene los valores anteriores para cualquier campo no presente
     * en este frame (diseño delta — no resetea lo que no viene).
     */
    private fun procesarCarinfo(intent: Intent) {
        val old = _state.value
        val new = old.copy(
            velocidad        = extraerVelocidad(intent, old.velocidad),
            rpm              = extraerRpm(intent, old.rpm),
            lucesEncendidas  = extraerLucesCortas(intent, old.lucesEncendidas),
            lucesLargasActivas = extraerLucesLargas(intent, old.lucesLargasActivas),
            frenoActivo      = extraerFreno(intent, old.frenoActivo),
            puertaAbierta    = extraerPuertas(intent, old.puertaAbierta),
            // La temperatura exterior puede viajar en el canal carinfo en algunos firmwares
            temperaturaExterior = extraerTemperaturaExterior(intent, old.temperaturaExterior),
            timeout          = false
        )
        if (new != old) _state.value = new
        reiniciarWatchdog()
    }

    /**
     * Procesa el canal HVAC (HvacInfo).
     * Solo actualiza los campos de climatización; el resto permanece intacto.
     */
    private fun procesarHvac(intent: Intent) {
        val old = _state.value
        val new = old.copy(
            temperaturaExterior  = extraerTemperaturaExterior(intent, old.temperaturaExterior),
            tempHvacConductor    = extraerTempHvacConductor(intent, old.tempHvacConductor),
            timeout              = false
        )
        if (new != old) _state.value = new
        // El HVAC también confirma que el MCU sigue vivo → resetea el watchdog
        reiniciarWatchdog()
    }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida del receptor
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Registra el BroadcastReceiver. Llamar desde onStart() de la Activity.
     * Es idempotente: múltiples llamadas no producen registros duplicados.
     */
    fun registrar() {
        if (receptorRegistrado) return
        // Recrea el scope si fue cancelado en un ciclo anterior de onStop/onStart
        if (!scope.isActive) scope = CoroutineScope(DispatcherProvider.default + SupervisorJob())

        val filter = IntentFilter().apply {
            CAN_ACTIONS.forEach { addAction(it) }
        }

        // FIX S5322: Registrar con RECEIVER_EXPORTED para permitir broadcasts de Jancar (UID 1000)
        androidx.core.content.ContextCompat.registerReceiver(
            appContext,
            carReceiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )

        receptorRegistrado = true
        Log.i("BBird_Telemetry", "Receiver registrado — Jancar/SYU PSA/Citroën")
        reiniciarWatchdog()
    }

    /**
     * Desregistra el BroadcastReceiver. Llamar desde onStop() de la Activity.
     * También cancela el scope de coroutines para liberar recursos.
     */
    fun desregistrar() {
        if (!receptorRegistrado) return
        cancelarWatchdog()
        scope.cancel()
        receptorRegistrado = false
        try {
            appContext.unregisterReceiver(carReceiver)
            Log.i("BBird_Telemetry", "Receiver desregistrado")
        } catch (e: IllegalArgumentException) {
            // Puede ocurrir si el proceso de canbus ya no está o si se llama
            // dos veces por accidente (onStop + onDestroy).
            Log.w("BBird_Telemetry", "unregisterReceiver: ya estaba desregistrado — ignorado")
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Watchdog — detecta pérdida de señal CAN tras 10 s de silencio
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Watchdog — detecta pérdida de señal CAN tras 10 s de silencio.
     *
     * FIX #3 — Debounce: si el último frame CAN llegó hace menos de 2 s,
     * el Job existente sigue vigente y no hace falta recrearlo. Solo se
     * lanza un nuevo Job cuando hay un silencio real (>2 s sin tramas),
     * lo que ocurre raramente en condiciones normales de conducción.
     */
    private fun reiniciarWatchdog() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (timeoutJob?.isActive == true && now - lastCanFrameMs < 2_000L) {
            lastCanFrameMs = now
            return
        }
        lastCanFrameMs = now
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            try {
                delay(10_000L)
                _state.value = _state.value.copy(timeout = true)
                Log.w("BBird_Telemetry", "TIMEOUT — Sin datos CANbus tras 10 s.")
            } catch (_: CancellationException) {
                // Reinicio normal
            }
        }
    }

    private fun cancelarWatchdog() {
        timeoutJob?.cancel()
        timeoutJob = null
        lastCanFrameMs = 0L
    }

    // ─────────────────────────────────────────────────────────────────────
    // Diagnóstico
    // ─────────────────────────────────────────────────────────────────────

    /** Vuelca el estado actual al logcat. Útil para depurar sin abrir la UI. */
    fun dumpTelemetryState() {
        val s = _state.value
        fun <T> Dato<T>.display() = when (this) {
            is Dato.Desconocido -> "UNKNOWN"
            is Dato.Valor       -> v.toString()
        }
        Log.d("BBird_Telemetry", buildString {
            append("=== CarTelemetry Dump ===\n")
            append("Luces cortas : ${s.lucesEncendidas.display()}\n")
            append("Luces largas : ${s.lucesLargasActivas.display()}\n")
            append("Freno        : ${s.frenoActivo.display()}\n")
            append("Temp ext     : ${s.temperaturaExterior.display()}°C\n")
            append("Temp HVAC    : ${s.tempHvacConductor.display()}°C\n")
            append("Puertas      : ${s.puertaAbierta.display()}\n")
            append("RPM          : ${s.rpm}\n")
            append("Velocidad    : ${s.velocidad} km/h\n")
            append("Timeout      : ${s.timeout}\n")
            append("========================")
        })
    }
}