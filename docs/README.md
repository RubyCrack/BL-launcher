# Development documentation

This index separates current technical reference material from the historical design and planning records that explain how individual changes were developed.

## Architecture

Current reference:

- [Package structure](architecture/package-structure.md) describes package ownership and dependency boundaries.

## Build and tests

Current reference:

- [Android 9 radio QA](QA_ANDROID9_RADIO.md) covers the radio verification procedure for the supported head-unit environment.

Build the debug APK with `./gradlew assembleDebug`; run unit tests with `./gradlew testDebugUnitTest`.

## Hardware and diagnostics

Current reference:

- [Reverse-engineering records](reverse_engineering/) collect findings on OEM services, CAN signals, and vehicle telemetry.

These records may contain hardware-specific details. Anonymise logs before publishing them. Feature issues must include the device, firmware version, and Android version.

## Release history

Current reference:

- [Release notes](releases/) record shipped versions and their changes.

## Design records

Historical planning records:

- [Design specifications](superpowers/specs/) capture the decisions and constraints considered for earlier work.
- [Implementation plans](superpowers/plans/) record the execution steps for earlier work.

These records provide context rather than the current source of truth; use the current reference material and code when they differ.
