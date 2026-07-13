# Jancar CAN Bus Connection Controller Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer el binding, rebind y propiedad del Binder CAN fuera de `JancarCanBusClient` sin cambiar su API ni el protocolo OEM.

**Architecture:** `JancarCanBusConnectionController` sera el adaptador Android process-scoped y usara una puerta JVM para impedir receivers o bindings duplicados. `JancarCanBusClient` aportara callbacks para resolver el Binder CAN, registrar el listener, leer el estado inicial y publicar diagnosticos, conservando toda la decodificacion.

**Tech Stack:** Kotlin, Android Binder, `ServiceConnection`, `BroadcastReceiver`, coroutines, JUnit 4 y Gradle Android.

## Global Constraints

- Mantener `minSdk 28` y compatibilidad con la radio Android 9 AC8257.
- No cambiar descriptores, codigos de transaccion, orden de lectura ni valores de telemetria.
- No cambiar la API publica actual de `JancarCanBusClient`.
- Conservar nombres de eventos y mensajes diagnosticos existentes.
- No introducir retries, backoff, timeouts ni dependencias nuevas.
- No modificar decodificadores CAN, calibracion HVAC ni interpretacion PSA.
- Preservar cambios locales ajenos en `docs`, `.claude` y otros archivos no incluidos.

---

### Task 1: Puerta de ciclo de vida del binding

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/connection/JancarCanBusConnectionGate.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/hardware/canbus/connection/JancarCanBusConnectionGateTest.kt`

**Interfaces:**
- Consumes: ninguna dependencia Android.
- Produces: `claimReceiverRegistration(): Boolean`, `onReceiverRegistrationResult(registered: Boolean)`, `claimBinding(): Boolean`, `onBindResult(accepted: Boolean)` y `clearBinding(): Boolean`.

- [ ] **Step 1: Escribir pruebas rojas de idempotencia y rebind**

```kotlin
class JancarCanBusConnectionGateTest {
    @Test fun receiverRegistrationCanOnlyBeClaimedOnce() {
        val gate = JancarCanBusConnectionGate()
        assertTrue(gate.claimReceiverRegistration())
        assertFalse(gate.claimReceiverRegistration())
    }

    @Test fun rejectedReceiverRegistrationAllowsRetry() {
        val gate = JancarCanBusConnectionGate()
        assertTrue(gate.claimReceiverRegistration())
        gate.onReceiverRegistrationResult(false)
        assertTrue(gate.claimReceiverRegistration())
    }

    @Test fun acceptedBindingBlocksDuplicateStartUntilCleared() {
        val gate = JancarCanBusConnectionGate()
        assertTrue(gate.claimBinding())
        gate.onBindResult(true)
        assertFalse(gate.claimBinding())
        assertTrue(gate.clearBinding())
        assertTrue(gate.claimBinding())
    }

    @Test fun rejectedBindingAllowsRetry() {
        val gate = JancarCanBusConnectionGate()
        assertTrue(gate.claimBinding())
        gate.onBindResult(false)
        assertTrue(gate.claimBinding())
    }
}
```

- [ ] **Step 2: Ejecutar la prueba y confirmar el fallo esperado**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.hardware.canbus.connection.JancarCanBusConnectionGateTest
```

Expected: `compileDebugUnitTestKotlin FAILED` porque `JancarCanBusConnectionGate` aun no existe.

- [ ] **Step 3: Implementar la puerta minima y sincronizada**

```kotlin
internal class JancarCanBusConnectionGate {
    private val lock = Any()
    private var receiverRegistrationClaimed = false
    private var bindingClaimed = false

    fun claimReceiverRegistration(): Boolean = synchronized(lock) {
        if (receiverRegistrationClaimed) false else true.also {
            receiverRegistrationClaimed = true
        }
    }

    fun claimBinding(): Boolean = synchronized(lock) {
        if (bindingClaimed) false else true.also { bindingClaimed = true }
    }

    fun onReceiverRegistrationResult(registered: Boolean) = synchronized(lock) {
        if (!registered) receiverRegistrationClaimed = false
    }

    fun onBindResult(accepted: Boolean) = synchronized(lock) {
        if (!accepted) bindingClaimed = false
    }

    fun clearBinding(): Boolean = synchronized(lock) {
        val wasClaimed = bindingClaimed
        bindingClaimed = false
        wasClaimed
    }
}
```

