# Map Fusion Confidence Design

## Objective

Make the optional Home map fusion stable when GNSS quality changes, GPS fixes
become inaccurate, or speed data becomes stale. GPS remains authoritative and
CAN data is used only while it is valid.

The implementation must remain lightweight for the AC8257 Android 9 head unit.
It will not introduce a Kalman filter, new dependencies, or assume that this
specific radio exposes reliable CAN speed or steering.

## Fusion States

The pure fusion engine exposes one of four states with every result:

- `GPS_RELIABLE`: a recent acceptable fix with locked or unknown GNSS quality.
- `GPS_WEAK`: a recent acceptable fix while GNSS quality is weak.
- `PREDICTING`: no acceptable fix is currently available, but a fresh speed
  sample permits bounded dead reckoning.
- `NO_POSITION`: neither GPS correction nor safe prediction is available. The
  last position is held.

`SEARCHING` GNSS quality does not make an already received, accurate Android
location disappear. It lowers trust and prevents that fix from refreshing the
last reliable-GPS timestamp.

## Inputs And Freshness

`LocationFusionEngine` receives GNSS quality alongside each GPS fix. Unknown
quality is supported because Android can deliver a location before the first
satellite callback.

Vehicle speed samples include their source and monotonic sample timestamp:

- Valid CAN speed may remain usable for up to 1,500 ms.
- GPS speed may remain usable for up to 2,000 ms.
- Invalid, negative, or expired speed is unavailable.

The adapter refreshes GPS speed only from a real location carrying speed. CAN
and GPS samples preserve their source timestamps (`lastCanDriveEventMs`,
`lastObdEventMs`, and `Location.elapsedRealtimeNanos`). Reading a stored value
must never make it fresh again. Duplicate or out-of-order GPS fixes do not
correct the fused position. A stale GPS speed must never move the marker for
the engine's full dead-reckoning window.

## GPS Acceptance And Correction

An initial position requires accuracy at or below 50 m. Subsequent fixes above
50 m do not correct the fused position and do not refresh the last acceptable
GPS timestamp.

For acceptable fixes:

- `LOCKED` uses the existing accuracy-weighted complementary correction.
- `WEAK` caps correction trust to reduce urban-canyon jumps.
- `SEARCHING` uses a smaller correction cap and does not mark the fix reliable.
- Unknown quality preserves the current behavior for compatibility.

Impossible-jump attenuation remains active. GNSS confidence and the physical
veto multiply rather than replace each other.

## Prediction And Recovery

Prediction is allowed only with fresh speed, outside reverse gear, and within a
bounded interval after the last acceptable GPS fix. CAN-backed prediction may
use the existing 12-second ceiling; GPS-speed-backed prediction is additionally
bounded by its 2-second freshness.

The engine transitions to `NO_POSITION` and returns `HOLD` when prediction is
unsafe. It never invents movement from expired inputs.

Recovery uses the existing complementary correction over successive real fixes.
A large GPS disagreement is attenuated instead of snapping the marker directly
to the recovered fix. Multiple plausible fixes converge naturally.

## Android Wiring

`HomeLocationStatusController` publishes its latest `GnssFixQuality` through a
callback owned by `HomeActivity`. `HomeMapFusionController` passes the quality
to `LocationFusionAdapter`, which forwards it to the pure engine.

The GNSS callback remains lifecycle-safe and no additional background thread is
introduced. Fusion diagnostics expose state, source, and confidence changes
through the existing diagnostic logger. Prediction and hold states must persist
for 1,500 ms before logging so the normal 1 Hz GPS / 10 Hz prediction cycle does
not generate continuous I/O.

## Testing

Pure JVM tests cover:

- inaccurate fixes not refreshing reliable GPS state;
- weak/searching quality reducing correction trust;
- GPS speed expiring after two seconds;
- fresh CAN speed allowing bounded prediction;
- transition to `NO_POSITION` after inputs expire;
- gradual recovery without teleporting;
- existing straight, reverse, steering, and clock behavior.

Android wiring is kept thin and verified by Kotlin compilation. The complete JVM
suite and concurrency guard run before integration. No APK is generated.
