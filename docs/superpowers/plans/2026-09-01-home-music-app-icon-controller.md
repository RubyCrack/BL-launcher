# Home Music App Icon Controller Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:test-driven-development and verification-before-completion.

**Goal:** Move music app icon state and cancellable loading out of `HomeActivity` with exact visual parity.

**Architecture:** A pure controller owns package identity and callback validity. A private Android port owns the coroutine job, `AppIconCache` access and writes to `HomeViews`.

**Tech Stack:** Kotlin, Android Views, coroutines, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-09-01-home-music-app-icon-controller-design.md`

## Tasks

- [ ] Add failing JVM behavior and integration ownership tests.
- [ ] Implement `HomeMusicAppIconController`, its port and Android adapter.
- [ ] Delegate `HomeMusicStateCoordinator` and `onDestroy` from `HomeActivity`; remove `iconJob`, package cache and direct cache imports.
- [ ] Run focused music tests, full unit tests, Lint and `graphify update .`.