- [ ] **Step 4: Ejecutar la prueba focalizada y comprobar verde**

Run: el comando del Step 2.

Expected: `BUILD SUCCESSFUL` y cuatro pruebas correctas.

- [ ] **Step 5: Crear commit independiente**

```bash
git add app/src/main/java/com/ruben/launcherruby/hardware/canbus/connection/JancarCanBusConnectionGate.kt app/src/test/java/com/ruben/launcherruby/hardware/canbus/connection/JancarCanBusConnectionGateTest.kt
git commit -m "test(canbus): define binder connection lifecycle"
```

---

### Task 2: Controller Android de conexion CAN

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/connection/JancarCanBusConnectionController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/hardware/canbus/connection/JancarCanBusConnectionControllerTest.kt`

**Interfaces:**
- Consumes: `JancarCanBusConnectionGate`, `ConnectionGeneration`, `CoroutineScope`, `Context` e `IBinder`.
- Produces: `start(context: Context)` y `activeBinder(): IBinder?`.
- Constructor callbacks: `resolveCanBusBinder: (IBinder) -> IBinder?`, `onBinderReady: (IBinder) -> Unit`, `onConnectionChanged: (Boolean, String) -> Unit` y `onDiagnostic: (String) -> Unit`.

- [ ] **Step 1: Escribir una prueba roja del contrato inicial**

```kotlin
class JancarCanBusConnectionControllerTest {
    @Test fun startsWithoutAnActiveBinder() {
        val controller = JancarCanBusConnectionController(
            scope = CoroutineScope(Dispatchers.Unconfined),
            resolveCanBusBinder = { null },
            onBinderReady = {},
            onConnectionChanged = { _, _ -> },
            onDiagnostic = {}
        )

        assertNull(controller.activeBinder())
    }
}
```

- [ ] **Step 2: Ejecutar la prueba focalizada**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.hardware.canbus.connection.JancarCanBusConnectionControllerTest
```

Expected: `compileDebugUnitTestKotlin FAILED` porque el controller aun no existe.

- [ ] **Step 3: Implementar el controller conservando los eventos actuales**

Crear `JancarCanBusConnectionController` con esta estructura y trasladar sin cambios
los mensajes indicados:

