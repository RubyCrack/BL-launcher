#!/usr/bin/env bash

set -u
set -o pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MODE="${1:-quick}"
CODE_LINE_LIMIT="${AUDIT_CODE_LINE_LIMIT:-500}"
XML_LINE_LIMIT="${AUDIT_XML_LINE_LIMIT:-800}"
TEMP_FILE="$(mktemp "${TMPDIR:-/tmp}/bl-code-audit.XXXXXX")"
TEMP_FILES_FILE="$TEMP_FILE.files"
trap 'rm -f "$TEMP_FILE" "$TEMP_FILES_FILE"' EXIT

SOURCE_SCAN_ARGS=(
    --glob '!**/build/**'
    --glob '!**/.gradle/**'
    --glob '!**/.git/**'
    --glob '!**/src/test/**'
    --glob '!**/src/androidTest/**'
)

passes=0
warnings=0
failures=0
can_scan=1

if [[ -t 1 && -z "${NO_COLOR:-}" ]]; then
    GREEN=$'\033[32m'
    YELLOW=$'\033[33m'
    RED=$'\033[31m'
    BOLD=$'\033[1m'
    RESET=$'\033[0m'
else
    GREEN=""
    YELLOW=""
    RED=""
    BOLD=""
    RESET=""
fi

usage() {
    cat <<'EOF'
Usage: ./scripts/audit-code.sh [quick|full]

  quick  Repository checks and advisory Android/Kotlin scans (default)
  full   Quick checks plus unit tests, Android Lint and debug APK assembly
EOF
}

heading() {
    printf '\n%s== %s ==%s\n' "$BOLD" "$1" "$RESET"
}

pass() {
    passes=$((passes + 1))
    printf '%sPASS%s %s\n' "$GREEN" "$RESET" "$1"
}

warn() {
    warnings=$((warnings + 1))
    printf '%sWARN%s %s\n' "$YELLOW" "$RESET" "$1"
}

fail() {
    failures=$((failures + 1))
    printf '%sFAIL%s %s\n' "$RED" "$RESET" "$1"
}

print_matches() {
    sed 's/^/    /' "$TEMP_FILE"
}

run_required_check() {
    label="$1"
    shift
    if "$@"; then
        pass "$label"
        return 0
    fi
    fail "$label"
    return 1
}

require_command() {
    command_name="$1"
    if command -v "$command_name" >/dev/null 2>&1; then
        pass "Required command available: $command_name"
    else
        fail "Required command unavailable: $command_name"
        [[ "$command_name" == "rg" ]] && can_scan=0
    fi
}

validate_positive_integer() {
    value="$1"
    name="$2"
    case "$value" in
        ''|*[!0-9]*)
            fail "$name must be a positive integer (received: $value)"
            return 1
            ;;
        0)
            fail "$name must be greater than zero"
            return 1
            ;;
        *) return 0 ;;
    esac
}

scan_failure() {
    label="$1"
    pattern="$2"
    shift 2
    : > "$TEMP_FILE"
    rg -n --no-heading --color never "$pattern" "$@" > "$TEMP_FILE" 2>/dev/null || true
    if [[ -s "$TEMP_FILE" ]]; then
        fail "$label"
        print_matches
    else
        pass "$label"
    fi
}

scan_warning() {
    label="$1"
    pattern="$2"
    shift 2
    : > "$TEMP_FILE"
    rg -n --no-heading --color never "$pattern" "$@" > "$TEMP_FILE" 2>/dev/null || true
    if [[ -s "$TEMP_FILE" ]]; then
        warn "$label"
        print_matches
    else
        pass "$label"
    fi
}

scan_large_files() {
    source_root="$1"
    limit="$2"
    kind="$3"
    shift 3
    : > "$TEMP_FILE"
    if [[ -d "$source_root" ]]; then
        find "$source_root" \
            -path '*/build/*' -prune -o \
            -path '*/.gradle/*' -prune -o \
            -type f "$@" -print | sort > "$TEMP_FILES_FILE"
        while IFS= read -r source_file; do
            [[ -z "$source_file" ]] && continue
            line_count="$(wc -l < "$source_file" | tr -d ' ')"
            if [[ "$line_count" -gt "$limit" ]]; then
                printf '%s:%s lines\n' "$source_file" "$line_count" >> "$TEMP_FILE"
            fi
        done < "$TEMP_FILES_FILE"
        rm -f "$TEMP_FILES_FILE"
    fi
    if [[ -s "$TEMP_FILE" ]]; then
        warn "$kind files exceed $limit lines"
        print_matches
    else
        pass "$kind files stay within $limit lines"
    fi
}

scan_manifest_implicit_exported() {
    manifest_file="$1"
    : > "$TEMP_FILE"
    if [[ ! -f "$manifest_file" ]]; then
        pass "Android manifest unavailable; exported-state review skipped"
        return
    fi

    awk '
        function is_component_start(line) {
            return line ~ /<(activity|activity-alias|service|receiver|provider)([[:space:]>])/
        }

        function is_component_end(line) {
            return line ~ /<\/(activity|activity-alias|service|receiver|provider)[[:space:]]*>/
        }

        function report_if_implicit() {
            if (component ~ /<intent-filter([[:space:]>])/ &&
                component !~ /android:exported[[:space:]]*=/) {
                printf "%s:%d\n", FILENAME, component_start
            }
        }

        {
            if (!inside && is_component_start($0)) {
                inside = 1
                component_start = NR
                component = $0 "\n"
                if ($0 ~ /\/>/) {
                    report_if_implicit()
                    inside = 0
                }
                next
            }

            if (inside) {
                component = component $0 "\n"
                if (is_component_end($0)) {
                    report_if_implicit()
                    inside = 0
                }
            }
        }
    ' "$manifest_file" > "$TEMP_FILE"

    if [[ -s "$TEMP_FILE" ]]; then
        warn "Manifest component exported state requires review"
        print_matches
    else
        pass "Manifest components declare exported state when required"
    fi
}

