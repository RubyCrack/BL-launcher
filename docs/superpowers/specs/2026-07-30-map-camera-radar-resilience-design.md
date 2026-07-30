# Map Camera And Radar Resilience Design

## Objective

Improve the Home map for daily driving without increasing sustained GPU load on
the Android 9 head unit:

- adapt zoom and forward look-ahead to vehicle speed;
- make manual map interaction explicit and temporary;
- keep radar data usable when Overpass or the network is unavailable;
- deduplicate radar records and prefer radars that are genuinely ahead.

The work preserves the current Google Maps surface, marker visuals, dashboard
layouts, thermal camera cadence, and radar enable preference. It adds no
dependency and does not include APK generation.

## Scope And Constraints

- Target hardware remains the AC8257 / PowerVR GE8300 radio on Android 9.
- Camera updates continue to use `moveCamera`; no second camera animator is
  introduced.
- Camera tilt remains `0` degrees. Maps supports higher tilt at the selected
  zoom levels, but the project has already measured perspective rendering as a
  sustained fill-rate risk. Forward target projection provides the useful road
  preview without that cost.
- The existing 15-second manual interaction window remains the product rule.
- Overpass remains the only remote radar source.
- Cached radar data is an awareness aid, not guaranteed enforcement data.
- Route-aware matching is out of scope because the launcher does not own a
  route polyline.

## Camera Architecture

### Pure Camera Policy

Create a pure `MapCameraPolicy` that consumes effective speed and returns:

- auto zoom;
- forward target distance;
- tilt, fixed at `0`;
- whether directional follow should use the current bearing.

The initial piecewise-linear calibration points are:

| Speed | Zoom | Forward target |
| --- | ---: | ---: |
| 0 km/h | 17.4 | 0 m |
| 20 km/h | 17.2 | 25 m |
| 50 km/h | 16.7 | 60 m |
| 90 km/h | 16.1 | 110 m |
| 120 km/h and above | 15.7 | 150 m |

Values between points are interpolated. Zoom is quantized to `0.1` to prevent
small speed noise from repeatedly selecting new tile levels. Values below
5 km/h use no look-ahead because a stale bearing is more harmful than a centered
stationary view.

The camera target is projected forward from the vehicle coordinate along the
current bearing. The marker remains at the real/fused coordinate, placing the
vehicle lower on screen and revealing more road ahead. Projection is implemented
as a pure geodesic helper and must handle longitude wrapping.

The existing thermal budget continues to control camera update cadence. The
new policy changes camera content, not frame frequency.

### Manual Interaction And Resume

Create a small pure `MapAutoCenterCoordinator` that owns:

- `FOLLOWING`;
- `PAUSED(untilElapsedRealtimeMs)`;
- the exact 15-second expiry boundary;
- immediate resume requested by the center button.

Any map gesture pauses auto-centering. The existing zoom buttons are routed
through `MapManager`, so they also pause it before applying the manual zoom.
While paused, automatic position, bearing, zoom, and target projection do not
overwrite the user's view.

`MapManager` schedules one Main-looper resume callback at the absolute monotonic
deadline. A repeated gesture replaces the deadline. Expiry resumes immediately,
recenters on the latest position, and restores automatic zoom. Centering manually
cancels the callback and resumes immediately. All callbacks are removed on
release.

### Paused Indicator

Add one static `TextView` overlay to the shared map stub:

- text: `AUTOCENTRADO PAUSADO`;
- minimum height: 48 dp;
- text: 14 sp bold;
- high-contrast dark translucent background;
- no animation, blur, countdown, or per-frame invalidation;
- positioned below the existing network banner so both states can coexist.

`HomeMapPresentationController` binds and renders the indicator from a callback
emitted only when the pause state changes. The indicator is shared by Classic,
Card, and Performance because all dashboards use the same inflated map content.

## Radar Offline Architecture

### Cache Model

Add a file-backed `RadarCacheStore` under the application files directory. The
versioned file contains at most four MRU zones. Each zone contains:

- query anchor latitude and longitude;
- successful fetch wall-clock timestamp when sane;
- ordered radar records with stable id, latitude, longitude, and title;
- schema version.

Each zone represents the existing 10 km Overpass query radius. A cached zone is
eligible when its anchor is within 12 km of the current position. Access moves
the zone to MRU position. Inserting a fifth zone evicts the least recently used.

The 30-day age is informational, not destructive. A stale zone remains eligible
when no newer network result exists. If the radio clock is implausible, age is
reported as unknown and the data remains usable. Empty successful network
responses are cacheable because an empty zone is also valid information.

