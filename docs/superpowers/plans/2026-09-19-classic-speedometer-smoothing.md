# Classic Speedometer Smoothing Implementation Plan

> **For agentic workers:** Execute with `superpowers:subagent-driven-development`. Luna/Max owns the bounded edit; Astra/root verifies and reviews the complete diff.

**Goal:** Make the Classic speedometer needle move continuously between telemetry samples while keeping the numeric speed immediate and accurate.

**Architecture:** A pure motion policy decides whether to snap or animate and chooses a bounded duration. `ClassicSpeedometerView` keeps the authoritative speed state separate from its rendered needle fraction, retargets from the current visual position and owns one cancellable animator.

**Tech Stack:** Kotlin, Android `ValueAnimator`, existing `ClassicSpeedometerState`, JUnit4.

**Spec:** `../specs/2026-09-19-headless-radar-runtime-and-speedometer-design.md`

## Constraints

- Keep the numeric speed and accessibility text immediate; smooth only the needle.
- Maintain one animator, with no frame loop, observer, service or background work.
- Retarget from the currently rendered fraction, never from the previous telemetry sample.
- Clamp fractions, snap negligible changes, and bound every animation to 140–280 ms.
- Cancel and clear animation on missing data and view detachment.
- Preserve current scale, colors, drawing allocations and speed-state semantics.
- No global suite, dependency changes or unrelated visual redesign.

## Task 1 — Define the pure needle motion policy

**Files:**

- Create `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicNeedleMotionPolicy.kt`
- Create `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicNeedleMotionPolicyTest.kt`

- [ ] Write failing tests for clamping, negligible movement, medium movement, maximum duration and reverse direction.
- [ ] Implement a deterministic decision type:

```kotlin
internal data class ClassicNeedleMotionDecision(
    val fromFraction: Float,
    val toFraction: Float,
    val animate: Boolean,
    val durationMs: Long,
)

internal object ClassicNeedleMotionPolicy {
    private const val SNAP_DELTA = 0.001f
    private const val MIN_DURATION_MS = 140L
    private const val MAX_DURATION_MS = 280L

    fun resolve(currentFraction: Float, targetFraction: Float): ClassicNeedleMotionDecision
}
```

- [ ] Clamp both inputs to `0f..1f`; snap when the absolute delta is below `SNAP_DELTA`; otherwise scale duration from 140 ms toward 280 ms by delta and clamp the result.
- [ ] Run `ClassicNeedleMotionPolicyTest` and commit `test: define speedometer needle motion`.

## Task 2 — Animate only the rendered needle

**Files:**

- Modify `app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt`
- Modify `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerViewContractTest.kt`
- Keep `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerState.kt` behavior unchanged
- Keep `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerStateTest.kt` passing

- [ ] Extend the view contract test to require separate authoritative and rendered state, retargeting from the rendered value, a single animator and cancellation in `onDetachedFromWindow`.
- [ ] Add these fields:

```kotlin
private var renderedNeedleFraction = state.needleFraction
private var speedAnimator: ValueAnimator? = null
```

- [ ] Keep `setSpeed` ordering explicit: resolve/assign `ClassicSpeedometerState`, update display text and accessibility immediately, then retarget the needle and invalidate.
- [ ] Add the animation boundary:

```kotlin
private fun animateNeedleTo(targetFraction: Float, hasData: Boolean) {
    speedAnimator?.cancel()
    speedAnimator = null

    if (!hasData) {
        renderedNeedleFraction = 0f
        invalidate()
        return
    }

    val decision = ClassicNeedleMotionPolicy.resolve(
        currentFraction = renderedNeedleFraction,
        targetFraction = targetFraction,
    )
    if (!decision.animate) {
        renderedNeedleFraction = decision.toFraction
        invalidate()
        return
    }

    speedAnimator = ValueAnimator.ofFloat(
        decision.fromFraction,
        decision.toFraction,
    ).apply {
        duration = decision.durationMs
        interpolator = DecelerateInterpolator()
        addUpdateListener { animator ->
            renderedNeedleFraction = animator.animatedValue as Float
            invalidate()
        }
        start()
    }
}
```

- [ ] Rotate the needle from `renderedNeedleFraction`; keep labels, number, content description and state calculations on the immediate `state`.
- [ ] Cancel both speed and existing bearing animators in `onDetachedFromWindow`, null their references and prevent a detached callback from retaining the view.
- [ ] Run policy, view-contract and state tests; commit `fix: smooth classic speedometer needle`.

## Task 3 — Focused acceptance and review

- [ ] Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.dashboard.ClassicNeedleMotionPolicyTest' \
  --tests 'com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedometerViewContractTest' \
  --tests 'com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedometerStateTest' \
  --console=plain
```

- [ ] Run `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin assembleDebug --console=plain`.
- [ ] Run `git diff --check`; inspect the view for multiple animators, stale callbacks, allocations in `onDraw` and delayed numeric updates.
- [ ] Run `graphify update .` and confirm the view depends on the pure motion policy.
- [ ] Astra/root performs the final read-only review. Any fix requires repeating the focused tests and review.
- [ ] Record the sole physical-car check: accelerate and decelerate through low and motorway speeds, confirming the number tracks telemetry immediately while the needle remains fluid and settles without lag.

## Stop condition

Stop when the Classic numeric speed remains exact per sample, the needle uses one finite retargetable animation, detach/missing-data cleanup is proven, focused verification passes, and only subjective in-car tuning remains.
