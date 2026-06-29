#!/usr/bin/env bash
#
# check-concurrency-patterns.sh
#
# Guards against the Class-1 concurrency bug that has recurred in this codebase:
# a non-atomic read-modify-write on a MutableStateFlow, e.g.
#
#     _state.value = _state.value.copy(connected = true)
#
# On the AC8257 the Jancar SDK delivers callbacks from multiple binder threads
# concurrently. `x.value = transform(x.value)` is a read-modify-write that can
# lose updates when two threads interleave. The correct, atomic form is:
#
#     _state.update { it.copy(connected = true) }
#
# This script fails (exit 1) if any source file reintroduces the racy pattern.
# It is run in CI (.github/workflows/concurrency-guard.yml) and can be run
# locally:  ./scripts/check-concurrency-patterns.sh
#
# Note: the *full-replace* form `_state.value = next` (no `.value` on the RHS)
# is NOT flagged — that is a legitimate atomic single assignment.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/app/src/main/java"

# Matches:  _<flow>.value = <anything>.value   (read-modify-write on a StateFlow)
# Excludes: comparisons like `_state.value != next` (no `=` immediately after .value)
PATTERN='_[A-Za-z0-9]+\.value[[:space:]]*=[[:space:]]*.*\.value'

echo "▶ Scanning for non-atomic StateFlow read-modify-write (.value = ….value)…"

matches="$(grep -rnE "$PATTERN" --include='*.kt' "$SRC" 2>/dev/null \
  | grep -v '/test/' || true)"

if [[ -n "$matches" ]]; then
  echo ""
  echo "✖ Non-atomic StateFlow read-modify-write detected:"
  echo "$matches" | sed 's/^/    /'
  echo ""
  echo "  Replace 'x.value = x.value.copy(...)' with the atomic 'x.update { it.copy(...) }'."
  echo "  Rationale: concurrent Jancar binder callbacks can lose updates otherwise."
  exit 1
fi

echo "✓ No racy StateFlow mutations found."
