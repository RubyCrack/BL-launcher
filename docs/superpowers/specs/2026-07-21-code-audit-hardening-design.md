# Code Audit Hardening Design

**Date:** 2026-07-21

## Goal

Strengthen the existing `scripts/audit-code.sh` without changing its two-mode
workflow or making advisory findings block development. The script must remain
useful on the low-end Android 9 development target and runnable without a
network connection.

## Scope

The work affects the repository-local audit script and its shell tests.

- Keep `quick` as a Gradle-free local check.
- Keep `full` as `quick` plus unit tests, Android Lint, and debug APK assembly.
- Fail only for deterministic problems: invalid arguments, unavailable required
  local tools, Git whitespace errors, unresolved merge markers, concurrency
  guard violations, or failed Gradle stages.
- Report suspicious Kotlin and Android patterns as warnings only.
- Add tests for each new behaviour and regression fixed while hardening the
  script.

This phase does not add Detekt, secret-scanning services, dependency scanners,
CI changes, or production application-code changes.

## Design

### Script execution

`audit-code.sh` resolves its repository root from its own location and runs all
checks from that directory. Temporary files are created through `mktemp` and
removed by an exit trap. It validates its mode and line-limit environment
variables before scanning.

All repository scans explicitly exclude generated and VCS directories. Source
checks target production Kotlin/Java and Android resources so build outputs,
Gradle caches, and tests do not create misleading findings.

### Check classes

Deterministic checks return a non-zero audit result. Advisory checks print their
matching files and lines, increment the warning count, and allow the audit to
continue.

| Class | Examples | Result |
| --- | --- | --- |
| Deterministic | whitespace errors, merge markers, non-atomic `StateFlow` mutation | Fail |
| Advisory | blocking coroutine APIs, force unwraps, stack traces, UI object retention, unbounded bitmap caches | Warn |
| Full verification | unit tests, Android Lint, APK assembly and artifact validation | Fail |

### New advisory coverage

The script will add narrowly-scoped warnings for Android patterns that merit
manual review in this launcher:

- `Handler` construction and delayed callbacks that may outlive a screen.
- `BroadcastReceiver` or `Service` implementation patterns that retain a UI
  object or launch unbounded work.
- deprecated Android API annotations or suppressions that deserve a migration
  check.
- manifest component declarations whose exported state is implicit where the
  Android version requires an explicit decision.

Patterns will be conservative and labelled as review prompts, not proof of a
defect. Each pattern must avoid comments and common safe idioms where practical.

### Full mode reporting

`full` will attempt all three Gradle stages even after a prior stage fails. This
produces a complete report in a single run. The final exit status is non-zero if
any required stage fails; an APK existence check runs only after successful
assembly.

## Tests

`scripts/test-audit-code.sh` will continue using isolated temporary Git
fixtures. It will cover:

- invalid arguments and validation errors;
- warning-only scans exiting successfully;
- deterministic scan failures exiting with status `1`;
- generated directories being excluded;
- each newly introduced scan's expected classification;
- full-mode Gradle invocation, partial failure reporting, and APK validation.

The implementation will run the shell test suite and the real `quick` audit.
The real `full` audit will be run when the local Android SDK and Gradle cache
are available; otherwise that limitation will be reported clearly.

## Non-goals

- Replacing Android Lint with a separate static analysis stack.
- Treating heuristic matches as confirmed bugs.
- Changing app behaviour or refactoring Android production code.
- Scanning secrets or third-party dependency vulnerabilities in this phase.
