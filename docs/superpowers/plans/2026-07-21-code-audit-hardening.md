# Code Audit Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (\`- [ ]\`) syntax for tracking.

**Goal:** Make the repository audit more robust and useful while preserving the quick/full workflow and warning-only heuristic findings.

**Architecture:** \`scripts/audit-code.sh\` remains the audit entry point. It classifies checks as required or advisory and delegates the existing StateFlow rule to \`scripts/check-concurrency-patterns.sh\`; \`scripts/test-audit-code.sh\` executes isolated temporary Git fixtures.

**Tech Stack:** Bash, Git, ripgrep, find, awk, Gradle wrapper, Android Lint.

## Global Constraints

- \`quick\` must not invoke Gradle and must run without network access.
- \`full\` must run \`testDebugUnitTest\`, \`lintDebug\`, and \`assembleDebug\` even when an earlier Gradle stage fails.
- Only deterministic failures return a non-zero audit result; static-pattern matches remain warnings.
- Scans must exclude generated/VCS directories and target production source or the manifest explicitly.
- Do not add Detekt, secret scanning, dependency scanning, CI changes, or Android production-code changes.
- Preserve unrelated local documentation changes.

---

### Task 1: Add fixture coverage for hardening behaviour

**Files:**
- Modify: \`scripts/test-audit-code.sh\`
- Test: \`scripts/test-audit-code.sh\`

**Interfaces:**
- Consumes: \`scripts/audit-code.sh [quick|full]\`.
- Produces: isolated assertions for invalid configuration, generated-output exclusion, and advisory classifications.

- [ ] **Step 1: Write tests for invalid line limits and excluded generated source**

Add an environment-aware test runner:

\`\`\`bash
run_audit_with_env() {
    fixture="$1"
    assignment="$2"
    shift 2
    case_output="$(cd "$fixture" && env "$assignment" NO_COLOR=1 ./scripts/audit-code.sh "$@" 2>&1)"
    case_status=$?
}
\`\`\`

Add these cases after the invalid-mode case:

\`\`\`bash
new_fixture invalid-limit
run_audit_with_env "$fixture" 'AUDIT_CODE_LINE_LIMIT=zero' quick
assert_status 1 "invalid code line limit fails quick mode"
assert_output "AUDIT_CODE_LINE_LIMIT must be a positive integer" "invalid limit is explained"

new_fixture generated-output
mkdir -p "$fixture/app/build/generated"
printf '%s\n' 'fun x() = GlobalScope.launch { }' > "$fixture/app/build/generated/Generated.kt"
run_audit "$fixture" quick
assert_status 0 "generated source does not affect quick mode"
assert_not_output "Generated.kt" "generated source is excluded from advisory scans"
\`\`\`

- [ ] **Step 2: Write warning-only lifecycle and deprecation cases**

\`\`\`bash
new_fixture lifecycle-warning
printf '%s\n' 'class Demo { fun delayed() { Handler().postDelayed({}, 10) } }' \
    > "$fixture/app/src/main/java/com/example/Demo.kt"
run_audit "$fixture" quick
assert_status 0 "lifecycle heuristic stays advisory"
assert_output "Handler delayed callbacks require lifecycle review" "handler warning is labelled"
assert_output "Demo.kt" "handler warning includes source location"

new_fixture deprecated-warning
printf '%s\n' '@Suppress("DEPRECATION")' 'class Demo' \
    > "$fixture/app/src/main/java/com/example/DeprecatedDemo.kt"
run_audit "$fixture" quick
assert_status 0 "deprecated API heuristic stays advisory"
assert_output "Deprecated Android APIs require migration review" "deprecation warning is labelled"

new_fixture receiver-async-warning
printf '%s\\n' 'class Demo : BroadcastReceiver() { fun receive() = goAsync() }' \
    > "$fixture/app/src/main/java/com/example/ReceiverDemo.kt"
run_audit "$fixture" quick
assert_status 0 "receiver async heuristic stays advisory"
assert_output "BroadcastReceiver async work requires completion review" "receiver warning is labelled"
\`\`\`

- [ ] **Step 3: Run the tests to prove the added cases initially fail**

Run: \`bash scripts/test-audit-code.sh\`

Expected: at least one assertion fails before the audit script gains the new behaviours.

- [ ] **Step 4: Commit the test-first fixture changes**

\`\`\`bash
git add scripts/test-audit-code.sh
git commit -m "test: cover code audit hardening"
\`\`\`

### Task 2: Harden source discovery and add Kotlin advisory rules

**Files:**
- Modify: \`scripts/audit-code.sh\`
- Modify: \`scripts/test-audit-code.sh\`
- Test: \`scripts/test-audit-code.sh\`

**Interfaces:**
- Consumes: \`scan_warning LABEL PATTERN PATH...\` and \`scan_large_files ROOT LIMIT KIND FIND_ARGS...\`.
- Produces: warning labels \`Handler delayed callbacks require lifecycle review\` and \`Deprecated Android APIs require migration review\`.

- [ ] **Step 1: Add and apply explicit source exclusions**

After changing to the repository root, define:

\`\`\`bash
SOURCE_SCAN_ARGS=(
    --glob '!**/build/**'
    --glob '!**/.gradle/**'
    --glob '!**/.git/**'
    --glob '!**/src/test/**'
    --glob '!**/src/androidTest/**'
)
\`\`\`

Append \`"\${SOURCE_SCAN_ARGS[@]}"\` to every existing source \`scan_failure\` and \`scan_warning\` call. In \`scan_large_files\`, replace the current find pipeline with:

\`\`\`bash
find "$source_root" \
    -path '*/build/*' -prune -o \
    -path '*/.gradle/*' -prune -o \
    -type f "$@" -print | sort > "$TEMP_FILE.files"
\`\`\`

- [ ] **Step 2: Add conservative warning scans after the coroutine scan**

\`\`\`bash
scan_warning \
    "Handler delayed callbacks require lifecycle review" \
    '(Handler[[:space:]]*\(|\.(postDelayed|postAtTime)[[:space:]]*\()' \
    app/src/main/java --glob '*.kt' --glob '*.java' "\${SOURCE_SCAN_ARGS[@]}"
scan_warning \
    "Deprecated Android APIs require migration review" \
    '(@Suppress[[:space:]]*\([[:space:]]*"DEPRECATION"|@Deprecated)' \
    app/src/main/java --glob '*.kt' --glob '*.java' "\${SOURCE_SCAN_ARGS[@]}"
scan_warning \
    "BroadcastReceiver async work requires completion review" \
    'goAsync[[:space:]]*\\(' \
    app/src/main/java --glob '*.kt' --glob '*.java' "\${SOURCE_SCAN_ARGS[@]}"
\`\`\`

Do not change the warning counter or exit-status handling.

- [ ] **Step 3: Run focused verification**

Run: \`bash scripts/test-audit-code.sh\`

Expected: \`Summary: ... 0 failed\`.

Run: \`NO_COLOR=1 ./scripts/audit-code.sh quick\`

Expected: exit status \`0\`; source-pattern matches may be reported only as \`WARN\`.

- [ ] **Step 4: Commit the quick-mode hardening**

\`\`\`bash
git add scripts/audit-code.sh scripts/test-audit-code.sh
git commit -m "feat: harden quick code audit"
\`\`\`

### Task 3: Add manifest coverage and full-mode continuation tests

**Files:**
- Modify: \`scripts/audit-code.sh\`
- Modify: \`scripts/test-audit-code.sh\`
- Test: \`scripts/test-audit-code.sh\`

**Interfaces:**
- Consumes: \`app/src/main/AndroidManifest.xml\` if present.
- Produces: advisory findings for components that have an \`intent-filter\` but no explicit \`android:exported\` and verifies all Gradle phases run.

- [ ] **Step 1: Add a failing manifest fixture and full-mode continuation assertions**

\`\`\`bash
new_fixture manifest-warning
mkdir -p "$fixture/app/src/main"
cat > "$fixture/app/src/main/AndroidManifest.xml" <<'EOF'
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
  <application>
    <receiver android:name=".DemoReceiver">
      <intent-filter><action android:name="example.ACTION" /></intent-filter>
    </receiver>
  </application>
</manifest>
EOF
run_audit "$fixture" quick
assert_status 0 "implicit exported component remains advisory"
assert_output "Manifest component exported state requires review" "manifest warning is labelled"
\`\`\`

In the existing \`full-failure\` fixture, retain the Gradle call log and add:

\`\`\`bash
assert_file_contains "$fixture/gradle-calls.log" "lintDebug" "full mode continues to lint after test failure"
assert_file_contains "$fixture/gradle-calls.log" "assembleDebug" "full mode continues to assemble after test failure"
\`\`\`

- [ ] **Step 2: Implement \`scan_manifest_implicit_exported\`**

Add a Bash function that uses \`awk\` to accumulate complete \`activity\`, \`activity-alias\`, \`service\`, \`receiver\`, and \`provider\` XML blocks. Print the component start line when its full block contains \`<intent-filter\` and does not contain \`android:exported=\`.

The function must report matches with:

\`\`\`bash
warn "Manifest component exported state requires review"
print_matches
\`\`\`

Call \`scan_manifest_implicit_exported app/src/main/AndroidManifest.xml\` only when that file exists. If it does not exist, print a passing absence check so minimal fixtures remain valid.

- [ ] **Step 3: Run all fixture tests and both audits**

Run: \`bash scripts/test-audit-code.sh\`

Expected: \`Summary: ... 0 failed\`, including manifest and partial-failure assertions.

Run: \`NO_COLOR=1 ./scripts/audit-code.sh quick\`

Expected: exit status \`0\` unless an existing deterministic repository issue is detected.

Run: \`NO_COLOR=1 ./scripts/audit-code.sh full\`

Expected: every Gradle stage prints a result. If local Android tooling prevents a stage, capture and report that limitation without weakening the script.

- [ ] **Step 4: Commit final audit coverage**

\`\`\`bash
git add scripts/audit-code.sh scripts/test-audit-code.sh
git commit -m "feat: extend Android audit review"
\`\`\`

### Task 4: Final verification and handoff

**Files:**
- Verify: \`scripts/audit-code.sh\`
- Verify: \`scripts/test-audit-code.sh\`

**Interfaces:**
- Consumes: all implementation commits.
- Produces: evidence that both modes retain the documented classification and artifact checks.

- [ ] **Step 1: Check syntax and whitespace**

Run: \`bash -n scripts/audit-code.sh scripts/test-audit-code.sh scripts/check-concurrency-patterns.sh\`

Expected: exit status \`0\` and no output.

Run: \`git diff --check HEAD~3..HEAD\`

Expected: exit status \`0\` and no output.

- [ ] **Step 2: Run the full verification set**

Run: \`bash scripts/test-audit-code.sh\`

Expected: \`Summary: ... 0 failed\`.

Run: \`NO_COLOR=1 ./scripts/audit-code.sh quick\`

Expected: exit status \`0\` unless a known deterministic repository issue is present.

Run: \`NO_COLOR=1 ./scripts/audit-code.sh full\`

Expected: every Gradle stage is attempted; it exits \`0\` only when all required checks succeed.

- [ ] **Step 3: Inspect the final worktree**

Run: \`git status --short\`

Expected: only pre-existing user documentation changes and no unintended build artifacts.
