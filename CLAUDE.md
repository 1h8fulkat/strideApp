# STRIDE — notes for Claude

## Active work

**Phase 6 of `heart-rate-zones`, re-scoped by the owner (11 Dec 2026):** the
four other interfaces (and every reference to them) are gone. `original.html`
is now **`assets/ui/hud.html`**, offered as two themes, **Dark** (the old
Original, pixel-identical) and **Light** (same document, `html.light`). The
history below and the design documents still say `original.html` — that is
this file. See "Phase 6" in `claudeDesign/HEART_RATE_ZONES.md`. Built and
tested headlessly; **deployed 11 Dec 2026 21:20 (`001fff9`)**, owner's look at
Light on every screen pending.

**Branch `hiit`** (off `hr-predictive-zones` at `b47ea5b`, 6 Dec 2026,
worktree since removed) — HIIT workouts, a fourth pick
beside Casual / My routes / Guided in `original.html` only. A workout is
timed phases (m:ss, speed, incline, optional name), and phases can be grouped
with a **Rounds** count (default 1, total plays) and an optional group name.
Built entirely on the treadmill: its own keyboard, steppers, drag the ⠿ grip
or ↑/↓ to reorder, and SELECT → GROUP. **Console-wide, not per walker**, in
`filesDir/hiit.json` (`Hiit.Store`). Three presets (Beginner, Intermediate,
Advanced, each with warm-up and cool-down phases), which can be edited and
restored but not deleted. Owner decisions (6 Dec 2026):
**no console warm-up or cool-down** (the run is exactly the phases, and END
finishes); speed in the console's unit, no toggle; **HIIT runs do not teach
the HR model** (`feedHrModel` not moving, no merge); **zone targeting is off
and refused** for the run. Speed is written once per phase, and a hand on the
belt keeps it until the next phase. The deck moves at least at the "quick"
rate. RESUME goes back to the phase's speed. The HUD hero shows the phase
countdown, the total left, the group's round count and NEXT. Pure logic in
`Hiit.kt` (`HiitTest`); the runtime is `hiitTick` beside `planTick`, reusing
`planSteps` for the counter, the coach and `driveIncline`. Deployed 6 Dec
2026 15:3x as `ecffe0e`; **confirmed working by the owner** ("everything
seems to work well"; test runs 15:40 and 15:46: phase edges, rounds, the
end straight to the summary, END by hand, "HIIT — not merged" in the log)
and **merged into `hr-predictive-zones`**, so every later deploy from that
branch carries it.

**Branch `run-targets`** (off `hr-predictive-zones` at `26d286b`, 4 Dec 2026,
worktree since removed) — a Target step after Casual
in `original.html`: Standard (default, unchanged), Timed (h:mm moving time),
Distance (mi/km, tap to flip), Clock (12-hour end, tap AM/PM). Reaching it
calls the existing `beginCooldown`. **Time and distance count only from the
end of the warm-up** (owner, explicitly); the clock can end a warm-up. Pure
logic in `RunTarget.kt`; no zone or model code touched. The other four UIs
still start Casual straight away. Deployed 4 Dec 2026 20:37; **confirmed
working by the owner** ("everything worked great") and **merged into
`hr-predictive-zones`**, so every later deploy from that branch carries it.

**Branch `run-extras`** (off `hr-predictive-zones` at `4ea160d`, 4 Dec 2026) —
four owner-requested extras built beside the phased work, touching no zone
or model code: the cool-down overlay shows the current pulse; the summary and
History report the run **without the cool-down** (`RunTotals`, frozen in
`beginCooldown`, dropped by RESUME); the summary adds Avg HR and Climb in feet;
Home Assistant gets entities for pace, avg/max speed and incline, climb, zone,
predicted pulse, and a retained per-run record at `stride/person/<id>/last_run`
("Last Run" timestamp sensor whose attributes are the whole run). Live
`distance`/`calories` stay cumulative on purpose — they are `total_increasing`.
Deployed 4 Dec 2026 19:51 and confirmed working by the owner (test walk
19:59: run-only split and `last_run` both seen in the log); **merged into
`hr-predictive-zones`**, so every later deploy from that branch carries it.

