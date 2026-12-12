# Dynamic heart-rate zone tracking — implementation state and plan

**Branch:** `heart-rate-zones` (off `main` at `38ae7f9`)
**Started:** 21 September 2026
**Phases 1, 2 and 3 of 6 complete, deployed, and tested on the treadmill.**
Phase 3 was walked, retuned on what the walk said, and walked again. **Its
decision has since been replaced** by the level-off controller on
`hr-predictive-zones`, which is what the console runs (28 November 2026,
commit `6599707`). Phase 4 resumes on top of that controller.

This file is the handoff. It exists because the work spans more sessions than
one context window holds, and because the decisions behind it are worth more
than the diff. Read it before touching anything.

---

## Where this stands

| | |
|---|---|
| Done | **Phase 1** — the model, birthdays, resting rates, the settings UI, the guest age prompt. Owner-walked. |
| Done | **Phase 2** — live zone state on the frame, the in-memory HR trace, the shared zone-coloured graph, the zone-coloured BPM box, the grey zone 0, the max-HR override. Owner-walked 21 September 2026 and reported good. |
| Done | **Phase 3** — the zone-targeting control loop. `ZoneControl.kt` + 25 unit tests, wired into the poll loop, the ZONE ribbon and the state badge in `original.html`, the coach silenced on pace nudges, `SAFETY.md` brought up to date. **Owner-walked 23 September 2026: all eleven gate items passed.** The ramp felt slow both ways, so the step was made proportional to zone distance, and the retune was **re-walked the same day and reported good**. |
| Done | **Predictive control** (branch `hr-predictive-zones`) — the phase 3 decision replaced by a learned per-walker model and a level-off controller. Deployed 25 Nov 2026, retuned and gate-walked 28 Nov 2026, walking/running K deployed 28 Nov and run three times at zone 4 (30 Nov – 4 Dec 2026). Its phase 3 is proposed closed. See below. |
| Done | **Phase 4** — presets dropped (4 Dec 2026); routes pace with the grade (4c, deployed `de2bdbb`, run 5, 7 and 11 Dec, proposed closed); 4b and a HUD pacing sign dropped by the owner (11 Dec 2026). |
| **Next** | **Phase 5** — post-workout analytics on the summary screen. Owner's design taken 11 Dec 2026; deployed 11 Dec ~21:00, gate run pending. See "Phase 5". |
| Then | **Phase 6** — re-scoped 11 Dec 2026: the other four interfaces removed; `original.html` is now `hud.html` in a Dark and a Light theme. Deployed 11 Dec 2026 21:20 (`001fff9`), gate look pending. See "Phase 6". |

### Predictive control (branch `hr-predictive-zones`)

On 24 November 2026 the owner reported the phase 3 loop ramping to
near-sprint before the zone and then overshooting the zone's ceiling. The
cause is structural: it decides on the pulse as it is, every 20 s, while a
heart takes a minute or more to answer, so it stacks steps the heart has not
yet answered. The fix is a per-walker heart model learned on the console,
and a decision taken on where the pulse is *going*. That work is on its own
branch, off this one at `df20a1a`, and has its own plan:
**[HR_PREDICTIVE_CONTROL.md](HR_PREDICTIVE_CONTROL.md)**. Read it first.

Decisions there that change this document's: the loop will **aim at the
middle of the zone** (reversing "stop at the boundary" below, on purpose),
and each walker gets a **max auto speed** ceiling. The worst-case figure
quoted below and in `SAFETY.md` changes in its phase 2.

**Phase 2 there has replaced this branch's decision, and is what the console
runs.** One move sized from the walker's learned K (capped at 1.0 km/h, or
0.5 on the textbook prior), then a wait of at least 100 s for the pulse to
level off (180 s at most). Both directions follow the same rule, and a
no-answer guard stops the climb. Deployed 25 November 2026 and first walked 28
November. Its phase 3 retune (`b785b23`, deployed 28 Nov 16:22) made the first
move wait out a change by hand, stopped the model learning in the cool-down,
and merged a time-averaged K. The gate walk that afternoon found that the
treadmill's own speed keys never took the belt back from the loop. That fault
dates from this branch's phase 3. It was fixed in `6599707` (deployed 17:10,
override and RESUME confirmed on the console the same day). **The phase 3
description, numbers and worst case below are history.** `SAFETY.md` and
"Worst case, as deployed" below state the current ones.

**Walking and running K kept apart** (`f1fae7a`, deployed 28 Nov 17:36) was
run three times at zone 4 on the flat: 30 Nov, 3 Dec and 4 Dec 2026.

- Zone 4 was reached 5½–7½ min after switch-on, at the 12.1 km/h max auto
  speed.
- It was held 18–22 min with 4–5 downward trims, highest 30 s level 166.8 /
  168.2 / 167.3 against a ceiling of 167.
- No false override from the loop's own moves, and no NO RESPONSE.
- The walking K stayed 9.6. The running K learned 5.9 → 7.2 → 7.6, and a joint
  refit of the owner's heart puts it at about 8.
- Nothing needs retuning, and that branch's phase 3 is proposed closed. See "The
  December zone 4 runs" in the plan.

One finding from its phase 1 is worth knowing here. In simulation, the
phase 3 loop behaves on a textbook heart (τ 45 s, θ 10 s). That matches the
23 September walk, which reported no overshoot. The complaint only
reproduces on a slower heart, τ ≈ 90 s or more with θ ≈ 20 s or more. So
the owner's heart, as their watch reports it, is likely slower than the
textbook's, and the 23 September retune made the stacking worse on it.

**The branch now commands belt speed.** Everything through phase 2 was
read-only with respect to the motor. Phase 3 is not: with a target zone chosen,
the console raises and lowers the belt on its own. It is **off unless switched
on** — `zoneTarget` starts at 0 on every walk, is never persisted, and is
cleared by `resetSession()` — so a walk on which nobody touches the ZONE
control behaves exactly as it does on `main`.

### Next steps, in order

**Phase 5** (11 Dec 2026). Phase 4 is done: 4c is proposed closed, and the
owner dropped 4b and the HUD pacing sign. What follows in this section is
phase 4's original shape, kept as history.

**Phase 4.** It is planned, and the route case is simulated, in "Phase 4 — plan"
below (4 Dec 2026). **It waits on five owner decisions listed at the end of that
section**, chiefly whether the belt should follow a route's hills. The shape of
the work, as first written:

1. **`Plan.kt`** — templates that target a zone rather than a grade. A
   `Segment` carries `incline` and a `paceDelta` today, so a zone-targeted
   segment needs either a nullable `targetZone` on `Segment` or a parallel
   shape. Decide that first, because everything else follows it.
2. **The guided picker** — `SHAPES` in `stride-core.js` mirrors
   `Plan.TEMPLATES` for the sparklines, and a zone preset has no grade profile
   to draw, so it needs a different card treatment.
3. **A zone-targeting toggle on Custom and My Route runs.** Same
   `ZoneControl`, same override and resume — the loop is built and walked, so
   this phase wires it up rather than writing it.
4. **Walk it:** at least one preset and one zone-targeted route. The phase 3
   gate list is kept below and still applies to the loop's behaviour.

**The max-HR question is closed.** Jeff set their own maximum to **183** on
the console on 23 September 2026, which put the ladder at
**122 / 134 / 146 / 158 / 171**. **It is now 180** (ladder **120 / 132 / 144 /
156 / 168**), and on 25 November 2026 the owner said it stays there. On 28
November they called it "artificially lowered". Revisiting it is their call:
don't change it unasked. Nothing wrote that automatically —
`Bridge.setPersonMaxHr` is the only path that touches the field and it refuses
while the belt is moving, precisely because under Karvonen it moves all five
boundaries at once and would move the belt with them. The loop follows
whatever is stored; the walker owns the number.

---
## The one thing to read first

This feature **removes a documented safety invariant**, deliberately and on the
owner's explicit instruction.

`Plan.kt`, `README.md`, `SAFETY.md` and `CONTRIBUTING.md` all used to state
some form of:

> **Incline is driven, speed is suggested.** The deck has no interlock and
> cannot run away underneath anyone, so the plan moves it. The belt can, so the
> plan only ever proposes a pace and the person on the treadmill decides.

Zone targeting requires the console to command belt speed to hold a heart-rate
zone. That is the opposite of the sentence above.

The owner was asked directly, with four options ranging from "hold the zone
with incline only, keep the invariant" to "auto speed, unconditional". **They
chose auto speed, unconditional** — no separate opt-in beyond choosing the
mode, and the invariant goes. That decision is made. Do not re-litigate it,
do not quietly reintroduce a gate they declined, and do not implement a weaker
version than they asked for.

**The documents have been rewritten — done on 21 September 2026, ahead of the
code and on the owner's instruction.** `SAFETY.md` has a section named after
the change that says plainly the guarantee is withdrawn and why; the README
banner, `CONTRIBUTING.md`'s belt section, `Plan.kt`'s header and the five
interface comments that asserted the rule all follow it.

Ahead of the code on purpose. A safety document that grants a guarantee it is
about to take away is worse than one that never gave it, so the withdrawal is
recorded now rather than at the moment the loop lands. `SAFETY.md` says
explicitly where things stand — tracking live, loop not built — and **that
paragraph is the one thing Phase 3 has to update**, because it is the only
sentence in the tree that will become false when the loop goes in.

`CONTRIBUTING.md` also tells contributors that the rule is not one to restore,
and that a comment still claiming it is a leftover to fix rather than something
to code to.

What is **not** negotiable and is not part of that decision:

* **Board clamps stay.** `paceKph()` in `MainActivity.kt` coerces every
  commanded speed into the board's own reported `minKph..maxKph`. That is a
  machine-limits rule, not the suggest-only invariant, and it predates this
  work. On this console the range is **0.8–19.31 km/h**.
* **Gradual ramping stays**, because the owner asked for it: adjust, then wait
  15–30 s for heart rate to actually respond before adjusting again.
* **The 0-bpm hold stays**, because the owner asked for it: a pulse of 0 is a
  monitor disconnect, not a resting heart. Hold the current speed, change
  nothing, until a valid signal returns.
* **The physical safety key is still the stop of record.** Nothing in software
  gets to be the last line. See `SAFETY.md`.

---

## Deployment state

| | |
|---|---|
| Console | NordicTrack C 1750, FitPro board, Android 7.0, **Chromium 51 WebView** |
| Reachable at | `192.168.10.10:5555` over adb-over-TCP |
| Installed | `app-debug.apk` from `hr-predictive-zones` at **`de2bdbb`**: the level-off controller and its phase 3 retune, the treadmill's own keys taking the belt back, walking/running K apart, **phase 4's pace with the grade** (`04a2ebd`) and the end-of-walk model saved synchronously (`de2bdbb`) |
| Installed at | **2026-12-04 19:30** (phase 2 first went on 25 Nov 09:59; the retune 28 Nov 16:22; the keys fix 17:10; walking/running K 28 Nov 17:36) |
| Signer SHA-256 | `f274956772b6606c3fca0264dd84f870df2addecbe4e56d13925b5447997d677` |
| Board limits | speed 0.8–19.31 km/h, incline −3.0 to +15.0 % |
| Units | miles (`units: mi`) — so a 0.2 km/h step reads as about 0.1 mph |
| Monitor | "Galaxy Watch7 (64HA)", `hr_source: auto` |
| Jeff's maximum | **180**, set by hand. Ladder 120/132/144/156/168. The owner's decision to keep it (25 Nov 2026) |
| Jeff's max auto speed | **12.1 km/h (7.5 mph)**. It was 7.2 km/h for the 28 Nov gate walk, then set back by screen taps |
| Jeff's heart model | Walking K **9.6** bpm per km/h, **running K 7.24 from 2 runs** (30 Nov, 3 Dec), τ 118/100 s, θ 15 s, Kg 3.0 (prior), running hill cost not learned (HillPace uses 0.35), 6 walks. **4 Dec's merge (running K → 7.6, 3 runs) was lost**: written with `apply()` 3.5 s before the console was switched off; fixed in `de2bdbb`. Read from the console's prefs, 4 Dec 19:30 |
| Lauren's maximum | none set — Tanaka's 179. Ladder 120/131/143/155/167 |
| Lauren's max auto speed | **7.0 mph (11.3 km/h)**, set 28 Nov 2026 on the owner's instruction |
| Lauren's heart model | **none yet, but she now has a pulse.** No pulse on her seven walks of 29 Nov – 4 Dec 2026. **Since 6 Dec her own Galaxy Watch7 (LK7A) connects on every walk** (Jeff's is 64HA): 110–131 bpm on her HIIT walks of 6–10 Dec. Those teach nothing by design (HIIT is not merged), and her one Casual walk (10 Dec, one pace) had too few changes to merge. Her model is still the textbook prior (K 8.0, τ 45). K needs three changes of speed with a pulse on a Casual or guided walk |
| Errors in log | none |

The signer has not changed since phase 1, so every deploy so far has been a
plain `install -r` rather than `--replace`, and no walker data has been wiped.

**Data backups.** Before the phase 1 migration:
`/data/docker/testing/.stride-build/stride-data-20260921-204913.tar` (1.5 MB) —
`shared_prefs` and `files` as they were under the pre-birthday schema. Before
the first phase 3 deploy, taken because it was the first build that commands
the belt: `stride-data-20260923-201747.tar` (1.5 MB). `stride-data-latest.tar`
is a copy of the most recent. Keep them until the feature is merged.
Phase 4 (pace with the grade): **`stride-data-20261204-192738.tar`**, the most recent. Predictive-control deploys each took one first: `stride-data-20261125-095841.tar`
(phase 2), `-20261128-162217.tar` (retune) and **`-20261128-171036.tar`**
(the keys fix) and **`-20261128-173558.tar`** (walking/running K, the most
recent).

### Build and deploy on this machine

The repo's own `tools/docker-build.sh` and `console/stride/run.sh` assume macOS
paths. On this Debian box use the wrappers one level up instead:

```sh
cd /data/docker/testing
./stride-build.sh debug          # -> strideApp-main/console/.../app-debug.apk
./stride-deploy.sh               # install, launch, then tails logcat forever
./stride-deploy.sh --backup-only # save console app data first
```

`stride-deploy.sh` ends by tailing logcat and never returns, which will hang a
tool call. Either run it under `timeout`, or do the steps by hand:

```sh
ADB=/data/docker/testing/.stride-build/sdk/platform-tools/adb
D=192.168.10.10:5555
$ADB connect $D
$ADB -s $D install -r .../app-debug.apk
$ADB -s $D shell am start -n dev.stride.hud/.MainActivity
$ADB -s $D logcat -d -s Stride:I | tail -40      # -d, not a live tail
$ADB -s $D exec-out screencap -p > /tmp/shot.png
```

The unit tests need the same container the build uses; there is no `test`
variant in `stride-build.sh`, so invoke Gradle directly:

```sh
cd /data/docker/testing
docker run --rm -u "$(id -u):$(id -g)" -e HOME=/cache/home \
  -e ANDROID_USER_HOME=/cache/home/.android -e ANDROID_HOME=/cache/sdk \
  -e GRADLE_USER_HOME=/cache/gradle \
  -v "$PWD/.stride-build:/cache" -v "$PWD/.stride-build/passwd:/etc/passwd:ro" \
  -v "$PWD/strideApp-main:/src" -w /src/console/stride \
  eclipse-temurin:17-jdk ./gradlew --no-daemon --console=plain testDebugUnitTest
```

**Driving the UI by hand is viable and worth doing.** `input tap X Y` plus
`exec-out screencap` on a 1280×800 screen caught two layout faults this phase.
Useful coordinates: SETTINGS `1158 729`, Jeff's card `445 295`, welcome
profile cards at y≈492 (`x` 404 / 640 / 876), BACK `120 730`, settings CLOSE
`118 727`, scroll with `input swipe 780 700 780 300 400`.

---

## Hard constraints

1. **ES2015 ceiling.** Chromium 51. No `?.`, `??`, object spread,
   `async`/`await`, `padStart`, `Object.entries`/`values`, `**`, `Array.flat`,
   `.at()`, optional catch binding, `Promise.finally`. Enforced by
   `tools/ui-test.sh es`.
2. **CSS ceiling, and this is the one that bites.** Unsupported CSS is
   *silently ignored* — it does not throw the way a `?.` does, so a layout
   built on it looks right on the desktop and almost right on the treadmill.
   No flexbox `gap` (Chrome 84), `position:sticky` (56), `:is()`/`:where()`
   (88), `aspect-ratio` (88), `clamp()`/`min()`/`max()` (79), `inset` (87),
   `backdrop-filter` (76). Now enforced by the same `es` pass, which audits
   `<style>` blocks and the stylesheet `stride-settings.js` carries as a string
   array. (`cluster.html` had three grandfathered `gap` uses; it was removed
   in phase 6 and `CSS_KNOWN` is empty.)
