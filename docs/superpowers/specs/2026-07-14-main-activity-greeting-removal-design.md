# MainActivity Greeting Removal Design

## Objective

Remove the unused spoken and visual greetings from `MainActivity` while preserving the clock and date. The profile picker must remain responsive and must not launch a profile after the activity has left the foreground.

## Scope

- Remove the `TextToSpeech` import, field, initialization, speech calls, and shutdown logic.
- Remove the spoken profile greeting strings.
- Remove the morning, afternoon, and evening greeting strings.
- Remove `txtSaludo` from `activity_main.xml` while keeping the clock and date centered in `bloqueInfo`.
- Replace `actualizarSaludo()` with a date-only update.
- Remove the 350 ms delay that existed only to let speech begin before leaving the activity.
- Preserve the current profile-selection animation and launch only after its visual completion.

## Architecture

`MainActivity` will no longer own a platform `TextToSpeech` service or delayed launch job. Profile selection will use a small lifecycle-aware launch gate that receives primitive state and decides whether the launch callback may run. This policy is independent from Android views and can be unit tested.

The launch rules are:

1. With transitions enabled, launch after the selected-profile animation ends.
2. With transitions disabled, launch immediately after applying the final visual state.
3. Never launch if the activity is finishing, destroyed, no longer resumed, or the selection has been cancelled.

## UI Behavior

The central information block retains the existing `TextClock` and date `TextView`. Removing the greeting naturally reduces the block height; no placeholder or empty margin will remain. Existing entrance animation continues to target `bloqueInfo`, while visual reset code only restores the clock and date.

## Resource Cleanup

The five greeting strings become unused and will be removed. No TTS dependency is removed because `TextToSpeech` is part of the Android framework rather than an APK dependency.

## Testing

- Unit-test the profile launch gate for active, paused, finishing, destroyed, and cancelled states.
- Run all debug unit tests.
- Run Android Lint to detect stale binding or resource references.
- Assemble the debug APK and verify that it is non-empty.
- Run the project code audit to ensure no new deterministic failures are introduced.

## Follow-up

This change is the first focused reduction of `MainActivity`. The next independent refactor should extract profile-photo decoding, caching, replacement, and recycling into a dedicated lifecycle-aware component.
