# Music Source and Profile Resolver Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extract the current music source, profile and package-normalization rules from `MusicManager` without changing their results.

**Architecture:** Introduce a top-level `MusicAppProfile` model and an Android-free `MusicSourceProfileResolver` that reuses `MediaSourceResolver` for source priority. `MusicManager` remains the Android/OEM adapter and delegates immutable facts while retaining session lifecycle and final state publication.

**Tech Stack:** Kotlin, Android MediaSession, JUnit 4, Android 9.

**Spec:** `docs/superpowers/specs/2026-08-26-music-source-profile-resolver-design.md`

## Global Constraints

- Preserve every existing package profile field and source-priority result.
- Preserve all `MusicManager` Home-facing methods and flows.
- Keep Android/OEM reads, metadata detector state and state publication in `MusicManager`.
- Add no dependency and retain Android 9 compatibility.
- Do not simplify or merge radio rules in this phase.
- Do not generate an APK.

---

### Task 1: Independent Profile Model and Resolver

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/MusicAppProfile.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/MusicSourceProfileResolver.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/MusicSourceProfileResolverTest.kt`

**Interfaces:**
- Produce: `MusicAppProfile(esRadio, nombreMostrable, ignorarDuracion, estadosReproduciendo, usaSkipParaEmisora, esRadioNativa)`.
- Produce: `MusicSourceProfileResolver.source(input: MediaSourceResolver.Input)`.
- Produce: `profile(packageName, source, genericRadioDetected)`.
- Produce: `resolvePackages(controllerPackage, source, preferredPackage, preferredPackageIsNativeRadio, preferredNativeRadioPackage)` with a lazy fallback provider.
- Produce: `MusicSessionPackageResolution(persistentPackage, visualPackage)`.

- [ ] **Step 1: Write failing characterization tests**

Create table-driven tests asserting all current package profiles:

```kotlin
val expected = mapOf(
    "com.android.car.radio" to MusicAppProfile(true, "Radio FM", true, RADIO_STATES, false, true),
    "fm.rockfm.radio" to MusicAppProfile(true, "Rock FM", true, RADIO_STATES, true, false),
    "com.ivoox.app.android" to MusicAppProfile(true, "iVoox", true, RADIO_STATES, true, false),
    "es.cope.android" to MusicAppProfile(true, "COPE", true, RADIO_STATES, true, false),
    "com.onda.android" to MusicAppProfile(true, "Onda Cero", true, RADIO_STATES, true, false),
    "es.cadenaser.android" to MusicAppProfile(true, "Cadena SER", true, RADIO_STATES, true, false),
    "com.mytuner.radio" to MusicAppProfile(true, "myTuner Radio", true, RADIO_STATES, true, false),
    "com.radio.fmradio" to MusicAppProfile(true, "FM Radio", true, RADIO_STATES, false, true),
    "com.jancar.radio" to MusicAppProfile(true, "Radio", true, RADIO_STATES, false, true),
    "com.xyauto.radio" to MusicAppProfile(true, "Radio", true, RADIO_STATES, false, true)
)
```

Also test native-radio proxy precedence over known/generic profiles, known package precedence over generic radio, source priority via `MediaSourceResolver`, preferred native-radio persistence, catalog fallback and regular-package passthrough.

- [ ] **Step 2: Run the focused test and verify red**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.MusicSourceProfileResolverTest --console=plain
```

Expected: compilation failure because `MusicAppProfile` and `MusicSourceProfileResolver` do not exist.

- [ ] **Step 3: Implement the model and resolver**

Define `MusicAppProfile` with the exact current defaults. In the resolver, keep the current `RADIO_STATES`, generic profile, proxy profile and fallback map. Delegate source ordering to:

```kotlin
fun source(input: MediaSourceResolver.Input): MediaSourceResolver.Source =
    MediaSourceResolver.resolve(input)
```

Implement profile priority exactly:

```kotlin
fun profile(
    packageName: String,
    source: MediaSourceResolver.Source,
    genericRadioDetected: () -> Boolean
): MusicAppProfile? = when {
    source == MediaSourceResolver.Source.NATIVE_RADIO -> proxyRadioProfile
    fallbackProfiles.containsKey(packageName) -> fallbackProfiles[packageName]
    genericRadioDetected() -> genericRadioProfile
    else -> null
}
```

Package persistence returns the controller package unless the source is native radio. For native radio, use a valid preferred native-radio package first and then invoke the supplied catalog fallback lazily. Compute it once and return persistent and visual packages together; visual package falls back to the controller package when persistence is null.

- [ ] **Step 4: Run resolver tests and commit**

Run the focused resolver test, then:

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/MusicAppProfile.kt app/src/main/java/com/ruben/launcherruby/features/music/MusicSourceProfileResolver.kt app/src/test/java/com/ruben/launcherruby/features/music/MusicSourceProfileResolverTest.kt
git commit -m "refactor: extract music source profile rules"
```

### Task 2: MusicManager Delegation

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicStateBuilder.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/music/MusicStateBuilderTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerSourceProfileDelegationContractTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerProfileCacheContractTest.kt`

**Interfaces:**
- Consume `MusicAppProfile` and `MusicSourceProfileResolver` from Task 1.
- Keep `MusicManager` responsible for producing `MediaSourceResolver.Input` from Jancar/catalog facts.
- Keep metadata generic-radio detection in `RadioMetadataDetector`.

- [ ] **Step 1: Write the failing delegation contract**

Assert that `MusicManager` declares `sourceProfileResolver`, delegates source/profile/persistent/visual package decisions, and no longer declares `PERFILES_FALLBACK`, `GENERIC_RADIO_PROFILE`, `PROXY_RADIO_PROFILE` or nested `data class AppProfile`.

- [ ] **Step 2: Run the contract and verify old ownership fails**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.MusicManagerSourceProfileDelegationContractTest --console=plain
```

- [ ] **Step 3: Migrate the model mechanically**

Replace `MusicManager.AppProfile` with `MusicAppProfile` in `MusicStateBuilder` and its tests. Do not modify any profile-field reads or state-building conditions.

- [ ] **Step 4: Delegate manager decisions**

Construct one `MusicSourceProfileResolver`. Keep `sourceInput()` in `MusicManager` as the live-fact adapter, then delegate:

```kotlin
private fun fuenteNativa(packageName: String?) =
    sourceProfileResolver.source(sourceInput(packageName))
```

Pass `radioDetector.esRadioGenerica(meta, playbackState)` into resolver profile selection. For package normalization, compute catalog booleans and preferred native-radio package in the manager and pass them as immutable arguments. Keep native RDS labels and app labels unchanged.

Use one `resolveSessionPackages()` adapter to gather package facts and consume the resolver's
persistent/visual result. Add `perfilCacheResolved` plus `invalidatePerfilCache()` so a resolved
null profile is cached until the same callbacks that previously assigned `perfilCache = null`.

- [ ] **Step 5: Run all music tests and commit**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.music.*' --console=plain
```

Then commit:

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt app/src/main/java/com/ruben/launcherruby/features/music/MusicStateBuilder.kt app/src/test/java/com/ruben/launcherruby/features/music/MusicStateBuilderTest.kt app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerSourceProfileDelegationContractTest.kt
git commit -m "refactor: delegate music source profile resolution"
```

### Task 3: Final Verification

**Files:**
- Verify only; production behavior must not change.

**Interfaces:**
- Consume the completed Task 1 and Task 2 tree.
- Produce a clean, verified feature branch ready for integration.

- [ ] **Step 1: Run full verification without APK assembly**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug --console=plain
./scripts/audit-code.sh quick
git diff --check
graphify update .
```

- [ ] **Step 2: Review the final scope**

Confirm with `git diff master...HEAD` that transport, auto-resume, artwork, timers, public methods and XML resources are unchanged. Confirm the branch contains no uncommitted source files.