**Branch `hr-predictive-zones`** (off `heart-rate-zones` at `df20a1a`) —
replaces the reactive zone-targeting decision with a predictive one driven by
a per-walker heart-rate model learned on the console from every run. Started
24 November 2026 because the phase 3 loop stacks speed steps faster than the
heart answers them: it ramps to near-sprint before the zone, then overshoots
the zone maximum. **Read
[claudeDesign/HR_PREDICTIVE_CONTROL.md](claudeDesign/HR_PREDICTIVE_CONTROL.md)
first** — it holds the phases, the owner's decisions (aim at the zone middle,
per-walker max auto speed, no Home Assistant/CSV pipeline), and the walk gates.
Phase 4 of `heart-rate-zones` (zone presets) is paused until this lands.
Everything below still applies. **State (28 Nov 2026):** phase 1 deployed
(shadow model); phase 2 — the level-off controller — deployed 25 Nov and
first walked 28 Nov (core gate items pass; override, RESUME, strap, safety key,
max auto speed still to walk). **Phase 3's first retune (b785b23) is
deployed and gate-walked (28 Nov 2026); the walk found the treadmill's own
speed keys did not take the belt back from the loop, fixed in 6599707
(deployed 17:10, override and RESUME confirmed on a short walk the same day)** — see "The 28 November gate walk" in the
plan. **The rest of phase 3** — walking and running K kept apart at 7.0 km/h,
and routes walked at one pace teaching Kg with K held — is built and
deployed (`f1fae7a`, 28 Nov 17:36); see "Rest of phase 3 — as built". **Run
three times at zone 4 (30 Nov, 3 Dec, 4 Dec 2026): every gate item passes, no
retune; phase 3 proposed closed** (route-taught Kg carried into phase 4's gate,
since no route has been walked with a pulse). See "The December zone 4 runs".
Phase 4 of `heart-rate-zones` is re-scoped by the owner (4 Dec 2026): **no
presets**; zone targeting on custom runs, and on routes with the belt steady on
hills while the loop predicts them from the learned Kg, plus a climb guard that
slows the belt early when the predicted peak passes max HR − 6. Simulated in
`ZoneRouteSimTest`. **Superseded: the owner chose pace with the grade** (belt
changes pace with the deck, sized by a learned speed-scaled hill cost, never
under 7.0 km/h while running). **Built 4 Dec 2026 (`HillPace.kt`, HrModel
running hill cost, `driveZone`), 156 unit tests and ui-test.sh pass; **deployed
4 Dec 2026 19:30 as `de2bdbb`** (with the end-of-walk model now saved
synchronously — Friday's merge had been lost to the power switch). **Run at
zone 4 on Adams 5k (5 Dec), Montour (7 Dec) and Adams 5k (11 Dec, the first
paced by the learned hill cost): every gate item passes; phase 4c proposed
closed** (analysis 11 Dec 2026: `OwnerHeart.routes` refit, hill cost 0.40
against the stored 0.52, which paces as well or better; `ZoneRouteReplayTest`).
**Approved, built and deployed 11 Dec 14:20 (`18fd9a6`):** merge a paced walk's hill
cost on the hill fit's own gate, because a bank fit out of bounds discards the whole walk (5–6 of 16
simulated Montour runs). 4b (target zone in the custom-run setup) and a HUD
sign while pacing were **dropped by the owner on 11 Dec 2026**; phase 5 is next. Capture stopped 11 Dec. **Deployed 11 Dec
15:52 (`031bd16`)**: the HUD's state pill is centred on the screen, and the zone
badge under the speed gauge is 170 px wide (owner's request); backup
`stride-data-20261211-155156.tar`. See "The route
runs on pace with the grade" in `HEART_RATE_ZONES.md`.

**Branch `heart-rate-zones`** — dynamic heart-rate zone tracking, 6 phases.
Phases 1, 2 and 3 are complete, deployed and owner-walked. Phase 4 is done
(presets dropped 4 Dec 2026; routes pace with the grade; 4b and a HUD pacing
sign dropped 11 Dec 2026). **Phase 5 — post-workout analytics on the
summary screen — is deployed (11 Dec 2026 ~21:00), gate run pending:** a 10 s carousel of the
figures and a Heart view, a per-run VO2 max (`Vo2Estimate.kt`), the cool-down
left out. See "Phase 5" in the plan. **Read
[claudeDesign/HEART_RATE_ZONES.md](claudeDesign/HEART_RATE_ZONES.md) before
touching anything on this branch.** It holds the full plan, the decisions the
owner has already made, the deployment state, and the faults found so far.

**The branch now commands belt speed** — `ZoneControl.kt`, driven from
`driveZone()` in the poll loop. It is off unless switched on: no target zone
is set on any walk and none is ever persisted, so a walk where nobody touches
the ZONE control behaves exactly as it does on `main`.

The short version of the one thing that matters: this feature **deliberately
removes** the project's "incline is driven, speed is suggested" safety
invariant. The owner was asked directly and chose auto speed control,
unconditional. That decision is made — don't re-litigate it or quietly build a
weaker version.

**The safety documents have already been rewritten to drop it** — `SAFETY.md`,
`README.md`, `CONTRIBUTING.md`, `Plan.kt`'s header and the interface comments
that asserted it. Done ahead of the code on purpose, because a safety document
granting a guarantee it is about to withdraw is worse than one that never gave
it. If you find a comment still claiming speed is only suggested, it is a
leftover: fix it, don't code to it.

## This machine

The repo's `tools/docker-build.sh` and `console/stride/run.sh` assume macOS.
On this Debian box use the wrappers one directory up:

```sh
cd /data/docker/testing
./stride-build.sh debug     # build the APK
./stride-deploy.sh          # install + launch, then tails logcat forever
```

`stride-deploy.sh` never returns — run it under `timeout`, or do the adb steps
by hand. Console is at `192.168.10.10:5555`. Unit tests need Gradle in the
build container; there is no `test` variant in the wrapper. Both commands are
written out in the plan document.

## Before you deploy anything

```sh
tools/ui-test.sh all
```

`es` (language + CSS ceiling), `zones` (Kotlin/JS formula parity), `engine`
(Chromium 51 quirks), `ui` (hud.html driven headlessly, Dark and Light). It is the pass to
run before deploying, not instead of walking on the thing afterwards.

## The console is older than you think

Android 7.0, **Chromium 51** WebView, no Play Store to update it.

- **ES2015 ceiling.** No `?.`, `??`, object spread, `async`/`await`,
  `padStart`, `Object.entries`, `**`, `Array.flat`, `.at()`.
- **CSS ceiling, and this is the one that bites.** Unsupported CSS is silently
  ignored rather than failing, so a layout built on it looks right on your
  desktop and almost right on the treadmill. No flexbox `gap`,
  `position:sticky`, `:is()`, `aspect-ratio`, `clamp()`, `inset`,
  `backdrop-filter`.
- **`button{}` in `hud.html` sets `height:76px` on every button.**
  Anything taller must state its own height or its content renders outside its
  own border.

Both ceilings are enforced by `tools/ui-test.sh es`. Add to it rather than
working around it.

## Anything that moves the belt

Read [SAFETY.md](SAFETY.md) first. All the judgement about *when* the belt
moves on its own lives in `ZoneControl.kt`, which is pure — put changes there
rather than in the poll loop. `ZoneControlTest` pins its rules with scripted
pulses; `ZoneControlPlantTest` closes it around simulated hearts (`HrPlant`
presets and `OwnerHeart`, fitted to the owner's 25 Nov run) and prints it
against the old phase 3 loop (`ZoneControlPhase3`, test sources). Add to
both. The physical safety key is the stop of
record and nothing in software gets to be the last line. Every commanded speed
is clamped to the board's own reported range in Kotlin — that rule is about
machine limits and is not the invariant the zone feature removes.

## Style

Commit messages carry the reasoning, in prose, including what was tried and
rejected — look at the log for the shape. **Say what you tested on, every
time.** Comments explain why, not what: the valuable facts here are all of the
form "the board reports 0.00 at every speed" and are invisible from the code.