if [[ "$#" -gt 1 || ( "$MODE" != "quick" && "$MODE" != "full" ) ]]; then
    usage
    exit 2
fi

cd "$ROOT" || exit 1

printf '%sBL-Launcher code audit (%s)%s\n' "$BOLD" "$MODE" "$RESET"

heading "Environment"
require_command bash
require_command git
require_command rg
require_command find
require_command wc
validate_positive_integer "$CODE_LINE_LIMIT" AUDIT_CODE_LINE_LIMIT || CODE_LINE_LIMIT=500
validate_positive_integer "$XML_LINE_LIMIT" AUDIT_XML_LINE_LIMIT || XML_LINE_LIMIT=800

heading "Deterministic checks"
run_required_check "Git whitespace validation" git diff --check

if [[ "$can_scan" -eq 1 ]]; then
    scan_failure \
        "No unresolved merge conflict markers" \
        '^(<<<<<<< .+|=======|>>>>>>> .+)$' \
        app/src --glob '*.kt' --glob '*.java' --glob '*.xml' --glob '*.gradle' --glob '*.kts' "${SOURCE_SCAN_ARGS[@]}"
else
    fail "Conflict-marker scan skipped because rg is unavailable"
fi

if [[ -f scripts/check-concurrency-patterns.sh ]]; then
    run_required_check \
        "Atomic StateFlow mutation guard" \
        bash scripts/check-concurrency-patterns.sh
else
    fail "Missing scripts/check-concurrency-patterns.sh"
fi

heading "Advisory Android/Kotlin checks"
if [[ "$can_scan" -eq 1 ]]; then
    scan_warning \
        "Blocking or unstructured coroutine APIs require review" \
        'GlobalScope|runBlocking[[:space:]]*\(|Thread\.sleep[[:space:]]*\(|System\.gc[[:space:]]*\(' \
        app/src/main/java --glob '*.kt' "${SOURCE_SCAN_ARGS[@]}"
    scan_warning \
        "Handler delayed callbacks require lifecycle review" \
        '\.(postDelayed|postAtTime)[[:space:]]*\(' \
        app/src/main/java --glob '*.kt' --glob '*.java' "${SOURCE_SCAN_ARGS[@]}"
    scan_warning \
        "Deprecated Android APIs require migration review" \
        '(@Suppress[[:space:]]*\([[:space:]]*"DEPRECATION"|@Deprecated)' \
        app/src/main/java --glob '*.kt' --glob '*.java' "${SOURCE_SCAN_ARGS[@]}"
    scan_warning \
        "BroadcastReceiver async work requires completion review" \
        'goAsync[[:space:]]*\(' \
        app/src/main/java --glob '*.kt' --glob '*.java' "${SOURCE_SCAN_ARGS[@]}"
    scan_warning \
        "Kotlin force unwraps require review" \
        '^[[:space:]]*[^[:space:]*/].*!!' \
        app/src/main/java --glob '*.kt' "${SOURCE_SCAN_ARGS[@]}"
    scan_warning \
        "Debug stack traces remain in production source" \
        'printStackTrace[[:space:]]*\(' \
        app/src/main/java --glob '*.kt' --glob '*.java' "${SOURCE_SCAN_ARGS[@]}"
    scan_warning \
        "Static Android framework references may retain UI objects" \
        '(@JvmStatic|static[[:space:]]+).*(Activity|Context|View|Bitmap|Drawable|Dialog)' \
        app/src/main/java --glob '*.kt' --glob '*.java' "${SOURCE_SCAN_ARGS[@]}"
    scan_warning \
        "Bitmap or Drawable map caches require an eviction policy" \
        '(mutableMapOf|HashMap|ConcurrentHashMap).*<(Bitmap|Drawable)|(Bitmap|Drawable).*(mutableMapOf|HashMap|ConcurrentHashMap)' \
        app/src/main/java --glob '*.kt' --glob '*.java' "${SOURCE_SCAN_ARGS[@]}"
else
    fail "Advisory scans skipped because rg is unavailable"
fi

scan_manifest_implicit_exported app/src/main/AndroidManifest.xml

scan_large_files \
    app/src/main/java "$CODE_LINE_LIMIT" "Kotlin/Java source" \
    \( -name '*.kt' -o -name '*.java' \)
scan_large_files \
    app/src/main/res "$XML_LINE_LIMIT" "Android XML source" \
    -name '*.xml'

if [[ "$MODE" == "full" ]]; then
    heading "Full Android verification"
    if [[ ! -x ./gradlew ]]; then
        fail "Executable Gradle wrapper is unavailable: ./gradlew"
    else
        run_required_check \
            "Unit tests" \
            ./gradlew testDebugUnitTest --console=plain
        run_required_check \
            "Android Lint" \
            ./gradlew lintDebug --console=plain
        if run_required_check \
            "Debug APK assembly" \
            ./gradlew assembleDebug --console=plain; then
            if [[ -s app/build/outputs/apk/debug/app-debug.apk ]]; then
                pass "Debug APK exists and is non-empty"
            else
                fail "Debug APK is missing or empty after assembly"
            fi
        else
            fail "Debug APK validation skipped because assembly failed"
        fi
    fi
fi

heading "Summary"
printf 'PASS: %d  WARN: %d  FAIL: %d\n' "$passes" "$warnings" "$failures"

if [[ "$failures" -gt 0 ]]; then
    exit 1
fi
exit 0
