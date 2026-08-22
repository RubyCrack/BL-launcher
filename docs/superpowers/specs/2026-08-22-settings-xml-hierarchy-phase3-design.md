# Settings XML Hierarchy Phase 3 Design

## Goal

Finish the pending Settings resource cleanup while making the affected tabs faster to read and safer to touch on Android 9 head units, without changing Settings behavior, routes, preferences, or theme language.

## Scope

The phase covers the local work already started in the Display, Functions, and General Settings XML resources:

- Rename the two misspelled Function resources from `tab_feautres_*` to `tab_features_*`, and update generated ViewBinding imports and layout references.
- Simplify the XML structure in Display (`brightness`, `darkmode`, `led`, `noche`, `unit`), Functions (`general`, `driver`), and General (`about`, `exit`, `permisos`, `update`).
- Preserve every current view ID consumed by Kotlin, every visible label and control, all preference writes, and all nested routes.
- Improve visual hierarchy locally: primary actions appear before supporting information, related controls remain grouped, secondary copy is quiet, and frequent controls keep at least 48 dp touch targets.

`activity_home.xml` is out of the Settings scope. Its local touch-target correction belongs to the already verified dashboard fix and must not be mixed into this phase.

## Architecture

Controllers retain their current responsibilities. Phase 3 is a resource and binding contract: the XML exposes the same IDs and the controllers bind to the renamed generated types. A JVM source contract test inventories layout names, required IDs, and Kotlin references so a cleanup cannot silently break a tab at runtime.

The display and general layouts keep the existing Settings card/control vocabulary. XML hierarchy is reduced only where the removed wrapper has no ID, no behavior, no accessibility role, and no layout constraint dependency. No shared style system, new navigation, or preference migration is introduced.

## Invariants

- Minimum SDK behavior remains Android 9 (API 28); add no newer API requirement or dependency.
- Do not change XML strings, IDs used by production code, preference keys or values, routes, tab cache keys, permissions, or intent behavior.
- Preserve the current Light/Dark theme behavior and existing fonts, colors, and drawables.
- Keep all frequent tap targets at 48 dp or larger; do not shrink controls to make a tab denser.
- Treat the current uncommitted Settings XML/controller edits as in-scope baseline work. Do not discard or overwrite them.
- Do not generate an APK.

## Validation

Tests must prove the renamed resources and generated binding types are referenced consistently and that each affected layout retains its controller-owned IDs. The final gate is JVM tests, `compileDebugKotlin`, `lintDebug`, the concurrency guard, quick audit, and `git diff --check`.
