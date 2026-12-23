#!/usr/bin/env bash
# Re-render the screenshots in docs/screenshots/ from the console's own HUD.
#
#   tools/screenshots.sh
#
# hud.html is loaded in headless Chromium at the console's 1280x800, with a
# stub in place of the Kotlin bridge that answers with invented people, routes
# and a synthetic heart trace (tools/screenshots/render.js), plus one real trail
# track renamed (tools/screenshots/rail-trail.json). Nothing is read off
# a treadmill and nothing personal can end up in a picture, which is the point:
# a screenshot taken on a real console shows whoever walks on it.
#
# Shadow DOM is removed before the page loads, because Chromium 51 on the
# console has none and the settings screen lays out differently without it.
# Fonts are Roboto, the console's own.
#
# Every screen is rendered in both themes into a scratch folder; the ones
# docs/GALLERY.md uses are copied over and losslessly shrunk with optipng.
# The install-*.png pictures are photographs of the stock Android settings and
# are left alone.
#
# Needs Docker and the network on first run (image, Roboto, Playwright).
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/.." && pwd)"
IMAGE="${STRIDE_PLAYWRIGHT_IMAGE:-mcr.microsoft.com/playwright:v1.49.0-noble}"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

DARK="welcome welcome-1920 choose history history-run history-run-heart routes-pick routes-grid oval-zone zone-menu guided-path route-path route-map hiit hiit-editor hiit-ramp
      summary summary-heart summary-splits summary-recovery summary-compare
      plan-pick plan-home plan-day plan-progress plan-upnext plan-choose plan-move alarm-runaway alarm-key settings-people settings-hr
      settings-ha settings-deck settings-routes settings-coach settings-ui
      settings-screen settings-about"
LIGHT="welcome choose history history-run oval-zone route-path route-map summary summary-heart summary-splits summary-recovery settings-people
       plan-home plan-progress plan-upnext plan-day plan-choose summary-compare routes-grid hiit zone-menu
       guided-path history-run-heart settings-hr"
DARK="$(echo $DARK)"   # one line: it is spliced into the sh -c below
LIGHT="$(echo $LIGHT)"

docker run --rm -e HOME=/tmp -e npm_config_cache=/tmp/.npm \
  -v "$REPO":/repo:ro -v "$OUT":/out -w /tmp "$IMAGE" sh -c "
    (apt-get update -qq && apt-get install -y -qq fonts-roboto optipng) >/dev/null 2>&1
    npm i -s playwright@1.49.0 >/dev/null 2>&1
    cp /repo/tools/screenshots/render.js . && node render.js
    mkdir /out/pick
    for n in $DARK;  do cp /out/dark-\$n.png  /out/pick/; done
    for n in $LIGHT; do cp /out/light-\$n.png /out/pick/; done
    optipng -quiet -o2 /out/pick/*.png
    chown -R $(id -u):$(id -g) /out"

cp "$OUT"/pick/*.png "$REPO/docs/screenshots/"
echo "Updated $(ls "$OUT"/pick | wc -l) screenshots in docs/screenshots/"
