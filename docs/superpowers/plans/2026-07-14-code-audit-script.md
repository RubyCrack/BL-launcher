# Code Audit Script Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add dependency-free `quick` and `full` code-audit modes for BL-Launcher with deterministic failures and advisory Android/Kotlin findings.

**Architecture:** `scripts/audit-code.sh` is the single user-facing command and groups checks into small Bash functions with accumulated PASS/WARN/FAIL counters. `scripts/test-audit-code.sh` treats it as a black box inside temporary Git fixtures, using a fake Gradle wrapper for deterministic full-mode tests.

**Tech Stack:** Bash 3.2+, Git, ripgrep, Android Gradle wrapper.

## Global Constraints

- Support `./scripts/audit-code.sh quick` and `./scripts/audit-code.sh full`; no argument defaults to `quick`.
- Warnings never fail the audit; deterministic failures exit `1`; invalid usage exits `2`.
- Do not install or require Detekt, Ktlint, ShellCheck or network dependencies.
- Preserve plain CI-readable output and only use color for interactive terminals without `NO_COLOR`.
- Kotlin/Java files over 500 lines and XML files over 800 lines are warnings; environment variables may override both thresholds.

---

### Task 1: Command Contract And Quick Audit

**Files:**
- Create: `scripts/test-audit-code.sh`
- Create: `scripts/audit-code.sh`

**Interfaces:**
- Consumes: `scripts/check-concurrency-patterns.sh`, `git`, `rg`, repository source paths.
- Produces: `audit-code.sh [quick|full]`, statuses `PASS`, `WARN`, `FAIL`, and exit codes `0`, `1`, `2`.

- [ ] **Step 1: Write black-box tests for invalid mode, warning-only success and conflict failure**

Create temporary repositories containing copied audit scripts and minimal `app/src/main/java`
fixtures. Assert that `invalid` exits `2`, `GlobalScope.launch` produces `WARN` with exit `0`, and
`<<<<<<< HEAD` produces `FAIL` with exit `1`.

- [ ] **Step 2: Run the shell test and verify RED**

Run: `bash scripts/test-audit-code.sh`

Expected: failure because `scripts/audit-code.sh` does not exist.

- [ ] **Step 3: Implement argument parsing, status accounting and quick deterministic checks**

Implement `usage`, `pass`, `warn`, `fail`, required-command checks, `git diff --check`, conflict
marker scanning, and delegation to `check-concurrency-patterns.sh`. Avoid `set -e`; use `set -u`
and `set -o pipefail` so failures can be accumulated.

- [ ] **Step 4: Implement quick advisory scans**

Add source-limited `rg` scans for coroutine blocking/global APIs, force unwraps, debug calls,
suspicious retained Android references and unbounded bitmap caches. Add line-count warnings using
`AUDIT_CODE_LINE_LIMIT` and `AUDIT_XML_LINE_LIMIT`.

- [ ] **Step 5: Run tests and verify GREEN**

Run: `bash scripts/test-audit-code.sh`

Expected: all command-contract and quick-mode cases pass.

- [ ] **Step 6: Commit**

```bash
git add scripts/audit-code.sh scripts/test-audit-code.sh
git commit -m "feat(tooling): add quick code audit"
```

### Task 2: Full Android Verification

**Files:**
- Modify: `scripts/test-audit-code.sh`
- Modify: `scripts/audit-code.sh`

**Interfaces:**
- Consumes: executable repository `gradlew` and `app/build/outputs/apk/debug/app-debug.apk`.
- Produces: full-mode unit-test, lint, build and APK checks.

- [ ] **Step 1: Add failing full-mode tests**

Use a fake fixture `gradlew` that records arguments and creates a non-empty APK for
`assembleDebug`. Assert successful full mode invokes `testDebugUnitTest`, `lintDebug`, and
`assembleDebug`; add a failing wrapper case and assert exit `1` plus a `FAIL` summary.

- [ ] **Step 2: Run the shell test and verify RED**

Run: `bash scripts/test-audit-code.sh`

Expected: full-mode assertions fail because only quick checks exist.

- [ ] **Step 3: Implement full Gradle and APK checks**

Run each Gradle task through the common deterministic runner, preserve its output, and validate
the APK with `[[ -s app/build/outputs/apk/debug/app-debug.apk ]]` after `assembleDebug` succeeds.

- [ ] **Step 4: Run tests and verify GREEN**

Run: `bash scripts/test-audit-code.sh`

Expected: every black-box case passes.

- [ ] **Step 5: Commit**

```bash
git add scripts/audit-code.sh scripts/test-audit-code.sh
git commit -m "feat(tooling): add full Android audit"
```

### Task 3: Project Verification And Documentation

**Files:**
- Modify: `scripts/audit-code.sh` only if real-project verification exposes a defect.
- Modify: `scripts/test-audit-code.sh` with a regression test before any defect fix.

**Interfaces:**
- Consumes: the complete BL-Launcher project.
- Produces: executable scripts validated against real sources and Gradle tasks.

- [ ] **Step 1: Verify script syntax and whitespace**

Run: `bash -n scripts/audit-code.sh scripts/test-audit-code.sh && git diff --check`

Expected: exit `0` with no syntax or whitespace errors.

- [ ] **Step 2: Run the black-box suite**

Run: `bash scripts/test-audit-code.sh`

Expected: all cases pass.

- [ ] **Step 3: Run quick mode against BL-Launcher**

Run: `./scripts/audit-code.sh quick`

Expected: exit `0`; existing suspicious patterns may be reported as warnings.

- [ ] **Step 4: Run full mode against BL-Launcher**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./scripts/audit-code.sh full`

Expected: unit tests, Android Lint and debug assembly pass; APK is present and non-empty.

- [ ] **Step 5: Commit verification fixes if needed**

If verification required a regression fix, commit the test and implementation together with
`git commit -m "fix(tooling): harden code audit"`. If no files changed, do not create an empty
commit.

