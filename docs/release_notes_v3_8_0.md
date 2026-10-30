versionCode: 58

# BlackBird Launcher v3.8.0 — Pre-release (Beta)

> [!NOTE]
> **Canal Beta.** Primera entrega preliminar de la serie **v3.8.0**. Centrada exclusivamente en el **aislamiento y la fiabilidad de sesiones multimedia ante ciclos de reposo profundo de la MCU**, eliminando órdenes de reproducción rezagadas y llamadas Binder zombi tras cortes de contacto en autorradios compatibles (Jancar / FYT).
>
> Validada con **2.717 pruebas unitarias, de contrato e integración (0 fallos)** y verificada en Android 9 (API 28).

---

## ✨ Novedades

### ⚡ Blindaje de sesiones multimedia ante ciclos de reposo MCU
- **Aislamiento transaccional por revisión de potencia (`powerRevision`):** `MusicNativeSourceCoordinator` y `MusicManager` monitorizan el ciclo de energía de la placa base (`JancarMcuEventMonitor`). Si el vehículo entra en reposo profundo (*deep sleep*) o se produce un corte de contacto, cualquier solicitud de reanudación automática (`tryResumePackageInBackground`, `markAutoResumeLaunch`, `markStartupAutoLaunch`) o recuperación de radio OEM pendiente de la sesión previa queda invalidada de forma inmediata.
- **Protección contra reproducciones fantasma al arrancar:** al quitar el contacto mientras una canción o app estaba pendiente de reanudarse, la orden se descarta limpiamente mediante `onPowerSessionInvalidated`, garantizando que la música o la radio no arranquen de forma imprevista en el siguiente viaje.
- **Transacciones Binder de Radio OEM protegidas (`JancarRadioClient`):** `reopenForContinuity` comprueba de forma sincrónica si la MCU sigue activa y mantiene la misma revisión antes de enviar transacciones IPC de apertura (`TRANSACTION_OPEN`) o sintonización de frecuencia (`TRANSACTION_SET_FREQ`), abortando de inmediato si la unidad ha entrado en suspensión.
- **Pruebas de estrés de 20 ciclos:** suite de pruebas dedicada que simula 20 ciclos consecutivos de suspensión y despertar rápido (`MusicPowerSessionTest`), verificando la ausencia total de órdenes huérfanas hacia Spotify o reproductores externos.

---

## 🛠️ Correcciones

- **Reproducción fantasma tras corte de contacto:** cancelación definitiva de órdenes de reproducción pendientes de sesiones anteriores al detectar un cambio de revisión de energía (`powerRevision`).
- **Llamadas IPC a servicios de radio en suspensión:** interrupción segura de reintentos de continuidad OEM si la placa base entra en reposo antes de completar la transacción Binder.
- **Limpieza de estado en autoarranque:** purga atómica del controlador de espera (`autoResumeWaitController.clear()`) y anulación de paquetes pendientes de retorno (`pendingAutoResumeReturnPackage = null`) al suspenderse el sistema.
- **Sincronización ante despertares rápidos:** lectura sincrónica del estado de energía en `powerSessionRevision()` para evitar que la conflación de emisiones intermedias en `StateFlow` pase por alto un ciclo rápido de apagado/encendido.

---

## 🧪 Validación

- **2.717 pruebas superadas (0 fallos, 0 errores, 0 omitidas).**
- Compilación limpia de la aplicación debug y del APK de pruebas en Android 9 (API 28).
- Nuevas pruebas de estrés y ciclo de vida de energía añadidas en esta versión:
  - `MusicPowerSessionTest.twentySleepWakeCyclesDiscardPendingPlaybackAndAllowANewChoice`
  - `NativeRadioContinuityLifecycleTest.powerOffAndConflatedWakeRetireOldRadioAndPlaybackRequests`
  - `NativeRadioContinuityLifecycleTest.processAuthorizationCannotSurviveAPowerRevisionWithoutCollectors`

---

<details open>
<summary><b>🔧 Detalle técnico de cambios (para desarrolladores)</b></summary>

### Componentes y Contratos Modificados en v3.8.0
- `app/build.gradle.kts`:
  - `versionCode` incrementado de 57 a **58**.
  - `versionName` actualizado de "3.7.7" a **"3.8.0"**.
- `MusicNativeSourceCoordinator.kt`:
  - Incorporación de `powerState: StateFlow<McuState>` y callback `onPowerSessionInvalidated: () -> Unit`.
  - Método sincrónico `powerSessionRevision(): Long?` que detecta cambios en `current.powerRevision` o transiciones a reposo (`!current.powerAwake`).
  - Al invalidarse la sesión de energía: cancela `continuityJob`, ejecuta `autoReturnGate.clear()`, invoca `NativeRadioContinuityProcess.clear()` y notifica a `onPowerSessionInvalidated()`.
  - Registro de lanzamientos y armados condicionados a `powerSessionRevision() != null`.
- `MusicManager.kt`:
  - Vinculación de `onPowerSessionInvalidated` para ejecutar `autoResumeWaitController.clear()` y resetear `pendingAutoResumeReturnPackage = null`.
  - Verificación de `nativeSourceCoordinator.powerSessionRevision()` en `markAutoResumeLaunch`, `markStartupAutoLaunch`, `tryResumePackageInBackground` y `autoResumeSession`.
  - Aborto de `ctrl.transportControls.play()` si la revisión de energía cambió entre la planificación y la ejecución.
- `JancarRadioClient.kt`:
  - Función interna `powerStillCurrent()` dentro de `reopenForContinuity`.
  - Comprobación sincrónica antes de `transactUnit(TRANSACTION_OPEN)` y antes de `transactUnit(TRANSACTION_SET_FREQ)`, abortando con `false` si la MCU se encuentra suspendida o cambió de revisión.
- `NativeRadioContinuityCoordinator.kt` (`NativeRadioContinuityProcess`):
  - Inclusión de `powerRevision` y método sincrónico `powerAllowsRecovery()`.
  - Purga automática `coordinator.clear()` ante discrepancias de revisión de energía o estado inactivo de la MCU.

### Pruebas Específicas de v3.8.0
- `app/src/test/java/com/ruben/launcherruby/features/music/session/MusicPowerSessionTest.kt` (nueva suite).
- `app/src/test/java/com/ruben/launcherruby/features/music/session/NativeRadioContinuityLifecycleTest.kt` (ampliada con validación de ciclos de energía).

</details>
