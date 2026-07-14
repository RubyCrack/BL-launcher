# Code Audit Script Design

## Goal

Provide one dependency-free shell entry point for repeatable BL-Launcher code audits:

```bash
./scripts/audit-code.sh quick
./scripts/audit-code.sh full
```

The audit must catch confirmed build and consistency failures while surfacing suspicious
Android/Kotlin patterns for human review. It must run on the project's macOS development
environment and in GitHub Actions.

## Modes

### Quick

The quick mode is intended for frequent local use and should normally complete in seconds. It
runs:

1. Repository and whitespace validation with `git diff --check`.
2. The existing `scripts/check-concurrency-patterns.sh` StateFlow guard.
3. Blocking repository checks, such as unresolved merge markers.
4. Heuristic Android/Kotlin scans.
5. Large source-file reporting.

### Full

The full mode runs every quick check followed by:

1. `testDebugUnitTest`.
2. `lintDebug`.
3. `assembleDebug`.
4. Verification that the debug APK exists and is non-empty.

The script uses the repository Gradle wrapper and respects an existing `ANDROID_HOME`. It does
not download or install tools itself.

## Severity Model

Each check reports one of three results:

- `PASS`: the check completed and found no issue.
- `WARN`: a heuristic found code that deserves review but may be intentional.
- `FAIL`: a deterministic check failed and the audit exits non-zero.

Warnings never change the exit code. Failures are accumulated so later independent checks still
run and the developer receives one complete report. Gradle stages may stop subsequent Gradle
stages when continuing would produce misleading output.

## Blocking Checks

The following are deterministic failures:

- Invalid mode or unavailable required command.
- Whitespace errors from `git diff --check`.
- Unresolved Git conflict markers in tracked project source.
- Failure from the existing concurrency guard.
- Unit-test, Android Lint or debug-build failure in full mode.
- Missing or empty debug APK after a successful build.

## Advisory Checks

The initial heuristic set reports file and line locations for:

- `GlobalScope`, `runBlocking`, `Thread.sleep` and `System.gc` in production Kotlin.
- Force unwraps (`!!`) in production Kotlin, excluding generated/build output.
- Static or singleton declarations that visibly retain `Activity`, `Context`, `View`, `Bitmap`,
  `Drawable` or `Dialog` references.
- Unbounded bitmap/cache collection declarations that require manual review.
- Kotlin/Java source files over 500 lines and XML source files over 800 lines.
- Debug-only calls such as `printStackTrace` in production sources.

These searches are intentionally conservative and do not claim to prove a leak, crash or main
thread violation. Every warning includes the matched location so it can be reviewed quickly.
The line thresholds can be overridden with `AUDIT_CODE_LINE_LIMIT` and
`AUDIT_XML_LINE_LIMIT`; overrides affect warnings only.

## Script Structure

`scripts/audit-code.sh` uses small shell functions:

- Output and counters: `pass`, `warn`, `fail`, and final summary.
- Command execution: capture exit status without losing readable tool output.
- Deterministic checks: Git, conflicts, concurrency and Gradle.
- Heuristic scans: shared `rg` helper with explicit source paths and exclusions.
- Mode dispatch: `quick` by default when no mode is supplied; `full` when requested.

The script uses Bash with `set -u` and `pipefail`, but does not use `set -e` because failures must
be accumulated and summarized. Temporary files are created with `mktemp` and removed through a
trap.

## Output Contract

Output remains plain text and CI-friendly. Each stage has a heading, individual status lines and
a final summary containing pass, warning and failure counts. The final exit code is:

- `0` when there are no deterministic failures, even if warnings exist.
- `1` when at least one deterministic check fails.
- `2` for invalid command-line usage.

Color is enabled only for an interactive terminal and can be disabled with `NO_COLOR=1`.

## Testing

Shell behavior is characterized with a lightweight test script that creates temporary fixture
directories and verifies mode parsing, warning-only success, deterministic failure propagation
and summary/exit-code behavior. Project integration is verified by running quick mode and then
full mode against BL-Launcher itself.

## Non-Goals

- Replacing Android Lint, unit tests, code review or runtime profiling.
- Automatically rewriting suspicious code.
- Adding Detekt, Ktlint, ShellCheck or network-installed dependencies in this iteration.
- Treating heuristic matches as confirmed defects.