```kotlin
internal class JancarCanBusConnectionController(
    private val scope: CoroutineScope,
    private val resolveCanBusBinder: (IBinder) -> IBinder?,
    private val onBinderReady: (IBinder) -> Unit,
    private val onConnectionChanged: (Boolean, String) -> Unit,
    private val onDiagnostic: (String) -> Unit
) {
    private val gate = JancarCanBusConnectionGate()
    private val binderLock = Any()
    private val generation = ConnectionGeneration()
    private var appContext: Context? = null
    private var binder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null

    private val restartReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_CANBUS_SERVICE_START) return
            onDiagnostic("CANBUS_SERVICE_START_BROADCAST received")
            rebind()
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            onDiagnostic("SERVICE_CONNECTED component=$name")
            onConnectionChanged(true, "service_connected")
            scope.launch {
                runCatching {
                    val resolved = resolveCanBusBinder(service)
                        ?: error("getCanService returned null")
                    installBinder(resolved)
                    onBinderReady(resolved)
                }.onFailure { error ->
                    onDiagnostic(
                        "SERVICE_SETUP_ERROR ${error.javaClass.simpleName}:${error.message}"
                    )
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            onDiagnostic("SERVICE_DISCONNECTED component=$name")
            invalidateBinder()
            onConnectionChanged(false, "service_disconnected")
        }

        override fun onBindingDied(name: ComponentName) {
            onDiagnostic("BINDING_DIED component=$name")
            invalidateBinder()
            onConnectionChanged(false, "binding_died")
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            gate.clearBinding()
            appContext?.let(::start)
        }

        override fun onNullBinding(name: ComponentName) {
            onDiagnostic("NULL_BINDING component=$name")
            onConnectionChanged(false, "null_binding")
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            gate.clearBinding()
        }
    }

    fun start(context: Context) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        registerRestartReceiver(applicationContext)
        bind(applicationContext)
    }

    fun activeBinder(): IBinder? = synchronized(binderLock) { binder }

    private fun registerRestartReceiver(context: Context) {
        if (!gate.claimReceiverRegistration()) return
        val registered = runCatching {
            ContextCompat.registerReceiver(
                context,
                restartReceiver,
                IntentFilter(ACTION_CANBUS_SERVICE_START),
                ContextCompat.RECEIVER_EXPORTED
            )
            true
        }.onSuccess {
            onDiagnostic("SERVICE_START_RECEIVER_REGISTERED")
        }.onFailure { error ->
            onDiagnostic(
                "SERVICE_START_RECEIVER_ERROR ${error.javaClass.simpleName}:${error.message}"
            )
        }.getOrDefault(false)
        gate.onReceiverRegistrationResult(registered)
    }

    private fun bind(context: Context) {
        if (!gate.claimBinding()) return
        val accepted = runCatching {
            val intent = Intent().setComponent(ComponentName(CAN_PACKAGE, CAN_SERVICE_CLASS))
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            onDiagnostic("BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        gate.onBindResult(accepted)
        onDiagnostic("BIND_REQUEST accepted=$accepted component=$CAN_PACKAGE/$CAN_SERVICE_CLASS")
        onConnectionChanged(false, if (accepted) "binding_requested" else "bind_failed")
    }

    private fun rebind() {
        val context = appContext ?: return
        if (gate.clearBinding()) runCatching { context.unbindService(connection) }
        invalidateBinder()
        onConnectionChanged(false, "service_restart_rebind")
        bind(context)
    }

    private fun installBinder(next: IBinder) {
        synchronized(binderLock) {
            unlinkCurrentDeathRecipient()
            val currentGeneration = generation.next()
            val recipient = IBinder.DeathRecipient {
                if (!generation.consumeIfCurrent(currentGeneration)) return@DeathRecipient
                val cleared = synchronized(binderLock) {
                    if (binder !== next) return@synchronized false
                    binder = null
                    deathRecipient = null
                    true
                }
                if (cleared) {
                    onDiagnostic("BINDER_DIED")
                    onConnectionChanged(false, "binder_died")
                }
            }
            binder = next
            deathRecipient = recipient
            try {
                next.linkToDeath(recipient, 0)
            } catch (error: Exception) {
                generation.invalidate()
                binder = null
                deathRecipient = null
                throw error
            }
        }
    }

    private fun invalidateBinder() {
        synchronized(binderLock) {
            generation.invalidate()
            unlinkCurrentDeathRecipient()
            binder = null
            deathRecipient = null
        }
    }

    private fun unlinkCurrentDeathRecipient() {
        val current = binder ?: return
        val recipient = deathRecipient ?: return
        runCatching { current.unlinkToDeath(recipient, 0) }
    }

    private companion object {
        const val CAN_PACKAGE = "com.can.activity"
        const val CAN_SERVICE_CLASS = "com.can.ui.CanPopWind"
        const val ACTION_CANBUS_SERVICE_START = "autoai.intent.action.CANBUS_SERVICE_START"
    }
}
```

- [ ] **Step 4: Compilar el adapter aislado**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.hardware.canbus.connection.JancarCanBusConnectionControllerTest
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin
```

Expected: ambos comandos terminan con `BUILD SUCCESSFUL`.

- [ ] **Step 5: Crear commit independiente**

```bash
git add app/src/main/java/com/ruben/launcherruby/hardware/canbus/connection/JancarCanBusConnectionController.kt app/src/test/java/com/ruben/launcherruby/hardware/canbus/connection/JancarCanBusConnectionControllerTest.kt
git commit -m "refactor(canbus): own jancar binder connection"
```

---

### Task 3: Delegar desde JancarCanBusClient

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/client/JancarCanBusClient.kt`