3. **`button{}` in `original.html` sets `height:76px` on every button in the
   document.** Anything taller must state its own height, or its content
   renders outside its own border. This caused the one visible bug of phase 1.
4. **Run the suite before deploying:** `tools/ui-test.sh all` — `es`, `zones`,
   `engine`, and `ui` in three modes. All four gates pass at `e1a6f07`.

---

## Decisions already taken

Asked and answered by the owner. Treat as settled.

| Question | Answer |
|---|---|
| How should zone targeting drive the machine? | **Auto speed, unconditional.** See the warning at the top. |
| How wide should the UI work go? | **`original.html` first, treadmill-test it, then port to the other four** as a separate phase. *(Superseded 11 Dec 2026: the four were removed instead; see Phase 6.)* Shared drawing code goes in `stride-core.js` so the ports stay thin. |
| Where does the post-workout HR trace live? | **In memory, summary only.** Kotlin buffers HR+pace for the current walk and hands it to the summary. Lost when the walk ends. Not persisted to `History`. |
| Karvonen/Tanaka vs the existing `220 − age`? | **Replace globally.** One code path. Coach and History use the new numbers. |
| Karvonen or percent-of-max for the boundaries? | **Karvonen.** Asked and answered twice. On 21 September 2026 a request to move zone 1 down to 87 was misread as a request for percent-of-max and implemented; the owner corrected it and it was reverted. **They want Karvonen.** What they had actually asked for was the grey zone 0 below zone 1, plus a max-HR override for tuning the ladder to their own body. Do not re-derive the boundaries from a plain share of maximum. |
| Should the walker be able to override their maximum? | **Yes, per person, with the formula as the default.** Their watch measures 175 from real workout data and Tanaka says 178; a measured ceiling beats a regression. |
| Which maximum does the loop steer against? | **Whatever Settings holds for that walker** — their measured override when they gave one, Tanaka's estimate when they did not. Asked on 23 September 2026 with the 185/178/175 numbers on the table; the owner declined to pick a figure and chose the rule instead. `ZoneControl` is therefore handed a ladder and has no opinion about where it came from, which is also why `Bridge.setZoneTarget` refuses outright for a walker who has no ladder at all. |
| What does the coach say while the loop drives? | **Nothing about pace.** `zone_low` and `zone_high` are suppressed while `zoneAuto` is true; everything else the coach says is untouched. Asked 23 September 2026, with "narrate each adjustment" offered and declined. The nudges come back by themselves the moment the walker takes the belt by hand, which is exactly when the advice is theirs to act on again. |
| How hard should the loop chase a zone? | **Dwell 20 s**, chosen from three options on 23 September 2026 — the middle of the 15–30 s they had already specified. **Step 0.2 km/h per zone of distance, capped at three**, chosen from four options later the same day *after the walk*, which reported the original flat 0.2 as slow in both directions. Coarse far from the band, unchanged on the final approach. The up/down asymmetry that came with the flat step was an unasked-for default, was flagged as reversible, and went with it. |
| Where does the loop aim? *(predictive branch, 24 Nov 2026)* | **The middle of the zone**, with the whole zone (inset 2 bpm each side) as the hold band. This reverses "stop at the boundary" on purpose. |
| How does it move? *(24 Nov 2026)* | **One move sized from the walker's learned K, then wait** at least 100 s and until the pulse levels off, or 180 s at most. **The same rule both ways**: the "anticipatory brake" asymmetry was offered and declined, because the owner's original failure was downward stacking. |
| A speed ceiling? *(24 Nov 2026)* | **A max auto speed per walker**, set in Settings. The loop never goes above it and shows AT LIMIT when it gets there. It never slows a walker who is already going faster by hand. |
| Where is the model learned and kept? *(24 Nov 2026)* | **On the treadmill, per walker, from every walk.** No Home Assistant or CSV pipeline. Five numbers in `Settings.Person`. Guests are never kept. |
| Does the first move wait after a change by hand? *(28 Nov 2026)* | **Yes**: the same wait as after one of the loop's own moves. Approved with the first retune. |
| Do the treadmill's own speed keys take the belt back? *(28 Nov 2026)* | **Yes, exactly as the screen's do**, quick keys included. Before `6599707` only the screen did. |
| Zone names? | **The reference screenshot's set** — Low intensity, Weight control, Aerobic, Anaerobic, Maximum. The owner was offered the plainer effort labels and chose these. The trade-off is recorded in `HrZones.ZONE_NAMES`; don't undo it. |

There is **no `Directory structure.txt`** in the repo or workspace, despite the
original brief referring to one. The tree was mapped by hand.

---

## Where things live

```
console/stride/app/src/main/
  java/dev/stride/hud/
    HrZones.kt        NEW — all zone arithmetic. Single source of truth.
    HrTrace.kt        NEW — the walk's HR+pace trace, downsampled as it fills.
    ZoneControl.kt    NEW — phase 3. The loop that commands belt speed. Pure.
    Settings.kt       Person.birthday + restingHr; derived age/maxPulse/zoneFloors
    MainActivity.kt   4176 lines. Poll loop, Bridge (@JavascriptInterface),
                      zoneSecs, walkTrace
    Session.kt        Snapshot — the one frame sent to the page and to HA
    Coach.kt          Spoken coaching. Has its own softer ZONE_WORDS register.
    History.kt        Walk records on disk. Aggregates only, no time series.
    Plan.kt           Guided-walk templates. Phase 4 adds zone presets here.
    HeartRate.kt      BLE strap, standard 0x180D/0x2A37
  assets/ui/
    stride-core.js    2400+ lines. Shared helpers. ZONES, the page's zone math,
                      and hrGraph() — the shared zone-coloured trace renderer.
    stride-settings.js  The settings screen.
    hud.html          The interface, Dark and Light themes (was original.html;
                      the other four interfaces were removed in phase 6).
console/stride/app/src/test/java/dev/stride/hud/HrZonesTest.kt   NEW — 22 tests
console/stride/app/src/test/java/dev/stride/hud/HrTraceTest.kt   NEW — 13 tests
console/stride/app/src/test/java/dev/stride/hud/ZoneControlTest.kt NEW — 25 tests
tools/uitest/zones.js   NEW — holds the page's copy of the formulas to Kotlin's
tools/uitest/es.js      Extended with the CSS audit
```

### The deliberate duplication

The zone arithmetic exists **twice**: `HrZones.kt` and `zoneFloorsFor()` /
`zoneOf()` / `maxPulse()` / `vo2max()` in `stride-core.js`. This is intentional
and documented in both places. The page needs it because:

* the settings screen draws the zones of whichever *person is being edited*,
  who is usually not the one walking; and
* all five interfaces are developed standalone in a desktop browser with no
  bridge behind them.

It cannot call into Kotlin for a colour on every frame of a line graph.

`tools/uitest/zones.js` pins the two to the same numbers, reading
`ZONE_COLOURS`, `ZONE_NAMES` and `ASSUMED_AGE` straight out of the Kotlin
source so there is no third copy to forget. **If you change a boundary, change
it in three places** — `HrZones.kt`, `stride-core.js`, `HrZonesTest.kt` — and
the suite will tell you which one you missed.

---

## The model

**Max HR — Tanaka:** `208 − 0.7 × age`, rounded. Replaced `220 − age`, which
has no findable study behind it. The two differ by `0.3 × age − 12`, so they
agree at exactly 40 and diverge either side: `220 − age` runs *high* for the
young and *low* for the old. (I got this direction backwards twice while
writing phase 1; the unit test caught it. It is stated correctly here.)

**Zone floors — Karvonen when there is a resting rate:**
`floor(z) = resting + share(z) × (max − resting)`. Percent-of-max when there
is not. Shares are the textbook `0 / .50 / .60 / .70 / .80 / .90`.

The difference is large enough to matter: for a 40-year-old resting at 55, zone
2 starts at **108** on percent-of-max and **130** by Karvonen.

**Max HR override.** `floors`, `band` and `vo2max` all take an optional
`maxOverride`, and `Settings.Person.maxHr` carries it per person. Tanaka is a
regression over a population with ±10-12 bpm of spread around it — most of a
zone — so anybody who has watched their own ceiling on a watch or in a test has
better information than their birthday gives. It matters more here than it
would on a percent-of-max console: every Karvonen boundary is a share of
`max − resting`, so a few beats on the maximum moves the whole ladder. For a
43-year-old resting at 60, Tanaka's 178 gives 119/131/143/154/166 and a
measured 175 gives 118/129/141/152/164.

Stored as 0 for "use the formula" rather than as a copy of the formula's
answer, so an override stays distinguishable from a coincidence and so the
zones keep following a birthday as the walker ages. That is the same mistake
the plain `age` field made.

`HrZones.MAX_RANGE = 120..220` decides what is believed; outside it the formula
is used, the same way an implausible resting rate is disbelieved. **An override
works with no age at all**, which looks like a hole in "no age means no zones"
and is not one: that rule exists so the console never invents a number, and a
measured ceiling is the opposite of invented.

**Zone 0** is everything below the bottom of zone 1 — warm-up, cool-down,
standing on the rail. Counted separately so it cannot inflate zone 1. On the
live graph it is a **grey field at the foot of the plot** rather than a sixth
hairline: it is the one zone with no boundary beneath it, so there is no line
to draw, and it reaches down as far as a heart does. The field is present
whether or not the walk went there — `zeroBand`, 10 bpm minimum — because a
band that only appears once somebody's pulse falls is a new stripe arriving at
exactly the moment nobody is looking for an explanation. `floors[0]` is where
the walker's range *starts* and is not a boundary: the HUD draws zone 0 as
"under 119 bpm" rather than "60–118", because a pulse of 45 is zone 0 too.

**`zoneOf()` returns −1 for "no reading", never 0.** This is the single most
important invariant in the file and there is a test named after it. Zero is a
real answer meaning "below zone 1"; a *pulse* of 0 means the sensor said
nothing — the board's grip field sits at zero for an entire walk on a machine
with no grips wired in. A caller that conflates them paints a disconnected
strap as resting, and in Phase 3 the targeting loop would read it as "you have
stopped working" and speed the belt up.

**Nothing here invents a number.** No age means no zones — not default ones —
and the summary falls back to average and peak, which need nobody's age. The
one exception is SKIP on the welcome prompt, which proceeds on
`HrZones.ASSUMED_AGE = 40` so a form can never stand between somebody and a
walk. It is carried as a **separate `assumed` flag**, not folded into the
number, so anything drawing a zone built on it can say so. Honour that.

**Palette** (grey, blue, green, yellow, orange, red — matches the owner's
reference image):

| Zone | Name | Colour | |
|---|---|---|---|
| 0 | Resting | `#7e8b95` | was `#3a4348` |
| 1 | Low intensity | `#5a9ae0` | was `#5aa9c8` |
| 2 | Weight control | `#5fc08a` | |
| 3 | Aerobic | `#e0c264` | |
| 4 | Anaerobic | `#e08a4a` | |
| 5 | Maximum | `#d75d5d` | |

**Zones 0 and 1 were retuned in phase 2**, after the live graph reached the
console and the owner compared it against their own watch. Both are about the
colour being *identifiable*, which is not the same requirement as pleasant:

* Zone 1 was hue **194°, a cyan**. Every consumer device draws low intensity at
  around 211°, and so does the owner's watch — sampled off their screenshot,
  its bars are `#59a3ee`, `#49ce1b`, `#ffed0d`, `#ff7013`, `#e21502`. On this
  console the old value had a second problem: `--accent` in `original.html` is
  `#39e0ff`, also cyan, so the one zone colour that had to read as a category
  read as a piece of the UI chrome instead.
* Zone 0 was a grey at 28% value, which on a `#050b1f` panel is not a grey but
  an absence — a warm-up drawn in it looked like a gap in the line rather than
  like time below zone 1. It is a mid grey now. That makes the least important
  zone more visible than it was, which is the trade, and it is the right way
  round: a colour nobody can see is not a quiet colour, it is a missing one.

**Zones 2–5 are deliberately left in the muted register they were drawn in.**
The reference's are fully saturated, which is right on a phone's pure black and
would be three glowing bars on a navy HUD. If the owner asks for the rest to
match, that is a one-line change in the same three places.

**VO2 max:** Uth–Sørensen–Overgaard–Pedersen, `15.3 × max / resting`. Needs
both numbers. An estimate built on an estimate — good for watching move over
months, worthless against somebody else's.

---

## Phase 1 — complete, deployed, treadmill-tested

Commits, newest first:

* `fbcb00a` The age prompt, laid out in sizes this console actually honours
* `a2be912` A resting rate you can unset without thirty-one presses
* `c332390` The zone names people already know, rather than the ones that describe effort
* `3a1ff1c` Zones a walker can actually be given: a birthday, a resting rate, Karvonen

1681 insertions, 109 deletions across 10 files.

### What was built

* **`HrZones.kt`** — Tanaka, Karvonen, floors, `zoneOf`, `band`, `ageOn` (strict
  ISO parse, rejects 31 February), `birthdayForAge` (migration), `vo2max`,
  names, palette.
* **`Settings.Person`** — `age: Int` became `birthday: String` (ISO) plus
  `restingHr: Int`; `age`, `maxPulse` and `zoneFloors` are now derived. An age
  typed once is right for a year and then wrong for ever, because nothing on a
  treadmill increments it.
* **Migration, on read, without a write.** Entries carrying the old `age` get a
  birthday synthesised at **1 July** of the year that makes them that age — a
  January date would age half the household by a year the moment it landed. The
  next save persists it and the fallback stops firing. `HrZonesTest` round-trips
  every age in 13..100 at three points in the calendar.
* **Bridge:** `setPersonBirthday`, `setPersonRhr`, `setGuestAge(age, assumed)`,
  `hrZones()`. `setPersonAge` is gone.
* **Caching:** `walkerHrMax` joined by `walkerZoneFloors`, `walkerAge`,
  `walkerRhr`, `guestAge`, `guestAgeAssumed`, all refreshed by
  `refreshWalkerZones()`. The poll loop builds a `Snapshot` five times a second
  and must not parse JSON out of SharedPreferences to do it.
* **Settings UI** — Who walks → per-person **Date of birth** (three steppers +
  CLEAR), **Resting heart rate** (stepper + CLEAR), and a live **Zones** row
  showing the real bpm bands in the zone colours.
* **Guest age prompt** — welcome step 4 in `original.html`. Stepper, six decade
  chips, SKIP. It sits in front of the *belt*, not the picker, so it is asked
  once whichever of the three routes through the welcome screen got there.
* **`MainActivity.zoneIndex` deleted**, its callers moved to `HrZones.zoneOf`.

### Deliberate scope choices

* The prompt fires for **anyone with no birthday**, not only guests, and on
  **every walk type** — not just quick-play as the brief said. The coloured BPM
  box, the live graph and the time-in-zone summary all want zones and they are
  on every walk; gating the ask on picking a zone workout would mean the casual
  walk that is most of the use never gets any of it.
* A guest's age is held **in memory for one walk only** and never written to
  Settings. Tapping GUEST is not agreeing to be remembered — the same reasoning
  that keeps a guest's walk off Home Assistant.

### Verified on the treadmill

Owner ran the full pass and reported everything good except one layout fault,
now fixed. Confirmed by screenshot and by reading the stored prefs:

* Migration correct and persisted — `age:42` → `birthday:"1984-07-01"` deriving
  back to 42; same for the second walker.
* Birthday picker fits the 302 px settings rail. Day clamps when the month
  changes under it (31 Jan → Feb gives 28).
* Tanaka reads 179 for a 42-year-old where `220 − age` read 178.
* Karvonen engages — "on a reserve of 119 bpm", moving Low intensity from
  90–106 to 120–130.
* Guest prompt reachable, chips highlight and drive the value box, **BACK
  returns without arming the belt** (confirmed in logcat).
* Named walker with a birthday is **not** prompted.
* One ordinary walk behaved exactly as before. Safety-key alarm still fires.

### Both walkers as currently configured

Useful as a fixture — these are the live numbers on the console.

```
Jeff    b. 1983-03-28  age 43  rhr 60  max 185 MEASURED  reserve 125  VO2 47.2
  Z0 Resting        under 123    Z3 Aerobic    148-159
  Z1 Low intensity    123-134    Z4 Anaerobic  160-172
  Z2 Weight control   135-147    Z5 Maximum    173-185

Lauren  b. 1984-04-11  age 42  rhr 60  max 179 Tanaka    reserve 119  VO2 45.6
  Z0 Resting        under 120    Z3 Aerobic    143-154
  Z1 Low intensity    120-130    Z4 Anaerobic  155-166
  Z2 Weight control   131-142    Z5 Maximum    167-179
```

Both were given a resting rate of 60 by the owner during phase 1 testing, so
**Karvonen is the live path** — percent-of-max is only exercised by a guest or
by clearing an RHR.

