# Citroen C4 CAN log refinement

## Goal

Replace resolved or permanently unavailable CAN diagnostics with a compact log
that records signals the configured vehicle profile can actually expose.

Target vehicle and CAN profile:

- Citroen C4 Hatchback II 1.6 HDI 92 CV
- `CITROEN-C4L-2010~2012-ALL-RAISE`
- AutoAI `CitroenRaiseManager` / `RePsaProtocol`, 19200 baud

All access remains passive. The launcher must not transmit CAN/UART inquiry or
control packets.

## Scope

### Remove from diagnostic output

- CAN dashboard RPM and vehicle speed. Both remain unavailable through the
  public Binder surfaces for this profile and have already been conclusively
  investigated.
- Door, boot and bonnet snapshots from both AutoAI and Jancar diagnostic lines.
  Door state may remain in application memory for existing behavior, but it is
  no longer written to the CAN log.
- Permanently invalid dashboard fields such as coolant, oil temperature, inlet
  temperature, pedal positions and fuel-tank percentage.

This change affects diagnostic output only. It does not remove telemetry model
fields or alter OBD/Torque and GPS source selection.

### Keep and normalize

- `PSA_TRIP`: stable gear, cruising range, trip-one distance, instantaneous
  consumption, average consumption and decoded exterior temperature.
- `PSA_STEERING`: steering-wheel angle with quantization/change suppression and
  a heartbeat. The route log confirms real values from `-510` to `+165`.
- `PSA_PARKING`: front and rear parking-sensor state and distances, emitted on
  change or heartbeat.
- `PSA_STATUS`: ACC/power, reverse/CCD and handbrake state from Jancar.

Unknown values must be represented as `--`; sentinel constants must never be
printed as large negative numbers. Partial dashboard callbacks must preserve
the last known valid gear and other supported values instead of replacing them
with sentinels.

## Newly decoded diagnostics

### `PSA_HVAC`

Decode the public `HvacInfo` parcel in the exact order used by the OEM APK. Log
only fields populated by `RePsaProtocol.parseAirInfo()`:

- system power, A/C and maximum A/C
- recirculation and automatic recirculation
- dual-zone mode
- front and rear demist
- left and right requested temperature
- fan level and airflow mode
- exterior temperature when valid

The latest route recorded 94 HVAC callbacks, so this is an active source even
though `CitroenRaiseManager` does not expose an HVAC screen for this exact
configuration. Output is gated by content change plus a 30-second heartbeat.
Malformed or shortened parcels are skipped safely and logged once as a decode
error; they must not disconnect the CAN listener.

### `PSA_ALERTS`

Decode callback 16 as the typed list structure used by
`onAlarmInfoListChanged(List<AlarmInfo>)`. The three PSA groups are:

- group 0: vehicle warnings
- group 1: vehicle functions/information
- group 2: diagnostic information

Each entry contains a title/text marker, an OEM resource ID and optionally a
literal string. Resolve resource IDs through the installed `com.can.activity`
resources. If resolution fails, retain the hexadecimal resource ID instead of
discarding the entry. Emit only when the normalized group content changes; an
unchanged empty/title-only list does not need a periodic line.

Parcel parsing must enforce small upper bounds for list and text counts so a
corrupt callback cannot allocate unbounded memory or over-read the parcel.

## Documentation

Update `docs/reverse_engineering/vehicle_speed_rpm_findings.md` with the exact
configured profile and the HOME `CanBusExternManager` route, explaining why it
does not expose additional speed or RPM data.

Add a Citroen C4 CAN signal inventory under `docs/reverse_engineering/` covering:

- confirmed door mask: front-left `1`, front-right `2`, rear-left `4`,
  rear-right `8`, boot `16`
- which openings were physically verified
- supported public signals and their source
- decoded-but-sealed PSA signals that cannot be logged from an unprivileged app
- signals intentionally retired from future CAN captures

## Testing

Pure JVM tests cover formatting and state merging where Android `Parcel` is not
required:

- compact trip lines omit RPM, speed and invalid sentinel fields
- Jancar status lines omit RPM, speed and door/light masks
- partial dashboard updates retain previously known supported values
- steering quantization suppresses insignificant movement
- normalized alarm entries are stable and bounded

Parcel-specific HVAC and alarm readers are kept as small functions and guarded
by `dataAvail()` checks. Existing unit tests and concurrency-pattern checks must
pass. Device validation consists of one stationary climate-control test and one
short drive/reverse test; the resulting log must contain readable `PSA_HVAC`,
`PSA_ALERTS`, `PSA_TRIP`, `PSA_STEERING`, `PSA_PARKING` and `PSA_STATUS` lines,
with no CAN RPM, CAN speed or door snapshots.

## Out of scope

- Sending command 240 or any other CAN inquiry/control packet.
- Accessing PSA trip-computer objects that are not part of the public AIDL API.
- Cruise/limiter preset memory, trip two, objective distance/time, or PSA car
  settings that remain sealed inside the OEM process.
- Replacing GPS speed or adding an RPM source. OBD-II/Torque remains the
  supported route for engine telemetry.
