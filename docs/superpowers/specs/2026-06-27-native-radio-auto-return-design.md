# Native Radio Auto-Return Design

## Goal

Return to Home two seconds after an automatically launched native-radio app is genuinely ready,
without sending media transport commands or affecting a radio app opened manually.

## Readiness Signal

Native radio is ready only when all conditions are true:

- A still-valid auto-launch request exists for a native-radio package.
- `JancarMediaSourceClient` reports `SOURCE_RADIO`.
- `JancarRadioClient` reports a valid frequency (`freqRaw != -1`).

No `play()` call is made. The OEM APKs show that entering the radio app starts its own tuner path;
`IMedia` plus the passive `IRadio` getters provide the read-only readiness confirmation.

## Return Priority

The two-second readiness return has higher priority than the general 30-second or one-minute
auto-launch return. A later general schedule must not replace an already scheduled readiness
return. Manual radio launches have no pending request and therefore never trigger Home.

## State And Lifecycle

`MusicManager` keeps the existing 30-second launch-request window. It combines native-source and
radio-snapshot changes, consumes a matching request once readiness is confirmed, and emits the
existing `onAutoResumeReady(packageName)` callback. Consuming the request guarantees a single
return per launch. Recreated collectors remain generation-gated by the existing manager lifecycle.

## Diagnostic Events

Only transitions are logged during an active diagnostic session:

- `RADIO_AUTO_RETURN_ARMED` when an auto-launched native package creates a pending request.
- `RADIO_READY` when source and frequency confirm readiness, including request age and RDS text.
- `AUTO_RETURN_SCHEDULE` with reason, delay, and priority decision.
- `AUTO_RETURN_FIRE` when Home is actually brought forward.

An ignored transition may log once with `reason=no_pending_request`; no per-second poll logging is
added.

## Testing

Pure policy tests cover native-package filtering, pending-window expiry, source/frequency
readiness, manual launches, and single consumption. Return-priority tests prove that a general
timer cannot replace the two-second readiness timer. Full JVM tests and `assembleDebug` complete
the verification.
