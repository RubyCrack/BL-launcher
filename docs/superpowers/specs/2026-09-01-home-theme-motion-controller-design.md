# Home Theme Motion Controller Design

## Goal

Extract Home theme rendering and decorative-motion coordination from `HomeActivity` while preserving all Android 9 visuals, startup stages and safety gates.

## Design

`HomeThemeMotionController` consumes an immutable environment snapshot and drives `HomeThemeMotionPort`. Pure rules decide whether the animated music background, glow, radio wave and map decoration can run. Reverse, HOT thermal state, speed suppression and startup ownership remain independent blockers.

The Android port keeps the current wallpaper ordering, `ThemeManager`, Classic colors, progress accent, Canvas writes and calls to the existing album, phone, glow, radio and map controllers. `HomeActivity` only builds the snapshot and delegates startup, profile, music and lifecycle-triggered requests.

Static `COLD_SHELL` rendering reads the lightweight animated-background preference separately and must not evaluate the full environment snapshot. This preserves staged startup by avoiding early AlbumArt, MusicManager or thermal-controller initialization.

## Compatibility

- Theme application preserves wallpaper-before-theme ordering and the `COLD_SHELL` cached path.
- Dynamic application preserves palette clearing and the existing Canvas/motion order.
- No layouts, resources, colors, durations or preference defaults change.
- No controller keeps an `Activity` or starts independent asynchronous work.
- JVM tests cover static startup without heavy environment reads, full motion, disabled startup, reverse and playback gating.