**Jeff's maximum is an override, not the formula.** 185 was set on the console
on 21 September 2026 while the new stepper was being tried; Tanaka gives 178
and their watch measures 175. Under Karvonen that moves every boundary — zone 1
starts at 123 rather than 119 or 118 — and phase 3 will drive a belt at
whichever number is in force, so it is worth confirming it is deliberate. See
the next steps at the top.

Zone 0 is written as "under 123" rather than "60-122" because that is what it
is: `floors[0]` is where the range starts, not a boundary, and a pulse of 45 is
zone 0 too.

### Faults found and fixed in this phase, worth learning from

1. **Deployed a stale APK.** Built, then changed the zone names, then committed
   — and never rebuilt. The console showed the old names and it looked like the
   change had failed. Always rebuild after the last edit.
2. **`gap` silently ignored.** Used flexbox `gap` in four places. Chromium 51
   does not have it, does not complain, and the layout came out spaced by
   `button{margin:0 8px}` instead. Now caught by `es`; verified the gate fails
   by reintroducing it.
3. **Caption outside its button.** The value box inherited `height:76px` from
   the global `button{}` rule and its two-line caption rendered below its own
   border, on top of the row beneath. Read as overlapping buttons.
4. **RHR unsettable without 31 taps.** Range floors at 30, first tap lands at
   60, and clearing meant stepping all the way down. Found by entering a test
   value on the console and having no way back.
5. **Tanaka direction backwards** in a doc comment and a test assertion. Caught
   by the unit test.

---

## Phase 2 — live zone state and the in-workout UI

**Built, deployed, and driven by hand with the belt cold. The treadmill gate is
still to walk.** Touches no belt command: the belt behaves exactly as it did at
`fbcb00a`.

Commit: `c55452b` The zone a walker is in, and the line that shows how they got
there — 979 insertions across 8 files.

### What was built

* **`Snapshot`** gained `zone`, `zoneFloors` and the band in force
  (`zoneFrom`/`zoneTo`). The zone is computed in Kotlin, where the floors are
  already cached, because Phase 3's loop reads the same answer and two sides
  each dividing a pulse by a maximum is how a belt ends up speeding up to
  reach a zone the summary says it was already in.
* **`HrTrace.kt`** — the walk's heart rate and pace, bucketed by time, merging
  every neighbouring pair and doubling the bucket when it runs out of room.
  360 points at 5 s covers half an hour; the first merge an hour; the walk
  never has to say in advance how long it will be. **Halved in place, not
  trimmed from the front** — a trace that forgot its first thirty minutes
  would draw an hour of effort as a flat half hour.
* **`STRIDE.hrGraph`** in `stride-core.js` — the shared canvas renderer. Splits
  a segment **at the boundary it crosses** and draws each piece in its own
  colour. Breaks the line over a bpm of 0. Returns a description of what it
  drew (range, pieces, gaps, and the bpm/second of every split), which is
  nothing the page wants and is how the headless suite sees a canvas that
  produces no pixels.
* **`original.html`** — the trace in the coach's band, and the live BPM box
  bordered in the zone's colour.
* **`tools/uitest/ui.js`** — 19 new checks, in all three modes.
* **`tools/hud_drive.py`** pushed `pulse: 0`, so every design screenshot it
  has ever taken was of the HUD in its no-reading state. It carries Jeff's
  real zones and a pulse of 148 now.

### Two departures from the plan above, and why

1. **The trace buffer is its own file, not inline in `MainActivity`.** The
   merge-and-double arithmetic is the kind of thing worth driving through
   scripted traces, and `HrTraceTest` does — two hours at 5 Hz, a ramp that
   must still read as a ramp after two halvings, and the dropout cases. The
   instance lives in `MainActivity` and is cleared in `resetSession()`, so the
   trace still belongs to one walk and is still in memory only.
2. **The page pulls the trace; it is not pushed on the frame.** `Stride.hrTrace()`
   returns `{"bucket":5,"samples":[[t,bpm,kph],…]}`. The Snapshot goes out five
   times a second and the trace gains a point every five seconds, so putting it
   on the frame would make the largest thing crossing the bridge the one thing
   that had not changed. The page asks once a second, keyed off the **session**
   clock rather than the wall clock, so a walk starting over redraws on its
   first frame.

### Where the graph actually went, and why it is not under the track

The plan said "below the track display". There is no band there. The hero owns
172–576 and the oval's bottom arc reaches y=550, so a strip laid under the
track the way the elevation strip is laid under the path would cross the ring.

The band below it — 588–668, the coach's — is empty most of the time and
already had two tenants, which is the argument for a third rather than against
it. The fan menu (z-index 45) lays over the trace and that is fine: five
buttons over a line, and the plan allows it.

**The coach is not fine, and this was found on the console.** Its background is
`rgba(10,21,51,.96)` — deliberately short of opaque so a ghost of the walk
shows through, which was written when the band was empty. With the trace behind
it, an uppercase `ZONE 4 · ANAEROBIC · 154–165 BPM` and a heart-rate line came
through the middle of the coach's sentence, and the caption read as a second
line of coaching. The trace hides itself while the coach is up and is back the
frame after it goes; `renderZones` checks the ribbon's class every frame rather
than hooking `window.coach`, so the dismiss tap, the timeout and `showScreen`
clearing it all put the trace back for free. There is a headless check for it.

### Faults found and fixed in this phase

1. **The coach ghosting through the trace**, above. Only visible on the
   machine, because it is a 4% alpha difference.
2. **Filled zone bands were a muddy gradient.** They are what went to the
   console first: five translucent fills over a 56px strip do not read as five
   zones, they read as one vertical smear, and they compete with the line that
   carries the same information legibly. The renderer draws a hairline at each
   floor instead, in the colour of the zone that starts there. `bands:true`
   still fills, for whatever draws this tall enough for the fills to separate —
   Phase 5's summary plot is the candidate.
3. **The head dot was clipped in half** at the right-hand edge — drawn centred
   on `x=W` inside a box with `overflow:hidden`, which reads as the trace
   running off the edge of its own container. Both ends are inset by the dot's
   radius now.
4. **The border on one metric box knocked the row out of line.** `.strip` is
   `align-items:center`, so each column centres against its own height and a
   border on the heart-rate box alone dropped that column's label four pixels
   below the other three. All four carry the border, transparent; only the
   heart rate ever gets a colour in it. It only looks crooked once the strap
   connects, which is the sort of thing that ships.
5. **A trailing-lambda test helper bound to the wrong parameter.** `walk(t,
   9.9) { 120 }` attached the lambda to `kph`, not `bpm`, because `kph` was
   last. Caught by the compiler, not by a wrong answer, but the same shape has
   produced silent wrong answers before: the varying argument goes last.

### Verified on the console, belt cold

Driven through DevTools with the real renderer parked (`window._real`), on the
NordicTrack at `192.168.10.10:5555`:

* Zone 3 and zone 4 frames — caption, band and border all correct and in the
  zone's colour.
* **Strap off** — caption reads "waiting for a reading", the border comes
  *off* the box rather than going grey or staying on the last zone, and the
  number reads `—`.
* **Zone 0** — names itself "Resting · 60–118 bpm" and keeps the zone-0 grey.
  Visibly a different state from no reading at all, which is the whole point.
* **Zone 5** — drawn open-ended, "166+ bpm", rather than as a ceiling
  somebody has broken.
* **Assumed age through the real bridge** — `Stride.setGuestAge(40, true)`,
  then `hrZones()` returned
  `{"floors":[0,90,108,126,144,162],"max":180,"assumed":true}` — percent-of-max
  for a walker with no resting rate — and the HUD showed "zones assumed · no
  age given".
* Warm-up: the phase panel takes the hero and the trace sits below it.
* A 25-minute synthetic trace with an 80-second dropout in it: 285 pieces, 16
  gaps, the colour changing along the line and the break clearly a break.
* 48 unit tests pass, 13 of them new. All four `ui-test.sh` gates pass.
* No errors or warnings in logcat across install, launch and restart.

### Verified on the treadmill

**Walked by the owner on 21 September 2026, who reported everything good.**
That closes the one link a cold console cannot exercise: `walkTrace.add` in
`accumulate()` only runs while the session is moving, so until the first real
walk the trace had only ever been driven from synthetic samples and Kotlin's
own buffer had never filled.

The owner also used the max-HR stepper on the console during the same session —
23 presses are in the log, walking Jeff's override up to 185 — which is the
control working under a real finger rather than under `input tap`.

### Retuned after the owner saw it, same session

Two changes, both from the owner looking at the deployed graph beside their
watch:

1. **Zone 0's grey and zone 1's blue**, above. Three places, as the palette
   always is: `HrZones.ZONE_COLOURS`, `ZONES` in `stride-core.js`, and the
   table above. `tools/uitest/zones.js` reads the Kotlin and holds the page to
   it, so two of the three cannot drift. The settings screen's Zones row picks
   the palette up from `core().ZONES` and needed no change.
2. **The plot is 92px, not 56px, and the legend moved beside it.** The owner
   called the zone boundaries tight and they were — seven pixels apart. Two
   things were wrong and both are fixed:
   * The legend was a 22px caption strip across the top of the box, costing the
     plot a quarter of its height for one line of text. It is a column to the
     left of the plot now: zone number, zone name in the zone's colour, the
     band in bpm, and the assumed-age note under it. Nothing is drawn over the
     line any more, so no label needs a halo and none can land on the red band.
   * The box grew from 588–668 to **582–676**, taking the gutters either side.
     It is taller than the coach's band, which is only allowed because the two
     are never on screen together. The limits are the hero and the elevation
     strip, which both end at 576, and the control buttons, which start at 684
     — there is a headless check on that arithmetic, and another that the
     canvas's pixel size matches its CSS box, because Chromium scales one to
     the other silently and a mismatch is a blurred line slightly out of
     register with the rules behind it.
   * **`hrGraph` no longer takes `max`.** The top of the vertical range was the
     formula maximum, which reserved room above the last rule for a boundary
     that does not exist — the top of zone 5 is open. It is zone 5's *floor*
     now, widened by the data as before, so a reading above the maximum is
     still drawn. The ladder went from 63% of the plot to 85%.

Net effect on the boundaries: ~7px apart to ~16px.

3. **The grey zone 0, and a max-HR override — after one wrong turn.** The owner
   said the resting band ran from 60 to over 100 and that they wanted it to
   stop around 87 with low intensity running 87 to 105. Those are their watch's
   percent-of-max numbers, so percent-of-max was built, deployed and shown.

   **That was a misreading and it was reverted.** What they wanted was
   Karvonen kept, a grey zone 0 covering everything below zone 1's floor, and a
   **max-HR override** so the ladder can be tuned to their own body. The lesson
   is the cheap one: a request phrased as two bpm numbers was read as a request
   for the model that produces those numbers, when it was a request about the
   drawing plus a control. Four questions up front changed the shape of this
   whole feature — see the working agreement — and one would have saved a
   revert here.

   `b19775c` and `b2223a1` were dropped with `git reset --hard 298af02` and are
   still in the reflog if anything in them is ever wanted. Two things were
   salvaged from them because they are independent of the zone model:

   * **The BPM box was reading a zone it derived itself.** It coloured its
     border from `STRIDE.zoneColour(pulse, floors)` while the legend beside it
     read the frame's `zone` — two answers to one question, from two copies of
     the same arithmetic. A test frame carrying a pulse of 148 with zone 3
     stamped on it painted the box orange under a caption reading Aerobic,
     which is how it was found. The box reads the frame now, and that
     inconsistent frame is kept as a check. Phase 3 steers the belt off the
     same field.
   * A test naming the fact that a pulse **under** `floors[0]` is still zone 0
     and not unknown, which is what the grey field depends on.

   What was then built: the grey zone-0 field (see **The model**), the override
   (ditto), and the HUD drawing both open-ended zones as open-ended — "under
   119 bpm" at the bottom and "166+ bpm" at the top.

   **Found on the console while testing the override:** three taps on − landed
   as one. Its `onChange` called `drawPeople()` as well as `drawZones()`, which
   rebuilds the pane and replaces the stepper's own buttons mid-press, so taps
   two and three hit DOM that had just been thrown away. The birthday picker
   does call `drawPeople` — an age is printed on the cards — but a maximum is
   not, and the resting rate beside it never did. Only reachable by pressing
   the same button three times quickly, which is exactly how somebody adjusts a
   number by three.

Verified on the console by sampling the framebuffer rather than by eye — the
line came back grey `#7e8b95`, then blue `#5a9ae0`, then green, yellow, orange
and red, in that order, with the palette values exact where the line is flat
enough not to be antialiased.

### Notes for Phase 5

The trace already carries `kph` on every point, so the pace overlay needs no
new plumbing — only a second series in `hrGraph`. `bands:true` is there for the
taller summary plot. `bucket` comes back with the samples, so anything that
wants to say what it is showing can.

---

## Phase 3 — the zone-targeting control loop

**Complete. Written, deployed and owner-walked on 23 September 2026 — all
eleven gate items passed — then retuned on what the walk said and walked
again the same day, reported good.**

### What was built

* **`ZoneControl.kt`** — the loop, as a pure class with no Android in it, so
  `ZoneControlTest.kt` can drive it through scripted heart-rate traces at the
  poll loop's real 5 Hz. It is handed a time, a pulse, the walker's ladder, the
  current setpoint and the board's limits, and answers with one speed or with
  nothing. It has no clock, no board and no preferences of its own.
* **`ZoneControlTest.kt`** — 25 tests in three groups: the holds, the ramp, the
  override handshake. The ones that matter are the holds.
* **Wired into the poll loop** as `driveZone()`, sitting next to `driveIncline()`
  and written to the same shape. ACTIVE only, never in the warm-up or the
  cool-down.
* **`Bridge.setZoneTarget(zone)` and `Bridge.zoneResume()`**, plus the override
  handshake folded into `Bridge.speed()` and `Bridge.setSpeed()`.
* **Three new `Snapshot` fields** — `zoneTarget`, `zoneAuto`, `zoneAtLimit` —
  and their JSON.
* **The ZONE ribbon and the state badge in `original.html`**, plus
  `STRIDE.zoneAutoNote()` in `stride-core.js` so the Phase 6 ports inherit the
  wording rather than re-inventing it.
* **The coach silenced on pace nudges** while the belt is steering.
* **`SAFETY.md`'s pending paragraph rewritten.** It now describes a loop that
  exists, with the actual numbers in it. That was the one sentence in the tree
  the phase-2 document rewrite deliberately left false-on-arrival.

### The behaviour, and why each piece is the way it is

| | |
|---|---|
| Step | **0.2 km/h per zone of distance, capped at three** — 0.6 three or more zones out, 0.4 at two, 0.2 for the last one. Was a flat 0.2; see "Retuned after the walk". |
| Dwell | **20 s**, the middle of the 15–30 s they specified. |
| Reading acted on | **A 10 s rolling mean**, not the latest frame. "A settled average rather than a transient" was the instruction, and a single arm-swing frame at 200 bpm must not move a treadmill. |
| Disconnect | `HrZones.zoneOf` returning −1, **read from the instantaneous pulse** and not from the mean — a strap that came off two seconds ago has to stop the loop now, not when the window finally empties ten seconds later. |
| Direction | **Symmetric.** Distance sets the size the same way up and down. The original asymmetry — one step up however far below, up to two down — was an unasked-for safety-side default, was flagged here for reversal, and the walk reversed it. |
| Stopped belt | Setpoint below `minKph` means there is no walk to steer. The loop **never starts a belt and never stops one.** |
| Pause, warm-up, cool-down, safety key | Not steerable, and each such frame **re-arms the dwell** — so RESUME on a paused walk gets a full twenty seconds before anything moves. Without it the dwell expires while the belt stands still and the first frame back acts on a mean gathered from somebody standing on the side rail: genuinely below the target zone, and genuinely nothing to do with the pace they were walking at. |
| Board limits | Clamped in `ZoneControl` *and* again through `paceKph()`, which is the pre-existing machine-limits rule and is not the invariant this feature removed. |
| Worst case *(history: the phase 3 loop)* | A pulse that never answers leaves the loop permanently far from the zone and therefore permanently at its coarsest: **up to 1.8 km/h a minute, ~6 km/h over five unanswered minutes.** Superseded: see "Worst case, as deployed" below. |
| Off by default | `zoneTarget = 0` on every walk, never persisted, cleared in `resetSession()`. |

**Worst case, as deployed (the level-off controller, 28 November 2026).** If
the pulse reads low and never answers (a strap on somebody else, or a reading
stuck where it started), the loop climbs one capped move at a time, no more than
one move per 100 s. Once it has added **1.5 km/h** without the pulse showing
30 % of the rise the walker's K predicts, it stops climbing and shows **NO
RESPONSE**. The most it can add is **1.5 km/h plus one more move: 2.5 km/h**
(1.5 + 0.5 = 2.0 km/h on the textbook prior), and never past the walker's max
auto speed. A walker without a max auto speed has the board's 19.31 km/h as the only
ceiling. Both walkers have one set as of 28 November 2026. One press of SPEED, on the screen or the
treadmill's own keys, takes the belt back for the rest of the walk. The safety
key stops it outright. Quoted in `SAFETY.md` and pinned by `ZoneControlTest`.
Change it in all three places.

