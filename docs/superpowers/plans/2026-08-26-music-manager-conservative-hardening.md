# MusicManager Conservative Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Prevent stale or duplicate PackageManager work and complete MusicManager teardown without changing music behavior.

**Architecture:** Keep `MusicManager` as the public facade. Add two small, Android-free concurrency gates: one latest-wins gate for fallback state resolution and one keyed in-flight gate for app-label preloads. Existing lifecycle generations remain the final publication guard.

**Tech Stack:** Kotlin, coroutines, StateFlow, JUnit 4, Android MediaSession APIs compatible with Android 9.

**Spec:** `docs/superpowers/specs/2026-08-26-music-manager-conservative-hardening-design.md`

## Global Constraints

- Preserve active-session selection and preferred-package persistence.
- Preserve auto-resume windows, retry intervals and retry count.
- Preserve transport controls, visible metadata, artwork and native-radio behavior.
- Keep Android 9 compatibility.
- Do not generate an APK.

---

### Task 1: Latest-Wins Fallback Lookup

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/policy/LatestPackageRequestGate.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/policy/LatestPackageRequestGateTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`

**Interfaces:**
- Produces: `LatestPackageRequestGate.acquire(packageName): Lease?`, `isCurrent(lease): Boolean`, `release(lease)` and `clear()`.
- Consumes: the existing `publicarEstadoSinControlador(generation)` lifecycle generation.

- [ ] **Step 1: Write the failing gate tests**

```kotlin
@Test fun samePackageWhilePendingIsDeduplicated() {
    val gate = LatestPackageRequestGate()
    assertNotNull(gate.acquire("spotify"))
    assertNull(gate.acquire("spotify"))
}

@Test fun newerPackageInvalidatesOlderResponse() {
    val gate = LatestPackageRequestGate()
    val old = gate.acquire("spotify")!!
    val current = gate.acquire("deezer")!!
    assertFalse(gate.isCurrent(old))
    assertTrue(gate.isCurrent(current))
}
```

- [ ] **Step 2: Run the focused test and confirm unresolved production symbols**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.policy.LatestPackageRequestGateTest`

- [ ] **Step 3: Implement the synchronized generation gate**

```kotlin
internal class LatestPackageRequestGate {
    data class Lease(val packageName: String, val generation: Long)
    private val lock = Any()
    private var generation = 0L
    private var active: Lease? = null

    fun acquire(packageName: String): Lease? = synchronized(lock) {
        if (active?.packageName == packageName) return@synchronized null
        Lease(packageName, ++generation).also { active = it }
    }

    fun isCurrent(lease: Lease): Boolean = synchronized(lock) { active == lease }
    fun release(lease: Lease) {
        synchronized(lock) { if (active == lease) active = null }
    }
    fun clear() {
        synchronized(lock) { generation++; active = null }
    }
}
```

- [ ] **Step 4: Guard `publicarEstadoSinControlador`**

Capture the preferred package before launching IO, acquire a lease, reject a stale lease before publication and release it in `finally`. Clear the gate from `liberar()`.

```kotlin
val requestedPackage = paquetePreferido.orEmpty()
val lease = fallbackLookupGate.acquire(requestedPackage) ?: return
scope.launch(DispatcherProvider.io) {
    try {
        val packageName = requestedPackage.takeIf { pkg ->
            pkg.isNotBlank() && runCatching {
                context.packageManager.getApplicationInfo(pkg, 0)
                true
            }.getOrDefault(false)
        }.orEmpty()
        withContext(DispatcherProvider.main) {
            if (!fallbackLookupGate.isCurrent(lease)) return@withContext
            val nativeRadioActive = fuenteEsRadioNativa(packageName)
            statePublisher.publishNoControllerFallback(
                generation,
                MusicState(
                    paqueteApp = packageName,
                    appName = packageName.takeIf { it.isNotBlank() }
                        ?.let(::obtenerNombreApp).orEmpty(),
                    esRadio = nativeRadioActive,
                    radioUsesSkip = nativeRadioActive
                )
            )
        }
    } finally {
        fallbackLookupGate.release(lease)
    }
}
```

- [ ] **Step 5: Run the focused test and music package tests**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.music.*'`

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/policy/LatestPackageRequestGate.kt app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt app/src/test/java/com/ruben/launcherruby/features/music/policy/LatestPackageRequestGateTest.kt
git commit -m "fix: reject stale music fallback lookups"
```

### Task 2: Deduplicated App-Label Preload

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/policy/InFlightKeyGate.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/policy/InFlightKeyGateTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`

