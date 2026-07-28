# Home Music Text Controller Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extract robust, lifecycle-safe Home music text rendering from `HomeActivity`.

**Architecture:** A pure state object produces independent title/subtitle update decisions and generation tokens. A narrow Android controller applies those decisions to two bound `TextView` instances and owns animation cleanup.

**Tech Stack:** Kotlin, Android Views, ViewPropertyAnimator, JUnit 4, Gradle

## Global Constraints

- Minimum supported platform remains Android 9 / API 28.
- Preserve the current `-50f/150 ms` and `+50f/200 ms` animation.
- Add no dependencies and make no XML or visual-design changes.
- Do not modify album-art, controls, radio, cruise-panel, or playback behavior.
- Do not generate an APK.

---

### Task 1: Pure Music Text State

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicTextState.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicTextStateTest.kt`

**Interfaces:**
- Produces: independent field decisions with update mode, target text, and generation.
- Consumes: `MusicTextAnimationPolicy.shouldAnimate(...)`.

- [ ] Write tests for first render, independent changes, repeats, paused/motion-disabled changes, rapid replacement, and invalidation.
- [ ] Run the focused test and confirm RED because the state object is absent.
- [ ] Implement the minimal state object and generation checks.
- [ ] Repeat the focused test and confirm GREEN.
- [ ] Commit the state and tests.

### Task 2: Android Controller

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicTextController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt`

**Interfaces:**
- Produces: `bindViews`, `render`, `onStop`, and `clear`.
- Consumes: `HomeMusicTextState`.

- [ ] Change compiled Home contracts to require controller binding, rendering delegation, `onStop`, and `clear`; confirm RED.
- [ ] Implement the controller with exact existing animation values and generation validation.
- [ ] Replace Activity caches/helpers with controller delegation while keeping cruise-panel delivery in the Activity.
- [ ] Run focused state, policy, and Home contract tests; confirm GREEN.
- [ ] Commit the controller integration.

### Task 3: Verification And Review

**Files:**
- No production changes unless review finds a defect.

- [ ] Run all unit tests and Kotlin compilation with `--rerun-tasks`.
- [ ] Run `lintDebug --rerun-tasks`.
- [ ] Run the concurrency guard, quick audit, and `git diff --check`.
- [ ] Confirm no APK was generated and review the complete diff against `master`.