*With walking and running K apart* (predictive plan, phase 3, 28 Nov 2026):
the worst case above does not change. The guard keeps the walking K, and every
move keeps its 1.0 km/h cap. What changes is the error a wrong K can cause. A
running K learned too low (down to the 3 bpm per km/h bound) makes running
moves bigger, so the cap binds more often. In simulation the worst result was
**0.3 km/h past what the zone needed**, against the 0.5 allowed, and no
overshoot.

**The phase 3 loop below did not aim for the middle of the zone.** It stops the moment the zone is
right, so it settles near whichever boundary it arrived from and will drift
back and forth across it over a long walk, bounded by one step per dwell. The
alternative — steering to a bpm inside the band — is false precision with a
motor attached: the band is a band because the underlying formula is a ±10-12
bpm smear. **This was expected to be the thing the walk argued with. It was
not** — the walk reported no hunting and no overshoot. What it argued with was
the opposite, and the fix is below.

### What the walker sees

* **A badge under the speed gauge** — `AUTO Z3`, `MANUAL`, `HOLDING`,
  `AT LIMIT` — in the *target* zone's colour, which is the only element on the
  HUD whose colour means "where this is taking you" rather than "where you
  are". Absolutely positioned out of the gauge's flow so it cannot push the
  tick column into the trace band at 582; the UI suite asserts the geometry
  (it lands at 538–572) because Chromium 51 would not have complained.
* **A ZONE ribbon** in the control row, the fan menu's twin: OFF, Z1–Z5 and
  RESUME. Ten seconds rather than the fan's five, because it is a decision
  somebody reads the options for. Chips lit in their own zone's colour. Each
  states `height:52px` explicitly — `button{}` sets 76px on every button in the
  document, which was the one visible bug of phase 1, and there is now a test
  for it rather than a comment.
* **A legend line** in the heart-rate band saying what the belt is doing. It
  outranks "zones assumed", which is still shown on every walk with no target.
* **Nothing at all** for a walker with no zone ladder — no badge, no ZONE
  button. `Bridge.setZoneTarget` refuses the call too, so the page is not the only
  lock on that door.

### Verified in the container, belt cold

* 25 `ZoneControlTest` cases, plus the existing `HrZonesTest` (22) and
  `HrTraceTest` (13), green.
* 18 new checks in `tools/uitest/ui.js` covering the badge, the ribbon
  geometry, the chip heights, RESUME's muting and the wording, green.
* `tools/ui-test.sh all` — `es`, `zones`, `engine`, `ui` — all four green.
* `./stride-build.sh debug` builds, 3.0M.

**Two tests were written wrong first and the fix was in the code, not the
test.** They asserted one adjustment in the first 30 s and got two, because a
freshly constructed `ZoneControl` acted as soon as it had ten samples: the
"first move is a dwell away" promise held only if the caller remembered to call
`reset()`. That is far too load-bearing to leave in the calling code, so the
dwell is now armed by the *first reading* — see `ZoneControl.armed`. Worth
recording because the failing test was right and the instinct to relax it would
have shipped a belt that could move two seconds after the loop was switched on.

### Verified on the treadmill, 23 September 2026

Walked by the owner against the eleven-item plan, on the `ed79169` build,
Jeff's profile, maximum 185 (ladder 123/135/148/160/173), target zone 2.
**All eleven passed.** Recorded individually because the value of this list is
that somebody can see which of them has actually been stood on:

1. Off is off — an untargeted walk behaved exactly as it does on `main`. ✓
2. Switching on: chip lit, badge `AUTO Z2`, nothing moved for the first 20 s. ✓
3. The ramp stepped about 0.1 mph at a time, roughly every 20 s. ✓
4. It settled and stopped when the zone was reached. **No overshoot reported**,
   which is the notable one — see below. ✓
5. Override was immediate on the press; the loop did not come back by itself. ✓
6. RESUME was not felt through the belt. ✓
7. **Strap removed mid-walk: the belt held, badge `HOLDING`.** ✓
8. Pause and resume: nothing moved for 20 s afterwards. ✓
9. Safety key during an auto-adjusting walk. ✓
10. The coach said nothing about pace while steering, and the nudges came back
    after the override. ✓
11. COOL DOWN: the loop let go. ✓

### Retuned after the walk, same day

**The owner's report: everything passed, but the ramp felt slow in both
directions.** That is the reverse of what this section had predicted. The
overshoot warning written above turned out to be wrong in an instructive way —
the dwell is 20 s and a heart lags 30-60 s, so the loop *should* have been able
to stack steps and sail past the band, and it did not. The reason is that it
could only ever stack 0.2 km/h at a time: the flat step was slow enough that
the heart kept up with it, and the price of that was four minutes of creeping
to climb from zone 0 to zone 2. A console that takes four minutes to visibly
do anything does not read as gentle, it reads as broken.

**The fix is proportional, not simply larger, and the shape is the point.**
The step is now one 0.2 km/h increment *per zone of distance*, capped at three:

| Distance from the target zone | Step |
|---|---|
| 3 zones or more | 0.6 km/h |
| 2 zones | 0.4 km/h |
| 1 zone — the approach that lands you in the band | **0.2 km/h, unchanged** |
| in the zone | nothing |

Making every step bigger was the obvious alternative and it was rejected: it
buys the same speed by spending it on the final approach, which is exactly
where a large step is what throws you past the band before your pulse has
answered. Coarse far away and fine close in gets the walker there quickly and
then stops hard, which is what the dwell was protecting in the first place.
Offered as one of four options and chosen by the owner over a shorter dwell
(15 s) and a flat larger step (0.3).

This also **removed the up/down asymmetry**. One step up however far below, up
to two down, was a safety-side default nobody had asked for; it was recorded
here as reversible for exactly this reason, and the walk reversed it. Distance
now sets the size identically in both directions.

**What this costs, and it is written into `SAFETY.md` rather than left
implicit.** A pulse that never answers — a strap on somebody else, a reading
stuck low — keeps the loop permanently far from the zone and therefore
permanently at its coarsest: up to 1.8 km/h a minute, about 6 km/h over five
unanswered minutes, against 3 km/h under the flat step. That is the ceiling on
how fast this can run away from a walker. It is bounded, it is on the gauge in
front of them, one press of SPEED ends it, and the safety key still stops the
machine. The figure is pinned by `a five minute climb with no answer stays
bounded` in `ZoneControlTest` and quoted in `SAFETY.md`; if it ever moves,
move it in all three places.

**Walked and confirmed, 23 September 2026, same day.** The owner re-walked the
proportional ramp and reported it works well. So the shape is right: coarse
far from the band, tapering to the original 0.2 on the last zone, reaching the
zone in about two and a half minutes instead of four, and still stopping
cleanly rather than sailing past. **Phase 3 is closed.**

Two things are therefore settled by a person rather than by a test, and both
are worth knowing before anybody retunes this again. The dwell of 20 s is
right — it survived both walks untouched and neither produced hunting or
overshoot. And the *taper* is the load-bearing part, not the step size: the
flat 0.2 and the proportional version have the same step on the final
approach, and the only thing that changed is how fast the walker gets there.
If a future walk complains about the ramp again, the first thing to reach for
is the cap in [MAX_STEPS], not [STEP_KPH] and not [DWELL_MS].

### The treadmill gate, kept for phase 4

Phase 4 puts this same loop behind zone presets and behind custom and route
runs, so it will want walking again. This is the list, and it is the one both
phase 3 walks were run against.

1. **The ramp is gentle** far from the zone and **gentler still** approaching it.
2. **The dwell is real** — roughly twenty seconds between adjustments.
3. **Override is immediate**; the loop does not come back on its own.
4. **RESUME works**, and pressing it is not felt through the belt.
5. **Pull the strap mid-walk.** The belt must hold.
6. **Pull the safety key during an auto-adjusting walk.**
7. Check `logcat -s Stride:I | grep zone:` — every adjustment logs its reason
   and the settled bpm it acted on.

---

## Phase 4 — zone-targeted presets, and zone targeting for custom and route runs

The original scope:

* **`Plan.kt`:** new templates targeting a zone rather than a grade — e.g.
  "Zone 2 Aerobic Base", "Zone 5 HIIT Interval". A `Segment` currently carries
  `incline` and a `paceDelta`; a zone-targeted segment needs a target zone
  instead, so either extend `Segment` with a nullable `targetZone` or add a
  parallel shape. Templates may drive **incline and/or speed** to hold the zone.
* Presets appear in the guided picker. `SHAPES` in `stride-core.js` mirrors
  `Plan.TEMPLATES` for the sparklines — a zone preset has no grade profile to
  draw, so it needs a different card treatment.
* **Zone-targeting toggle on Custom and My Route runs.** Walker picks a target
  zone; speed is steered to hold it. Same `ZoneControl` loop, same override and
  resume.

**Treadmill gate.** At least one preset and one zone-targeted route, walked.

### Phase 4 — plan (4 Dec 2026, on the predictive controller; not built)

**What exists already, and what that means today.**

- The ZONE control is offered on **every** walk whose walker has a ladder —
  custom runs, guided plans and **routes** alike (`original.html`: `zoned =
  floors.length > 5`).
- So zone targeting on a custom run is built and walked: the three December
  runs were exactly that.
- **Zone targeting on a route also works today, with the grade invisible to the
  loop.** The simulation below says that is acceptable on Montour Trail and
  Adams 5k for a modest Kg, and **not on Adams Big Loop**. There, zone 4 at
  running pace pushes the pulse to 180–190 on the 7 % climbs. **Until phase 4
  lands, don't target zone 4 on Big Loop.**
- Routes never move the belt themselves: `paceDelta` is 0 on a route segment,
  and a guided plan's pace delta is a suggestion on the frame only. So the loop
  owns the speed on a route without contention. The deck is moved by
  `driveIncline` at 1 % per nag.

**What the December runs set as constraints:**

- **The loop needs 5½–7½ minutes to reach zone 4** from the owner's 9.7 km/h
  start: three upward moves, each ≥ 100 s apart. The phase 2 closed-loop simulation
  puts rest → zone 3 at 13–14 min and rest → zone 4 at about 18.
  - A zone block shorter than about **10 minutes** spends most of itself
    getting there.
  - **"Zone 5 HIIT" as zone-targeted intervals cannot work on this controller**
    (1–3 min intervals end before the first answer).
- **A hold costs 2–3 small downward trims per 10 minutes** (drift and the slow
  tail), and the level rides the top of the band. That is fine for 20–30 min
  blocks.

#### 4a. Presets (`Plan.kt`, picker)

- **A nullable `targetZone: Int?` on `Segment`**, rather than a parallel shape.
  The plan runner, the picker, the remaining-time ring and the summary already
  key on `Segment`, and a zone segment still has an incline (usually 0) and a
  duration.
- At a zone segment's start the runner calls the same path as the ZONE button
  (`setZoneTarget(z)`, which `reset`s the loop: 20 s dwell, and the first move
  waits out any change by hand). At its end it hands the speed back
  (`setZoneTarget(0)`); the walker's belt stays where the loop left it.
- **A hand on the belt takes it back for the rest of the walk**, as now. A
  later zone segment does **not** silently re-engage: it offers RESUME. That
  keeps the "a hand outranks the loop, permanently" rule.
- **Presets to propose** (the owner picks):
  - "Zone 2 base, 30 min".
  - "Zone 3 steady, 30 min".
  - "Zone 4 tempo, 20 min" (the owner's own runs, packaged).
  - "Zone 2 → 3 → 2, 40 min".
  - Each has a 5 min warm-up at a walk and a 5 min cool-down.
- **HIIT:** either drop it, or make it a *speed* preset with zone display. The
  interval speed would be the one the stored model predicts for the zone,
  opened at 1 km/h under that because the baseline varies ±6 bpm by day. That
  is predictive control of speed, not zone targeting, and is a separate decision
  for the owner.
- **Picker:** a zone preset has no grade profile. Draw its card as
  zone-coloured blocks over time, using the zone colours phase 2 already
  defined. Keep within the Chromium 51 CSS ceiling; the card states its own
  height.
- **Optional, for the owner:** open a zone segment at a model-predicted speed
  rather than the walker's own. That saves about two capped moves (~4 min). The
  day-to-day baseline (54–66 across the four zone runs) makes the prediction
  ±0.8 km/h, so it would open 1.0 km/h under the prediction. Not proposed
  without the owner asking for a faster arrival.

#### 4b. Custom runs — dropped by the owner (11 Dec 2026)

**Not to be built.** The owner switches the zone on by hand after the warm-up
and does not want a target zone in the custom-run setup. Kept below as it was
written, so the idea is not proposed again as new.

- Already work. Add a **target zone to the custom-run setup**, so the loop
  engages when the warm-up ends.
- The warm-up's end is a change of setpoint the loop did not make, so the
  first move already waits for the heart to answer it.

#### 4c. Routes: what the loop does on hills

**The problem.**

- **A grade change is not a change by hand.** The deck moves under the walker
  every segment and the heart answers it like a change of speed. The loop sees
  only a pulse leaving the band.
- **Segments are 150 m or more on all three routes:** about 108 s at 5 km/h,
  but **49 s at 11 km/h**, against the loop's 100 s minimum wait. A move made on
  one hill lands on the next.

**The simulation** (`ZoneRouteSimTest`; prints, pins nothing). The setup:

- **The heart:** the owner's December runs, refitted (`OwnerHeart.dec()`: walking
  K 9.4, running K 8.1, slow τ 286 s, drift 0.64 bpm/min), given an incline term
  delayed like speed.
- **The run:** the December profile — 4.8 km/h warm-up, 9.7 by hand, zone 4 on
  at 77 s, max auto 12.1, stored gains 9.6/7.6, stored Kg 3.0.
- **The route:** the real segments from `routes.json`, with the deck following
  them at 1 % per 1.5 s.
- **The sweep:** the heart's Kg from 0 to 8 (never measured; the stored 3.0 is
  the prior). The ACSM running equation implies 3.6–4.3 at the owner's pace.

The figure is the share of seconds after first reaching zone 4 with the real
30 s level inside 156–167 / mean seconds of readings over 167 / highest reading,
8 seeds each. The flat run on the same heart: **100 % / 8 s / 168**.

| route, heart Kg | **as built** (grade unseen) | **feed-forward, Kg/K** (stored Kg 3.0) | feed-forward, Kg learned | ACSM, climbs only | ACSM, both ways | flat-equivalent pulse |
|---|---|---|---|---|---|---|
| Adams 5k, 1.5 | 100 % / 21 s / 170 | 100 / 14 / 170 | 100 / 8 / 169 | 100 / 13 / 170 | 96 / 50 / 170 | 100 / 9 / 170 |
| Adams 5k, 3 | 92 / 78 / 171 | 98 / 33 / 171 | (same) | 100 / 10 / 169 | 100 / 30 / 170 | 91 / 82 / 171 |
| Adams 5k, 6 | 66 / 236 / 175 | 93 / 69 / 171 | 100 / 19 / 169 | 82 / 129 / 172 | 96 / 46 / 171 | 68 / 282 / 175 |
| Montour, 1.5 | 100 / 16 / 170 | 100 / 9 / 170 | 100 / 8 / 169 | 100 / 7 / 170 | 100 / 8 / 170 | 85 / 158 / 172 |
| Montour, 3 | 95 / 58 / 172 | 100 / 7 / 169 | (same) | 100 / 10 / 171 | 100 / 10 / 171 | 79 / 241 / 174 |
| Montour, 6 | 87 / 155 / 175 | 96 / 53 / 171 | 100 / 14 / 170 | 96 / 61 / 171 | 97 / 46 / 171 | 68 / 382 / 177 |
| Big Loop, 1.5 | 84 / 182 / 173 | 97 / 63 / 171 | 100 / 4 / 170 | 94 / 22 / 170 | 84 / 150 / 172 | 49 / 595 / 177 |
| Big Loop, 3 | **56 / 437 / 182** | 96 / 60 / 172 | (same) | 100 / 17 / 171 | 98 / 29 / 170 | 61 / 476 / 182 |
| Big Loop, 6 | **24 / 514 / 190** | 45 / 527 / 184 | 61 / 461 / 185 | 34 / 542 / 182 | 45 / 520 / 183 | 33 / 558 / 193 |

The variants:

- **As built:** the deployed `ZoneControl`, grade unseen.
- **Feed-forward:** the belt runs at the loop's flat speed plus an offset for the
  grade being walked, −grade × Kg ÷ K. The offset is held to the 0.1 km/h step,
  limited to −2.0…+1.0 km/h and to the max auto speed. The loop steers the flat
  speed, on the raw pulse, with every rule unchanged.
