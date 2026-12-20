#!/usr/bin/env bash
# Run the console's interfaces headlessly. Nothing but Docker need be installed.
#
#   tools/ui-test.sh            everything
#   tools/ui-test.sh ui         the interface suite only (path, map, console, light)
#   tools/ui-test.sh engine     the Chromium 51 checks only
#   tools/ui-test.sh es         the language-ceiling audit only
#   tools/ui-test.sh zones      the heart-rate arithmetic only
#   tools/ui-test.sh laps       the oval's lap counter against the banner only
#   tools/ui-test.sh names      no third-party names (tools/name-check.sh), host-side
#
# What each one is for is written at the top of the file it runs. The short
# version: `es` stops a `?.` reaching a machine that cannot run it, `engine`
# covers the two ways this console's seven-year-old WebView differs from the one
# you are developing on, `ui` drives hud.html through the frames Kotlin
# would push and asserts on what comes out, and `zones` holds the page's copy of
# the heart-rate formulas to the same numbers HrZonesTest.kt holds Kotlin's.
#
# None of it touches the treadmill. It is the pass to run before
# tools/docker-deploy.sh, not instead of walking on the thing afterwards.
#
# Node and the two packages live in a container and a gitignored
# node_modules; the first run needs the network for `npm install`.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/.." && pwd)"
IMAGE="${STRIDE_NODE_IMAGE:-node:20-alpine}"

WHICH="${1:-all}"

# As you, not as root. npm installing as root leaves a node_modules the owner
# of the repo cannot delete or update without sudo — the same reasoning as the
# uid mapping in docker-build.sh, minus the passwd dance: nothing here reads a
# home directory out of /etc/passwd, it just needs one it can write.
run() {
  docker run --rm \
    -u "$(id -u):$(id -g)" \
    -e HOME=/tmp \
    -e npm_config_cache=/tmp/.npm \
    -v "$REPO:/repo" -w /repo/tools/uitest "$IMAGE" "$@"
}

if [ ! -d "$HERE/uitest/node_modules" ]; then
  echo ">>> installing jsdom and acorn into tools/uitest/node_modules (one time)"
  # `ci`, not `install`: the lock file is committed, so the versions are
  # already decided and this is the command that honours that rather than
  # rewriting it. It also means the run needs no write access to anything but
  # node_modules.
  run npm ci --silent --no-audit --no-fund
fi

fail=0
one() {
  echo
  echo "=== $1 ${2:-} ==========================================="
  run node "$1.js" ${2:-} || fail=1
}

case "$WHICH" in
  ui)     for m in path map console light; do one ui "$m"; done ;;
  engine) one engine ;;
  laps)   one laps ;;
  es)     one es ;;
  zones)  one zones ;;
  names)  "$HERE/name-check.sh" || fail=1 ;;
  all)
    echo "=== names ==========================================="
    "$HERE/name-check.sh" || fail=1
    one es
    one zones
    one engine
    one laps
    for m in path map console light; do one ui "$m"; done
    ;;
  *) echo "usage: $0 [all|ui|engine|es|zones|laps|names]" >&2; exit 2 ;;
esac

echo
if [ "$fail" -eq 0 ]; then
  echo ">>> all checks passed"
else
  echo ">>> FAILURES above" >&2
fi
exit "$fail"
