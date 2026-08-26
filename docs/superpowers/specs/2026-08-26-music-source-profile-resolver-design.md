# Music Source and Profile Resolver Design

## Objective

Extract the existing music source, profile and package-normalization rules from
`MusicManager` into an independently testable component without changing runtime behavior.
This is a conservative boundary extraction; rule simplification is explicitly deferred.

## Scope

Create a top-level `MusicAppProfile` model with the same fields, defaults and playback-state
semantics as the current nested `MusicManager.AppProfile` model.

Create `MusicSourceProfileResolver` as the owner of:

- The known fallback profile map and generic/proxy radio profiles.
- Native radio, native Bluetooth, OEM proxy and regular-app source classification.
- Effective profile selection using the current priority order.
- Preferred-package normalization for native radio proxy sessions.
- Visual-package normalization for native radio proxy sessions.

`MusicManager` remains responsible for collecting live Android and OEM facts and passing them
to the resolver. Those facts include the active package, current Jancar media source, package
catalog classifications, preferred package, metadata-based generic-radio detection and the
preferred installed native-radio package.

## Architecture

### MusicAppProfile

`MusicAppProfile` is a top-level data model in the music feature package. It preserves
the current fields exactly:

- `esRadio`
- `nombreMostrable`
- `ignorarDuracion`
- `estadosReproduciendo`
- `usaSkipParaEmisora`
- `esRadioNativa`

`MusicStateBuilder` consumes this model directly. No compatibility wrapper or dependency back
to `MusicManager` is introduced.

### MusicSourceProfileResolver

The resolver is Android-free. It consumes immutable facts rather than reading global OEM state.
Its source input mirrors `MediaSourceResolver.Input`:

- Radio source active.
- Bluetooth source active.
- Package is native radio.
- Package is native Bluetooth.
- Package is an OEM proxy.

The resolver delegates source priority to the existing `MediaSourceResolver` rather than
reimplementing it. Profile resolution then preserves the existing order:

1. A package representing the currently active native radio source uses the proxy radio profile.
2. A known package uses its exact fallback profile.
3. Metadata classified as generic radio uses the generic radio profile.
4. Otherwise there is no special profile.

Package normalization preserves the existing behavior:

- A native-radio proxy session persists the already preferred native-radio package when valid.
- Otherwise it uses the catalog-selected preferred native-radio package.
- Non-radio sessions persist and display their controller package unchanged.
- If no native-radio package can be resolved, the visual package falls back to the controller
  package exactly as it does today.

The resolver returns persistent and visual packages together in one immutable result so both
values are derived from the same source/preference facts and the installed-package fallback is
invoked at most once.

## MusicManager Delegation

`MusicManager` keeps facade helpers only where they gather live facts or presentation data. It
continues to own:

- `MediaController` lifecycle and session selection.
- `RadioMetadataDetector` state and metadata heuristics.
- Jancar snapshots, RDS station labels and package catalog calls.
- App-label lookup through `MusicPackageMetadataResolver`.
- `MusicState` and artwork construction/publication.
- Transport, auto-resume and Home-facing public methods.

The old profile constants, fallback map, source-priority helpers and package-normalization rules
must not remain duplicated in `MusicManager` after delegation.

`MusicManager` keeps an explicit cache-valid flag alongside the nullable effective profile. This
distinguishes "not calculated" from the valid "calculated with no special profile" result used by
regular music applications. Every event that previously cleared the nullable profile invalidates
both cache fields through one helper.

## Compatibility and Behavior

- Android 9 remains the minimum supported runtime.
- No dependency is added.
- No timing, coroutine, playback or lifecycle behavior changes.
- Known package labels, skip behavior and native-radio flags remain byte-for-byte equivalent.
- Native radio CAN/light state is not introduced into theme or source decisions.
- `MusicManager` public Home-facing methods and flows remain unchanged.

The nested `MusicManager.AppProfile` implementation type is replaced by the top-level
`MusicAppProfile` model. It is not consumed outside the music feature and is not an application
runtime API.

## Error Handling

The resolver performs no IO and throws no expected runtime errors. Missing preferred native-radio
packages and unknown application packages use the same null/controller-package fallbacks as the
current manager implementation.

## Verification

1. Characterization tests cover every known fallback package and its exact profile fields.
2. Source-priority tests cover radio, Bluetooth, OEM proxy and regular package combinations.
3. Profile-priority tests cover native-radio proxy, known profile, generic radio and no profile.
4. Package-normalization tests cover preferred native radio, catalog fallback and regular apps.
5. Tests prove persistent/visual package resolution shares one lazy fallback evaluation.
6. A contract test proves `MusicManager` delegates and no longer owns duplicate profile maps.
7. A cache contract proves resolved-null profiles are retained and invalidation is centralized.
8. Existing `MusicStateBuilder` tests migrate mechanically to `MusicAppProfile`.
9. All music tests, complete unit suite, `lintDebug`, quick audit and `git diff --check` pass.
10. No APK is generated.

## Deferred Work

- Simplifying or unifying duplicated radio profiles.
- Changing source-priority rules based on real-car measurements.
- Extracting the `MusicState` publication pipeline.
- Refactoring `HomeAlbumArtController`.