Writes use a temporary file and rename/replace so a power loss cannot leave a
partially written primary cache. Malformed, oversized, or unsupported cache
files fail closed and never crash map startup. Each zone is capped at 2,000
canonical radar records.

### Load And Refresh Flow

On the first eligible location:

1. Load the nearest cached zone on an IO dispatcher.
2. If still enabled and attached to the same live map, display it immediately.
3. Independently run the normal Overpass refresh policy.
4. On network success, canonicalize, display, and persist the fresh zone.
5. On network failure, retain the displayed cached zone.

Cache loading never blocks Main and never suppresses an allowed online refresh.
Late cache or network results are rejected after disable, release, or map
replacement. Disabling radars clears overlays but keeps the disk cache.

### Canonicalization And Deduplication

Create a pure `RadarCanonicalizer` before cache persistence and overlay updates:

- discard non-finite or invalid coordinates;
- deduplicate exact stable ids;
- collapse records within 25 m that represent the same physical camera;
- prefer the record with a useful speed title over generic `Radar`;
- produce deterministic ordering;
- enforce the 2,000-record zone cap.

The proximity pass uses spatial buckets and checks adjacent buckets, avoiding an
unbounded quadratic comparison on low-end hardware.

## Directional Relevance

Extract radar selection from `RadarOverlayManager` into a pure
`RadarRelevancePolicy`.

- Maximum candidate distance remains 5 km.
- Directional selection activates only with a valid bearing and speed of at
  least 10 km/h.
- Up to 50 km/h, the forward cone is 50 degrees either side of bearing.
- Above 50 km/h, the cone narrows to 35 degrees.
- A forward candidate always has priority over lateral or rear candidates.
- Forward candidates are ranked by distance plus a bounded angular penalty.
- If no forward candidate exists, a non-directional nearby fallback is allowed
  only within 500 m and is marked `ahead=false`.
- Without a reliable heading, the nearest candidate is used and marked
  `ahead=false`.

This is deliberately stricter than the current 75-degree cone plus rear
penalty, where a very close radar behind the vehicle can beat one ahead. It
cannot prove road or carriageway membership without a route, so cone values
must be validated on a real drive.

## Diagnostics

Diagnostics are emitted only while the existing diagnostic recorder is active:

- `MAP_CAMERA_PROFILE` when the speed band/profile changes;
- `MAP_AUTO_CENTER` for pause, expiry, and manual resume;
- `RADAR_CACHE` with hit/miss, zone distance, age or `unknown`, and count;
- `RADAR_CANONICALIZED` with input/output counts;
- existing network query diagnostics gain `source=network`;
- relevant radar diagnostics keep selected/ahead information.

No cache diagnostic contains a full route. Existing opt-in location diagnostics
remain unchanged.

## Error Handling

- Invalid speed resolves to the stopped camera profile.
- Missing or unreliable bearing disables forward projection and directional
  radar filtering.
- A cache read or write failure does not block online radar queries.
- An online error does not clear already displayed cached radar data.
- An empty valid online result does clear stale overlay data and updates the
  cache.
- Manual camera state and resume callbacks are cleared during `MapManager`
  release.

## Testing

Pure JVM tests cover:

- exact camera calibration points, interpolation, zoom quantization, invalid
  speed, and forward projection;
- pause, repeated pause, 14,999/15,000 ms boundaries, immediate center resume,
  and release;
- cache MRU replacement, four-zone eviction, nearest-zone eligibility,
  stale/unknown age, empty zones, atomic recovery, malformed input, and record
  cap;
- id and 25 m proximity deduplication, title preference, invalid coordinates,
  deterministic output, and cap;
- forward cone boundaries at urban/highway speeds, strict ahead priority,
  500 m nearby fallback, no-bearing behavior, and angle wraparound.

Focused integration tests verify cache delivery cannot survive disable/release
and that network success supersedes cache. The complete JVM suite,
`compileDebugKotlin`, the concurrency guard, and `git diff --check` must pass.
No APK is generated.

## Radio Validation

The first real-car validation should record:

- whether zoom `15.7` at motorway speed shows too much or too little context;
- whether 150 m look-ahead keeps the vehicle comfortably visible;
- whether the 50/35-degree cones reject adjacent-road cameras without missing
  bends;
- camera and map frametime while driving at constant speed;
- cached radar behavior after disabling network.

Tilt remains `0` for this release. A non-zero tilt is considered only after
these measurements show stable headroom and only as a separately reversible
experiment.
