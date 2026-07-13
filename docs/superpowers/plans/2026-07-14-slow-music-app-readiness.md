# Slow Music App Readiness Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Esperar confirmacion real de reproduccion antes de devolver Spotify u otra app musical lenta a segundo plano.

**Architecture:** Un `MusicAutoResumeCoordinator` JVM puro mantendra solicitudes, expiracion, reintentos y decisiones. `MusicManager` aportara MediaSession, jobs y transporte Android; Home conservara los timers de retorno y autoarranque.

**Tech Stack:** Kotlin, Android MediaSession, coroutines, JUnit 4 y Gradle Android.

## Global Constraints

- Mantener Android 9 y `minSdk 28`.
- Ventana `30_000L`, reintento `3_000L`, maximo cinco intentos.
- Retorno tras readiness `3_000L`; separacion entre apps `12_000L`.
- No cambiar apertura manual, radio nativa, seleccion de sesiones ni metadatos.
- No agregar preferencias ni dependencias.

---

### Task 1: Coordinador puro de readiness

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/session/MusicAutoResumeCoordinator.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/session/MusicAutoResumeCoordinatorTest.kt`

**Interfaces:**
- Produces: `mark`, `evaluate`, `recordPlayDispatched`, `expire`, `cancel`, `clear` y `hasPendingRequests`.
- Actions: `WAIT`, `REQUEST_PLAY`, `READY`, `EXPIRED`.

- [ ] **Step 1: Escribir pruebas rojas**

```kotlin
@Test fun delayedSessionCanStillRequestPlay() {
    val coordinator = coordinator()
    coordinator.mark("com.spotify.music", 0L)
    assertEquals(Action.REQUEST_PLAY, coordinator.evaluate("com.spotify.music", false, true, 10_000L).action)
}

@Test fun dispatchedPlayDoesNotMeanReady() {
    val coordinator = coordinator()
    coordinator.mark("com.spotify.music", 0L)
    coordinator.recordPlayDispatched("com.spotify.music", 1_000L)
    assertEquals(Action.WAIT, coordinator.evaluate("com.spotify.music", false, true, 2_000L).action)
}

@Test fun playbackConfirmationIsReadyExactlyOnce() {
    val coordinator = coordinator()
    coordinator.mark("com.spotify.music", 0L)
    assertEquals(Action.READY, coordinator.evaluate("com.spotify.music", true, true, 10_000L).action)
    assertEquals(Action.WAIT, coordinator.evaluate("com.spotify.music", true, true, 10_001L).action)
}
```

Agregar casos para intervalo de 3 segundos, cinco intentos, expiracion a 30 segundos,
reemplazo de paquete y cancelacion manual.

- [ ] **Step 2: Confirmar rojo**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.session.MusicAutoResumeCoordinatorTest`

Expected: fallo de compilacion porque el coordinador no existe.

- [ ] **Step 3: Implementar API exacta**

```kotlin
internal class MusicAutoResumeCoordinator(
    private val windowMs: Long,
    private val retryIntervalMs: Long,
    private val maxAttempts: Int
) {
    enum class Action { WAIT, REQUEST_PLAY, READY, EXPIRED }
    data class Decision(val action: Action, val ageMs: Long = 0L, val attempt: Int = 0)
    fun mark(packageName: String, nowMs: Long)
    fun evaluate(packageName: String?, playingOrBuffering: Boolean, playAllowed: Boolean, nowMs: Long): Decision
    fun recordPlayDispatched(packageName: String, nowMs: Long)
    fun expire(nowMs: Long): List<String>
    fun cancel(packageName: String): Boolean
    fun clear()
    fun hasPendingRequests(): Boolean
}
```

Usar `ConcurrentHashMap`. `evaluate` consume `READY` una vez, consume `EXPIRED`, y
solo devuelve `REQUEST_PLAY` si esta permitido, quedan intentos y vencio el intervalo.

