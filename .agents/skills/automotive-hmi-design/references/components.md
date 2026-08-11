# Components — BL-LAUNCHER

Use this reference when editing recurring BL-LAUNCHER UI pieces. Keep changes
compatible with existing XML/ViewBinding and ThemeManager behavior.

## Settings Screen

- Settings is operational UI, not a landing page.
- Use the existing sidebar and card language:
  - `bg_settings_card` for grouped blocks.
  - `bg_action_btn`, `perfil_borde`, or existing segmented controls for actions.
  - 54-64dp height for common buttons.
- Tabs should be scan-friendly and consistent across Features, Theme, Display,
  General, User, and Connections.
- In Light theme, actively verify:
  - tab labels,
  - selected chips,
  - card labels,
  - button text,
  - preview captions.
- Do not add explanatory marketing copy. Short labels and direct controls are
  enough.

## Bottom Dock

- Dock actions are frequent and should remain easy to hit.
- Keep icon buttons visually stable; hover/pressed states must not resize layout.
- Active state should follow the current theme accent unless the state is a
  vehicle warning/success.
- Avoid adding text labels to the dock unless the user explicitly asks.

## Music Widget

- Must work for Spotify/Deezer, generic MediaSession apps, and radio profiles.
- Always check:
  - long title,
  - long artist,
  - no album art,
  - radio native without useful album art,
  - dynamic album background on/off.
- Progress styles:
  - `line`: simple horizontal progress, theme-colored.
  - `block`: filled horizontal bar; leave clear vertical breathing room below
    artist text.
  - `ring`: progress surrounds controls; album art may be larger if controls
    still fit and metadata remains readable.
- The play/pause control may use the active app icon when the current design
  expects it. Do not replace it with text.
- RadioWaveView should not restart visually on minor paused/metadata flicker;
  preserve smoothness where possible.

## Gauges And Tachometers

- Number readability beats decorative detail.
- Needles must have clear contrast and clean fill; avoid ugly flat fills when a
  subtle two-tone treatment improves perception without extra hot-path cost.
- Labels like "SIN DATOS" and thermal state must be large enough to read from
  driving distance.
- Keep custom view allocations out of `onDraw()`.
- Do not add bitmap effects to high-frequency gauge drawing.

## Profile Selector And User Tab

- PAPA/RUBEN profile cards must be easy to tap and visually balanced.
- Profile images are circular and should use existing saved photo paths when
  available.
- User tab should provide:
  - current profile,
  - circular profile photo,
  - direct switch to the other profile,
  - fallback to profile selection.
- Changing profile should relaunch or recreate screens that cache theme,
  dashboard, music, or profile-specific preferences.

## Map And Radar UI

- Map controls must be large and separated from Google map gestures.
- Radar overlays should not overdraw excessively or leak bitmap resources.
- GPS unavailable/no permission states need visible, calm feedback.
- Do not add decorative overlays that reduce map readability.

## Visual QA Checklist

For UI changes, verify the relevant subset:

- Light theme readable.
- One dark theme readable.
- PAPA and RUBEN profiles do not share profile-specific settings accidentally.
- Classic/Card/Performance unaffected unless intentionally changed.
- Music line/block/ring still fit.
- Radio and Spotify/Deezer cases still fit.
- Touch targets remain >=48dp.
- No new hot-path allocations in custom views.