**Interfaces:**
- Produces: `InFlightKeyGate<K>.acquire(key): Boolean`, `release(key)` and `clear()`.
- Consumes: the existing bounded `appLabelCache` and lifecycle generation.

- [ ] **Step 1: Write failing tests for duplicate and independent keys**

```kotlin
@Test fun duplicateKeyIsRejectedUntilReleased() {
    val gate = InFlightKeyGate<String>()
    assertTrue(gate.acquire("spotify"))
    assertFalse(gate.acquire("spotify"))
    gate.release("spotify")
    assertTrue(gate.acquire("spotify"))
}

@Test fun distinctKeysCanRunTogether() {
    val gate = InFlightKeyGate<String>()
    assertTrue(gate.acquire("spotify"))
    assertTrue(gate.acquire("deezer"))
}
```

- [ ] **Step 2: Run the focused test and confirm it fails because the gate is absent**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.policy.InFlightKeyGateTest`

- [ ] **Step 3: Implement the synchronized keyed set**

```kotlin
internal class InFlightKeyGate<K> {
    private val lock = Any()
    private val keys = mutableSetOf<K>()
    fun acquire(key: K): Boolean = synchronized(lock) { keys.add(key) }
    fun release(key: K) {
        synchronized(lock) { keys.remove(key) }
    }
    fun clear() {
        synchronized(lock) { keys.clear() }
    }
}
```

- [ ] **Step 4: Wrap `precargarNombreApp` work in the gate**

Acquire after the LRU cache check, return when already loading, and release in `finally` so failures and cancellation cannot permanently block a package. Clear the gate in `liberar()`.

```kotlin
if (!appLabelLoadGate.acquire(packageName)) return
scope.launch(DispatcherProvider.io) {
    try {
        val label = runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(packageName)
        if (generation == lifecycleGeneration.get()) {
            synchronized(appLabelCache) { appLabelCache[packageName] = label }
            requestUpdate()
        }
    } finally {
        appLabelLoadGate.release(packageName)
    }
}
```

- [ ] **Step 5: Run all music tests and commit**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.music.*'`

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/policy/InFlightKeyGate.kt app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt app/src/test/java/com/ruben/launcherruby/features/music/policy/InFlightKeyGateTest.kt
git commit -m "perf: deduplicate music app label loads"
```

### Task 3: Defensive Teardown and Verification

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerLifecycleContractTest.kt`

**Interfaces:**
- Consumes: `MusicManager.liberar()` and its existing `onAutoResumeReady` callback.
- Produces: no new public API.

- [ ] **Step 1: Write a failing lifecycle contract**

Assert that `liberar()` invalidates lifecycle generation before cancellation, clears both lookup gates, clears `onAutoResumeReady`, stops the native coordinator and stops the session controller before cancelling the scope.

```kotlin
@Test fun releaseClearsExternalCallbackAndAsyncOwners() {
    val release = musicManagerSource.substringAfter("fun liberar()")
        .substringBefore("fun togglePlayPause()")
    assertTrue(release.contains("fallbackLookupGate.clear()"))
    assertTrue(release.contains("appLabelLoadGate.clear()"))
    assertTrue(release.contains("onAutoResumeReady = null"))
    assertTrue(release.indexOf("nativeSourceCoordinator.stop()") <
        release.indexOf("sessionConnectionController.stop()"))
    assertTrue(release.indexOf("sessionConnectionController.stop()") <
        release.indexOf("scope.cancel()"))
}
```

- [ ] **Step 2: Run the contract and verify the missing callback cleanup fails**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.MusicManagerLifecycleContractTest`

- [ ] **Step 3: Add the minimal defensive cleanup**

Set `onAutoResumeReady = null` inside `liberar()` and retain best-effort owner shutdown ordering.

- [ ] **Step 4: Run complete verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug --console=plain
./scripts/audit-code.sh quick
git diff --check
graphify update .
```

- [ ] **Step 5: Commit the verified hardening**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerLifecycleContractTest.kt
git commit -m "fix: complete music manager teardown"
```

### Task 4: Phase-2 Recommendation

**Files:**
- No production changes.

**Interfaces:**
- Consumes: final `MusicManager` responsibility map and hardening diff.
- Produces: a concise user-facing recommendation for the next structural extraction.

- [ ] **Step 1: Measure final responsibility boundaries**

Use Graphify and source references to compare auto-resume, session orchestration, fallback package resolution and state construction.

- [ ] **Step 2: Recommend one phase-2 extraction**

Present the highest-value boundary, expected line reduction, behavioral risk and radio validation needs after the conservative branch is ready.
