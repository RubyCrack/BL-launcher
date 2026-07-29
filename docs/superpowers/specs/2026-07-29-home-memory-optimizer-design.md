# Home Memory Optimizer Design

## Goal

Replace the permanently active-looking Home dock button with a one-tap,
rocket-shaped memory optimizer for low-end Android 9 head units. The action
must reclaim expendable background processes without interrupting BlackBird,
music, navigation, phone, search, Android, or Jancar services.

## Scope

- The shared bottom dock changes `btnHome` from the generic calendar-like icon
  to a white rocket vector and the accessible label `Optimizar memoria`.
- The existing active pill remains because it gives the primary maintenance
  action a large, visible target. The button height becomes at least 48 dp.
- A tap starts optimization immediately and uses the existing bounded bounce
  feedback. A short cooldown rejects repeated taps while work is running.
- Completion uses `AlertUtils`, with the number of packages requested for
  cleanup and a positive available-memory delta only when that measurement is
  meaningful.
- The old search/navigation clearing side effect is removed from `btnHome`.
- No confirmation dialog, settings screen, vendor broadcast, APK generation,
  dependency, or dashboard-specific layout is introduced.

## Safety Model

The optimizer uses `ActivityManager.killBackgroundProcesses`, available on
Android 9 with `android.permission.KILL_BACKGROUND_PROCESSES`. It never uses
the Jancar `request_close_all_app` broadcast because the inspected firmware
eventually calls `forceStopPackage()` and does not protect BlackBird or the
active music application.

Candidate packages come only from single-package running processes whose
importance is `IMPORTANCE_CACHED` or less important. Each package must also
represent an enabled, non-system application that declares no Android
services. Shared processes and packages with `FLAG_SYSTEM` or
`FLAG_UPDATED_SYSTEM_APP` are excluded.

The protected package set always includes:

- BlackBird's own package.
- The currently resolved music package.
- The configured navigation, phone, and search packages.
- Android framework packages and Jancar/vendor packages.
- Packages from any process that is foreground, visible, perceptible, or
  service-important.

Blank package names are ignored. A package is requested at most once per run.
Its process importance is checked again immediately before the request.
Failures for one package are isolated and do not abort the remaining cleanup.
The reported count includes only requests accepted without an exception; the
void Android API does not confirm that a process was terminated.

## Architecture

`HomeMemoryOptimizationPolicy` is a pure Kotlin selector. It consumes process
snapshots, application classifications, and protected package names, then
returns a deterministic set of eligible packages.

`HomeMemoryOptimizer` is the Android adapter. It reads process and package
metadata, measures `ActivityManager.MemoryInfo.availMem`, invokes
`killBackgroundProcesses`, waits briefly for asynchronous reclaim, and returns
an immutable result. It performs no UI work.

`HomeMemoryOptimizerController` owns the single-flight/cooldown behavior. It
runs optimization through `lifecycleScope` on `DispatcherProvider.io`, derives
the protected packages at tap time, and posts the compact result through
`AlertUtils`.

`HomeActivity` only constructs the controller from existing music and profile
preferences and delegates the dock click. This keeps process-management logic
out of the already large Activity.

## Feedback

The primary message is `Optimización solicitada para N aplicaciones`. If no
package qualifies, the message is `No hay aplicaciones en caché para
optimizar`. Failure to enumerate or revalidate processes, and a run where
every cleanup request throws, produce an error instead of the no-candidates
message. A positive measured delta may append `· +N MB disponibles`; zero or
negative deltas are omitted because available RAM naturally fluctuates.

## Verification

Pure unit tests cover protected packages, process importance, system apps,
duplicate packages, blank values, and mixed candidate lists. Controller
contracts cover delegation and required protected inputs. Android Lint,
Kotlin compilation, the full unit suite, concurrency guard, quick audit, and
`git diff --check` must pass. No APK is generated.
