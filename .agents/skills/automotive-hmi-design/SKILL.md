---
name: automotive-hmi-design
description: "Use when changing BL-LAUNCHER visual UI: XML layouts, custom-view appearance, dashboards, Settings presentation, themes, typography, spacing, touch interaction, or driving-glance readability on Android 9 head units."
---

# Automotive HMI Design

Design BL-LAUNCHER as an in-car interface: make driving-critical information
fast to read, actions safe to touch, and the established visual language more
important than novelty.

## Boundary

Use this skill for visual decisions and visual implementation only. For
non-visual engineering questions, read and follow
[`BL-LAUNCHER_SYSTEM_PROMPT.md`](../../../BL-LAUNCHER_SYSTEM_PROMPT.md): it owns
data, lifecycle, telemetry, Binder/CAN, SharedPreferences/repository, architecture,
hardware integration, storage, and general build or test policy.

## Product Visual Context

Before editing, inspect the affected resources and components to confirm their
current names and behavior. Preserve the existing visual relationships:

- Dashboards are **Classic**, **Card**, and **Performance**; keep a local
  change compatible with the others unless the request intentionally covers
  them.
- Theme families are Light, Dark, Sky Glass, Rose Dusk, Arctic Drive, Emerald
  Night, and Midnight Drive. The selected theme owns background and accent
  unless the optional dynamic album backdrop is enabled.
- Music progress variants are `line`, `block`, and `ring`; each must retain
  readable metadata and usable controls. Album art may become a backdrop only
  when that option is enabled.
- Settings is operational, scan-friendly UI with a shared sidebar/card/control
  language, not a marketing surface.
- PAPA and RUBEN can have different visual preferences. Preserve that visual
  distinction when a change is profile-sensitive.

Do not redesign the app for a local visual request. Extend the nearest current
pattern.

## Load the Relevant Reference

Read only the reference needed for the visual decision:

| Need | Reference |
| --- | --- |
| Theme colors, contrast, accents, day/night, album backdrop | [color-system.md](references/color-system.md) |
| Text size, font, labels, numbers, gauges, Settings readability | [typography.md](references/typography.md) |
| Margins, density, buttons, hit targets, dashboard or Settings layout | [spacing-touch.md](references/spacing-touch.md) |
| Settings cards, dock, music widget, gauges, profile selector, map controls | [components.md](references/components.md) |

## Visual Constraints

- Make the primary driving-glance target dominant; reduce or move secondary
  controls rather than shrinking text or touch areas.
- Keep text, icon, and state contrast legible in Light and dark themes. Do not
  use color as the sole carrier of an important state.
- Keep hierarchy calm: one clear focal point, stable alignment, and enough
  whitespace to prevent accidental touches.
- Respect the reference touch sizes and spacing. Frequent in-car actions need
  the most generous targets.
- Use motion only for short, meaningful feedback or a transient state. Avoid
  continuous decorative animation, visual jitter, and effects that compete
  with driving data.
- Keep graphic cost modest on low-end Android 9 head units: avoid real-time
  blur, deep translucent stacks, large soft shadows, and costly effects in
  frequently redrawn custom-view visuals.
- Reuse current theme resources, drawables, and component styling where they
  fit. Treat a broad visual-system migration as a separate request.

## Visual Change Workflow

1. Identify the affected dashboard, screen, theme, profile, and primary glance
   target. Inspect the existing layout, custom view, resources, and component
   names before changing them.
2. Read the matching reference above and implement the smallest compatible
   visual change.
3. Inspect the resulting screen at the target head-unit layout when possible.
   Check hierarchy, text clipping, contrast, touch geometry, and unwanted
   animation or visual jitter.
4. Build the affected app change when needed to verify visual resources and
   layouts compile. Use the system prompt for all non-visual validation.

## Visual Verification

Choose the relevant subset and record anything unavailable:

- Light theme and one dark theme remain readable.
- Classic, Card, and Performance remain unchanged unless intentionally edited.
- PAPA and RUBEN preserve their intended visual preferences.
- Music changes fit long title/artist, absent artwork, and `line`/`block`/`ring`
  progress variants.
- Settings changes retain the shared cards, controls, and short labels.
- Touch targets, density, and focal hierarchy are safe at the target head-unit
  size; the driving-critical reading remains the fastest element to find.
- Custom-view appearance has no new distracting animation, avoidable overdraw,
  or expensive graphical treatment in a frequent redraw path.
