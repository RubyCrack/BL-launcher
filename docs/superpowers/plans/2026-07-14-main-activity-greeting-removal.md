# MainActivity Greeting Removal Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove spoken and visual greetings from `MainActivity` while preserving clock/date and preventing stale profile launches.

**Architecture:** Add a pure `ProfileLaunchGate` that validates primitive activity/selection state before navigation. `MainActivity` will invoke it after visual confirmation and will no longer own TTS or a speech-grace coroutine.

**Tech Stack:** Kotlin, AndroidX lifecycle, Android View Binding, JUnit 4, Gradle Android plugin.

## Global Constraints

- Preserve the existing clock and formatted date.
- Remove every `TextToSpeech` lifecycle operation and all five greeting strings.
- Do not add dependencies.
- Launch immediately after visual confirmation, never while paused, finishing, destroyed, or cancelled.
- Keep unrelated local modifications out of task commits.

---

### Task 1: Lifecycle-aware profile launch gate

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/main/profile/ProfileLaunchGate.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/main/profile/ProfileLaunchGateTest.kt`

**Interfaces:**
- Consumes: primitive activity state from `MainActivity`.
- Produces: `ProfileLaunchGate.canLaunch(isResumed: Boolean, isFinishing: Boolean, isDestroyed: Boolean, selectionActive: Boolean): Boolean`.

- [ ] **Step 1: Write the failing tests**

```kotlin
class ProfileLaunchGateTest {
    @Test fun activeResumedSelectionCanLaunch() = assertTrue(
        ProfileLaunchGate.canLaunch(true, false, false, true)
    )

    @Test fun pausedActivityCannotLaunch() = assertFalse(
        ProfileLaunchGate.canLaunch(false, false, false, true)
    )

    @Test fun finishingActivityCannotLaunch() = assertFalse(
        ProfileLaunchGate.canLaunch(true, true, false, true)
    )

    @Test fun destroyedActivityCannotLaunch() = assertFalse(
        ProfileLaunchGate.canLaunch(true, false, true, true)
    )

    @Test fun cancelledSelectionCannotLaunch() = assertFalse(
        ProfileLaunchGate.canLaunch(true, false, false, false)
    )
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.main.profile.ProfileLaunchGateTest --console=plain
```

Expected: compilation failure because `ProfileLaunchGate` does not exist.

- [ ] **Step 3: Implement the minimal gate**

```kotlin
internal object ProfileLaunchGate {
    fun canLaunch(
        isResumed: Boolean,
        isFinishing: Boolean,
        isDestroyed: Boolean,
        selectionActive: Boolean
    ): Boolean = isResumed && !isFinishing && !isDestroyed && selectionActive
}
```

- [ ] **Step 4: Run the focused test and verify GREEN**

Run the command from Step 2.

Expected: `BUILD SUCCESSFUL` and all five tests pass.

- [ ] **Step 5: Commit the gate and tests**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/main/profile/ProfileLaunchGate.kt app/src/test/java/com/ruben/launcherruby/ui/main/profile/ProfileLaunchGateTest.kt
git commit -m "refactor(main): guard profile launch lifecycle"
```

### Task 2: Remove TTS and visual greetings

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt`
- Modify: `app/src/main/res/layout/activity_main.xml`
- Modify: `app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: `ProfileLaunchGate.canLaunch(...)` from Task 1.
- Produces: a date-only `actualizarFecha()` path and lifecycle-safe profile navigation.

- [ ] **Step 1: Establish the failing source scan**

Run:

```bash
rg -n "TextToSpeech|tts|hablar\(|txtSaludo|actualizarSaludo|saludo_(manana|tarde|noche)|hola_(papa|ruben)|TTS_EXIT_GRACE_MS" app/src/main
```

Expected: matches in `MainActivity.kt`, `activity_main.xml`, and `strings.xml`.

- [ ] **Step 2: Remove TTS ownership and delayed speech launch**

In `MainActivity.kt`:

```kotlin
private fun launchSelectedProfileIfAllowed(perfil: String) {
    val canLaunch = ProfileLaunchGate.canLaunch(
        isResumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
        isFinishing = isFinishing,
        isDestroyed = isDestroyed,
        selectionActive = animando
    )
    if (canLaunch) ejecutarLanzamiento(perfil)
}
```

Remove the TTS import/field, `iniciarTTS()`, `hablar()`, TTS shutdown, `delayedProfileLaunchJob`, `cancelarLanzamientoPerfilPendiente()`, `programarLanzamientoPerfil()`, `TTS_EXIT_GRACE_MS`, and `TTS_SPEECH_RATE`. Replace both profile-selection paths with `launchSelectedProfileIfAllowed(perfil)` at their existing visual completion points.

- [ ] **Step 3: Keep date while removing visual greeting**

Replace `actualizarSaludo()` with:

```kotlin
private fun actualizarFecha() {
    val cal = Calendar.getInstance()
    val diaNum = cal.get(Calendar.DAY_OF_MONTH)
    binding.fecha.text = "${fmtDiaSemana.format(cal.time)}, $diaNum ${fmtMes.format(cal.time)}"
}
```

Call `actualizarFecha()` from `onResume()`. Remove the `txtSaludo` alpha reset. Delete the `txtSaludo` view from `activity_main.xml` and update the block comment to `reloj + fecha`.

- [ ] **Step 4: Remove unused greeting resources**

Delete these resources from `strings.xml`:

```xml
<string name="saludo_manana">Buenos días</string>
<string name="saludo_tarde">Buenas tardes</string>
<string name="saludo_noche">Buenas noches</string>
<string name="hola_papa">Bienvenido Perfil 1.</string>
<string name="hola_ruben">Bienvenido Rubén.</string>
```

- [ ] **Step 5: Verify the source scan is clean**

Run the command from Step 1.

Expected: exit status `1` with no output because no greeting/TTS references remain.

- [ ] **Step 6: Run focused and full verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.main.profile.ProfileLaunchGateTest --console=plain
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./scripts/audit-code.sh full
```

Expected: focused tests pass; audit reports `FAIL: 0`; Android Lint passes; debug APK exists and is non-empty.

- [ ] **Step 7: Commit production cleanup**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt app/src/main/res/layout/activity_main.xml app/src/main/res/values/strings.xml
git commit -m "refactor(main): remove unused greetings"
```