- [ ] **Step 4: Confirmar verde y commit**

Run: el comando del Step 2. Expected: `BUILD SUCCESSFUL`.

Commit: `test(music): define slow app readiness` con los dos archivos de Task 1.

---

### Task 2: Integracion en MusicManager

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`
- Delete: `app/src/main/java/com/ruben/launcherruby/features/music/session/AutoResumeLaunchRequests.kt`
- Delete: `app/src/test/java/com/ruben/launcherruby/features/music/session/AutoResumeLaunchRequestsTest.kt`

**Interfaces:**
- Consumes: `MusicAutoResumeCoordinator`.
- Produces: `onAutoResumeReady` solo despues de PLAYING o BUFFERING.

- [ ] **Step 1: Confirmar el fallo actual**

Run: `rg -n "onSuccess|autoResumeLaunchRequests.consume" app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`

Expected: el exito de `play()` consume la solicitud sin confirmar playback.

- [ ] **Step 2: Sustituir requests y crear un unico job**

```kotlin
private val autoResumeCoordinator = MusicAutoResumeCoordinator(30_000L, 3_000L, 5)
private var autoResumeWaitJob: Job? = null

private fun ensureAutoResumeWaitJob() {
    if (autoResumeWaitJob?.isActive == true) return
    autoResumeWaitJob = scope.launch(DispatcherProvider.main) {
        while (isActive && autoResumeCoordinator.hasPendingRequests()) {
            autoResumeCoordinator.expire(SystemClock.elapsedRealtime())
            intentarAutoResume(controladorActivo)
            delay(1_000L)
        }
    }
}
```

Marcar y arrancar el job desde los caminos automaticos no nativos. La apertura manual
cancela el paquete. `liberar()` cancela el job y limpia el coordinador.

- [ ] **Step 3: Confirmar readiness real**

`intentarAutoResume` debe llamar `evaluate`. `READY` notifica una vez;
`REQUEST_PLAY` registra el intento antes de enviar `transportControls.play()`;
`WAIT` y `EXPIRED` no retornan a Home. La ruta radio nativa cancela su paquete y
conserva `onNativeRadioReady`.

- [ ] **Step 4: Verificar y commit**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.music.*'`

Run: `./scripts/check-concurrency-patterns.sh`

Expected: ambos correctos. Commit: `fix(music): wait for real playback readiness`.

---

### Task 3: Tiempos seguros de Home

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/policy/AutoResumeReturnPolicy.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/music/policy/AutoResumeReturnPolicyTest.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/AutoLaunchTimingPolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/AutoLaunchTimingPolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeAutoLaunchController.kt`

**Interfaces:**
- Produces: readiness grace `3_000L` y app-to-app delay `12_000L`.

- [ ] **Step 1: Escribir pruebas rojas**

```kotlin
@Test fun slowHeadUnitTimingLeavesStartupRoom() {
    assertEquals(12_000L, AutoLaunchTimingPolicy.BETWEEN_APPS_DELAY_MS)
}

@Test fun realReadinessGetsThreeSecondGrace() {
    assertEquals(3_000L, AutoResumeReturnPolicy.RETURN_HOME_DELAY_MS)
}
```

- [ ] **Step 2: Confirmar rojo e implementar**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.startup.AutoLaunchTimingPolicyTest --tests com.ruben.launcherruby.features.music.policy.AutoResumeReturnPolicyTest`

Crear `AutoLaunchTimingPolicy` con `BETWEEN_APPS_DELAY_MS = 12_000L`, cambiar
`RETURN_HOME_DELAY_MS` a `3_000L` y usar la policy desde `HomeAutoLaunchController`.

- [ ] **Step 3: Verificacion completa y commit**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest assembleDebug`

Run: `./scripts/check-concurrency-patterns.sh` y `git diff --check`.

Expected: suite, APK y guard correctos. Commit: `fix(startup): allow slow music apps to settle`.
