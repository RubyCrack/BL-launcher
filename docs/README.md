# Development documentation

This index separates current technical reference material from the historical design and planning records that explain how individual changes were developed.

## Build and tests

Current reference:

- [Android 9 radio QA](QA_ANDROID9_RADIO.md) covers the radio verification procedure for the supported head-unit environment.

Build the debug APK with `./gradlew assembleDebug`; run unit tests with `./gradlew testDebugUnitTest`.

## Hardware and diagnostics

Hardware-dependent behavior is documented alongside the relevant design records and in the code. Anonymise logs before publishing them. Feature issues must include the device, firmware version, and Android version.

## Design records

Historical planning records:

- [Design specifications](superpowers/specs/) capture the decisions and constraints considered for earlier work.
- [Implementation plans](superpowers/plans/) record the execution steps for earlier work.

These records provide context rather than the current source of truth; use the current reference material and code when they differ.