- **ACSM:** the same, with the flat speed S becoming S ÷ (1 + 4.5 × grade). The
  limit is −3.0. "Climbs only" holds the flat speed on descents, where ACSM is
  not valid.
- **Flat-equivalent:** the loop is fed the pulse minus the stored Kg's share,
  and the belt never follows the hill.

**What the table says.**

- **The loop as built is fine on gentle routes with a gentle heart, and loses
  the zone as Kg or the grades grow.**
  - Montour and Adams 5k at Kg ≤ 3: 92–100 % in the zone, about as often over
    the ceiling as the flat runs.
  - At Kg 6: two-thirds of the time, readings to 175.
  - Big Loop at Kg 3: in the zone 56 % of the time, readings to 182 — over
    the owner's max of 180.
  - Its moves chase the hills: on Adams 5k at Kg 3 it made 12 moves instead of
    the flat run's 8, two of them upward reversals made on a descent and
    landing on the next climb.
- **Feed-forward fixes the gentle routes even with the prior Kg.**
  - 93–100 % in the zone on Montour and Adams 5k for every Kg from 1.5 to 6.
  - The loop's own moves go back to the flat run's 8.
  - A learned Kg makes it 100 % on both, and on Big Loop up to Kg 3.
- **Nothing holds zone 4 at running pace on Big Loop if Kg is about 6.** The
  7 % climbs need 4–5 km/h off the belt, past any limit set here.
- **Flat-equivalent is worse than doing nothing** almost everywhere: rejected.
  The lag it subtracts is a guess at a two-speed heart, and it deliberately lets
  the pulse ride the hills out of the zone.
- **ACSM-climbs and Kg-based feed-forward are equivalent at running pace.** The
  ACSM ratio at 11 km/h is 0.43 km/h per %, against 3.0 ÷ 7.6 = 0.39. **At a
  walk they are not**: ACSM gives 0.76 km/h per % at 5 km/h, against 3.0 ÷ 9.6
  = 0.31. Walking zone targeting on a route has not been simulated.
- **The cost of feed-forward is belt movement.** There are 19–29 extra speed
  changes per 5 km, one at nearly every segment boundary, each up to ~1 km/h,
  every ~50 s at running pace. They coincide with the deck moving, so they are
  felt as "the hill", but they are felt.

**Proposed for 4c** (owner to decide; nothing built):

1. **Grade feed-forward while the loop drives a route or a guided plan**:
   - **Speed:** the belt is the loop's flat speed plus −grade × Kg ÷ K,
     using the walker's stored Kg and the running or walking K for the speed.
   - **Limits:** −2.0…+1.0 km/h, never above the max auto speed, never
     starting or stopping the belt.
   - **The loop is unchanged** (`ZoneControl` steers the flat speed; waits,
     caps, guard and AT LIMIT as now). The offset is a second pure function
     beside it, in its own unit-tested Kotlin, not in the poll loop.
2. **The offset's own changes are the console's**:
   - Not a change by hand (no `handAt`).
   - Not a loop move (they don't restart the wait).
   - `isHandEcho` compares the board's echo with the belt speed actually set,
     offset included.
   - A press of SPEED or the treadmill's keys still takes the whole belt back,
     offset and all.
3. **Descents:** the simulation favours following them, limited to +1.0. The
   alternative is holding the flat speed downhill (ACSM-climbs): it is as good
   on Adams 5k and Montour, and better on Big Loop at Kg ≤ 3. It is the
   gentler choice, and **the owner's call**.
4. **When the offset is at its limit on a climb** (Big Loop), show it on the
   HUD the way AT LIMIT is shown ("hill: at limit"). The pulse may leave the
   zone and the walker should know why. Don't stop offering zone targeting on
   steep routes; the owner decides what to run.
5. **Learning with feed-forward on.** Belt speed then follows grade exactly,
   and a fit cannot tell K from Kg on that alone. While the offset is moving,
   hold K (as a grade-only walk already does) and teach Kg from the residual.
   **This needs an `HrModelEffortTest` simulation before it is built.** Until
   then, Kg is better taught by a route walked without zone targeting, as
   `f1fae7a` already does.

**Gate for 4c**, in order:

- Montour Trail at zone 4 (gentlest).
- Then Adams 5k.
- Big Loop only after the owner has seen those two.
- Watch: the offset's moves logged with their grade and size; no "taken over
  by hand" from them; the loop's move count against the flat runs; time over
  167.
- **And the carried-over phase 3 item:** a route walked with a pulse merges
  Kg and leaves K alone.

**Owner decisions needed before building:**

1. Feed-forward on routes (belt follows the hill), or the loop as built (belt
   steady, pulse rides the hills)?
2. If feed-forward: follow descents (+1.0 max) or hold the flat speed downhill?
3. Size it from Kg/K (learns, matches ACSM at running pace, differs at a walk)
   or from the ACSM formula (no learning, same for every walker)?
4. Which presets; and HIIT dropped, or kept as a speed preset?
5. Lauren: no pulse on any walk. Is there a strap or watch she will wear? If
   not, phase 4 offers her nothing.

#### The owner's answers (4 Dec 2026), and 4c revised

1. **The belt stays steady on hills; the pulse rides them.** Feed-forward is
   withdrawn, along with its 19–29 extra belt changes per 5 km.
2. (Descents: no longer applies.)
3. **Use the walker's learned heart model**, not a population formula.
4. **"Be sure you predict where my heart is going during inclines and
   declines — that may be different from where you predicted it was going on
   a flat run."** The preset question itself is still open (see below).
5. **Lauren will be set up for heart-rate monitoring once the models are
   final.**

**4c, as now proposed: the loop predicts the hills, the belt doesn't follow
them.**

A route's grades are known before they are walked. So when the loop judges the
pulse — its hold band, whether to move, and how far — it uses **where the pulse
is going over the next stretch of road**, not where it is.

- The level it acts on is the measured 30 s level plus **Kg × (the grade the
  heart will be answering, averaged over the next 180 s of this route at this
  speed − the grade it is answering now)**.
- "Answering" is the deck through 15 s of dead time and a 60 s lag.
- On the flat the term is zero, so flat runs are untouched (checked: identical
  moves).
- Its effect on the climbs and descents:
  - near the top of a climb that is about to end, it doesn't trim;
  - at the bottom of a descent with a climb coming, it doesn't add speed;
  - before a long climb, it eases off a little in advance.
- The belt still moves only by the loop's own moves: same waits, same 1.0 km/h
  cap, same guard.

**Simulated** (`ZoneRouteSimTest`, "predictive hills against as built"; same
heart and run as the table above, 8 seeds; in zone / mean s over 167 / highest
reading / loop moves):

| route, heart Kg | as built | predicting, Kg wrong (prior 3) | **predicting, Kg learned** |
|---|---|---|---|
| Adams 5k, 1.5 | 100 % / 21 / 170 / 8 | 100 / 17 / 170 / 11 | 99 / 27 / 170 / 9 |
| Adams 5k, 3 | 92 / 78 / 171 / 12 | — | **97 / 48 / 171 / 9** |
| Adams 5k, 4.5 | 73 / 179 / 173 / 12 | 85 / 134 / 172 / 10 | **89 / 132 / 173 / 11** |
| Adams 5k, 6 | 66 / 236 / 175 / 11 | 70 / 244 / 174 / 12 | **80 / 202 / 176 / 11** |
| Montour, 3 | 95 / 58 / 172 / 8 | — | **97 / 35 / 171 / 8** |
| Montour, 6 | 87 / 155 / 175 / 9 | 92 / 117 / 174 / 9 | 90 / 120 / 173 / 9 |
| Montour, 8 | 78 / 275 / 178 / 11 | 83 / 211 / 176 / 11 | **91 / 131 / 176 / 9** |
| Big Loop, 0 | 100 / 8 / 169 / 8 | **44 / 634 / 176 / 10** | 100 / 8 / 169 / 8 |
| Big Loop, 1.5 | 84 / 182 / 173 / 9 | 78 / 251 / 176 / 11 | **93 / 74 / 171 / 9** |
| Big Loop, 3 | 56 / 437 / 182 / 11 | — | **74 / 301 / 181 / 11** |
| Big Loop, 6 | 24 / 514 / 190 / 12 | 29 / 525 / 191 / 12 | 48 / 553 / 191 / 11 |

(Kg 3 is the prior, so for a heart with Kg 3 "wrong" and "learned" are the
same run.)

**What it shows:**

- **With Kg learned, prediction is better than the loop as built nearly
  everywhere,** by 2–18 points of time in the zone, often with fewer moves.
- **With Kg wrong it can be worse.** On a heart with almost no incline gain,
  the prior makes Big Loop 44 % against 100 %. **So prediction should switch on
  only once the walker's Kg has been learned**, by the same rule as the running
  K: two route walks with a pulse. Until then, routes run as built.
- **A steady belt cannot hold zone 4 on Big Loop's 7 % climbs at running
  pace** for any Kg above about 1.5. The pulse swing on a long climb is the
  hill's (Kg × grade, through the heart's lag), and a single speed for the
  stretch cannot fit a 15–25 bpm swing into an 11 bpm zone. Readings reach
  181–191, past the owner's maximum of 180. **That is the cost of
  decision 1 on steep routes.** It needs the owner's word: accept it, or allow
  one exception (below).
- **Tuning is not sensitive:**
  - Lag 30–120 s and window 120–300 s all land within a few points on the
    gentle routes.
  - 180 s, the loop's own longest wait, is best or near it everywhere.
  - Centring the predicted swing instead of its average was no better, and was
    dropped.

**What it needs from the model, and what is not built:**

- **Kg has never been learned for anyone.** It comes from routes walked or run
  with a pulse; that is already built (`f1fae7a`), never yet exercised.
- **Walking and running Kg may differ**, as K does — the owner's "may be
  different from the flat" point, applied to hills.
  - ACSM suggests the cost of a grade per km/h of speed is similar at a 5 km/h
    walk and an 11 km/h run, but the owner's K already differs by regime.
  - **Propose:** split Kg at 7.0 km/h exactly as K is, each used once two walks
    have taught it.
- **To simulate before building** (`HrModelEffortTest`): Kg learned on a
  zone-targeted route run, where the loop's moves and the grade both change.

#### The owner's second answers (4 Dec 2026)

1. **"Why can't it slow me down on a steep climb to avoid going over the
   max?"** It can. It was held back only because a steady belt had been
   chosen. **The climb guard below is the proposed answer**: the one exception
   to the steady belt.
2. **Ready-made workouts (zone presets, 4a) are removed from phase 4.** The
   owner doesn't want them now. Phase 4 is zone targeting on custom runs (4b)
   and routes (4c).

**The climb guard** (`ZoneRouteSimTest`, `Mode.PREDICTIVE_GUARD`):

- **When it fires:** once a second, the loop predicts the peak of the pulse
  over the next 180 s of route at the current speed: the raw 30 s level plus
  Kg × the coming rise in grade response. If that passes the cap, the loop
  moves **down at once, without its usual 100 s wait**.
- **How far:** just enough by the running K, at most its 1.0 km/h cap, and no
  more than once a minute.
- **Afterwards:** the move counts as one of the loop's own, so its wait
  restarts. The speed comes back only through its normal predictive moves,
  when the road ahead allows it.
- **What was rejected:** a first design that slowed the belt by an offset and
  gave it back at the crest. On Big Loop it fired 37–84 times, flapping
  between back-to-back climbs, and starved the loop (2 moves, stuck at 9.7).

Simulated, cap = max HR − 3 (177) and − 6 (174), with Kg learned. Figures
are in zone 4 / seconds over 180 / highest reading / loop moves + guard
moves, 8 seeds:

| route, heart Kg | predicting, no guard | guard at 177 | **guard at 174** |
|---|---|---|---|
| Adams 5k, ≤ 3; Montour, ≤ 4.5 | never fires: identical | identical | identical |
| Adams 5k, 6 | 80 % / 0 / 176 / 11 + 0 | 81 / 0 / 176 / 11 + 1 | 74 / 0 / 177 / 8 + 6 |
| Montour, 6 | 90 / 0 / 173 / 9 + 0 | identical | 88 / 0 / 176 / 8 + 1 |
| Big Loop, 1.5 | 93 / 0 / 171 / 9 + 0 | identical | 93 / 0 / 171 / 9 + 0 |
| Big Loop, 3 | 74 / 0 / **181** / 11 + 0 | 67 / 0 / 178 / 8 + 6 | **80 / 0 / 175 / 8 + 7** |
| Big Loop, 4.5 | 50 / **44** / **186** / 11 + 0 | 50 / 0 / 179 / 6 + 10 | 44 / 0 / **175** / 7 + 12 |
| Big Loop, 6 | 48 / **170** / **191** / 11 + 0 | 32 / 0 / 181 / 8 + 12 | 28 / 0 / **177** / 8 + 13 |

Moves are the loop's own plus the guard's. On Big Loop with a high Kg the
belt moves 14–21 times in all, against 11 without the guard.

**What the guard does:**

- **It keeps every reading at or under the walker's maximum on every route
  and Kg simulated.** At the 174 cap the highest reading is 175–177
  everywhere, against up to 191 without it.
- **On the gentle routes it almost never fires.** Adams 5k and Montour are
  unchanged at the Kg the owner probably has (≤ 4.5).
- **On Big Loop it trades zone time for the ceiling when Kg is high.** At Kg
  4.5–6 the slow-downs before each climb leave the pulse under the zone on the
  descents, so time in zone 4 falls (48 → 28–32 %). The belt goes as low as
  6.4–6.8 km/h, a walk. At Kg 3 it is better on both counts (80 % against
  74 %, top reading 175 against 181).
- **It depends on the learned Kg like the rest of the prediction.** A Kg
  learned too low fires the guard late. So it is switched on with prediction,
  once two route walks have taught Kg; until then routes run as built.

