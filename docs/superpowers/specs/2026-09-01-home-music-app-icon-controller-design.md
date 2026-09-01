# Home Music App Icon Controller Design

## Goal

Extract package deduplication, cancellable icon loading and stale-result rejection from `HomeActivity` without changing the two rendered icons or their fallback.

## Design

`HomeMusicAppIconController` owns the current package and delegates rendering and asynchronous loading through `HomeMusicAppIconPort`. The Android adapter owns the single coroutine `Job`, uses `AppIconCache` on `DispatcherProvider.io`, gives the widget and dock independent drawable copies, and restores `ic_music_note` plus the current theme when loading fails or the package is empty.

Every package transition cancels pending work. Completion is accepted only while the controller is alive and the requested package remains current. A failed package clears the identity so a later state emission can retry.

## Boundaries

- No resource, layout, cache-size or icon-density changes.
- No new process scope; work remains tied to the Activity lifecycle scope.
- `HomeActivity` only delegates music state and destruction.
- JVM tests cover deduplication, cached delivery, stale callbacks, retry and destruction.
