# Native Radio Continuity Design

## Goal

Keep the OEM FM radio playing when the user closes its native Activity and returns to BlackBird Home, without reopening radio after the user deliberately switches to Bluetooth, Spotify, or another media source.

## Evidence

- `NUEVOS/RADIO` calls `App_Radio.stopBeforeDestroy()` from the last `RadioMainActivity` destruction.
- `stopBeforeDestroy()` calls `FmService.powerDownAsync()` and `RadioManager.close()`.
- `RadioManager.close()` reaches `com.jancar.services.radio.IRadio.close()`.
- Jancar IVI Services exposes the matching recovery path through `IRadio.open(callback, packageName)` (transaction 1) and station scanning through `scanUp/scanDown` (transactions 8 and 9).
- Earlier launcher versions detected the native source through `IMedia`, but did not own or reopen the tuner. There is no previous `IRadio.open` implementation to restore.

## Design

### Continuity gate

Add a pure one-shot gate armed only when BlackBird launches a native-radio package. It records that RADIO became active and allows one recovery only when all conditions hold:

- Home is foreground again.
- RADIO was observed after the launch.
- The OEM source changed from RADIO to NONE within a short window.
- No Bluetooth, music, AUX, or other source replaced RADIO.

Any non-NONE/non-RADIO source cancels the request. Expiry and one-shot consumption prevent reopen loops.

### OEM recovery

Extend `JancarRadioClient` with an explicit active operation separate from its passive diagnostics:

- Call `IRadio.open(callback, BlackBird package)` on its existing bound service.
- Use a minimal Binder callback that acknowledges the OEM `IRadioCallback` contract.
- Restore the last known frequency after opening when available.
- Log request, success, failure, source transition, and frequency.

The operation runs off the main thread. It never calls `IRadio.close()` automatically.

### Station controls

When BlackBird owns continuity after the OEM Activity closes, next/previous use `IRadio.scanUp/scanDown` with the latest frequency. The existing `FmService` and MediaSession routes remain fallbacks for head units where direct Binder control is unavailable.

## Integration

- `MusicManager` arms continuity from native-radio launches, observes OEM source changes, and receives Home foreground state.
- `HomeActivity.onResume()` tells `MusicManager` that Home is foreground.
- Existing source detection, icon normalization, RadioWaveView, and automatic-return behavior remain unchanged.

## Safety

- Never recover after another media source becomes active.
- Never poll writes or repeatedly call `open()`.
- Never close the radio from lifecycle callbacks.
- Keep all OEM transaction codes documented against the extracted AIDL stubs.

## Verification

- Unit tests cover arm, RADIO observation, Home ordering, cancellation by another source, expiry, and one-shot recovery.
- Unit tests cover source classification helpers.
- Build and full unit tests must pass.
- Real-unit check: open native radio, wait for audio, close it with Back, verify Home keeps the same frequency playing and next/previous still tune stations.