**Proposed: the guard at max HR − 6 (174 for the owner's 180).** It holds
every reading under the maximum, and costs zone time only on Big Loop with a
high Kg, where zone 4 at running pace was not holdable anyway.

The guard is the only move allowed to skip the 100 s wait, so `SAFETY.md` would
say so. It only ever slows the belt, never speeds it up. It never starts or
stops it.

**Phase 4 as it now stands (not built):**

- **4b:** a target zone in custom-run setup. *(Dropped by the owner, 11 Dec 2026.)*
- **4c:** on routes, the loop predicts the hills with the learned Kg, the belt
  steady apart from the climb guard. Both switch on once two route walks with a
  pulse have taught Kg.
- **Kg split** at 7.0 km/h, like K.
- **Simulate in `HrModelEffortTest`** before building: Kg learned on a
  zone-targeted route run.
- **Gate:** Montour at zone 4, then Adams 5k, then Big Loop; and a route
  walked with a pulse merging Kg (carried from predictive phase 3).
- **Lauren** joins once the models are final (owner, 4 Dec).

---

## Phase 5 — post-workout analytics

All on the summary screen.

* **Time-in-zone breakdown.** `zoneRows()` in `stride-core.js` already turns
  `zoneSecs` into drawable rows and drops zone 0 and empty zones. Currently
  rendered by **`cluster.html` only**. Render it in `original.html` as a stacked
  bar or itemised list with exact **minutes and seconds**, zone-coloured.
* **Estimated VO2 max.** `HrZones.vo2max` / `STRIDE.vo2max`. Show it only when
  the walker gave a resting rate **and the walk reached real exertion** — the
  gate is the caller's job, deliberately not in `HrZones`. A ratio of two
  maxima says nothing about a stroll, and printing a fitness score after one
  invites the reading that the stroll earned it. Label it as an estimate.
* **HR line graph with pace overlay.** Two series, one time axis, from the
  Phase 2 trace buffer. HR coloured by zone, pace as a second line — the
  owner's reference image has speed in cyan against a zone-coloured HR line.
* Fall back to average and peak when there are no zones. That path already
  exists; keep it working.

**Treadmill gate:** walk, then check the numbers add up — time in zones should
sum to about the walk length minus the unread gaps.

### Phase 5 — the owner's answers (11 Dec 2026), and as built (not deployed)

Asked four questions before building; answered the same day:

1. **Layout: a carousel.** The summary keeps its eight cards as one view; a
   second **Heart** view sits beside it. The carousel changes view on its own
   every **10 s**, sliding the incoming view in from the left ("left to
   right"), a **swipe** left or right changes it sooner and restarts the 10 s,
   and **DONE is fixed** on screen outside both views. Dots under the views
   say which is showing.
2. **VO2 max: a per-run estimate**, not the Uth formula. On the owner's
   settings (resting 60, max 180) Uth prints 45.9 after every walk whatever was
   run, which was put to them before they chose.
3. **The cool-down is left out** of the graph and the zone times, like the
   rest of the summary since 4 Dec.
4. **"Below zone 1" is listed**, in grey, so the rows add up to the run less
   the seconds the strap did not read — the gate check, readable off the
   screen.

**As built:**

- `Vo2Estimate.kt` (pure; `Vo2EstimateTest`, 9 tests). ACSM walking/running
  cost from belt speed and deck grade (split at `HrModel.RUN_KPH`, downhill
  counted as level), lagged by the walker's learned θ and τ_up, set beside
  the pulse by %HRR ≈ %VO2R (Swain & Leutholtz):
  `VO2max = 3.5 + (C − 3.5)·(max − rest)/(HR − rest)` for every moment at
  or above 60 % of reserve (zone 2's floor) where the lagged cost is within
  5 % of the belt's. The median is reported, and only from 10 min of such
  moments; no believable resting rate is no estimate. On the owner's 1 Hz
  captures it gives **43–51 ml/kg/min** across the eight runs with a pulse
  (25 Nov – 11 Dec), almost the same for τ 90 or 118 s, and **nothing** for
  the walks of 6, 8 and 10 Dec. The test fixtures
  (`src/test/resources/vo2/`) are **made up** by `tools/vo2_fixtures.py` — a
  zone 4 run on a heart of VO2 max 48, with a late strap, a dropout, noise
  and drift, and a walk that never reaches zone 2 — and fed through `HrTrace`
  as the poll loop feeds it. The owner asked on 11 Dec 2026 that their own
  heart-rate recordings, the first fixtures, be replaced before pushing; keep
  real traces out of the repository.
- `HrTrace` keeps the mean **deck grade** per bucket (for the estimate; not
  drawn). `MainActivity.withVo2` runs the estimate once, in `finishWorkout`,
  on the trace up to `run.elapsed`, and logs `vo2: estimate …` or
  `vo2: no estimate`. `RunTotals.vo2max` carries it on the frame's `run`. It
  is not in History or Home Assistant — not asked for.
- `stride-core.js`: `zoneRows(zones, {zero, zeroName})` (default unchanged,
  which `cluster.html` relies on); `hrGraph(..., {pace})` draws belt speed as
  a cyan line on its own scale, under the pulse, a stopped belt as a gap.
- `original.html`: `#sumPageMain` / `#sumPageHeart` in the summary screen,
  `sumGo` / `sumArm` / `sumReset`, `renderHeart`. The Heart view: Avg HR, Peak
  HR, VO2 max (or what it needs), the graph (zone bands, bpm at each zone floor
  on the left, speed in the console's unit on the right, minutes along the
  bottom), a stacked zone bar, and each zone's m:ss and share. No pulse on the
  run is no Heart view and no carousel. A pulse but no age shows the averages
  and asks for an age.

**Tested:** 193 unit tests and `tools/ui-test.sh all` (13 new summary checks)
pass.

**Deployed 11 Dec 2026 ~21:00** (backups `stride-data-20261211-205701.tar`
before the first install, `-205902.tar` before the fix; installed md5
`cf24b3a5…` matches the build). Checked belt-cold on the console with
`hud_drive.Hud` — renderer parked, a summary frame injected, the bridge's
`hrTrace`/`hrZones` stubbed with the 11 Dec run bucketed at 5 s and Jeff's
ladder: both views, the slide, the 10 s turn back to the figures. The
console showed two layout faults the headless suite cannot see, fixed
before handing over: an empty `hvNone` kept its 120px margin and pushed the
zone list into the dots and DONE, and the "bpm"/"mph" units sat on the
HEART title and the VO2 note (now on the minutes row, with "min" on the last
tick). **Still to do: the gate run below**, and a real swipe by hand.

**Gate, when deployed:** one zone run with a pulse. The carousel turns every
10 s and swipes both ways; DONE works from either view. The graph stops at
the cool-down. The zone rows sum to the run time less dropouts. A VO2 max
appears, in the 43–51 band, and the log's `vo2:` line matches it. Then a
short walk: no VO2 max, and the line saying why.

---

## Phase 6 — two themes instead of five interfaces

**Re-scoped by the owner, 11 Dec 2026.** Not porting the zone work to the
other four interfaces: they are **removed**, with every reference to them.
The interface that was `original.html` is now **`hud.html`**, offered as two
themes:

* **Dark** — exactly the old Original. Its literal colours moved behind CSS
  variables (`--accent-rgb` and friends) and a `PAL` object for the canvases,
  with the same values, so it renders **pixel-identical** to before (headless
  Chromium, welcome / oval / path / paused / summary, diffed against `HEAD`).
* **Light** — the same document with `html.light` set: white and light-grey
  fields, navy ink, the accents darkened until they read as text on white
  (cyan `#0791bd`, amber `#e2760a`, green `#119a52`, red `#d6304f`). Zone
  colours are shared with Dark. The sleep screen stays black in both.

One document rather than a copy on purpose: every later layout change lands in
both themes, and the two can never drift. The page picks its palette from
`Stride.currentUi()` in a script at the top of `<head>`, before the first
paint; `?theme=light` does the same without a bridge (desktop, tests).

Kotlin: `UIS = ["dark", "light"]`, both loading `hud.html`; a saved
`original`, `ember`, … falls back to Dark. `stride-core.js` lost `flow()`,
`screenFor()` and the desktop `demo()`, which only the four called, and
`UI_META` now carries the two themes. The settings screen
(`stride-settings.js`) keeps its own dark look in both themes.
`tools/ui-test.sh ui` runs a fourth mode, `light`.

**Deployed 11 Dec 2026 21:20** as `001fff9` (backup
`stride-data-20261211-212027.tar`; board idle; installed APK md5
`3b2f9eb37fe8…`). The console came up in Dark — its saved `original` fell back
as intended. Switched to Light and back with `hud_drive.py ui`: the welcome
screen renders correctly in both on Chromium 51. The welcome footer sits
left-aligned rather than centred in **both** themes; it did before this change
too, so it is an existing Chromium 51 quirk, not a phase 6 fault.

**Owner's first look, 11 Dec 2026 ~21:25:** everything fine except four
things — settings still dark in Light, the Interface cards too small for
their sketches, the rail highlight not covering some names, and the
safety-key line not centred. Three were the HUD's `button{}` rule reaching
the settings screen (no shadow root on Chromium 51). Fixed in `fae92e6`
(settings palette as variables with a Light set; rail items, Interface cards
and segmented controls sealed; footer spans the width, untouchable).
**Deployed 21:33** (backup `stride-data-20261211-213318.tar`, after a 10 s
guest test walk had ended; APK md5 `2200b3454c42…`); console screencaps of
the welcome screen, Interface and Heart rate in Light show all four fixed.
The console is left in Light, the owner's choice.

**Treadmill gate:** switch to Light under Settings → Interface and look at
every screen on the console (welcome, the oval, a guided path, a route map,
the summary carousel, HIIT, the overlays); switch back to Dark and check it
is unchanged. `python3 tools/hud_drive.py screens light` photographs the set.

---

## Working agreement the owner set

* Work in **functional logical phases**, and **test on the treadmill before
  proceeding** to the next.
* **Clarify ambiguity before building.** They meant it; asking four questions
  up front changed the whole shape of this work.
* Commit messages carry the reasoning — look at the log for the shape. The
  house style is long, prose, and explains *why*, including what was tried and
  rejected. **Say what you tested on**, every time.
* Comments explain why, not what. The valuable facts in this codebase are all
  of the form "the board reports 0.00 at every speed" and are invisible from
  the code.
* Attribution line on commits:
  `Co-Authored-By: Claude Opus 5 (1M context) <noreply@anthropic.com>`

---

## Open questions for the owner

Not blocking, but worth asking when they come up.

1. **Does Tanaka match their own device?** *Answered, and the answer is a
   control rather than a formula change.* Their Galaxy Watch7 measures a max of
   **175** from real workout data; Tanaka gives **178** at 43. Phase 2 added a
   per-person override for exactly this — Settings → Who walks → Maximum heart
   rate — so the walker can put their own number in and the Karvonen ladder
   follows it.

   **Their watch's bands are percent-of-max and this console's are Karvonen,
   and that difference is settled and deliberate.** The watch draws Z1 87–105
   on a maximum of 175; Karvonen on a reserve of 115 draws Z1 118–128. The two
   will not agree at any maximum, because they are not the same model. The
   owner was asked, in effect, on 21 September 2026 — a percent-of-max console
   was built, shown, and rejected — and they want the reserve. Nothing is open
   here any more; it is recorded so it is not reopened by whoever notices the
   console and the watch disagreeing.

   The override is still worth setting before Phase 3 drives a belt, since it
   moves all five boundaries.

   **Settled on 23 September 2026, and then set.** Asked which of 185 (what
   the console held), 178 (Tanaka) or 175 (the watch) the loop should drive
   against, the owner declined to name a figure and gave the rule instead:
   *always use the max HR defined for the walker in Settings, whether that is
   the calculated one or an override they set.* So there is no number in the
   code and there is not going to be one — `ZoneControl` is handed a ladder
   and follows it. **Jeff then set their own maximum to 183** around the phase
   3 walk, giving a ladder of 122/134/146/158/171. Nothing is open here.
2. **What does the coach say while the loop is driving?** *Answered on 23
   September 2026: nothing about pace.* `zone_low` and `zone_high` both end in
   a suggested pace, and both are answers to a question the loop is already
   answering with the motor — "a touch more pace if you have it", said while
   the console is itself adding a touch more pace, is at best redundant and at
   worst an instruction to fight it. They are suppressed while `zoneAuto` is
   true and return the moment the walker takes the belt by hand. Narrating
   each adjustment instead was offered and declined. Everything else the coach
   says — milestones, check-ins, `hr_climb`, the closing line — is untouched,
   because none of it asks anybody to change pace.
3. **Should the HR trace ever be persisted?** They chose in-memory-only for
   now. Phase 5 may make a trend view tempting; it would need downsampling and
   a size budget against `History.KEEP = 750`.

#### The owner's third answer (4 Dec 2026): react to the hill underfoot, never pre-empt the next

> "When I said steady belt I meant I didn't want you to artificially slow it
> down to pre-empt the hill. I do want you to adjust the belt speed based on my
> current HR but predict where it will be when I am in an incline rather than
> when I'm running flat."

**This supersedes the look-ahead and the climb guard above.**

- **The loop no longer reads the route ahead.** The level it acts on is the
  measured 30 s level plus **Kg × (the grade on the deck now − the grade the
  pulse is answering so far)**: the part of *this* hill's effect still to
  arrive (dead time 15 s, lag 60 s).
- On the flat that term is zero, so flat runs are unchanged.
- The same arithmetic runs both ways:
  - **On a climb** the predicted level is above the measured one, so the loop
    trims sooner and further than it would on the flat.
  - **On a decline** it is below, so the loop doesn't trim a pulse that is
    still high from the last climb. If the predicted level falls under the
    band, it adds speed. That uses the normal 100 s wait, the 1.0 km/h cap,
    the max auto speed and the no-answer guard; nothing new speeds the belt up.

`ZoneRouteSimTest` `Mode.NOW`, Kg learned, 8 seeds (in zone 4 / mean s over
167 / highest reading / belt moves):

| route, heart Kg | as built | **current grade** | current grade + guard at 174 |
|---|---|---|---|
| Adams 5k, 3 | 92 % / 78 / 171 / 12 | 88 / **22** / 171 / 12 | identical (never fires) |
| Adams 5k, 4.5 | 73 / 179 / 173 / 12 | **79 / 48** / 173 / 13 | 75 / 61 / 172 / 15 |
| Adams 5k, 6 | 66 / 236 / 175 / 11 | **72 / 107** / 174 / 14 | 68 / 298 / 179 / 20 |
| Montour, 4.5 | 93 / 93 / 173 / 8 | 92 / 99 / 173 / 12 | 93 / 88 / 172 / 13 |
| Big Loop, 3 | 56 / 437 / 182 / 11 | 60 / 299 / **175** / 14 | 55 / 220 / 173 / 20 |
| Big Loop, 4.5 | 36 / 508 / 187 / 12 | **48** / 409 / **180** / 12 | 30 / 287 / 178 / 21, down to 6.3 km/h |
| Big Loop, 6 | 24 / 514 / 190 / 12 | 36 / 481 / 186 / 12 | 19 / 346 / 181 / 22, down to 4.7 km/h |

**What the table says:**

- **Prediction from the current grade beats the loop as built on every route
  with a hill gain**: less time over the ceiling, lower top readings. The cost
  is a few more belt moves (11–14 against 8–12).
- **With Kg wrong it degrades gently.** With the 3.0 prior on a heart with no
  incline gain, Big Loop is 82–85 % in the zone against 100 %. That is much
  less harm than the look-ahead version did (44 %).
- **On declines it speeds up.** On Adams 5k at Kg 3 it added +1.0 km/h at the
  bottom of two descents (−1.5 % and −3 %, predicted level 150–151 while the
  measured pulse was still higher). It took −0.8 to −1.0 back on the next
  climbs. That is four swings of about 1 km/h over 5 km: reactive hill
  following, which is what the rule asks for.
- **The guard adds little here and costs a lot on steep routes.** The loop
  already trims harder on a climb it is on. On Big Loop at Kg 4.5–6 the guard
  dragged the belt to a walk and the time in zone to 19–30 %. **Proposed:
  drop the guard.** The owner's maximum is still passed on Big Loop only if
  their Kg is about 5 or more (top reading 180 at Kg 4.5, 186 at Kg 6).

**Declines, assumed and not measured:**

- The heart is modelled as answering a decline the way it answers a climb:
  one Kg, both directions.
- Over the deck's range (down to −3 %) running economy is close to linear in
  grade, so that is a fair start. But the owner's Kg has not been measured
  either way.
- The learned model takes one Kg from both. Once route logs exist, the fit
  can be checked for a different gain downhill, and split if it shows one.

**Smaller moves on routes do not make hills gentler** (`ZoneRouteSimTest`,
"smaller moves", Mode.NOW, Kg learned, 8 seeds):

- A cap of 0.7 or 0.5 km/h instead of 1.0 gives **the same number of moves**
  (12–13 on Adams 5k).
- Each comes too small to answer the hill. On Adams 5k at Kg 3, time over 167
  is 22 s at 1.0, 296 s at 0.7 and 177 s at 0.5.
- Mixed on Montour and Big Loop; 30–90 s slower to the zone everywhere.
- **Keep the 1.0 km/h cap.**

**The climb guard is not proposed** (owner: "I don't know if we need a climb
guard"). Its only value is keeping readings under the walker's maximum on long
steep climbs when Kg is high — on the console's routes, only Big Loop at Kg ≥
~5. There it costs most of the zone time and takes the belt to a walk.
Revisit only if route logs show readings near the maximum.

**A faster loop on hills does not make it more natural** (owner's question, 4
Dec 2026: "if we speed up the loop on inclines/declines anticipating faster HR
change, would that make it more natural?").

`ZoneControlHillProto` (test sources) is the deployed controller copied with
one knob: while a hill's effect is still arriving (≥ 1 bpm predicted to come),
the least wait between moves is shorter, optionally without the level-off test.
With the knob off it is identical: the same moves as `ZoneControl` on every
route and on the flat. `ZoneRouteSimTest`, "a faster loop on hills", Mode.NOW,
Kg learned, 8 seeds (in zone 4 / s over 167 / moves (direction reversals)):

| route, Kg | 100 s (as now) | 60 s | 60 s, no level-off | 40 s, no level-off | 20 s, no level-off |
|---|---|---|---|---|---|
| Adams 5k, 3 | 88 % / 22 / 12 (5) | 93 / 80 / 14 (7) | 90 / 98 / 20 (8) | 95 / 68 / 28 (11) | 74 / 10 / 25 (8) |
| Adams 5k, 4.5 | 79 / 48 / 13 (5) | 84 / 165 / 15 (9) | 83 / 147 / 23 (11) | 79 / 147 / 29 (11) | 61 / 39 / 35 (13) |
| Montour, 3 | 96 / 55 / 11 (3) | 96 / 48 / 12 (4) | 97 / 36 / 10 (3) | 100 / 6 / 16 (6) | 92 / 25 / 35 (11) |
| Montour, 4.5 | 92 / 99 / 12 (4) | 97 / 36 / 15 (6) | 97 / 47 / 17 (7) | 99 / 27 / 26 (11) | 88 / 18 / 32 (9) |
| Big Loop, 3 | 60 / 299 / 14 (7) | 65 / 207 / 17 (7) | 52 / 225 / 23 (7) | 43 / 98 / 26 (6) | 24 / 0 / 21 (4), down to 5.3 km/h |
| Big Loop, 4.5 | 48 / 409 / 12 (7) | 41 / 375 / 16 (7) | 36 / 422 / 23 (7) | 30 / 305 / 31 (7) | 7 / 0 / 14 (2), down to 4.9 km/h |

**What it shows:**

- **A shorter wait buys a few points of zone time on the gentle routes**, and
  not reliably. Adams 5k at Kg 3 gains 5 points but spends 80 s over the
  ceiling instead of 22.
- **The price is the belt.** Every step shorter adds moves and changes of
  direction:
  - from 12 moves with 5 reversals to 25–35 with 8–13 at 20–40 s;
  - that is the belt going up and down every minute or two.
- **At 20 s on Big Loop it chases each hill down to a walk.**
- **For a run that feels natural, fewer, later moves are better than quicker
  ones.** The 100 s wait stays.

#### "If we drop any assumptions, what would make inclines feel the most natural while holding the zone?" (owner, 4 Dec 2026)

**Pace with the grade**: the belt changes speed **at the moment the deck
tilts**, by −grade × Kg ÷ K from the walker's learned model. That is how a
runner changes pace on a real hill. The loop goes on steering the flat speed
underneath with all its rules (100 s wait, 1.0 km/h cap) and only has
baseline and drift left to correct.

- This is the feed-forward simulated earlier and set aside. **It is not
  pre-emption**: nothing moves before the hill starts. The belt and deck
  change together, as one event.
- It came out the best of every variant tried, by a wide margin.

`ZoneRouteSimTest`, "pace with the grade, how much room on a climb", Kg
learned unless stated, 8 seeds (in zone 4 / s over 167 / highest reading /
loop's own moves + pace-with-grade changes):

| route, Kg | limit −2 km/h | limit −3 | limit −4 | Kg wrong (prior 3), limit −3 |
|---|---|---|---|---|
| Adams 5k, 3 | 98 % / 33 / 171 / 8 + 29 | same | same | (same) |
| Adams 5k, 6 | 100 / 19 / 169 / 10 + 27 | 100 / 12 / 169 / 9 + 27 | same | 93 / 69 / 171 / 12 + 28 |
| Montour, 3–6 | 100 / 7–14 / 169–170 / 8 + 23 | 100 / 6–7 / 169 / 8 + 23 | same | 96–100 |
| Big Loop, 3 | 96 / 60 / 172 / 8 + 22 | **100 / 13 / 170 / 8 + 25** | same | (same) |
| Big Loop, 4.5 | 73 / 330 / 178 | 88 / 140 / 173 | **98 / 39 / 171 / 7 + 25**, down to 5.8 km/h | 84 / 172 / 173 |
| Big Loop, 6 | 61 / 461 / 185 | 67 / 403 / 182 | 71 / 279 / 176, down to 5.7 km/h | 45 / 500 / 179 |

**Against every reactive variant** (the loop as built, prediction from the
grade underfoot, a faster loop on hills), on the same runs:

- **Zone time:** 98–100 % on Adams 5k and Montour at every Kg, against
  72–96 %. On Big Loop up to Kg 4.5, 98–100 % against 48–65 %.
- **The loop's own corrections** fall back to the flat run's 8, against 12–14
  with 5–7 changes of direction.
- **The price is 23–29 changes of pace per 5 km**, one at each change of
  grade, each the size the hill calls for (0.1–2 km/h, more on Big Loop's 7 %
  climbs), always at the same moment as the deck.
- **The limit on a climb wants to be −4 km/h on Big Loop.** At −2 it runs out
  on the 7 % climbs for Kg above 3.
- **With Kg unlearned** (the 3.0 prior) it still holds the gentle routes
  93–100 %. On Big Loop a wrong Kg costs 10–50 points, so steep routes want
  Kg learned first.

**If chosen, the design:**

1. The pace change ramps with the deck, over the same few seconds the deck's
   1 % steps take, so the two are felt as one hill.
2. Never above the max auto speed; at most +1.0 km/h on a descent.
3. Its changes are the console's own:
   - not a change by hand;
   - not a loop move (no new wait);
   - `isHandEcho` compares against the speed actually set;
   - a press of SPEED or the treadmill's keys still takes the whole belt back.
4. **Learning:** with pace tied to grade, a fit cannot tell K from Kg.
   - So K is held during pace-with-grade changes and Kg is learned from what
     is left.
   - To simulate in `HrModelEffortTest` before building.
   - Meanwhile a couple of route walks with a pulse, without zone targeting,
     teach Kg as built.
5. Gate: Montour at zone 4, then Adams 5k, then Big Loop.

**The trade, for the owner:** a belt that changes pace with every hill,
together with the deck, and holds the zone almost perfectly. Or a belt that
reacts 1–2 minutes after each hill with fewer, larger corrections that often
land on the next hill, and holds the zone less well. Nothing more natural than
the first was found for holding the zone. Nothing steadier than the second was
found for still steering.

#### Owner (4 Dec 2026): pace with the grade — yes; slowing to a walk on Big Loop — no

> "I like this most recent plan, but I don't want to drop to a walk pace on the
> big loop... If I am targeting zone 4, walking that hill would bring me well
> under that zone. Maybe we are just making assumptions since I haven't
> actually run that loop yet."

**Both points are right.**

- **The walk came from an assumption.** The simulated heart, and the pace
  change sized from it, charged a hill the same bpm per % at any speed. A
  hill's cost scales with the speed it is climbed at.
  - The ACSM running equation's grade term is 0.9 × speed × grade.
  - So slowing makes the hill itself cheaper, and a much smaller slowdown
    holds the effort.
  - By ACSM, 11 km/h on the flat costs what about **8.4 km/h on 7 %** does,
    not 5.8.
  - Walking 6 km/h up 7 % is about two-thirds of the effort of running 11 km/h
    on the flat: well under zone 4.
- **Big Loop has never been run** and Kg has never been measured, so the steep
  rows above rest on guesses.

**Revised** (`ZoneRouteSimTest`, "hill cost scaling with speed, never a
walk"; `OwnerHeart.kgPerKph`, Mode.PACE_SCALED):

- **The model:** the hill costs kgs bpm per % per km/h. kgs is the walker's
  learned coefficient, replacing a flat Kg.
- **The pace on a grade** is the speed that costs what the flat speed does:
  v = K × flat ÷ (K + kgs × grade).
- **Never below 7.0 km/h while running** (the walking/running break): a run
  stays a run. At most +1.0 km/h on a descent, never above the max auto speed.
- If a hill needs more slowing than the floor allows, the pulse rides above
  the zone for that climb.

8 seeds; kgs 0.35 is ACSM-like (Kg 3.8 at 11 km/h). Figures are in zone 4 /
s over 167 / highest reading / slowest belt:

| route, heart's kgs | kgs learned | kgs guessed 0.35 (unlearned) |
|---|---|---|
| Adams 5k, 0.2 / 0.35 / 0.5 | 100 / 99 / 100 % · 14–30 s · 170–171 · **8.3–8.9 km/h** | 100 / 99 / 96 % · 25–44 s · 170–171 · 8.5–8.7 |
| Montour, 0.2 / 0.35 / 0.5 | 100 % · 7–9 s · 169 · **8.5–9.1** | 100 % · 8–16 s · 169–170 · 8.4–8.9 |
| Big Loop, 0.2 / 0.35 / 0.5 | 100 / 100 / 92 % · 6 / 15 / 107 s · 170–172 · **8.3 / 7.5 / 7.0** | 94 / 100 / 75 % · 75 / 15 / 208 s · 171–175 · 7.3–7.5 |

**What it shows:**

- **On the 7 % climbs the belt slows to 7.5–8.3 km/h at the ACSM-like cost,
  not to a walk.** The 7.0 floor is reached only if the owner's hills cost
  half as much again as ACSM says, and then the zone still holds 92 %.
- **The loop's own corrections stay at the flat run's 8**, with 22–29 pace
  changes per 5 km, one per change of grade.
- **The coefficient matters only on Big Loop.** A guess holds the gentle routes
  96–100 %; on Big Loop a wrong guess costs up to 25 points.

**Proposed** (owner to approve; not built):

1. Pace with the grade, sized by the speed-scaled hill cost.
2. A 7.0 km/h floor while running, at most +1.0 km/h on descents, the max auto
   speed as ever.
3. The belt's pace change ramps with the deck, so the two are felt as one hill.
4. The model learns kgs (bpm per % per km/h) in place of Kg, split walking /
   running like K. It starts from the ACSM-like 0.35.
5. Simulate learning under pace-with-grade (`HrModelEffortTest`) before
   building.
6. Gate: Montour at zone 4, then Adams 5k (both hold 96–100 % even on the
   guess). Big Loop only after those runs have taught the coefficient, and
   after the owner has seen the HUD on a steep route.

### Phase 4 — pace with the grade, as built (4 Dec 2026; owner approved the 7.0 km/h floor; deployed 4 Dec as `de2bdbb`, run 5, 7 and 11 Dec)

**What runs:**

- While zone targeting drives an ACTIVE walk whose deck a route or guided plan
  is moving (`inclineAuto`), the loop steers a **flat speed** (`zoneFlatKph`).
- The belt is `HillPace.belt(flat, deck grade, running K, running hill cost,
  max auto)`.
- It is re-evaluated every frame, so the pace follows the deck's own 1 %
  steps.
- `ZoneControl` is untouched and sees only the flat speed: `noteSetpoint`,
  `decide`, the waits, the cap, the guard, AT LIMIT.

**`HillPace`** (new, pure):

- v = K × flat ÷ (K + kgs × grade).
- Only at a flat speed ≥ 7.0 km/h.
- Never under 7.0, at most +1.0 on a descent, never over the max auto speed,
  on the board's 0.1 km/h grid inside those limits.
- `HillPace.flat` is the inverse, so switching on or RESUME part-way up a hill
  is not a change of pace.

**The model** (`HrModel`):

- **Running hill cost.** `Stored.kgsRun` (bpm per % per km/h), `confGradeRun`,
  `gradeRunWalks`, persisted as `kgs_run`, `conf_grade_run`, `grade_run_walks`.
  `ZoneControl.Gain.kgsRun` uses it once two running route walks taught it,
  else `PRIOR_KGS_RUN` 0.35.
- **Speed changes judged on the flat speed.** `sample(eventKph)` is fed the
  flat speed while pacing, so a hill's pace change is not a change of speed.
- **Hill cost fitted against the stored gains.** For a walker whose running K
  is learned, it is fitted against the **stored** walking/running K, through
  the stored dynamics: pulse minus the stored K's share, regressed on
  speed × grade.
  - Read through the bank instead, it came back 0.14–0.35 against a true 0.2,
    because the bank's in-run K wanders.
- **While paced, the bank's Kg is held**, and its K learning and speed events
  don't count. A paced walk teaches the hill cost only; flat runs keep
  teaching K.
  - Without this, one simulated Montour run drove Kg under zero and the whole
    walk, K included, was discarded.
  - Separately, the K learned on paced runs read 5.1–9.8 against a true 8.1.

**Tests** — 156 unit tests pass (Gradle in docker, `testDebugUnitTest`), and
`tools/ui-test.sh all` passes. `HillPaceTest` pins:

- the formula, the floor, the descent and ceiling caps, the grid;
- the inverse;
- the prior until two runs; persistence; the merge;
- **closed loop**, the console's classes wired as `MainActivity` wires them,
  on `OwnerHeart.dec()` with a speed-scaled hill cost of 0.2 / 0.35 / 0.5:

| | Montour, Adams 5k | Big Loop |
|---|---|---|
| In zone 4, Jeff's model, hill cost on the prior | 95–100 % | 82–99 % |
| Lowest / highest belt | 8.5 / 12.1 km/h | 7.0 / 12.1 |
| Highest reading | 169–171 | 169–172 |
| Loop's own moves | 7–9 | 9–13 |

- **Learning.** Over six alternating route runs the stored hill cost settles
  at 0.20 / 0.34 / 0.47 for hearts at 0.2 / 0.35 / 0.5. Walking and running K
  are untouched.
- **One run alone is noisy.** It reads the heart's distance from the prior
  about 1.5× over; the stored dynamics are slower than this heart. That
  settles over runs because each is paced by the last.

**The logs:**

- `zone: pacing with the grade — flat … (belt … at …%)` when it starts, and
  `… off` when it stops.
- `zone: speed -> F km/h flat, belt B at G% — why` for the loop's own moves.
- `zone: hill pace -> B km/h at G% (flat F)` for each pace change.
- The end-of-walk line adds `running hill X (s, events)`.

**`SAFETY.md`** says what the pace changes do and their bounds. It also no
longer says the loop waits "fifteen to thirty seconds" (a leftover from before
25 Nov).

**Not built, and dropped by the owner on 11 Dec 2026:** a target zone in
custom-run setup (4b), and any HUD sign of the pacing beyond the belt speed
itself. Neither is to be built.

**Gate, when deployed:**

1. Montour at zone 4.
2. Then Adams 5k.
3. Big Loop only after those have taught the hill cost.

Watch for:

- the pace changes in the log;
- no "taken over by hand" after any of them;
- the belt never under 7.0;
- the loop's own moves near a flat run's 8;
- the end-of-walk line's running hill cost.

**Deployed 4 Dec 2026 19:30** (`de2bdbb`) on the owner's go-ahead.

- **Before installing:** backup `.stride-data-20261204-192738.tar`; 156 unit
  tests and `tools/ui-test.sh all` passed.
- **After:** clean start, board idle, both walkers intact.
- **Capture:** restarted until Sun 13 Dec 18:00 (PID 3969650).
- **Owner's plan (no Big Loop):**
  - run 1 Adams 5k this weekend;
  - run 2 Montour Trail 5k on Mon 7 Dec;
  - run 3 Adams 5k on Fri 11 Dec, the first paced by the owner's own hill
    cost.
- Each run at zone 4 from the usual 9.7 km/h start, with the watch connected
  before START and the incline left alone.

### The route runs on pace with the grade (owner: 5, 7 and 11 Dec 2026)

Three zone 4 runs, each the usual shape: 4.8 km/h warm-up, 9.7 by hand at
60–64 s, zone 4 switched on, max auto 12.1 km/h (7.5 mph, off the 0.1 grid).
The console ran `ecffe0e` (HIIT, deployed 6 Dec) for runs 2 and 3, and
`85818b9` for run 1. Its zone, pacing and model code is `de2bdbb`'s,
unchanged. Captured by `stride-logcap.sh`: 1 Hz trace, no gap over 3 s. The
capture was stopped 11 Dec 10:30, after the last run. Times are seconds from
"workout chosen". Zone 4 is 156–167, hold band 158–165, aim 161.5 (logged as
162).

**Run 1, Adams 5k, Sat 5 Dec** (10:47; watch from the first second; zone 4 on
at 66 s, level 95; paced by the textbook hill cost 0.35):

| t | → flat km/h | belt at | level | move | wait |
|---|---|---|---|---|---|
| 219 | 11.6 | 12.1 at −2.0 % | 141 | +1.0 (cap) | first move, 152 s after the hand change |
| 319 | 12.1 | 12.1 at −1.0 % | 148 | +0.5 (max auto) | 100 s, levelled |
| 760 | 11.6 | 12.1 at −1.0 % | 165 | −0.5 | 440 s, back out of the band |
| 860 | 11.0 | 12.0 at −2.0 % | 166 | −0.6 | 100 s, back out of the band |
| 960 | 10.3 | 9.0 at 3.0 % | 166 | −0.7 | 100 s, back out of the band |
| 1370 | 10.8 | 10.3 at 1.0 % | 158 | **+0.5** | 410 s, back out of the band (below) |
| 1652 | 10.3 | 9.4 at 2.0 % | 165 | −0.5 | 282 s, back out of the band |

The cool-down was at 1727 s. The +0.5 at 1370 s is the first upward trim in
any zone 4 run. It came after the course's long descent (1260–1330 s,
−3 %), when the level fell to 157.9.

**Run 2, Montour Trail 5k, Mon 7 Dec** (07:14; watch from 46 s; zone 4 on
at 69 s, level 89; 0.35, because one run had taught 0.48 and two are needed):

| t | → flat km/h | belt at | level | move | wait |
|---|---|---|---|---|---|
| 206 | 11.4 | 10.6 at 1.5 % | 130 | +1.0 (cap) | first move, 136 s after the hand change |
| 306 | 12.1 | 11.8 at 0.5 % | 136 | +0.7 (max auto) | 100 s, levelled |
| 450 | — | — | 149 | **AT LIMIT** | |
| 999 | 11.6 | 11.3 at 0.5 % | 165 | −0.5 | 693 s, back out of the band |
| 1106 | 11.1 | 10.3 at 1.5 % | 165 | −0.5 | 107 s, back out of the band |
| 1364 | 10.6 | 10.9 at −0.5 % | 165 | −0.5 | 257 s, back out of the band |
| 1557 | — | — | 163 | **the owner's speed keys**, 10.6 → 11.3 → 12.1 (later 12.9) | |

The keys were pressed 35 s after the last pace change, with no deck move
near them and about 500 m left: a finishing push, not a false takeover. The
cool-down came at 1672 s.

**Run 3, Adams 5k, Fri 11 Dec** (07:12; watch from 51 s; zone 4 on at 90 s,
level 117), **the first run paced by the learned hill cost (0.45, from two
runs)**:

| t | → flat km/h | belt at | level | move | wait |
|---|---|---|---|---|---|
| 214 | 11.9 | 12.1 at −0.5 % | 139 | +1.0 (cap) | first move, 123 s after the hand change |
| 314 | 12.1 | 12.1 at −1.0 % | 144 | +0.2 (max auto) | 100 s, levelled |
| 466 | — | — | 158 | **AT LIMIT** | |
| 841 | 11.6 | 12.1 at −2.0 % | 165 | −0.5 | 526 s, back out of the band |
| 962 | 11.1 | 9.3 at 3.0 % | 165 | −0.5 | 120 s, back out of the band |
| 1072 | 10.6 | 11.6 at −2.0 % | 165 | −0.5 | 110 s, back out of the band |
| 1349 | — | — | 162 | **the owner switched to zone 5** (168–180) | |
| 1369 | 11.6 | 10.9 at 1.0 % | 162 | +1.0 | first move in zone 5 |
| 1486 | 12.1 | 12.1 at −1.0 % | 170 | +0.5 | 117 s, levelled |

The cool-down came at 1679 s. The run's 176 and 179 came at the end of zone
5 and 12 s into the cool-down, as the heart caught up. **Zone 4 ended at
3.95 km**, so run 3 is a zone 4 run for 21 of its 27 minutes.

**Side by side**, with the flat December runs (figures while zone 4 is
targeted and the loop has the belt):

| | Adams 5 Dec | Montour 7 Dec | Adams 11 Dec | flat runs 30 Nov / 3 Dec / 4 Dec |
|---|---|---|---|---|
| Paced by hill cost | 0.35 (prior) | 0.35 (prior) | **0.45 (learned)** | — |
| Zone 4 (30 s level ≥ 156), after switch-on | 351 s | **640 s** | 336 s | 456 / 336 / 384 s |
| Highest 30 s level (ceiling 167) | **166.5** | **165.7** | **170.1** for 43 s; 166.6 otherwise | 166.8 / 168.2 / 167.3 |
| Highest reading | 167 | 166 | 171 | 167 / 169 / 168 |
| Mean level once in the zone | 162.8 | 162.7 | 163.0 | 163.1 / 163.7 / 163.1 |
| In zone 4 once there | 100 % | 100 % | 95 % | — |
| Loop's own moves | 7 | 5 (to the keys) | 5 (to zone 5) + 2 in zone 5 | 8 / 8 / 8 |
| Pace changes with the deck | 64 | 38 | 57 (zone 4 and 5) | — |
| Belt while paced | 9.0–12.1 | 9.7–12.1 | 8.9–12.1 | — |
| AT LIMIT / NO RESPONSE | none / none | 1 / none | 1 / none | 2 / 0 / 0, no NO RESPONSE |

**Run 3's 170.1 is a transient, not a hill.** On a −2 % stretch at a steady
11.6 km/h, the pulse went 165 → 170 in about 10 s, then back to 164 within
30 s on the flat. No belt change explains it. It is the same kind of event
as 3 Dec's +3 bpm excursion and 28 Nov's zone 5 jump, and the refit heart
has none of them.

**Montour's slow arrival (640 s) is the heart that morning, not the
pacing.** Baseline 54.5 bpm in the refit, the lowest of the six runs (the
others 59–66), and the loop was at the max auto speed from 306 s. Simulated
on that day's heart, it is 551–566 s.

**How zone 4 held on the climbs.** Mean 30 s level by the deck's grade, once
in the zone:

| | descent | flat (±0.25 %) | 0.5–1.5 % | ≥ 2 % | highest on a ≥ 2 % climb |
|---|---|---|---|---|---|
| Adams 5 Dec (0.35) | 162.8 | 161.5 | 161.7 | 164.5 | 166.5 |
| Montour 7 Dec (0.35) | 165.2 (47 s) | 161.9 | 163.7 | 161.8 | 165.1 |
| Adams 11 Dec (0.45) | 163.6 | 164.8 (the transient) | 161.0 | 163.3 | 166.6 |

- **No climb took the level over the ceiling on any run**, and the mean on
  the climbs (161.8–164.5) sat where the flat runs held the whole zone
  (163.1–163.7).
- On 5 Dec, paced by the prior, the ≥ 2 % climbs ran about 3 bpm above the
  flat. On 11 Dec, paced by the learned 0.45, they ran at or under the flat
  and the descents (163.3 against 164.8 and 163.6; the flat figure carries
  the transient). The learned figure slows the climbs a little more, as it
  should.
- **The descents ran at the +1.0 cap** (−3 % at 11.6 on a 10.6 flat speed)
  and held 160–164.

#### Gate items

| Item | Result |
|---|---|
| Pace changes logged | **Pass.** `pacing with the grade`, `hill pace -> …` (159 across the three runs), `speed -> F flat, belt B at G%` on every loop move. |
| Belt never under 7.0 while running | **Pass.** Lowest 8.9 km/h (11 Dec, 3 % at a 10.6 flat speed). |
| Never more than 1.0 over the flat speed on a descent | **Pass.** At most exactly +1.0, e.g. 11.3 on a 10.3 flat speed at −2 %. |
| Never over the max auto speed | **Pass.** 12.1 at most. The only faster belt was the owner's own keys on Montour. |
| Every pace line is `HillPace`'s formula | **Pass.** All 159 match `HillPace.belt(flat, grade, 7.2, kgs, 12.1)` to the log's 0.1 rounding. The five that differ by 0.1 are flat speeds off the 0.1 grid, logged rounded (12.07 as 12.1). |
| No false "taken over by hand" after a pace change or a deck move | **Pass.** The trace's `auto` stayed true through 159 pace changes and every deck move. The one takeover (Montour, 1557 s) was the owner's keys, 35 s after a pace change. |
| Loop's own moves near a flat run's 8 | **Pass.** 7, then 5 in the 25 min before the keys, then 5 in the 21 min of zone 4. |
| End-of-walk running hill cost | **Pass.** Per run 0.48 (646 s, 24 events), 0.43 (534 s, 18), 0.56 (527 s, 26). |
| Merges persisted | **Pass, all three** (run 3 read off the console 11 Dec 14:12: hill 0.516, grade_run_walks 3). Run 2 started from 0.48 (1 run) after a power cycle and the 6 Dec reinstall. Run 3 started from 0.45 (2 runs) after four days of power cycles. Run 3's merge (0.52, 3 runs) is logged, and the next walk's start line or a read of `shared_prefs` will show it. The console was off at analysis time. `stride-logs/read-prefs-when-on.sh` copies `shared_prefs` the next time it is on, until 13 Dec 18:00. |
| gradeRunWalks reached 2, so run 3 used the learned figure | **Pass.** Run 3 logs "hill 0.45 bpm per % per km/h", and its pace lines match 0.45, not 0.35. |
| Paced runs leave K alone | **Pass, by design.** Walking 9.6 and running 7.2 after all three. The logged `walks` and `runWalks` stay 6 and 2, because those count only walks that taught speed. `gradeWalks` and `gradeRunWalks` counted 1 → 2 → 3. |

**The merges:**

| | walk's K (bank) | running hill cost (s, events) | stored before → after |
|---|---|---|---|
| 5 Dec | 7.8, rms 1.5 | 0.48 (646 s, 24) | 9.6/run 7.2, no hill → hill **0.48** (1 run), 6 walks (2 running, 1 with hills) |
| 7 Dec | 7.7, rms 0.9 | 0.43 (534 s, 18) | → hill **0.45** (2 runs), 2 with hills |
| 11 Dec | 8.7, rms 1.5 | 0.56 (527 s, 26) | → hill **0.52** (3 runs), 3 with hills |

#### The heart refitted, with a hill cost (`OwnerHeart.routes`)

The six zone 4 runs (the three flat and the three route runs) were fitted
jointly, open-loop on each day's real belt and deck. Each heart starts
settled at 4.8 km/h at "workout chosen", as the replays do, and is scored
on the 1 Hz readings from 90 s. The structure is `OwnerHeart` plus a
speed-scaled hill term (`kgPerKph`). Walking K is held at 9.4 and the fast τ
at 25/30. Running K, slow share, slow τ and the hill cost are shared, and
each day has its own baseline and drift. The dead time was profiled.

- **Hill cost 0.40 bpm per % per km/h**, running K 6.8, θ 23 s, slow share
  0.67, slow τ 197 s.
- 1.4–1.9 bpm rms per run (flat runs 1.41 / 1.58 / 1.50; routes 1.54 /
  1.86 / 1.85).
- Without a hill term the route runs fit at 2.3 rms.

Profile over the hill cost, rms with everything else refitted:

| hill cost | 0 | 0.2 | 0.3 | 0.35 | **0.40** | 0.45 | 0.52 | 0.6 | 0.7 |
|---|---|---|---|---|---|---|---|---|---|
| all six, running K free | 2.09 | 1.79 | 1.68 | 1.65 | **1.64** | 1.66 | 1.71 | 1.83 | 2.02 |
| all six, running K pinned at 7.2 | 2.26 | 1.86 | 1.72 | 1.68 | **1.66** | 1.67 | 1.73 | 1.84 | 2.03 |
| routes only, running K free | 2.29 | 1.88 | 1.72 | 1.68 | **1.67** | 1.71 | 1.83 | 2.05 | 2.39 |

- **Learned 0.52 against fitted 0.40.** The profile is flat from 0.35 to
  0.45, and 0.52 is about 4 % worse. The textbook prior was nearly as good
  as the fit.
- On a paced run the belt speeds up exactly as the deck tips down, so K and
  the hill cost trade off. What sizes the pace is their ratio. With the
  console's K 7.2 the best hill cost is still 0.40.
- **Fitted up and down apart**, climbs come back cheaper than descents
  (0.23 / 0.56). No physiology supports that, and the gain is only 0.06 bpm
  rms. It stays symmetric.
- **Running K 6.8 here against `dec()`'s 8.1.** It comes with a shorter slow
  tail (197 s against 286), the same trade as before. The stored 7.2 sits
  between them.
- **The learner reads this heart right.** Run in simulation on it, the
  console's learner reads 0.34–0.46 per run and stores 0.39 after six runs.
  The real runs read 0.48, 0.43 and 0.56. **The real heart's climbs cost a
  little more over a run than any one-term model says**: transients like 11
  Dec's, and a quicker start up a climb than the fitted lag. The learner sees
  that; the refit averages it out.

#### Replays (`ZoneRouteReplayTest`)

Each run closed-loop on `OwnerHeart.routes` with that day's baseline and
drift and the console's stored model of the morning. The real hand step,
switch-on, deck (1 % per 1.5 s, distance from 60 s), keys and zone 5 are all
replayed. 4 seeds; seed 1 shown:

| | real moves (s → flat km/h) | replayed | to zone real / sim | highest real / sim |
|---|---|---|---|---|
| Adams 5 Dec | 219 ↑11.6, 319 ↑12.1, 760, 860, 960 ↓10.3, 1370 ↑10.8, 1652 ↓10.3 | 246 ↑11.6, 346 ↑12.1, 722, 822, 1014 ↓10.4 | 351 / 356 s | 166.5 / 166.8 |
| Montour 7 Dec | 206 ↑11.4, 306 ↑12.1, AT LIMIT 450, 999, 1106, 1364 ↓10.6 | 249 ↑11.4, 350 ↑12.1, AT LIMIT 451, 1073, 1173, 1479 ↓10.5 | 640 / 551 s | 165.7 / 165.8 |
| Adams 11 Dec | 214 ↑11.9, 314 ↑12.1, 841, 962, 1072 ↓10.6; z5 1369 ↑11.6, 1486 ↑12.1 | 263 ↑11.9, 440 ↑12.1, 812, 925, 1025 ↓10.6; z5 1369 ↑11.6, 1469 ↑12.1 | 336 / 371 s | 170.1 (transient) / 166.2 |

Move sizes match to 0.1 km/h, and the trims land within 30–110 s.
**The controller does on the routes what the simulation said it would.**
The upward trim at 1370 s on 5 Dec is the one move a replay does not make:
the real level dipped further after the long descent than the refit's does.

**Pacing by the learned 0.52 against the fitted 0.40**, on the heart with
0.40 (4 seeds, 11 Dec baseline):

| route | paced 0.35 | 0.40 | **0.52 (stored now)** | 0.65 |
|---|---|---|---|---|
| Adams 5k: in zone / highest / lowest belt | 100 % / 166.4 / 8.6 | 100 % / 166.0 / 8.6 | 100 % / 165.9 / 8.4 | 100 % / 166.2 / 8.0 |
| Montour: in zone / highest / lowest belt | 100 % / 166.9 / 8.8 | 100 % / 166.5 / 8.8 | 100 % / 166.1 / 8.7 | 100 % / 167.1 / 8.6 |
| Big Loop: in zone / s over 167 / lowest belt | 92 % / 109 s / 7.0 | 95 % / 64 s / 7.0 | **100 % / 0 s / 7.0** | 80 % / 127 s / 7.0 |

- **On the gentle routes the coefficient does not matter**, anywhere from
  0.35 to 0.65.
- **On Big Loop the stored 0.52 is the best of the four**: it slows the 7 %
  climbs a little sooner than the heart's own figure, which pays for the
  slow tail. **The learned figure needs no correction.**

#### One thing that should change: a paced run can be thrown away whole

On a paced run the bank still updates its K on the loop's own moves. It also
updates its Kg whenever a level stretch lets the pacing lapse, so its members
wander. On Montour in simulation the best member's K ran −11 to 14 and its Kg
up to 19.

By design, none of that is merged from a paced walk. But `endOfWalk` still
**refuses the whole walk when the bank's best member is out of bounds**, and
weights it by the bank's rms. The hill cost comes from the separate fit
against the stored gains, which does not wander. It is lost with the walk.

All three real runs merged (bank rms 0.9–1.5). In simulation, on Montour at
7 Dec's heart, over 16 seeds:

| | as built | hill-only merge (proposed) |
|---|---|---|
| Adams 5k, loop to the cool-down | 0 discarded | 0 |
| Montour, loop to the cool-down | **5 discarded**, 2 more at under half weight | 0 |
| Montour, keys at 1557 s as walked | **6 discarded**, 1 at under half weight | 0 |

**Approved by the owner, built and deployed 11 Dec 2026** (the
rule as proposed):

- A walk paced to the grade (no speed events counted) merges its running
  hill cost on the hill fit's own gate: 3 grade changes at running speed,
  60 learning seconds, inside 0–1.5.
- It does so at full weight, whatever the bank's fit says.
- Everything else merges as now.

Over six successive simulated runs the stored figure is identical to the
built merge's wherever the bank held (0.39 after six). It keeps the runs the
bank loses. Simulated in `ZoneRouteReplayTest`, "a paced run discarded by the
bank, and a hill-only merge" as proposed; now `ZoneRouteReplayTest`, "a
paced run is not thrown away by the bank", and `HillPaceTest`, "a hill cost
fitted against the stored gains is kept when the bank's fit is refused".

**As built** (`HrModel.endOfWalk`, `Estimate.hillFromFit`):

- A running hill cost from the fit against the stored gains merges on its
  own gate, even when the bank's fit is refused. It counts as a walk with
  hills (`gradeWalks`, `gradeRunWalks`) and moves nothing else.
- It is weighted by its own grade events, not by the bank's rms.
- A hill cost read by the bank (running K not yet learned) is refused with
  the bank, as before.
- With this, 0 of 16 simulated Montour runs are discarded (5 of 16 before,
  6 with the keys). The six-run learning figures are unchanged (0.20 / 0.34 /
  0.47 for hearts at 0.2 / 0.35 / 0.5).
- 183 unit tests and `tools/ui-test.sh all` pass; the debug APK builds.
- **Deployed 11 Dec 2026 14:20** on the owner's go-ahead.
  - Backup first: `.stride-build/stride-data-20261211-142012.tar`.
  - The installed APK's md5 matches the build (e694bf2e…). Clean start,
    board idle.
  - After the install Jeff's model reads K 9.6, running 7.24, hill 0.516
    from 3 runs. That confirms run 3's merge; the same values were read
    before the install, by the waiter at 14:12. Lauren is intact, with no
    model.

**Cosmetic, not proposed for its own sake:** `AT LIMIT at 11.1 km/h … (max
auto 12.1)` logs the belt on the hill, not the flat speed that is at the max.
It is worth fixing in passing if `driveZone` is touched.

#### Phase 4: where it stands

- **4c, routes, pace with the grade: proposed closed.** Every gate item
  passes. Zone 4 held on the climbs as on the flat. The learned hill cost is
  in use and needs no correction. Big Loop was left out by the owner's
  choice.
- The hill-only merge above is a robustness fix to learning, not to the
  zone hold. The owner approved it on 11 Dec, and it was deployed at 14:20.
- **4b (a target zone in the custom-run setup) and a HUD sign while pacing:
  dropped by the owner on 11 Dec 2026.** The zone stays switched on by hand
  after the warm-up, and the belt's own speed is the only sign of the pacing.
  With 4c proposed closed, **phase 4 is done; phase 5 is next.**
