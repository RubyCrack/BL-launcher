# BL-LAUNCHER v3.6.7 release notes design

## Goal

Replace the v3.5.7 release description with professional Spanish release notes for v3.6.7. The
document must communicate the size and practical value of the upgrade without marketing claims
that cannot be demonstrated from the repository or field evidence.

## Audience and destination

The primary destination is GitHub Releases. The text must work for both BL-LAUNCHER users and
technical readers familiar with Android head units. It should remain understandable without
requiring knowledge of individual Kotlin classes.

## Editorial approach

Use a balanced technical format:

1. A short executive introduction explaining that v3.6.7 consolidates the work delivered after
   v3.5.7.
2. Improvements grouped by user-visible or operational area rather than by commit.
3. Selected implementation details only when they explain reliability, compatibility, or safety.
4. A concise compatibility and quality section at the end.

The tone is professional, confident, and factual. Avoid claims such as “never crashes”, “perfect”,
“zero allocation”, “60 FPS guaranteed”, or exact savings unless the repository contains repeatable
measurement evidence for them.

## Content structure

### Navigation and GPS

Cover GPS fix quality and expiry, GPS/CAN location fusion, bounded dead reckoning, stationary
deadband, map lifecycle hardening, gesture-aware recentering, map health diagnostics, and radar
rendering/resource cleanup.

### Native radio and multimedia

Cover OEM media-source detection, native-radio identity and metadata, continuity and automatic
return policies, station controls, session selection, auto-resume hardening, album-art processing,
vinyl/canvas presentation, and progress/wave modes.

### Vehicle telemetry and hardware integration

Cover the expanded Jancar clients, CAN/OBD source resolution, CAN recovery policy, exterior
temperature decoding, Bluetooth and MCU integration, event coalescing, and thread-safety work.

### Performance, stability, and diagnostics

Cover the main-thread watchdog, frame metrics, performance recording, CAN diagnostic recording,
offline crash/error logs, thermal-aware behavior, cached diagnostics, bitmap preparation, lifecycle
cleanup, and concurrency guard.

### HMI and Settings

Cover the reorganized Settings information architecture, refined light theme, profile-scoped
preferences, motion tiers and custom controls, adaptive HMI, refreshed Home weather/health areas,
themes, and automotive readability improvements.

### Architecture and quality

Explain the clearer `core`, `features`, `hardware`, and `ui` boundaries; controller and policy
extraction; centralized preference scope; increased pure unit-test coverage; Android 9/API 28
compatibility; and continued optimization for 1024x600 and 1280x720 AC8257 head units.

## Evidence boundary

The release notes are derived from the actual diff between commit `b18388b` (v3.5.7) and the current
v3.6.7 tree. The comparison contains 280 changed files, but that number is supporting context rather
than a headline requirement. Features present only in plans or untracked documents must not be
described as shipped. Temporary diagnostic internals may be mentioned only as diagnostic tooling,
not as permanent user-facing promises.

## Deliverable

Produce one Markdown release description in Spanish, ready to paste into GitHub Releases. It will
replace the supplied v3.5.7 text rather than append a raw commit-by-commit changelog.

## Acceptance criteria

- The title and all version references say v3.6.7.
- Every material claim maps to code, resources, tests, or tracked specifications in v3.6.7.
- The document distinguishes user-visible improvements from internal engineering work.
- No absolute reliability or performance guarantees appear.
- The result is detailed enough to represent the release but substantially easier to scan than the
  v3.5.7 source text.
