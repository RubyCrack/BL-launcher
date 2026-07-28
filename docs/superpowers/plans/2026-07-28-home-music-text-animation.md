# Home Music Text Animation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Stop Home from replaying unchanged title or subtitle animations during playback-state updates.

**Architecture:** Add a pure Kotlin decision policy and integrate it per text field in `HomeActivity`. Preserve the existing animation implementation and normalize views only for immediate updates.

**Tech Stack:** Kotlin, Android Views, JUnit 4, Gradle

## Global Constraints

- Minimum supported platform remains Android 9 / API 28.
- Add no dependency and make no XML or visual-design change.
- Do not modify album-art, cruise-panel, or playback-control behavior.
- Do not generate an APK.

---

### Task 1: Music Text Animation Policy

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/MusicTextAnimationPolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/MusicTextAnimationPolicyTest.kt`

**Interfaces:**
- Produces: `MusicTextAnimationPolicy.shouldAnimate(previousText: String?, nextText: String, motionAllowed: Boolean, isPlaying: Boolean): Boolean`

- [ ] **Step 1: Write failing policy tests**

Cover first render, identical text, changed text while playing, changed text
while paused, and motion disabled.

- [ ] **Step 2: Verify RED**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.MusicTextAnimationPolicyTest \
  --console=plain
```

Expected: test compilation fails because `MusicTextAnimationPolicy` does not exist.

- [ ] **Step 3: Implement the minimal pure policy**

Return true only when `previousText != null`, both texts differ, motion is
allowed, and playback is active.

- [ ] **Step 4: Verify GREEN**

Repeat the focused command and expect all policy tests to pass.

### Task 2: Home Integration

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt`

**Interfaces:**
- Consumes: `MusicTextAnimationPolicy.shouldAnimate(...)`

- [ ] **Step 1: Add a failing compiled contract**

Require `onMusicUiStateChanged` to invoke the policy separately for title and
subtitle and retain independent cached values.

- [ ] **Step 2: Verify RED**

Run the focused Home lifecycle contract and confirm the missing policy
invocations fail.

- [ ] **Step 3: Integrate independent title and subtitle updates**

Add `cacheUltimoSubtitulo`, compare each displayed field independently, call
the existing slide animation only when the policy allows it, and normalize the
individual view for immediate updates.

- [ ] **Step 4: Verify GREEN**

Run the policy and Home lifecycle contract tests and expect success.

### Task 3: Release Verification

**Files:**
- No production changes.

- [ ] **Step 1: Run the full unit suite and Kotlin compilation**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew \
  testDebugUnitTest compileDebugKotlin compileDebugUnitTestKotlin \
  --rerun-tasks --console=plain
```

- [ ] **Step 2: Run Android Lint**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew \
  lintDebug --rerun-tasks --console=plain
```

- [ ] **Step 3: Run repository guards**

```bash
bash scripts/check-concurrency-patterns.sh
bash scripts/audit-code.sh quick
git diff --check
```

Expected: no failures, only the five known advisory warnings, and no APK.
