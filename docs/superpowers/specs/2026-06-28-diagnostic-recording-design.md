# Diagnostic recording design

## Goal

Make field logs concise enough to review quickly, preserve raw reverse-engineering
capability, and make the Home recorder transition deterministic and exclusive.

## Recording state machine

The Home recorder cycles through three exclusive states:

1. `OFF -> CAN`: start a CAN session only.
2. `CAN -> PERF`: stop and export CAN, then start PerfProbe only after its callback.
3. `PERF -> OFF`: stop and export PerfProbe.

The UI ignores additional taps while an asynchronous handoff/export is running.
CAN and performance recording never overlap, so CAN file I/O cannot distort frame
or runtime measurements. A failed CAN export is reported, but performance can still
start so field diagnostics are not lost.

## CAN log content

Normal mode records state changes plus bounded heartbeats:

- ICar snapshot: changed values or every 30 seconds.
- AutoAI dashboard: important value changes or every 10 seconds.
- Unsupported raw callbacks: first payload, changed payload, or every 30 seconds.
- GPS position: every 5 seconds.
- GPS callback rate: a 10-second min/average/max summary.
- Radar unchanged states: every 30 seconds.
- Music decisions and layout: only when the decision or resulting geometry changes.

Raw callback logging remains available through the Android log property
`log.tag.BBird_CanRaw=D`.

Door callbacks include an explicit transition field (`frontRightDoor:0->1`, etc.)
so every door, bonnet, and trunk can be validated individually in a stationary test.

Every CAN session adds:

- destination health at startup;
- a health summary every 60 seconds;
- explicit autosave results;
- a final session summary with duration and event counts.

## Performance report

PerfProbe reads, but never forces, the active display refresh rate. The effective
frame budget is derived from that rate (33.3 ms at 30 Hz, 16.7 ms at 60 Hz).

The report adds:

- measurement duration and a warning below 60 seconds;
- p50/p90/p99, jank percentage, dropped deadlines, and worst frame;
- memory/GC/CPU/thermal summary over runtime samples;
- clear `SINCE_PROCESS_START` versus `MEASUREMENT_WINDOW` labels.

Empty GPU and decode sections and the icon raster check are omitted in normal mode.
They remain available with `log.tag.BBird_PerfVerbose=D`.

## Verification

- Pure JVM tests cover recorder state transitions, callback throttling, door deltas,
  frame-budget selection, short-session classification, and summaries.
- Existing CAN, frame accumulator, and badge tests remain green.
- The complete debug unit-test suite and debug APK build must pass.
