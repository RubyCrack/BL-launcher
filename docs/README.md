# Development documentation

This directory contains the current public technical reference material for BlackBird Launcher.

## Build and tests

Current reference:

- [Android 9 radio QA](QA_ANDROID9_RADIO.md) covers the radio verification procedure for the supported head-unit environment.

Build the debug APK with `./gradlew assembleDebug`; run unit tests with `./gradlew testDebugUnitTest`.

## Hardware and diagnostics

Hardware-dependent behavior is documented in the relevant current guides and in the code. Anonymise logs before publishing them. Feature issues must include the device, firmware version, and Android version.

## Documentation policy

Internal prompts, investigation notes, diagnostic captures, design drafts, and implementation plans are intentionally kept outside the public repository. Public documentation should describe supported behavior, compatibility, setup, verification, and known limitations.
