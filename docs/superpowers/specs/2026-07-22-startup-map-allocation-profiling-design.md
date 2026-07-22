# Startup Map Allocation Profiling Design

**Date:** 2026-07-22

## Objective

Identify the exact deferred Google Maps phase responsible for post-startup jank
and correlate it with the continuous allocation and GC activity observed after
Home becomes visible. The diagnostic must capture cold startup automatically,
remain bounded and RAM-only on the hot path, and expose enough evidence to make
the subsequent optimization target unambiguous.

## Evidence and Problem Boundary

The captured log shows `HomeActivity` displayed in 601 ms, followed by Google
Maps dynamic-module initialization, 55 skipped frames, and two frames around
936 ms. It then shows a GC roughly every 2.1 seconds while the Java heap remains
stable around 8 MB. The current startup timeline records only
`MAP_INITIALIZED`, while free-form marks cover map inflation and load at a coarse
level. Runtime memory samples are available only during a manually started
performance session and use a five-second cadence, so they miss both the cold
start and short-lived phase boundaries.

This work first adds evidence. It does not guess that Maps, radar, diagnostics,
or another subsystem is the allocator, and it does not bundle an optimization
before a captured trace identifies the source.

## Chosen Approach

Use an automatic, process-local startup capture owned by `PerfProbe`. It begins
after Home's first frame, samples rapidly while Maps initializes, transitions to
a slower stabilization cadence after the map reports loaded, and then stops.
The capture performs no file I/O and stores a fixed maximum number of samples.
It is included in the existing diagnostics/performance export path.

Manual performance sessions remain unchanged. The startup capture is separate
because a user cannot reliably start a manual session before cold-start work has
already happened.

## Map Phase Model

Introduce a typed map phase model with first-write-wins timestamps for these
boundaries:

1. `DEFERRED`: map startup has been scheduled after the first shell frame.
2. `INFLATE_START`: lazy map layout inflation begins.
3. `INFLATE_END`: the map surface and `MapView` are available.
4. `MAP_VIEW_CREATE_START`: `MapView.onCreate` is about to run.
5. `MAP_VIEW_CREATE_END`: `MapView.onCreate` returned.
6. `GET_MAP_ASYNC_START`: `getMapAsync` is about to run.
7. `GET_MAP_ASYNC_END`: `getMapAsync` returned.
8. `MAP_READY_START`: Google Play services invoked `onMapReady`.
9. `MAP_READY_CONFIGURED`: synchronous GoogleMap configuration completed and
   asynchronous map assets were scheduled.
10. `MAP_LOADED`: Google Maps reported its first loaded map.
11. `STABILIZED`: the bounded post-load observation window completed.
12. `UNAVAILABLE`: the supported dashboard or runtime path has no usable map.
13. `FAILED`: map initialization threw; the diagnostic records a sanitized
    failure class while Home continues through its existing fallback.

`MAP_INITIALIZED` keeps its current semantic meaning for compatibility. The new
phase timeline explains what happened inside that coarse milestone.

## Allocation Capture

The capture starts when `INFLATE_START` is recorded. It takes samples every
250 ms until `MAP_LOADED`, then every 1 second for 15 seconds. If Maps never
loads, it stops 20 seconds after `INFLATE_START`. A fixed-capacity buffer prevents
unbounded growth.

Each sample contains:

- monotonic elapsed time from capture start;
- current typed map phase;
- Java heap used and Java heap capacity;
- native heap allocated;
- proportional set size when readable;
- cumulative ART GC count and delta from the previous sample;
- current foreground activity;
- frame counters over 33 ms and 100 ms since the previous sample.

Sampling runs on the existing diagnostic background executor. It does not read
`/sys/class/thermal`, enumerate threads, inspect packages, or write files. PSS is
sampled at the slower one-second cadence only because it can be more expensive
than Runtime and ART counters.

## Reporting and Diagnosis

The report adds a `STARTUP MAP TRACE` section containing:

- elapsed time for every phase and duration between adjacent phases;
- peak Java, native and PSS values;
- allocation deltas and GC count grouped by phase;
- frame-jank deltas grouped by phase;
- the stabilization result: stable, allocation churn, monotonic growth,
  incomplete, unavailable, or failed;
- bounded sample rows for detailed comparison.

Classification is deterministic and implemented in pure Kotlin. It reports
evidence rather than naming a component as the root cause without phase
correlation. Missing platform metrics are written as `n/a`.

## Component Boundaries

`StartupMapTrace` is a pure Kotlin state machine. It owns phase timestamps,
bounded samples, cadence decisions, stop conditions and report snapshots.

`PerfProbe` adapts `SystemClock`, Runtime, ART and frame counters into the pure
trace. It owns the background sampler and exposes small `mapPhase(...)` calls.

`HomeActivity` publishes inflation, unavailable and map-loaded boundaries at the
points it already owns. `MapManager` publishes `MapView` and `onMapReady`
boundaries through an injected diagnostic callback so the manager does not
depend directly on `PerfProbe`.

The injected callback defaults to a no-op, preserving existing `MapManager`
callers and tests.

## Lifecycle and Failure Handling

Only the first cold Home map trace is retained for the process. Duplicate phase
events are ignored. Activity recreation cannot restart or overwrite a completed
trace. Destroying Home before completion stops sampling and snapshots the trace
as incomplete without retaining the Activity or `MapView`.

All metric reads are best-effort. A failed metric becomes unavailable for that
sample; it does not abort the trace. A sampler exception stops only the startup
capture and records the exception class. Existing map fallback behavior remains
unchanged.

## Optimization Gate

No map behavior is optimized until a new emulator or head-unit capture identifies
the dominant phase or post-load allocator. The follow-up change must target that
source, include a failing regression test for any extracted policy, and compare
the same trace fields before and after.

Success for the eventual optimization requires:

- no post-shell map phase produces a frame over 500 ms on the measured target;
- no repeated GC cadence attributable to launcher-owned work remains during the
  stabilized window;
- map availability and lifecycle behavior remain unchanged.

These runtime targets require a captured run; unit tests and compilation prove
the instrumentation contract but cannot prove hardware jank removal by
themselves.

## Tests and Verification

Pure unit tests cover first-write-wins phases, ordering, cadence transitions,
timeouts, fixed capacity, frame/GC deltas, stabilization classification and
stable report rows. Integration-oriented policy tests verify that unavailable,
failed, destroyed and recreated map paths terminate safely.

Verification runs focused tests, the complete unit suite,
`compileDebugKotlin`, the concurrency guard, the quick audit and
`git diff --check`. No APK is generated.
