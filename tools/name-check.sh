#!/usr/bin/env bash
# Refuse third-party author or brand names anywhere in the project: tracked
# file contents, file paths, and the commit messages on this branch.
#
#   tools/name-check.sh            check against main
#   tools/name-check.sh <base>     check commit messages since <base>
#
# The names to look for are, by definition, the ones that must not be in the
# repo, so the pattern is never committed. It comes from the NAME_CHECK_PATTERN
# environment variable (a secret in CI) or from `.namecheck` at the repo root,
# which is gitignored: one extended regex, matched case-insensitively. With
# neither, the check says so and passes, so a fresh clone still builds; it is
# a guard for the people who hold the list, not a gate on everyone else.
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO"
BASE="${1:-main}"

PATTERN="${NAME_CHECK_PATTERN:-}"
if [ -z "$PATTERN" ] && [ -f .namecheck ]; then
  PATTERN="$(grep -v '^\s*#' .namecheck | grep -v '^\s*$' | paste -sd'|' -)"
fi
if [ -z "$PATTERN" ]; then
  echo ">>> name check skipped: no NAME_CHECK_PATTERN and no .namecheck"
  exit 0
fi

bad=0
# Contents. -I skips binaries; the screenshots cannot carry a name in text.
HITS="$(mktemp)"
if git grep -nIiE -- "$PATTERN" >"$HITS" 2>/dev/null; then
  echo "FAILED: a listed name appears in tracked files:" >&2
  cut -d: -f1,2 "$HITS" >&2   # where, not what: the log must not repeat it
  bad=1
fi
rm -f "$HITS"
if git ls-files | grep -iE -- "$PATTERN" >/dev/null; then
  echo "FAILED: a listed name appears in a file path" >&2
  bad=1
fi
# Messages on this branch only. Older history is already published; a rewrite
# is a separate decision and not this script's to make.
if git rev-parse -q --verify "$BASE" >/dev/null &&
   git log --format=%B "$BASE..HEAD" | grep -iE -- "$PATTERN" >/dev/null; then
  echo "FAILED: a listed name appears in a commit message since $BASE" >&2
  bad=1
fi
[ "$bad" = 0 ] && echo ">>> name check passed"
exit "$bad"
