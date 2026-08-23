# Navigation Notification Hardening Design

## Objective

Make the existing Home navigation card resilient to partial Google Maps and
Waze notification updates without changing its visual design. The launcher
continues to display awareness information only; routing remains owned by the
navigation application.

Android 9 is the primary target. The implementation adds no dependency,
changes no Home XML, and does not generate an APK.

## Typed Provider Contract

Google Maps and Waze keep independent parsers because their notification
formats differ. Both return the same sealed result:

- `Success(state)`: a valid active-navigation state was extracted.
- `NotNavigation`: the notification is unrelated, inactive, or lacks evidence
  of turn-by-turn navigation.
- `Malformed(reason, fieldShape)`: the notification resembles active
  navigation but required data is temporarily incomplete or unsupported.

`fieldShape` contains only bounded field-presence and length metadata. It must
never contain streets, destinations, instructions, titles, or other raw text.

Google Maps parsing supports Spanish and English, metric and imperial
distances, regular turns, slight/sharp turns, keep/exit, merge, roundabout,
U-turn, straight, and arrival. Maneuvers without a dedicated drawable reuse
the closest existing visual; `NavigationState` and Home layout remain stable.

## Candidate And Continuity Policy

`NavigationNotificationCoordinator` remains the single owner of provider
arbitration and notification-key ownership. It stores only valid candidates,
their update order, and at most one pending malformed grace period.

- `Success` updates the candidate, publishes it, and cancels grace for that key.
- `NotNavigation` removes the candidate and promotes the best remaining valid
  candidate, or clears when none remains.
- `Malformed` from a non-owner never replaces or clears the current owner.
- `Malformed` from the owner immediately promotes another valid candidate.
- If the malformed owner has no valid fallback, its last valid state remains
  visible for at most 15 seconds.
- Repeated malformed updates never extend the original deadline.
- A valid update before expiry cancels grace and publishes immediately.
- Notification removal, listener disconnect, and service destruction clear the
  affected state immediately and cancel pending callbacks.

Cold start retains the existing deterministic provider policy: Waze is chosen
before Maps when both valid notifications are restored, independently of the
framework delivery order. Runtime ownership continues to follow the latest
valid update.

## Android Adapter

`NotificationReceiver` converts Android notifications into bounded payloads,
feeds the coordinator, and applies publish/clear/ignore decisions. It owns one
Main-looper callback scheduled from an absolute monotonic deadline based on
`SystemClock.elapsedRealtime()`.

Every reschedule first removes the previous callback. Disconnect and destroy
remove callbacks before clearing coordinator and listener state, preventing a
stale expiry from clearing a later session.

## Diagnostics And Privacy

Malformed navigation-like updates may emit `NAV_PARSE_FAILED` only while
diagnostic recording is active. Diagnostics include provider, safe reason, and
safe field shape. Identical signatures are rate-limited to once every 30
seconds using monotonic time. `NotNavigation` is not logged.

## Testing

Pure JVM tests cover:

- Google Maps ES/EN maneuvers, metric/imperial distances, ETA, `bigText`,
  arrivals, and negative/ambiguous inputs;
- Waze typed success, unrelated, and malformed results without weakening its
  provider-specific behavior;
- fallback promotion, owner/non-owner malformed updates, the 14,999/15,000 ms
  boundary, non-extending deadlines, recovery, removal, cold start, and reset;
- privacy-safe field shapes and 30-second diagnostic rate limiting;
- receiver lifecycle contracts for one callback and teardown cancellation.

Final verification runs the complete JVM suite, Kotlin compilation, Android
Lint, the concurrency guard, the quick audit, and `git diff --check`. No APK is
generated.