**Interfaces:**
- Consumes: `JancarCanBusConnectionController.start(context)` y `activeBinder()`.
- Produces: la misma API publica y los mismos `StateFlow` que antes.

- [ ] **Step 1: Crear una comprobacion roja del limite de responsabilidades**

Ejecutar antes de editar:

```bash
rg -n "BroadcastReceiver|ServiceConnection|DeathRecipient|canBusBinderLock|private var bound" app/src/main/java/com/ruben/launcherruby/hardware/canbus/client/JancarCanBusClient.kt
```

Expected: coincidencias en el cliente, demostrando que aun posee la conexion.

- [ ] **Step 2: Instanciar el controller y delegar la API**

En `JancarCanBusClient`, crear:

```kotlin
private val connectionController = JancarCanBusConnectionController(
    scope = scope,
    resolveCanBusBinder = ::getCanService,
    onBinderReady = { binder ->
        registerListener(binder)
        readInitialState(binder)
    },
    onConnectionChanged = ::publishConnection,
    onDiagnostic = CanBusDiagnosticLogger::log
)
```

Reemplazar `start` por delegacion, y usar instantaneas locales para evitar carreras:

```kotlin
fun start(context: Context) = connectionController.start(context)

fun captureSnapshot() {
    scope.launch {
        val binder = connectionController.activeBinder()
        if (binder == null) {
            CanBusDiagnosticLogger.log("SNAPSHOT_SKIPPED reason=not_connected")
            return@launch
        }
        CanBusDiagnosticLogger.log("SNAPSHOT_REQUEST")
        readInitialState(binder)
    }
}
```

`requestPassiveRecovery` debe empezar con:

```kotlin
val currentBinder = connectionController.activeBinder()
if (currentBinder == null) {
    CanBusDiagnosticLogger.log(
        "CAN_HEALTH_RECOVERY_SKIPPED attempt=$attempt reason=$reason state=not_connected"
    )
    return@launch
}
```

Despues conserva el mensaje `CAN_HEALTH_RECOVERY`, `registerListener`,
`readInitialState` y `CAN_HEALTH_RECOVERY_ERROR` actuales. Eliminar imports, campos,
callbacks, metodos y constantes de conexion que ahora pertenecen al controller.

- [ ] **Step 3: Confirmar el limite de responsabilidades**

Run: el comando `rg` del Step 1.

Expected: ninguna coincidencia y exit code `1`.

- [ ] **Step 4: Ejecutar pruebas focalizadas y guard de concurrencia**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.hardware.canbus.*'
./scripts/check-concurrency-patterns.sh
```

Expected: ambos comandos terminan correctamente.

- [ ] **Step 5: Ejecutar verificacion completa y generar APK**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest assembleDebug
git diff --check
```

Expected: `BUILD SUCCESSFUL`, guard limpio y sin errores de whitespace.

- [ ] **Step 6: Crear commit final de delegacion**

```bash
git add app/src/main/java/com/ruben/launcherruby/hardware/canbus/client/JancarCanBusClient.kt
git commit -m "refactor(canbus): delegate jancar binder lifecycle"
```

---

## Verificacion en radio

1. Instalar la APK debug sin borrar datos.
2. Confirmar RPM, velocidad, puertas e intermitentes tras arranque en frio.
3. Ejecutar un ciclo ACC y confirmar que vuelven los callbacks sin abrir Settings.
4. Reiniciar el servicio CAN OEM y verificar `SERVICE_START_RECEIVER_REGISTERED`,
   `service_restart_rebind`, `SERVICE_CONNECTED` y `LISTENER_REGISTERED` una sola vez
   por conexion.
5. Iniciar un registro CAN y confirmar snapshot inicial y recuperacion pasiva.
