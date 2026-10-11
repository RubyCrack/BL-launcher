# Development documentation

This directory contains the current public technical reference material for BlackBird Launcher.

## Build and tests

Current reference:

- [Android 9 radio QA](QA_ANDROID9_RADIO.md) covers the radio verification procedure for the supported head-unit environment.

Build the debug APK with `./gradlew assembleDebug`; run unit tests with `./gradlew testDebugUnitTest`.

## Hardware and diagnostics

Hardware-dependent behavior is documented in the relevant current guides and in the code. Anonymise logs before publishing them. Feature issues must include the device, firmware version, and Android version.

On passively cooled automotive hardware (MediaTek AC8257 operating at 70–84 °C), UI animations, needles, and shader effects are capped at a deliberate 30 FPS budget. This preserves GPU fillrate and memory bandwidth for concurrent navigation apps (Google Maps, Waze) and real-time reverse camera video streams without triggering thermal throttling.

## Documentation policy

Internal prompts, investigation notes, diagnostic captures, design drafts, and implementation plans are intentionally kept outside the public repository. Public documentation should describe supported behavior, compatibility, setup, verification, and known limitations.
