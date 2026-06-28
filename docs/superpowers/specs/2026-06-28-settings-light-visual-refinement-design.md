# Settings Light Visual Refinement

## Goal

Make Settings read as a coherent daytime interface when the `Light` theme is active. Remove the harsh black-on-white composition and the apparent double background in the sidebar without changing navigation or behavior.

## Chosen Direction

Use theme-aware Settings surfaces managed by `SettingsUiStyler`:

- Main light background remains a soft cool gray.
- Cards and grouped controls use a slightly darker light surface with a restrained border.
- Selected tabs use a medium neutral gray instead of pure white.
- Inactive tabs use a subtle gray surface and readable secondary text.
- Segmented controls keep both labels fully opaque. In Light, selected labels use primary dark text and inactive labels use secondary dark text; dark themes retain their established selected/inactive colors.
- The sidebar uses one continuous dark surface. The inner visual plate is removed, while the selected row remains visible through the existing selection pill.
- The dark theme keeps its current surfaces and contrast.

## Alternatives Considered

1. Keep dark cards in the light theme and only dim selected whites. Rejected because it preserves the fragmented day/night composition shown in the current screen.
2. Make the entire Settings screen dark in every theme. Rejected because it would make the `Light` choice misleading and would discard the existing light background work.
3. Use light theme-aware surfaces and simplify the sidebar. Chosen because it fixes both visual problems locally and preserves the established Settings structure.

## Implementation Boundaries

- Apply colors at runtime because BL-LAUNCHER themes are profile preferences rather than Android resource-night qualifiers.
- Reuse the existing view hierarchy and drawables; do not add blur, gradients, or animated effects.
- Keep touch dimensions, typography, profile scoping, and all setting behavior unchanged.
- Route every segmented option, including dashboard slot selectors, through the common Settings state palette.

## Verification

- Inspect Appearance and Driving in `Light` at 1280x720 and 1024x600.
- Inspect one dark theme to confirm no regression.
- Run `:app:lintDebug`, `:app:testDebugUnitTest`, and `:app:assembleDebug`.
