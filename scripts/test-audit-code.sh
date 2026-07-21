#!/usr/bin/env bash

set -u
set -o pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
AUDIT_SCRIPT="$ROOT/scripts/audit-code.sh"
TEMP_ROOT="$(mktemp -d "${TMPDIR:-/tmp}/bl-audit-test.XXXXXX")"
trap 'rm -rf "$TEMP_ROOT"' EXIT

passes=0
failures=0
case_output=""
case_status=0

pass() {
    passes=$((passes + 1))
    printf 'PASS %s\n' "$1"
}

fail() {
    failures=$((failures + 1))
    printf 'FAIL %s\n' "$1"
}

assert_status() {
    expected="$1"
    label="$2"
    if [[ "$case_status" -eq "$expected" ]]; then
        pass "$label"
    else
        fail "$label (expected status $expected, got $case_status)"
        printf '%s\n' "$case_output"
    fi
}

assert_output() {
    expected="$1"
    label="$2"
    if printf '%s\n' "$case_output" | grep -Fq "$expected"; then
        pass "$label"
    else
        fail "$label (missing: $expected)"
        printf '%s\n' "$case_output"
    fi
}

assert_not_output() {
    unexpected="$1"
    label="$2"
    if printf '%s\n' "$case_output" | grep -Fq "$unexpected"; then
        fail "$label (unexpected: $unexpected)"
        printf '%s\n' "$case_output"
    else
        pass "$label"
    fi
}

assert_file_contains() {
    file="$1"
    expected="$2"
    label="$3"
    if [[ -f "$file" ]] && grep -Fq "$expected" "$file"; then
        pass "$label"
    else
        fail "$label (missing '$expected' in $file)"
        [[ -f "$file" ]] && cat "$file"
    fi
}

new_fixture() {
    name="$1"
    fixture="$TEMP_ROOT/$name"
    mkdir -p "$fixture/scripts" "$fixture/app/src/main/java/com/example" "$fixture/app/src/main/res/layout"
    cp "$AUDIT_SCRIPT" "$fixture/scripts/audit-code.sh"
    cp "$ROOT/scripts/check-concurrency-patterns.sh" "$fixture/scripts/check-concurrency-patterns.sh"
    chmod +x "$fixture/scripts/audit-code.sh" "$fixture/scripts/check-concurrency-patterns.sh"
    (
        cd "$fixture" || exit 1
        git init -q
        git config user.email audit-test@example.com
        git config user.name AuditTest
        git add .
        git commit -qm baseline
    )
}

run_audit() {
    fixture="$1"
    shift
    case_output="$(cd "$fixture" && NO_COLOR=1 ./scripts/audit-code.sh "$@" 2>&1)"
    case_status=$?
}

run_audit_with_env() {
    fixture="$1"
    assignment="$2"
    shift 2
    case_output="$(cd "$fixture" && env "$assignment" NO_COLOR=1 ./scripts/audit-code.sh "$@" 2>&1)"
    case_status=$?
}

if [[ ! -f "$AUDIT_SCRIPT" ]]; then
    printf 'FAIL audit script does not exist: %s\n' "$AUDIT_SCRIPT"
    exit 1
fi

new_fixture invalid-mode
run_audit "$fixture" invalid
assert_status 2 "invalid mode uses exit code 2"
assert_output "Usage:" "invalid mode prints usage"

new_fixture invalid-limit
run_audit_with_env "$fixture" 'AUDIT_CODE_LINE_LIMIT=zero' quick
assert_status 1 "invalid code line limit fails quick mode"
assert_output "AUDIT_CODE_LINE_LIMIT must be a positive integer" "invalid limit is explained"

new_fixture generated-output
mkdir -p "$fixture/app/src/main/java/build/generated"
printf '%s\n' 'class Generated { fun start() = kotlinx.coroutines.GlobalScope.launch { } }' \
    > "$fixture/app/src/main/java/build/generated/Generated.kt"
run_audit "$fixture" quick
assert_status 0 "generated source does not affect quick mode"
assert_not_output "Generated.kt" "generated source is excluded from advisory scans"

new_fixture warning-only
printf '%s\n' 'class Demo { fun start() = kotlinx.coroutines.GlobalScope.launch { } }' \
    > "$fixture/app/src/main/java/com/example/Demo.kt"
printf '%s\n' '/**' ' * commentOnly!! must not be reported' ' */' \
    > "$fixture/app/src/main/java/com/example/Comment.kt"
run_audit "$fixture" quick
assert_status 0 "heuristic warning does not fail quick mode"
assert_output "WARN" "heuristic match is reported as warning"
assert_output "GlobalScope" "warning includes matched risky API"
assert_not_output "commentOnly!!" "force unwrap scan ignores KDoc comments"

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
printf '%s\n' 'class Demo : BroadcastReceiver() { fun receive() = goAsync() }' \
    > "$fixture/app/src/main/java/com/example/ReceiverDemo.kt"
run_audit "$fixture" quick
assert_status 0 "receiver async heuristic stays advisory"
assert_output "BroadcastReceiver async work requires completion review" "receiver warning is labelled"

new_fixture conflict-marker
printf '%s\n' '<<<<<<< HEAD' 'val value = 1' '=======' 'val value = 2' '>>>>>>> branch' \
    > "$fixture/app/src/main/java/com/example/Conflict.kt"
run_audit "$fixture" quick
assert_status 1 "merge conflict marker fails quick mode"
assert_output "FAIL" "deterministic conflict is reported as failure"
assert_output "Conflict.kt" "conflict report includes file location"

new_fixture manifest-warning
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

new_fixture full-success
cat > "$fixture/gradlew" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> gradle-calls.log
if [[ "$*" == *assembleDebug* ]]; then
    mkdir -p app/build/outputs/apk/debug
    printf 'test-apk' > app/build/outputs/apk/debug/app-debug.apk
fi
exit 0
EOF
chmod +x "$fixture/gradlew"
run_audit "$fixture" full
assert_status 0 "full mode succeeds when every Gradle stage succeeds"
assert_output "PASS Unit tests" "full mode reports unit-test success"
assert_output "PASS Android Lint" "full mode reports lint success"
assert_output "PASS Debug APK assembly" "full mode reports assembly success"
assert_output "PASS Debug APK exists" "full mode validates generated APK"
assert_file_contains "$fixture/gradle-calls.log" "testDebugUnitTest" "full mode invokes unit tests"
assert_file_contains "$fixture/gradle-calls.log" "lintDebug" "full mode invokes Android Lint"
assert_file_contains "$fixture/gradle-calls.log" "assembleDebug" "full mode invokes debug assembly"

new_fixture full-failure
cat > "$fixture/gradlew" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> gradle-calls.log
exit 9
EOF
chmod +x "$fixture/gradlew"
run_audit "$fixture" full
assert_status 1 "full mode propagates Gradle failure"
assert_output "FAIL Unit tests" "failed Gradle stage is reported"
assert_output "FAIL:" "summary includes deterministic failures"
assert_file_contains "$fixture/gradle-calls.log" "lintDebug" "full mode continues to lint after test failure"
assert_file_contains "$fixture/gradle-calls.log" "assembleDebug" "full mode continues to assemble after test failure"

printf '\nSummary: %d passed, %d failed\n' "$passes" "$failures"
[[ "$failures" -eq 0 ]]
