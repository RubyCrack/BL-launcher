# MusicManager Phase 2 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extract auto-resume runtime ownership and package metadata IO from `MusicManager` without changing its public API or behavior.

**Architecture:** Phase 2A introduces an Android-free `MusicAutoResumeController` around the existing decision coordinator; `MusicManager` adapts its active `MediaController` into a small session snapshot. Phase 2B introduces `MusicPackageMetadataResolver`, backed by an injectable package backend, while `MusicManager` retains session choice and final `MusicState` publication.

**Tech Stack:** Kotlin, coroutines, StateFlow, Android MediaSession/PackageManager APIs, JUnit 4, Android 9.

**Spec:** `docs/superpowers/specs/2026-08-26-music-manager-phase2-design.md`

## Global Constraints

- Keep the 30-second auto-resume window, 3-second retry interval, five-attempt limit and 1-second poll interval.
- Keep `MusicManager` public methods and all Home callers unchanged.
- Keep manual open from arming auto-resume.
- Keep native-radio continuity and auto-return in `MusicNativeSourceCoordinator`.
- Keep `MusicState`, artwork and StateFlow publication inside `MusicManager`.
- Keep Android 9 compatibility and add no dependency.
- Do not generate an APK.

---

### Task 1: Auto-Resume Runtime Controller

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/session/MusicAutoResumeController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/session/MusicAutoResumeControllerTest.kt`
- Reuse: `app/src/main/java/com/ruben/launcherruby/features/music/session/MusicAutoResumeCoordinator.kt`

**Interfaces:**
- Produce `MusicAutoResumeSession(packageName, playingOrBuffering, playAllowed, radioActive, requestPlay)`.
- Produce `mark(packageName)`, `evaluate(session)`, `expire(nowMs)`, `cancel(packageName, reason)`, `hasPendingRequests()` and `clear()`.
- Keep scheduling outside this pure controller until Task 2; this task owns decisions, diagnostics and ready/play dispatch.

- [ ] **Step 1: Write failing controller tests**

Cover READY exactly once, REQUEST_PLAY recording, WAIT without an active session, expiration diagnostics, manual cancellation and diagnostic throttling. Use a mutable fake clock and lists for ready packages, play requests and logs.

- [ ] **Step 2: Verify the tests fail because the controller is absent**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.session.MusicAutoResumeControllerTest`

- [ ] **Step 3: Implement the controller**

```kotlin
internal data class MusicAutoResumeSession(
    val packageName: String,
    val playingOrBuffering: Boolean,
    val playAllowed: Boolean,
    val radioActive: Boolean,
    val requestPlay: () -> Unit
)

internal class MusicAutoResumeController(
    private val coordinator: MusicAutoResumeCoordinator,
    private val nowMs: () -> Long,
    private val diagnosticSessionToken: () -> Long?,
    private val onReady: (String) -> Unit,
    private val onDiagnostic: (String) -> Unit,
    diagnosticHeartbeatMs: Long
) {
    private val logGate = ChangedOrHeartbeatGate(diagnosticHeartbeatMs)

    fun mark(packageName: String) = coordinator.mark(packageName, nowMs())
    fun evaluate(session: MusicAutoResumeSession?) {
        session ?: return
        val now = nowMs()
        val decision = coordinator.evaluate(
            session.packageName,
            session.playingOrBuffering,
            session.playAllowed,
            now
        )
        logDecision(session, decision, now)
        when (decision.action) {
            MusicAutoResumeCoordinator.Action.READY -> onReady(session.packageName)
            MusicAutoResumeCoordinator.Action.REQUEST_PLAY -> {
                coordinator.recordPlayDispatched(session.packageName, now)
                runCatching(session.requestPlay)
            }
            MusicAutoResumeCoordinator.Action.WAIT,
            MusicAutoResumeCoordinator.Action.EXPIRED -> Unit
        }
    }
    fun expire(): List<String> = coordinator.expire(nowMs()).onEach { packageName ->
        onDiagnostic("MUSIC_AUTORESUME_END pkg=$packageName reason=expired")
    }
    fun cancel(packageName: String, reason: String): Boolean {
        if (!coordinator.cancel(packageName)) return false
        onDiagnostic("MUSIC_AUTORESUME_END pkg=$packageName reason=$reason")
        return true
    }
    fun hasPendingRequests(): Boolean = coordinator.hasPendingRequests()
    fun clear() = coordinator.clear()

    private fun logDecision(
        session: MusicAutoResumeSession,
        decision: MusicAutoResumeCoordinator.Decision,
        now: Long
    ) {
        val token = diagnosticSessionToken() ?: return
        val diagnostic = "pkg=${session.packageName} decision=${decision.action} " +
            "attempt=${decision.attempt} ageMs=${decision.ageMs} " +
            "isPlayingOrBuffering=${session.playingOrBuffering} " +
            "esRadioActiva=${session.radioActive}"
        val logDecision = logGate.evaluate("$token|$diagnostic", now)
        if (logDecision.shouldLog) {
            onDiagnostic("MUSIC_AUTORESUME $diagnostic suppressed=${logDecision.suppressed}")
        }
    }
}
```

The decision mapping must preserve current strings beginning `MUSIC_AUTORESUME` and `MUSIC_AUTORESUME_END`.

- [ ] **Step 4: Run controller and existing coordinator tests**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.music.session.MusicAutoResume*'`

- [ ] **Step 5: Commit the pure runtime controller**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/session/MusicAutoResumeController.kt app/src/test/java/com/ruben/launcherruby/features/music/session/MusicAutoResumeControllerTest.kt
git commit -m "refactor: extract music auto resume decisions"
```

### Task 2: Auto-Resume Scheduling and MusicManager Delegation

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerAutoResumeDelegationContractTest.kt`

