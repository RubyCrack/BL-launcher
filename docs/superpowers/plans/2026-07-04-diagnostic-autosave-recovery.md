# Diagnostic Autosave and Recovery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Preserve interrupted CAN journeys, maintain one verified checkpoint per active session, and distinguish USB synchronization from fallback storage without adding periodic Performance I/O.

**Architecture:** Add a pure `DiagnosticAutosavePolicy` for file classification, checkpoint naming, and retry decisions. Keep serialization on `CanBusDiagnosticLogger`'s existing executor, but make exports return structured verified results and initialize recovery from `BlackBirdApplication` before optional CAN auto-start.

**Tech Stack:** Kotlin, Android SAF/DocumentsContract, MediaStore, legacy Downloads, JVM JUnit 4, Gradle.

---

### Task 1: Pure autosave and recovery policy

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/DiagnosticAutosavePolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/hardware/canbus/DiagnosticAutosavePolicyTest.kt`

- [ ] Write failing tests proving that clean stops are complete, interrupted sessions need recovery, a successful recovery suppresses duplicate recovery, and a newer pending-preferred marker requires retry until a later synced marker.
- [ ] Run `sh ./gradlew :app:testDebugUnitTest --tests '*DiagnosticAutosavePolicyTest'` and require unresolved policy symbols.
- [ ] Implement `DiagnosticSessionMarkers`, `DiagnosticSessionDisposition`, `classifyDiagnosticSession(lines)`, and `autosaveNameFor(sessionName)`; the stable name must be `canbus_<session>_autosave.txt`.
- [ ] Rerun the focused test and require all cases to pass.

### Task 2: Structured verified exports

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/CanBusDiagnosticLogger.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/PerfProbe.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/hardware/canbus/DiagnosticAutosavePolicyTest.kt`

- [ ] Add failing pure tests for `ExportResult.success`, `usedFallback`, preferred-sync status, and byte-count verification decisions.
- [ ] Introduce `ExportResult` with `success`, `verified`, `destination`, `usedFallback`, `preferredConfigured`, and `message`; callers must consume booleans rather than parse translated strings.
- [ ] Make SAF overwrite an exact-name child when present, stream the source, query `COLUMN_SIZE`, and fail verification when source and destination sizes differ.
- [ ] Make legacy Downloads compare `File.length()` after copying and make MediaStore query `SIZE` after clearing `IS_PENDING`.
- [ ] Preserve fallback to Downloads, but mark it as `usedFallback=true` when a preferred SAF folder was configured.
- [ ] Update CAN stop and PerfProbe export success handling to use the structured result, then run focused policy and performance tests.

### Task 3: Stable checkpoints and separate retention

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/CanBusDiagnosticLogger.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/hardware/canbus/DiagnosticAutosavePolicyTest.kt`

- [ ] Change checkpoint creation from a timestamped cache name to `autosaveNameFor(source.name)` and clean abandoned cache snapshots during initialization.
- [ ] Flush and copy the active file, export the stable checkpoint with replacement semantics, and log source bytes plus structured result fields.
- [ ] Append `EXPORT_PENDING_PREFERRED` after verified fallback and `EXPORT_SYNCED_PREFERRED` after a later preferred export.
- [ ] Split pruning into completed `canbus_*.txt` files and `_autosave.txt` checkpoints so checkpoints cannot evict completed journeys.
- [ ] After a verified final export, best-effort delete that session's obsolete checkpoint from SAF, MediaStore, or legacy Downloads.
- [ ] Run focused tests and `sh ./gradlew :app:compileDebugKotlin`.

### Task 4: Interrupted-session recovery and writer failures

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/CanBusDiagnosticLogger.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/BlackBirdApplication.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/hardware/canbus/DiagnosticAutosavePolicyTest.kt`

- [ ] Add `initialize(context)` that cleans cache and scans retained internal CAN files on the logger executor.
- [ ] For interrupted files, append `SESSION_RECOVERED_AFTER_INTERRUPTION`, export them, and append `SESSION_RECOVERY_EXPORTED` only after a verified save.
- [ ] Retry completed or recovered files whose latest preferred marker remains pending; retain failures for the next startup.
- [ ] Call `initialize(this)` in `BlackBirdApplication` before checking `AUTO_START_CAN_LOG`, keeping recovery off the main thread and ordered before auto-start.
- [ ] Validate `mkdirs`, writer creation, writes, and flushes. On failure, stop accepting events, cancel schedules, close the writer, and publish an inactive error state.
- [ ] Run the focused policy tests and logger compilation.

### Task 5: Full verification

**Files:**
- Verify all files above.

- [ ] Run `sh ./gradlew :app:testDebugUnitTest` and require zero failures.
- [ ] Run `sh ./gradlew :app:lintDebug :app:assembleDebug` and require `BUILD SUCCESSFUL`.
- [ ] Run `git diff --check` and inspect only task-owned diffs for accidental changes.
- [ ] Confirm no periodic write was added to `PerfProbe` and no unrelated workspace changes were reverted.
