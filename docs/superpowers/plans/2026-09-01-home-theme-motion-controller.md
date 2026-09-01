# Home Theme Motion Controller Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:test-driven-development and verification-before-completion.

**Goal:** Move theme and motion rules out of `HomeActivity` with exact presentation parity.

**Architecture:** A pure controller evaluates a provider-backed environment and invokes a testable port. A private Android implementation performs the existing view and controller operations.

**Tech Stack:** Kotlin, Android Views, coroutines, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-09-01-home-theme-motion-controller-design.md`

## Tasks

- [ ] Add failing policy-sequence and integration ownership tests.
- [ ] Implement the controller, lightweight static-background provider, full environment and Android port.
- [ ] Replace theme/motion methods in `HomeActivity` with direct delegation and update existing contracts.
- [ ] Run focused tests, the complete unit suite, Lint and `graphify update .`.