**Interfaces:**
- Consume `MusicAutoResumeController` from Task 1.
- Keep public facade signatures unchanged.
- Retain `tryResumePackageInBackground` in `MusicManager` because it is an immediate Home action, not pending auto-resume runtime.

- [ ] **Step 1: Write the failing delegation contract**

Assert that `MusicManager` contains `autoResumeController`, delegates launch marking, session callback evaluation and manual cancellation, and no longer owns `autoResumeCoordinator`, `autoResumeLogGate` or `intentarAutoResume`.

- [ ] **Step 2: Run the contract and observe the old ownership failure**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.MusicManagerAutoResumeDelegationContractTest`

- [ ] **Step 3: Adapt active sessions without moving product policy**

```kotlin
private fun autoResumeSession(controller: MediaController?): MusicAutoResumeSession? {
    controller ?: return null
    val playing = isSesionActiva(controller)
    val nativeRadio = fuenteEsRadioNativa(controller.packageName) ||
        JancarAppCatalog.isNativeRadioPackage(controller.packageName)
    return MusicAutoResumeSession(
        packageName = controller.packageName,
        playingOrBuffering = playing,
        playAllowed = AutoResumePolicy.shouldResume(
            autoResumeEnabled = profilePrefs.getBoolean(Prefs.Key.AUTO_RESUME, Prefs.Default.AUTO_RESUME),
            launchRequested = true,
            packageName = controller.packageName,
            isPlayingOrBuffering = playing,
            isNativeRadio = nativeRadio
        ),
        radioActive = esRadioActiva(),
        requestPlay = { controller.transportControls.play() }
    )
}
```

- [ ] **Step 4: Keep the existing coroutine loop as a thin scheduler**

The loop calls `autoResumeController.expire()` and `autoResumeController.evaluate(autoResumeSession(controladorActivo))`, then delays exactly 1,000 ms while requests remain. `liberar()` cancels the job and calls `autoResumeController.clear()`.

- [ ] **Step 5: Run all music tests and commit phase 2A**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.music.*'`

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerAutoResumeDelegationContractTest.kt
git commit -m "refactor: delegate music auto resume runtime"
```

### Task 3: Package Metadata Resolver

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/packageinfo/MusicPackageMetadataResolver.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/packageinfo/AndroidMusicPackageBackend.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/packageinfo/MusicPackageMetadataResolverTest.kt`
- Move ownership from: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`

**Interfaces:**
- Produce `MusicPackagePresentation(packageName: String, appName: String)`.
- Produce `preload(packageName, generation, onLoaded)`, `cachedLabel(packageName)` and `resolveFallback(packageName, generation, onResolved)`.
- Consume existing `InFlightKeyGate` and `LatestPackageRequestGate`.

- [ ] **Step 1: Write failing resolver tests with a fake backend**

Test bounded LRU behavior, duplicate preload suppression, package-name fallback after backend failure, latest-wins fallback results, stale lifecycle generation rejection and `clear()` invalidation.

- [ ] **Step 2: Verify the tests fail because resolver/backend are absent**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.packageinfo.MusicPackageMetadataResolverTest`

- [ ] **Step 3: Implement the backend boundary**

```kotlin
internal interface MusicPackageBackend {
    fun exists(packageName: String): Boolean
    fun label(packageName: String): String
}

internal class AndroidMusicPackageBackend(context: Context) : MusicPackageBackend {
    private val packageManager = context.applicationContext.packageManager
    override fun exists(packageName: String): Boolean = runCatching {
        packageManager.getApplicationInfo(packageName, 0)
    }.isSuccess
    override fun label(packageName: String): String = runCatching {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(packageName)
}
```

- [ ] **Step 4: Implement resolver ownership**

Use the supplied scope and dispatchers; perform backend calls on IO, deliver callbacks on Main, and check both resolver lease and lifecycle generation immediately before callback delivery. Keep the LRU limit at 20.

- [ ] **Step 5: Run resolver tests and commit**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.music.packageinfo.*'`

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/packageinfo app/src/test/java/com/ruben/launcherruby/features/music/packageinfo
git commit -m "refactor: extract music package metadata resolver"
```

### Task 4: Package Resolver Delegation and Final Verification

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerPackageResolverContractTest.kt`

**Interfaces:**
- Consume `MusicPackageMetadataResolver` from Task 3.
- Keep final `MusicState` construction and `statePublisher.publishNoControllerFallback` in `MusicManager`.

- [ ] **Step 1: Write a failing ownership contract**

Assert that `MusicManager` delegates preloads/fallback to `packageMetadataResolver` and no longer declares `appLabelCache`, `appLabelLoadGate`, `fallbackLookupGate` or direct `getApplicationInfo` calls.

- [ ] **Step 2: Delegate preload and fallback callbacks**

`precargarNombreApp` becomes a facade call. `publicarEstadoSinControlador` asks the resolver for `MusicPackagePresentation`, then computes native-radio flags and publishes the same `MusicState` as before.

- [ ] **Step 3: Preserve teardown order**

Call `packageMetadataResolver.clear()` after lifecycle generation invalidation and before scope cancellation. Update the lifecycle contract accordingly.

- [ ] **Step 4: Run complete verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug --console=plain
./scripts/audit-code.sh quick
git diff --check
graphify update .
```

- [ ] **Step 5: Review scope and commit phase 2B**

Confirm that session selection, transport, artwork, radio continuity and public signatures are unchanged.

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerPackageResolverContractTest.kt
git commit -m "refactor: delegate music package metadata"
```
