# Predictive heart-rate zone control — plan

**Branch:** `hr-predictive-zones` (off `heart-rate-zones` at `df20a1a`)  
**Started:** 24 November 2026  
**Status:** Phase 1 built, deployed, walked three times (24 Nov 2026); gate not
passed as written, and phase 2 redesigned on the owner's decision. The owner's
25 Nov run is analysed below. **Phase 2 built, unit-tested and deployed (25
Nov 2026, 09:59, commit 49fd3fb) on the owner's go-ahead. First walk 28 Nov
2026 (zone 4 then zone 5 on a run): the core behaviours pass; the override,
RESUME, strap, safety-key and max-auto-speed items were not exercised. See
"The 28 November run" under phase 2.**
Backup taken first: `.stride-build/stride-data-20261125-095841.tar`. Jeff's
max HR stays 180 (owner, 25 Nov). See "Phase 2 — as built".
**Phase 3 (retune, walking/running K, routes teaching Kg) deployed by 28 Nov
2026 (`f1fae7a`) and run three times at zone 4 (30 Nov, 3 Dec, 4 Dec): every
gate item that could be exercised passes, no retune needed. Proposed closed,
with "a route teaches Kg" carried into phase 4's gate because no route has been
walked with a pulse since. See "The December zone 4 runs".**
**Phase 4 of `heart-rate-zones`, pace with the grade (`de2bdbb`), run on three
routes at zone 4 (Adams 5k 5 Dec, Montour 7 Dec, Adams 5k 11 Dec): every gate
item passes, zone 4 held on the climbs as on the flat, merges persisted,
and route runs teach the hill cost (stored 0.52 after three; the joint refit
says 0.40, and pacing by 0.52 is as good or better). Proposed closed, with
one learning fix approved and built 11 Dec (a paced walk could be thrown away whole). See "The
route runs on pace with the grade (December 2026)" below.**

## Context

Zone targeting (`ZoneControl.kt`, phase 3 of `heart-rate-zones`) decides
each move from the heart rate as it is now. Every 20 s it compares a
10 s mean pulse with the target zone and steps the belt by 0.2 km/h for
each zone of distance, up to 0.6 km/h. HR takes about 30–90 s to answer a
change in speed. So while the walker is below the zone the loop keeps
adding steps (up to 1.8 km/h a minute) before the heart has answered any
of them. By the time HR enters the zone, the belt is far faster than the
zone needs. HR then keeps climbing through the zone, and the loop only
starts braking once the averaged pulse is already above the top.

That is the owner's complaint: near-sprint speeds on the way up, then a
late overshoot past the zone maximum. The 23 Sept retune (proportional
step) made the climb faster and the overshoot worse.

**Goal:**
- Act on where HR is *going*, not where it is.
- Base that prediction on a model of each walker's own heart.
- Learn the model on the console from every run, and let it mature
  across runs.

**Owner decisions (24 Nov 2026):**
- **Aim at the zone middle.** The whole zone is the hold band. This
  reverses the 23 Sept "stop at the boundary" decision on purpose.
- **A per-walker "max auto speed" ceiling.** Shows AT LIMIT when reached.
- **No Home Assistant or CSV pipeline.** The model is built and kept on
  the treadmill, per walker, from data gathered during each run.

**Working agreement (from `claudeDesign/HEART_RATE_ZONES.md`):**
- Work in phases.
- Walk each phase on the treadmill before starting the next.
- Commit messages are prose, give the reasoning, and say what was tested.
- Run `tools/ui-test.sh all` before every deploy.
- All judgement about when the belt moves stays in pure, unit-tested
  Kotlin.

## Branch

```sh
cd /data/docker/testing/strideApp-main
git switch -c hr-predictive-zones heart-rate-zones   # local == origin, df20a1a
```

The branch comes off `heart-rate-zones`, not `main`, because zone
control exists only there. Phase 4 of that plan (zone presets) is paused
until this lands, so it reuses the new controller. Add a "Predictive
control" section to `claudeDesign/HEART_RATE_ZONES.md`, and point
`CLAUDE.md` "Active work" at this branch.

---

## The model

The per-walker model is a heart that responds to belt speed after a
delay (first-order plus dead time), with incline as a second input:

`HR[k+1] = a·HR[k] + b·kph[k−d] + g·grade[k−d] + c`

This is evaluated at 1 Hz, using the 1 s mean of the 5 Hz poll.

| Parameter | Meaning | Kept where |
|---|---|---|
| τ = −1 s / ln a | how fast HR responds (separate τ_up and τ_down) | **persisted per walker** |
| K = b / (1−a) | bpm per km/h at steady state | **persisted per walker** |
| Kg = g / (1−a) | bpm per % grade | **persisted per walker** |
| θ = d seconds | dead time, including watch Bluetooth latency | **persisted per walker** |
| c (offset) | today's baseline: fitness, fatigue, caffeine, drift | **this walk only**, re-learned each run |

### How it learns during a run (`HrModel.kt`, pure)

- **Fitting method:** recursive least squares (RLS), with a forgetting
  factor of about 0.995 (an effective memory of a few minutes), so
  cardiac drift is absorbed into c.
- **Dead time:** a small bank of RLS fits runs side by side at
  d ∈ {0, 5, 10, 15, 20, 25} s. The one with the lowest residual
  supplies θ.
- **When it learns:** only when there is a real pulse (0 = no reading,
  the console-wide rule), the belt is moving, and the speed or grade has
  actually changed recently. A long steady stretch teaches nothing about
  gain, and RLS goes unstable without changes in its inputs. Each
  speed change, manual or automatic, counts as one learning event.
- **Priors:** the stored walker model, or textbook defaults for a new
  walker or guest (K≈8 bpm per km/h, τ≈45 s, θ≈10 s). The fit starts
  from the prior, so early predictions are sensible.
- **Bounds:** K 3–20, τ 15–150 s, θ 0–25 s. Out-of-range fits are
  discarded, never clamped into use.

### How it matures across runs

At the end of a walk, in `resetSession` / summary:
- If the walk contained at least N learning events (about 3 speed changes
  with HR present), merge the walk's estimate into the stored one.
- **Merge rule:** a weighted average.
  - weight = this walk's confidence (learning events, fit residual)
    against the stored model's accumulated confidence.
  - The stored confidence is capped, so the model still adapts as
    fitness changes over months and is never frozen.
- Stored in `Settings.Person` as a few numbers, plus `hrModelWalks`
  (number of walks merged) and `hrModelConfidence`.
- This is a summary, not a time series, so the "HR trace stays in
  memory" decision is untouched.
- **Guests:** learn during the walk, never persist.
- **Settings UI:** in the "Who walks" card, show "Heart-rate model:
  learned from N walks" and a **Reset** button. Reset is refused while
  the belt is moving, like `setPersonMaxHr`.

---

## Phase 1 — Simulator, model and predictor (watch-only: belt behaviour unchanged)

### `HrPlant` (test source)

A simulated heart: FOPDT with separate τ_up and τ_down, dead time, an
incline term, about ±3 bpm noise, slow drift and scripted dropouts.
- Presets: nominal, slow/fast, and low/high gain.
- `ZoneControlTest.walk()` feeds pulse as a function of time only, so it
  can't show overshoot. The plant closes the loop.

### Characterisation test

Run today's `ZoneControl` against `HrPlant` and confirm it reproduces the
complaint: peak speed far above what the zone needs, and HR peaking above
the ceiling. Kept as the "before" metrics.

### `HrModel.kt`

The RLS bank, priors, bounds, learning gate, and the end-of-walk merge.

### `HrPredictor.kt`

Drives the model forward from the walker's commanded-speed history:
- `predictedEq()` is the HR the current speed and grade will settle at.
  It is the measured HR plus the response still "in the pipe" from
  changes already made, so model error is corrected by the measured term.
- `predictedAt(horizonSec)` is the HR at a given horizon.
- No reading means "cannot predict", the same rule as
  `HrZones.zoneOf() == -1`.

### Wiring (shadow)

- `MainActivity.driveZone()` / the poll loop feeds the model on every
  walk with a pulse, zone targeting on or off. Manual walks teach it
  too.
- Logs `zone: model K=… τ=… θ=… eq=… now=…`.
- Puts `hrPredicted` on the frame, so the HUD can draw it in Phase 2.
- The old controller still drives the belt.

### Persistence

- `Settings.Person` fields and the end-of-walk merge.
- Logs the before/after model at the end of each walk.

### Tests

- **Model recovery:** RLS recovers K, τ and θ of every `HrPlant` preset
  within tolerance from a scripted walk with 3–4 speed steps.
- **No learning from bad data:** none from a flat walk, none from
  dropouts.
- **Merge:** converges over simulated walks and still adapts when the
  plant changes.
- **Guests** are never persisted.
- **Predictor accuracy:** after about θ+τ/2.

### Walk gate

2–3 normal walks with the watch on, with a few deliberate speed changes.
- logcat shows the model converging to stable K, τ and θ.
- Settings shows "learned from N walks".
- The logged `eq` leads the actual pulse and lands within a few bpm of
  where it settles.

### Phase 1 — as built (24 Nov 2026)

**Files:**
- `HrModel.kt`, `HrPredictor.kt`: new.
- `Settings.Person.hrModel`, with `hrModelJson`/`hrModelFrom` and `setHrModel`.
- `Snapshot.hrPredicted`.
- `MainActivity.feedHrModel` / `mergeHrModel` and `Bridge.resetPersonHrModel`.
- The "Heart-rate model" row in the person editor.

**Tests:** `HrPlant`, `HrModelTest` (12), `HrPredictorTest` (5) and
`ZoneControlPlantTest` (3). 99 tests in all, passing.

**Where the build differs from the plan above, and why:**

1. **The fit is a bank of fixed-pole filters, not RLS over `a` and `b`.**
   - It is the same FOPDT model and the same persisted parameters.
   - Equation-error RLS on `HR[k+1] = a·HR[k] + …` is biased when `a` is
     about 0.98 and the pulse is noisy. It reports a heart that is too
     quick, which is the dangerous error for phase 2.
   - So every (τ_up, τ_down, θ) on a grid runs its own speed and grade
     filters. RLS fits K, Kg and c inside each one, where the fit is
     linear and unbiased. The member with the lowest a-priori residual
     supplies τ and θ.
   - The grid is about 700 members of 4×4 RLS, run at 1 Hz.
   - A side benefit: dropouts are free. The filters run on belt speed,
     which is always known, so only the learning pauses.
2. **A per-walk drift term (bpm/min) sits beside c.** Without it, cardiac
   drift biased every τ_up and θ short.
   - The simulated heart drifted 0.15 bpm/min, and the fit returned
     τ_up 40 for 45, 68 for 80, and 88 for 120.
   - A noiseless, driftless heart was recovered exactly, and so was a
     noisy heart without drift.
   - Like c, the drift term is never stored.
3. **The best member overall is chosen, and then checked against the
   bounds.** Choosing the best in-bounds member instead is clamping by
   another route: a heart with K = 25 came back as 19.5.
4. **Learning starts once the belt has moved for 60 s.** The step from
   standing to walking is not the linear response the model describes.
5. **Events.** A change only counts as a learning event after 30 s of
   learning with a pulse behind it. Changes inside that window merge, so a
   run of SPEED+ presses is one event.
   - **Under the phase 3 loop's 20 s steps, an automatic ramp counts as one
     event.** Manual changes are what the walk gate needs.
   - Each parameter is merged only by the events that can teach it:
     - up changes teach τ_up;
     - down changes teach τ_down;
     - grade changes teach Kg.
6. **The model learns from the setpoint, not from `beltKph`.** The board
   reports 0.00 for its actual speed, and the odometer estimate wanders
   when the deck tilts.
7. **Kg prior is 3 bpm per %, bounded 0–12.** The plan gave no figure for
   either.

**The characterisation found something the plan did not expect.** The
phase 3 loop does **not** reproduce the complaint on the textbook heart (τ
45 s, θ 10 s):
- it overshoots the speed by about 0.5 km/h;
- the pulse stays under the ceiling;
- this matches the 23 September walk.

A sweep found the complaint appears from about τ 90 s and θ 20 s upwards.
`HrPlant.sluggish` (τ 120/90 s, θ 20 s) is therefore the "before" heart:
- 3.5 km/h, zone 1 → target 3;
- peak 8.1 km/h, against the 6.4 km/h the zone needs;
- pulse peaks at 155 against a ceiling of 153.

`ZoneControlPlantTest` pins this, and also pins that the textbook heart does
*not* overshoot. **Phase 2 has to be tuned on the slow presets, not the
nominal one.** The first walk logs will show which τ the owner really has.

**Known limit:**
- τ resolves to the nearest grid step, and on fast hearts the fit tends to
  land one step short (40 for 45).
- The heart that matters, the sluggish one, is recovered exactly: 115/88 s
  and θ 20 s, against a truth of 120/90 s and 20 s.
- Phase 2's "should have shown" wait (θ + τ/2) should still carry a margin.
- If the owner's τ exceeds the 150 s bound, every fit is discarded, and the
  log says "(prior)" for the whole walk. That would be the first thing to
  look at.

**Owner walk 1 (24 Nov 2026, 13 min)** — 4.8 km/h, then +1.0, +1.0 and
−1.1 km/h, about 3½ min apart:
- The pulse went 76 → 102 and was **still climbing at 2½ min**.
- It then took 2–3 min to settle after each change. That supports the
  "slow heart" reading.
- The merged model was K 13.7, τ 68/115 s, θ 15 s.
- **K was inflated.** The 60 s start-up gate let the first change land on
  the start-up climb, and the model, seeded at the walking pace, read the
  climb as the step's answer.
- The evidence: `eq` predicted 135 after the second step, and the pulse
  settled at 124.

Two fixes, both in `HrModel`, and the stored model was reset afterwards:
1. **Learning waits** at least 180 s and until the pulse has levelled off
   (30 s means within 2 bpm), or 360 s regardless.
2. **`fromRest`:** MainActivity seeds the speed history at 0, because every
   walk starts from a stopped belt. The start-up climb then becomes an
   expected response rather than an error.

`HrModelTest` recreates the walk from rest:
- the old gate recovered K 9.25 for 8;
- with both fixes it recovers 8.38;
- a change inside the start-up does not count.

**The walk-gate walk is now:** 4 min easy, then up 0.6 mph, up 0.6 mph,
down 0.7 mph, each held 3½ min, ending on the summary screen. About
14½ minutes. Simulation says 3 changes held 3–3½ min recover every preset,
while 4 changes held 2 min read a slow heart as fast.

**Owner walk 2 (24 Nov 2026, 14½ min)** — the same plan as walk 1, after the
fix:
- **Start-up:** 88 → 105, levelled off in about 2 min. Learning began at
  3 min 10 s.
- **First step:** +10 bpm in about 1 min. **Second step:** +10 bpm. **Step
  down:** −8, noisy.
- The watch dropped out for about 2 min after the second step. The model
  handled it correctly: `eq=0`, and learning paused.
- **Merged:** K 8.6, τ 22/30 s, θ 10 s. At walking effort (100–127 bpm) the
  owner's heart is textbook, or quicker.
- The model's K wandered between 12 and 15 during the walk and came back
  to 8.6 only at the end. So `eq` missed the second step by +5 bpm and the
  step down by about −8. **The walk merges its end-of-walk estimate, which
  can be wherever selection last landed.** Watch this.

**What the owner reported about the original overshoot (24 Nov 2026)** —
this changes the design:
- **Switched on at the start of a run:** the worst overshoot, near-sprint.
- **Switched on while in or near the zone:** it overcorrected. This is the
  phase 3 boundary-hunting, which aiming at the zone middle addresses.
- **The specific failure was on the way down.** The pulse rose steadily
  through the run. With zone 4 set, the loop kept cutting pace until the
  owner was almost walking, the pulse then fell well below the zone, and
  the loop ramped back up well past the right pace.
- That is the same step-stacking, downward, at a running effort, where the
  pulse falls slowly after hard work. Cardiac drift made it worse, because
  the pace that holds zone 4 keeps falling as the run goes on.

**Consequences for phase 2:**
1. **The "Anticipatory brake" asymmetry needs the owner's approval before
   it is built.** The plan below lets downward moves be larger or quicker.
   The owner's experience says downward stacking is what failed. The
   default should be the "no new move in the same direction until the last
   one should have shown" rule, applied **both ways**, using τ_down for
   downward moves (walk 1 hinted τ_down > τ_up).
2. **The predictor should include the walk's measured drift** over its
   horizon. Otherwise it reads a creeping pulse as a reason to keep cutting
   pace.
3. **The model needs data at running effort.** Walks 1–2 topped out at
   127 bpm, while zone 4 is a run, and τ_down after a hard effort is what
   decides the downward behaviour. Walk 3 is therefore: 4 min easy, the
   pace for zone 3, a bit more toward zone 4, then one large step down
   (1–1½ mph), held 4 min.
4. **Characterisation:** the "before" test should add the owner's actual
   scenario: target zone 4 set while above it, with drift. That should be
   on a plant whose τ_down grows with effort, once walk 3 says by how much.
   On walk 2's heart, the from-rest start does **not** reproduce the ramp
   in simulation: it peaks at 9.4 km/h against 9.0 needed, under the ceiling.

**Owner walk 3 (24 Nov 2026, 15 min, running effort, pulse up to 151)**:
- **Start-up:** quick. About 104 within 1 min.
- **After the last step up,** the pulse **climbed steadily for about 2½ min**
  (132 → 150). That is far slower than walk 2's one-minute answers at
  walking effort.
- **The large step down:** the pulse **held at 150 for about 40 s, then fell
  only to about 138 over 2 min, and stayed there.** A long delay, and a
  small, slow recovery.
- **The fit flapped through the walk:**
  - K from 3.3 to 14.3, τ from 15 to 150 s, θ from 0 to 25 s;
  - it fell back to the prior several times, when the best member was out
    of bounds;
  - rms 2.7, against 1.7 for walk 2.
- **End-of-walk estimate:** K 10.5, τ 150/68 s, **θ 0**. θ 0 is implausible
  against the visible 40 s delay, and τ_up sat on its 150 s bound.
- **Merged into the stored model:** K 9.6, τ 99/55 s, θ 5 s. That is an
  average of a walking heart (τ 22) and a running one (τ ≥ 150), and it
  describes neither.
- **`eq`** led every change, but missed by 12–19 bpm at running effort.

**Phase 1 gate: not passed as written.**

| Check | Result |
|---|---|
| Settings shows "learned from N walks" | Yes (2). |
| `eq` leads the pulse | Yes. |
| `eq` lands within a few bpm | 5–9 bpm off at walking effort, 12–19 off at running. |
| Stable K, τ, θ | No. Walking (K 8.6, τ 22/30 s, θ 10 s) and running (K ~10, τ ≥ 150, long delay) are **different regimes**, not noise. |

This is the phase's real finding:
- **One set of linear first-order numbers per walker does not describe this
  heart** across walking and running.
- K is roughly consistent (8.6–10.5), and is the one trustworthy output.
- τ and θ depend on effort. Above about 130 bpm the slow component
  dominates, and recovery is slow and incomplete. That matches the
  owner's downward-overshoot report exactly.

More walks of the same kind would not fix this. Phase 2's design has to
change. See the owner's decision, to be recorded here.

**What to look for in logcat** (`logcat -d -s Stride:I | grep 'zone: model'`):
- every 10 s: `zone: model K=… τ=up/down θ=… Kg=… eq=… now=… events=… learning=…s`;
- `(prior)` until 60 s of learning;
- one `zone: model end of walk …` line when the summary appears, with the
  stored model before and after, or the reason it was not merged.

**The 25 November run (owner, 37 min, no zone targeting).** Captured off the
console by `stride-logcap.sh`: 2,221 one-second `zone: trace` lines, no gap
over 2.5 s, 77 s without a pulse while the watch connected at the start.
(Lauren's walk earlier that morning had no heart-rate sensor and is not used.)
The profile was simple — 1 min at 4.8 km/h, **31 min steady at 9.7 km/h** (6.0
mph), 5 min at 4.8, flat deck throughout — so it says nothing about incline,
and there are no `zone: speed ->` lines to study. What it does say:

- **Start-up:** 93 → 128 bpm within about 50 s of the step to 9.7, a dip to
  123, then a slow climb to 133 by 4½ min. A fast answer and a slow one.
- **Drift: 0.7 bpm/min** over 27 min at constant speed (131 → 149), 1.05 in
  the first half, 0.75 in the second. Three to four times the FitRec median.
  The coach flagged "150 bpm, up from 136" at 26 min with the belt unchanged.
- **The cut, 9.7 → 4.8 km/h from 148.6 bpm:** flat for about **20 s** (147
  at +18 s), then down 25 bpm in a minute (123 by +78 s), then a slow tail of
  another 8 over three minutes, to about 116. τ_fast ≈ 25–30 s even from
  running effort; the slow tail is the 150 s part.
- **The plateau test passes during the dead time** — 30 s after the cut, while
  the pulse had not yet moved. With the 100 s minimum it next passes at
  +120 s, with about 80 % of the fall in; the tail then runs 2.0–2.4 bpm per
  30 s, just outside the test, until about +195 s.
- **The shadow model:** on the stored K 9.6 it predicted the cut would end at
  101 bpm; it ended at about 116. Its in-walk fit came to K 5.8, τ 30/40,
  θ 25, and was correctly not merged (one change of pace).
- **A fitted two-speed heart** (`OwnerHeart`, test sources) reproduces the
  whole run to **0.7 bpm rms**: 9.5 bpm per km/h to 7 km/h and **3 above**
  (2 or 4 doubles the error), θ 15 s, fast τ 25/30 s, a slow τ 150 s part
  taking 40 % of the answer above 135 bpm, drift +0.6 bpm/min above 130 that
  unwinds at walking effort. Running K a third of walking K agrees in shape
  with FitRec (K falls with speed).

**What that set for phase 2:** the 100 s minimum is needed (the plateau test
alone fires in the dead time), the 2 bpm plateau stays (drift is well inside
it; the steady stretch passed it 66 % of the time), the 180 s cap stays (it is
what moves past the slow tail), and the move cap stays at 1.0 / 0.5 km/h —
with the stored K at 9.6 and the running K about 3, a capped move at running
effort is about 3 bpm, and the error is in the safe direction (moves too
small). The no-answer guard's 30 % share sits right at running K ÷ stored K,
so it was checked against the owner heart and does not fire; it is the
number to watch on a real run.

---

## Phase 2 — Level-off controller (rewrites the decision inside `ZoneControl.decide`)

**Revised 24 Nov 2026, on the owner's decision, after phase 1's walks.**

Phase 1 showed two things:
- The learned K is consistent: 8.6–10.5 bpm per km/h.
- The learned τ and θ are not. About 22 s walking, 150 s or more running.

So the controller no longer steers by predicted *timing*. The original
"predictive" design (wait θ + τ/2; anticipatory brake on HR_eq; HUD
"heading to …") is withdrawn. The owner chose this over a richer
two-component or per-effort model, which would need many more walks
before it could be trusted to steer.

Keep the class, its pure signature style and every existing hold:
- strap dropout holds (from the instantaneous pulse);
- the belt is never started or stopped;
- pause, warm-up, cool-down and the safety key re-arm the dwell;
- manual override and RESUME (`zoneTakenByHand`, `reset`);
- `atLimit`;
- clamping through `paceKph()`.

Only the "how much and when" changes.

### Aim and hold

- **Aim** is the middle bpm of the target zone. Zone 5's top is `hrMax`, as
  in `HrZones.band`.
- **Hold** while the levelled pulse (a 30 s mean) is inside the zone, inset
  by 2 bpm.

### Move

- **Size:** Δv = (aim − levelled pulse) / K, using the walker's **stored**
  K. Never the in-walk estimate, which wandered by ±50 % on the owner's
  walks.
- Quantised to the board's 0.1 km/h step, and at least one step when
  outside the hold band.
- **Capped per move:** about 1.0 km/h with a confident stored K, 0.5 for a
  new walker or a guest on the prior. Tuned in simulation.
- **When:** the first move comes a dwell (20 s) after the loop is switched
  on or resumed.
- **After any move, in either direction,** no next move until:
  - at least 100 s have passed. That is about 40 s of dead time, seen on
    walk 3's step down, plus the 60 s plateau window;
  - **and** the pulse has levelled off, by the same test as
    `HrModel.plateau()`: the last 30 s mean within 2 bpm of the 30 s
    before it;
  - **or** 180 s have passed regardless, so a pulse that never quite
    levels can still be steered.

This replaces both the 20 s step-stacking and the plan's θ + τ/2 rule. It
waits as long as the heart actually takes: about 80 s walking, 2–3 min
running.

### Both directions alike (owner decision, 24 Nov 2026)

- Downward moves are **not** larger or quicker than upward ones.
- The owner's failure was downward stacking: zone 4, rising pulse, the
  loop cut pace almost to walking, then ramped back past the zone.
- The "anticipatory brake" is dropped.
- A walker who wants the belt slower *now* presses SPEED −, as ever.

### Drift

- At running effort the pulse creeps up at a steady pace.
- The plateau test tolerates drift: 2 bpm per 30 s is 4 bpm/min.
- Drift therefore produces occasional small downward moves after
  level-off, rather than a stack of them.

### No-answer guard

- If upward moves since the last downward move (or since engaging) total
  1.5 km/h or more, check the levelled pulse.
- If it has risen less than 30 % of K × that climb, freeze upward moves
  and show **NO RESPONSE**.
- The freeze clears on reset, on RESUME, on a downward move, or once the
  pulse catches up.
- **New worst case:** about 1.5 km/h plus one capped move, roughly
  2.5 km/h, over at least 100 s per move, and then it stops and says so.
  This replaces "1.8 km/h a minute, about 6 km/h in five minutes".
- Update `SAFETY.md`, the `ZoneControl` KDoc and the "five minute climb"
  test.

### Per-walker max auto speed

- `Person.maxAutoKph`, where 0 means the board maximum.
- A Settings UI control in the walker's units, refused while the belt is
  moving.
- `driveZone` uses `min(maxKph, maxAutoKph)` as the ceiling for **upward**
  moves only. A walker already above it, running by hand, is never slowed
  by the ceiling; the loop just refuses to go higher, and shows AT LIMIT.

### The model, from here

- `HrModel` keeps learning in the shadow, because K feeds the move size.
- τ and θ are logged but not used.
- The 1 Hz `zone: trace` line (`be92ed2`) stays, so real walks can be
  checked against simulation.
- **Open:** the merge uses the end-of-walk estimate, which can land
  anywhere the fit last flapped. Consider a time-averaged K before relying
  on stored K for anything beyond move size.

### HUD (`original.html` / `stride-core.js`)

- A **NO RESPONSE** badge state.
- The legend says when the loop is waiting for the pulse to settle.
- **No predicted-HR marker.** It missed by 12–19 bpm at running effort, and
  a wrong number on screen is worse than none. `hrPredicted` stays on the
  frame for diagnosis.
- Stay within the ES2015 and CSS ceilings. State explicit heights, because
  of the `button{}` 76 px rule.

### Closed-loop acceptance tests

The test plants:
- The presets.
- **An "owner" plant built from the walks:** K about 9.5; τ about 25/30 s
  and θ about 10 s below 130 bpm, much slower above; drift at running
  effort.

The scenarios:
- From rest, with the loop on at the start, to targets 2, 3 and 4.
- **Zone 4 set while above it, with drift.** This is the owner's failure.
- Switched on inside the zone.

The pass criteria:
- the pulse never more than about 4 bpm past the zone ceiling on the way
  up, **nor more than about 4 bpm under the floor on the way down**;
- the belt never more than 0.5 km/h past what the zone needs;
- at most 2 direction reversals in 20 minutes of steady state;
- the no-answer bound pinned, and the max-auto-speed ceiling respected
  with `atLimit` set.

The phase 3 loop is kept in test sources as the "before" controller.
Print old against new for the commit message. Time to zone is reported
rather than gated: the level-off wait makes it slower than 4 minutes from
far away, and that is the trade.

### Walk gate

The phase 3 gate list (gentle ramp, real dwell, immediate override,
RESUME, strap pull, safety key, logcat reasons), plus:
- zone 1 → target 3 with no overshoot past the ceiling, and the belt never
  near sprint speed;
- **zone 4 during a run: no cut to walking pace, and no ramp back past the
  zone**;
- max auto speed hit and shown.

### Phase 2 — as built (25 Nov 2026, deployed 09:59, not yet walked)

**Files:**
- `ZoneControl.kt`: `decide` rewritten as above. New: `Gain` (K and cap) and
  `gainFor(stored)` — the stored K, cap 1.0 km/h from 2 merged walks, 0.5 on
  the prior; `noResponse`, `waiting`, `level`; `rearm()` for pause frames,
  which keeps the no-answer state, beside `reset()` for switch-on and RESUME,
  which clears it. The first move after either is sized only from readings
  taken after it.
- `Settings.Person.maxAutoKph` (`max_auto_kph`), `Bridge.setPersonMaxAutoKph`
  (refused while moving, clamped to the board), a "Max auto speed" stepper in
  the person editor in the walker's units.
- `MainActivity.driveZone` passes the cached gain, `walkerHrMax` (zone 5's
  top) and the max auto speed; logs NO RESPONSE and AT LIMIT once each when
  they begin. `Snapshot.zoneNoResponse` and `zoneWaiting`.
- `stride-core.js zoneAutoNote`: NO RESPONSE badge, "settling · zone N"
  legend while waiting. Two new checks in `tools/uitest/ui.js`.
- `SAFETY.md`: the new numbers and worst case.

**Tests:** 113 unit tests pass (`ZoneControlTest` 32, `ZoneControlPlantTest`
8, plus the rest), `tools/ui-test.sh all` passes (327 checks). The phase 3 loop
is kept verbatim as `ZoneControlPhase3` in test sources. `OwnerHeart` is the
fitted heart, with `walk3()` (θ 25 s, 60 % slow, as walk 3's cut looked) and
`fitrecGain()` (running K 5) variants. Not yet built into an APK or deployed.

**Old against new** (30 min after engaging; "over"/"under" are bpm past the
zone's ceiling or floor once the pulse has been inside; "overspd" is the most
any move commanded past the speed the zone needs at that moment):

| Scenario | Loop | to zone | over | under | overspd | km/h range | moves | rev |
|---|---|---|---|---|---|---|---|---|
| owner rest→z3 | old | 499 s | 0.6 | 0 | −2.5 | 4.8–13.2 | 34 | 1 |
| | new | 764 s | 0 | 0 | −2.0 | 4.8–13.1 | 14 | 1 |
| owner rest→z4 | old | 616 s | 0.7 | 0 | −2.4 | 4.8–16.8 | 39 | 1 |
| | new | 1064 s | 0 | 0 | −2.1 | 4.8–16.0 | 14 | 1 |
| owner mid-run z4→z3 | old | 152 s | 0.6 | 0 | −0.8 | 6.6–12.0 | 27 | 0 |
| | new | 153 s | 0 | 0 | −0.6 | 6.0–12.0 | 13 | 0 |
| owner mid-run z3→z2 | old | 356 s | 0.7 | 0 | −0.7 | 5.3–9.7 | 22 | 0 |
| | new | 339 s | 0 | 0 | −0.4 | 4.9–9.7 | 7 | 0 |
| owner inside z2 | old | 0 | 0.6 | 0 | −0.7 | 5.9–9.7 | 19 | 0 |
| | new | 0 | 0 | 0 | −0.6 | 5.7–9.7 | 10 | 0 |
| walk3 rest→z3 | old | 555 s | 0.8 | 0 | −1.6 | 4.8–14.2 | 40 | 1 |
| | new | 854 s | 0 | 0 | −1.0 | 4.8–14.0 | 16 | 1 |
| sluggish z1→4 | old | 292 s | 2.6 | 0 | +0.8 | 3.6–9.8 | 23 | 0 |
| | new | 521 s | 0 | 0 | +0.3 | 3.6–9.2 | 8 | 1 |
| slowHighGain z1→4 | old | 181 s | 5.0 | 0 | +0.9 | 5.1–9.1 | 16 | 0 |
| | new | 332 s | 0 | 0 | −0.1 | 5.1–8.1 | 5 | 0 |
| slowHighGain, prior K, z1→4 | old | 181 s | 5.0 | 0 | +0.9 | 5.1–9.1 | 16 | 0 |
| | new | 535 s | 0 | 0 | −0.0 | 5.1–8.1 | 7 | 1 |

The full table (37 scenarios) prints from `old against new, every scenario`.
Every gated scenario passes: never over the ceiling or under the floor (the
plan allowed 4 bpm), no move past need by more than +0.3 km/h (allowed 0.5),
at most 1 reversal (allowed 2), no NO RESPONSE on an answering heart.

**What the table does and does not show — read before walking it:**
- **The new loop never overshoots anywhere; the old one only overshoots on
  the slow presets** (up to 5 bpm). On the fitted owner heart the old loop
  stays within a bpm of the ceiling, because the owner's heart at walking
  effort answers in about a minute. Its fault there is the **stacking**:
  22–40 moves against 7–16, and in the mid-run cases it cuts 0.2 km/h every
  20 s straight down to walking pace — the first half of the owner's
  complaint.
- **The second half — the pulse plunging under the zone and the loop ramping
  back past it — does not reproduce on either owner heart.** Once the belt is
  at walking pace, the fitted heart falls fast. Either the original failure
  ran on a slower day than 25 November (walk 3's cut fell far less), or the
  model is missing something at higher effort than the run reached. The walk
  gate is where this gets settled.
- **Both loops end at walking pace in the mid-run cases**, because the fitted
  heart drifts +0.6 bpm/min for as long as the pulse is over 130, so holding
  zone 2 or 3 genuinely needs a slower belt as the run goes on. The new loop
  gets there in a third of the moves, each after the heart has answered.
- **Zone 4 from rest needs 15–16 km/h on the fitted heart**, because running K
  is 3. That is an extrapolation from one running speed; on the console the
  max auto speed is what stops it. The new loop is slower to the zone —
  roughly 1.5× on the owner heart — and that is the trade.

**Watch on the first walks:** NO RESPONSE at running effort (the guard's 30 %
is about the owner's running K ÷ stored K); the number of downward moves per
10 min in a long steady run (drift); and whether the loop's level matches the
pulse on screen within a bpm or two.

### The 28 November run (owner, 31 min, zone 4 then zone 5, first walk on phase 2)

Captured by `stride-logcap.sh`: 1,913 one-second `zone: trace` lines, no gap
over 2.5 s, 48 s without a pulse (the first minute, before the watch connected).
Custom run, flat deck: 62 s at 4.8 km/h, 9.7 by hand, **zone 4 on 2 s later**,
**zone 5 on at 23:38**, the program's cool-down (4.0 km/h, loop held) at
28:52. No override, no RESUME, no NO RESPONSE, no AT LIMIT. The owner said it
felt natural, and that the belt slowed too early once, perhaps because their
max HR is set low.

**Every move** (level = 30 s mean; zone 4 hold band 158–165, zone 5 170–178):

| t | → km/h | level | move | wait ended by |
|---|---|---|---|---|
| 1:24 | 10.7 | 111 | +1.0 (capped; uncapped +5.3) | first move, 20 s dwell — 22 s after the owner's own 4.8→9.7 |
| 3:40 | 11.7 | 148 | +1.0 (capped; +1.5) | level-off at 136 s — the pulse then climbed 12 more |
| 9:25 | 11.3 | 165 | −0.4 | pulse left the hold band after 344 s |
| 11:06 | 10.9 | 165 | −0.4 | level-off at 101 s |
| 12:46 | 10.5 | 166 | −0.4 | level-off at 100 s |
| 15:59 | 10.1 | 165 | −0.4 | left the band after 192 s |
| 19:17 | 9.7 | 165 | −0.4 | left the band after 198 s |
| 23:58 | 10.7 | 163 | +1.0 (capped; +1.15) | first move after zone 5 on |
| 25:38 | 11.4 | 167 | +0.7 | level-off at 100 s (on a 2 bpm dip) |
| 28:38 | 10.9 | 179 | −0.5 | **the 180 s cap**, pulse still rising |

- **The log's "not levelled" means only "≥ 180 s since the last move".** On
  three of the four, the pulse had been inside the hold band and the move fired
  when it crept back out. Only the last move was genuinely ended by the cap.
- **Zone 4:** in the zone (level ≥ 156) 4 min 13 s after switch-on, from 111.
  Highest level 166.6 against a ceiling of 167; highest reading 168. No
  overshoot. Then 14 min of drift: five −0.4 trims (3.5 per 10 min), all
  downwards, no reversal, level 161.5–166.6, riding the top of the band about
  2 bpm above the aim. 11.7 → 9.7 km/h over 14 min with the pulse held is
  ~0.6–0.7 bpm/min of drift at a running K of 5 — the 25 Nov figure again.
  **No cut to walking pace and no ramp back**: the loop ended zone 4 at the
  owner's own starting pace.
- **Zone 5:** the pulse reached the aim (173) by 27:00 and held for a minute.
  At 28:07, with no belt change for 150 s, it jumped 173 → 180 in 6 s and read
  177–183 for the next 45 s (183 for 6 s). That is not an answer to the belt.
  The 180 s cap then cut 0.5 at 179, 14 s before the cool-down. That move is
  correct by the rules, and is most likely the one that felt early: 180 is the
  owner's set maximum.
- **The loop's level matched the 1 Hz trace's 30 s mean within 0.5 bpm** at
  every move.
- **NO RESPONSE was never evaluated.** The climb never reached 1.5 km/h before
  an upward move. Counterfactually it would not have fired: the zone 5 climb
  (1.7 km/h) brought 5.7 bpm per km/h before the jump, against the 2.9 the
  guard needs. **But its baseline is weak**: `climbFromBpm` was taken at the
  first move (111) while the pulse was still answering the owner's own 4.9 km/h
  step, so in zone 4 the guard would have credited 45 bpm of that step to the
  loop's moves.
- **The model merge took the cool-down, not the run.** Through the running
  stretch the in-walk K read 3.1–10.6, mean 5.3, median 4.3 (93 non-prior
  lines). Learning carried on into the cool-down; the 10.9 → 4.0 drop counted
  as the 6th downward event, and in the last 90 s the fit jumped to K 10.6,
  τ 150/150 (both on the bound), θ 5. That is what merged: stored **K 9.6 →
  10.0**, τ 99/55 → 113/118, 3 walks. The direction is wrong: the run says the
  owner's running K is about 5.

**Against the simulation** (`ZoneControlReplayTest`, test sources, prints the
same profile; open-loop fits in Python on the real setpoints):
- **`OwnerHeart` as fitted on 25 Nov misses the run by 19 bpm rms, all low.**
  Closed-loop it predicts seven upward moves to 16.4 km/h for zone 4 and
  17.3 for zone 5; the real run peaked at 11.7. `fitrecGain` (running K 5)
  predicts 13.5. Neither predicts NO RESPONSE (the baseline problem above).
- **Refit to this run** (same structure, θ 15–25, slow share 0.4, drift
  +0.6 bpm/min): **running K 5–6, baseline c 68–72** (+8–12 bpm on 25 Nov),
  1.7 bpm rms. K 3 fits worst (2.35 rms). The small moves at running effort
  identify the running gain directly for the first time.
- **On the refit heart the controller reproduces the real run almost move for
  move**: +1.0 at 84 s, +1.0 at 238 (real 220), five −0.4 trims at 581–1287
  (real 565–1157), end of zone 4 at 9.7, zone 5 +1.0 then +0.5 (real +0.7).
  The only missing move is the −0.5 at 28:38, which the simulated heart
  (no jump) does not call for. **Where the run and the simulation differ, the
  heart differs, not the controller.**
- The same heart with K 10.0 behaves identically to K 9.6 (quantisation). With
  K 5: three −0.7 trims instead of five −0.4, same end speed. With cap 0.7:
  three upward moves to 11.7 instead of two, the same time to zone.

**Walk gate, 28 Nov:**

| Item | Result |
|---|---|
| Gentle ramp, belt never near sprint | Pass: two +1.0 moves ≥ 136 s apart, peak 11.7 km/h. |
| Real dwell | Pass: 20 s on both switch-ons. |
| Zone 4 during a run: no cut to walking, no ramp back | **Pass**: lowest 9.7 (the starting pace), all trims downward. |
| No overshoot past the ceiling | Zone 4 pass (0.4 bpm under). Zone 5 at the ceiling (level 180, readings 183) after a jump the belt did not cause. |
| Logcat reasons | Pass, apart from the "not levelled" label. |
| Override, RESUME, strap pull, safety key, max auto speed, zone 1 → 3 from walking | **Not exercised.** Need another walk. |

---

## Phase 3 — Retune and record

- Tune the cap per move, the margin, the brake asymmetry and the merge
  weighting from walk logs.
- Update `HEART_RATE_ZONES.md`: the decisions table, the
  new worst case, and the deployment state.
- Then resume the original Phase 4 (zone presets) on top of this
  controller.

### First retune — as built (28 Nov 2026, from the 28 Nov run; owner approved; deployed 16:22 the same day, commit b785b23)

Kept: the move cap (1.0 / 0.5 km/h), the guard's 30 %, the waits, the hold
band. Changed:

1. **The first move after a change by hand waits for the heart** (`ZoneControl`).
   `noteSetpoint(now, kph)` is called by `driveZone` on every frame, before
   the zone check, so a change made before the loop is switched on is seen. A
   setpoint change the loop did not command (buttons, a warm-up ending, the
   belt starting) sets `handAt`; the loop's own moves are recognised by
   matching the speed `decide` last returned. The first move after an
   engage then needs the dwell **and**, within 180 s of a hand change, ≥ 100 s
   since it plus the level-off. On the 28 Nov start (refit heart): first move
   at 232 s instead of 84, zone 4 reached at 296 s instead of 221, peak 11.5
   instead of 11.7, same seven moves, no overshoot.
2. **The guard's baseline** follows from 1: the first upward move's level is
   now a settled pulse. `ZoneControlTest` pins it: a pulse that answers the
   walker's step and then nothing now trips NO RESPONSE after two moves; the
   old baseline would have satisfied the guard for ever.
3. **No learning in the cool-down** (`MainActivity.feedHrModel` feeds it as
   not moving), and **the merge takes a time-averaged K** (`HrModel`,
   `Estimate.kAvg`), weighted linearly by learning seconds. An even average
   trailed the end-of-walk K by ~0.5 bpm per km/h on a heart whose K had
   changed (the fit starts from the stored K), and failed the "follows a
   fitter heart" test (6.75 against 6.7); weighted, it trails by ~0.3 and
   passes (6.60). On 28 Nov's logged fit the weighted K is 4.8, so the merge
   would have taken stored K **9.6 → about 7.2** rather than 10.0.
   - **Consequence, checked:** a running walk now pulls the single stored K
     towards running K, below walking K (9.5), so walking moves come out about
     a third too big. `a stored K pulled down by running walks still holds
     walking zones` runs the walking scenarios at K 7.2 (and two presets with
     K 25 % low): no overshoot, no undershoot, ≤ 0.5 km/h past need, ≤ 1
     reversal. The cap is what bounds it. A per-effort K (walking / running)
     is the proper fix, deferred until there is another walking-zone walk.
   - **The stored K on the console is still 10.0** (merged by the old rule on
     28 Nov). It is not touched; the next walks will move it.
4. **Log label:** a move after the pulse sat in the hold band says "back out
   of the band"; "not levelled" now means only the 180 s cap.

`OwnerHeart.nov28()` (c 72, running K 5, θ 25) is the 28 Nov refit;
`ZoneControlReplayTest` prints the run on it with the hand change unseen (as
walked) and seen. **Tests:** 123 unit tests pass (Gradle in docker,
`testDebugUnitTest`); APK builds. `tools/ui-test.sh all` passes.
`SAFETY.md` says when the first move comes. **Deployed 28 Nov 2026 16:22**
on the owner's go-ahead, after a backup
(`.stride-build/stride-data-20261128-162217.tar`); app restarted while idle,
clean start. Not yet walked. Jeff's max auto speed on the console is 12.1 km/h.

---

### The 28 November gate walk (owner, 12 min, on b785b23)

Captured: 1 Hz trace with no gaps. Custom run, flat: warm-up at 4.8 km/h, SPEED+
on screen to 5.6 at 16:36:07, zone 3 at 16:36:10, max auto speed 7.2 km/h (4.5
mph) for the walk. The owner slowed the belt with **the treadmill's own
buttons**, not the screen: there is no "taken over by hand" line anywhere, and
the screen's SPEED − always logs one.

| Item | Result |
|---|---|
| First move waits after a change by hand | **Pass.** 16:37:47, "first move, 100 s after a change by hand", +1.0 to 6.6 from level 122. |
| Climb | Pass: 5.6 → 6.6 → 7.2 at 121 s, levelled. |
| AT LIMIT | **Pass.** 16:44:43 at 7.2, level 141 (zone 3 floor 144). |
| Strap pull | **Pass.** Stale 136 for 10 s, then no reading for 70 s (16:41:11–16:42:20). Belt held at 6.6. |
| Safety key | **Pass.** Belt stopped and paused; resumed at 4.8. The loop stayed engaged, re-armed, and the new hand-change wait held it for the 50 s left. Without the wait it would have climbed to 5.8 twenty seconds after the key went back. |
| Override | **Fail.** The treadmill's own speed buttons are followed but never treated as a hand on the belt. 7.2 → 6.6 by hand at 16:40:38; **at 16:42:48 the loop put it back to 7.2** ("after 180 s, not levelled"). 6.4 / 8.0 / 6.4 followed by hand, then 7.2 again; zone 3 re-selected at 16:43:09. A second slowing by hand (7.2 → 7.1 at 16:45:36, then to 4.8) would have been undone at about 16:47:16 had the key not been pulled. |
| RESUME | Not tested: it never appeared, because the override never happened. |
| Model merge | End K 8.7, averaged 7.5, 3 events (2↑ 2↓): stored K 10.0 → 9.6, 4 walks. The hand presses (including 9 s at 8.0) are in it. |

**The fault is older than this branch.** The board echo is adopted as
`targetKph` once our own write has had `FOLLOW_SETTLE_MS` to land, because
"physical button presses never reach this app". But only the screen's
`speed()` and `setSpeed()` call `zoneTakenByHand()`, so a press on the console's
own keys silently changes the speed under a loop that is still steering. The
"a hand on the belt outranks the loop, permanently" rule held only for the
screen. **Fixed** (owner approved, 28 Nov 2026): where the echo is adopted,
a change of at least `ZoneControl.HAND_ECHO_KPH` (0.09 km/h, just under one
board step) from the speed the console last set, after our own write has had
`FOLLOW_SETTLE_MS` to land, while the loop is driving an ACTIVE walk, calls
`zoneTakenByHand()` and logs "taken over by hand on the treadmill's keys (a ->
b km/h)". The threshold is wider than the gap between a speed asked for off the
board's grid (max auto 4.5 mph = 7.242) and its echo (7.2). A false positive only
switches the loop off and offers RESUME, which is the safe direction. The owner
confirmed the 6.4 / 8.0 km/h presses were the quick keys. **Deployed 28 Nov 2026 17:10** (commit
6599707; backup `.stride-build/stride-data-20261128-171036.tar`). Jeff's max
auto speed was put back to 7.5 mph (12.1 km/h) on the console afterwards.
**Walked 28 Nov 17:14 (40 s, as Guest, zone 3):** one press of the treadmill's
SPEED − at 30 s logged "taken over by hand on the treadmill's keys (4.8 -> 4.7
km/h)" and offered RESUME; RESUME at 34 s handed the belt back. Owner confirmed
it on the screen. Not covered by that walk: the wait and move after RESUME,
the quick keys, and — the one false-positive risk — a loop move's own echo
not tripping the override. The loop never moved in those 40 s, so the next
zone walk should be watched for RESUME appearing right after a move the loop
made.

**No zone walk since (checked 28 Nov 2026 17:18):** the capture holds nothing
after the 17:14 Guest walk. The loop-move echo item is still open.

### Rest of phase 3 — as built (28 Nov 2026; owner approved both parts and the 7.0 km/h break)

Proposed from a prototype the same day, then built on the branch. The
simulations became tests that assert. `HrModelEffortTest` covers both
splits on simulated hearts. `walking and running K apart hold every owner
zone` (`ZoneControlPlantTest`) runs the 96-case grid below. `ZoneControlTest`
pins the two-gain sizing, the two-walk rule, and that the guard keeps the
walking K. `HrModelTest` pins the merge and the saved fields. The replay
prints the split. **133 unit tests pass** (Gradle in docker,
`testDebugUnitTest`), and `tools/ui-test.sh all` passes.

The Settings row now reads "Learned from N walks (M running, H with hills)".
The end-of-walk log line prints the walking and running K with the seconds and
events behind each.

**Deployed 28 Nov 2026 17:36** (commit `f1fae7a`, after a backup
`.stride-build/stride-data-20261128-173558.tar`). The app was restarted idle
and started clean. Jeff's stored model carried over: K 9.6 is now the walking
K, and the running K is unlearned, so the loop sizes moves exactly as before
until two runs have taught it. **Lauren's max auto speed was set to 7.0 mph
(11.3 km/h)** on the owner's instruction, by screen taps. Not yet walked.
**Watch on the next walks:** the end-of-walk line's walking/running split; a
run should leave the walking K alone. On a route walked at one pace, Kg
should move and K should not. The loop-move echo item from the gate walk is
still open.

#### (a) Separate walking and running K

**Evidence that one K is two.**
- The 25 Nov fit: 9.5 bpm per km/h below 7 km/h and 3 above.
- The 28 Nov run: in-walk K 3.1–7.5 at 9.7–11.7 km/h, time-weighted 4.8.
- The 28 Nov gate walk: in-walk K 9.1–9.8 at 6.6 km/h, then 6.6–7.9 once the
  belt was at 7.2–8.0. That is why the walk's time-weighted K was 7.5.
- FitRec: K about 11 below 7 km/h, about 7 at 7–9, about 4.7 above 9.

**As built:**
- `HrModel.RUN_KPH = 7.0`. Each learning second, and each event, counts
  towards walking K below this belt speed and running K at or above it.
- K is averaged per regime, and only over seconds when a *speed* change is
  still teaching. A grade change says nothing about K.
- `Stored` gains `kRun`, `confRun` and `runWalks`. 0 means "not learned".
  Persisted as `k_run`, `conf_run` and `run_walks`. **Jeff's stored 9.6 becomes
  the walking K**, and the running K starts empty.
- Each K merges only from walks that taught it. A run leaves walking K alone,
  and a walk leaves running K alone.
- `ZoneControl.Gain` gains `kRun` and `breakKph`. A move is sized along the
  two-slope curve from the current setpoint, so a move that crosses 7 km/h
  uses both gains.
- The running K is used **once two walks have taught it**. Until then the
  walking K stands in, which is today's behaviour exactly.
- **The no-answer guard keeps the walking K**, so the worst case is unchanged:
  2.5 km/h, then NO RESPONSE.
- Move lines in the log show `K 9.6/6.6` once the running K is in use.

**Simulation.**

The owner's 28 Nov heart has walking K 9.5 and running K 5. The run below is
eight walks in the order run, walk, run, run, walk, run, run, walk, starting
from Jeff's stored model:

| after walk | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 |
|---|---|---|---|---|---|---|---|---|
| today's merge, one K | 8.87 | 8.88 | 8.33 | 7.89 | 8.06 | 7.67 | 7.42 | 7.64 |
| split, walking K | 9.60 | 9.47 | 9.47 | 9.47 | 9.39 | 9.39 | 9.39 | 9.31 |
| split, running K | 6.80 | 6.80 | 6.67 | 6.62 | 6.62 | 6.59 | 6.64 | 6.64 |

- Today's rule ratchets the one K down with every run. The split holds
  walking K at the heart's 9.5.
- The learned running K is **6.6 against a true 5**. From the textbook prior
  it is 6.2. It is biased high because the in-walk fit starts from, and is
  held to, the stored walking K. That is the safe direction: running moves
  come out smaller.

On the controller, the test ran 4 hearts (the 28 Nov refit with running K 5,
the 25 Nov fit with running K 3, a running-K-7 variant, and walk 3's slow
heart). Each faced 6 cases: rest to zones 2, 3 and 4, mid-run zone 4 to 3,
mid-run zone 3 to 2, and switched on inside zone 2. Each case ran with 4
gains: 9.6 (today), 7.2 (where today's merge is heading), 9.6/5 (the split),
and 9.6/3 (a running K wrong-low, at its bound). Results:
- **All 96 pass the gate.** No overshoot, at most 0.3 km/h past what the zone
  needed (0.5 allowed), at most 1 reversal, no false NO RESPONSE.
- The split's gain is in moves at running effort. Mid-run zone 4 to 3 reaches
  the zone in **67 s and 8 moves against 153 s and 13** on the 25 Nov heart,
  and **82 s against 253 s** on walk 3's heart. The rest are within a move.
- On the 28 Nov replay: zone 4's drift is handled with three −0.7 trims instead
  of five −0.4, with the same end speed (9.6 against 9.5) and no overshoot.

**Rejected for now:** fitting two K regressors (one on min(speed, 7), one on
the excess over 7) inside the RLS bank. It is cleaner, but it doubles the
filters and changes the fit itself. The bucketing above changes only the
bookkeeping around the fit.

#### (b) Route walks as learning events: for Kg only

**Evidence:**
- The console's three routes have 23–29 grade steps each (median 1–2.5 %,
  about 108 s per segment at walking pace). That is plenty to learn from.
- Every merge so far has had 0 grade events. Jeff's Kg is still the 3.0
  prior.
- Lauren walks routes at one steady 4.8–5.3 km/h. That is why she has no
  model at all.

**What simulation found:**
- Counting grade events is not enough on its own. At one constant speed, K
  times speed cannot be told from the baseline c. The fit's K wanders (its
  time-average read 6.5–11.1 across four identical walks, and the end K 5.4 to
  19 across presets), the best member ends out of bounds, and the walk is
  discarded before the merge.
- **So K is held fixed while only the grade is teaching.** With that, a
  32-minute walk at 5 km/h over Adams Big Loop recovers Kg within about 10 % on
  every preset (2.18 to 5.43 against true 2 to 5). On a Kg-6 heart it reads
  6.4 to 6.5 over four walks.
- Holding K also fixes K on route walks that do change speed: the
  time-averaged K goes from 9.31 to 8.41 (true 8).
- τ and θ from grades alone are poor (θ came back 5 on every preset), so a
  route-only walk does not merge them.

**As built:**
- A walk with at least 3 grade events merges **Kg only**. K, τ and θ are left
  alone.
- The walk counter that unlocks the 1.0 km/h cap is not advanced by a
  route-only walk. A separate `gradeWalks` counts those walks.
- Kg moves no belt today. It feeds the HUD's prediction now, and phase 4's
  zone-targeted routes later.

**What it does not fix:** Lauren still gets **no K** from her route walks.
She stays on the textbook prior (K 8, cap 0.5) until one walk with three
changes of speed. The ACSM walking equation would give K ≈ Kg × 5.6 / speed
(in km/h) at walking pace, but that is a guess dressed as a measurement. Not
proposed.

**For phase 4:** a route's grade step, part-way through a hold, is not a
change by hand to the loop. The loop sees the pulse leave the band and trims
speed while the hill's answer is still arriving. In simulation that
under-corrects rather than overshoots. It needs its own walk.

### The December zone 4 runs (owner, on `f1fae7a`: 30 Nov, 3 Dec, 4 Dec 2026)

Three custom runs on the flat, mornings, each the same shape: warm-up at 4.8
km/h, **9.7 by hand** at about 61 s, **zone 4** switched on, the program's
cool-down by hand at 28–30 min. Max auto speed 12.1 km/h. Captured by
`stride-logcap.sh`: 1 Hz trace, longest gap 2 s. **The middle run was Thursday 3
December, not Wednesday**: the console has no Jeff session on 2 Dec, only
Lauren's route walk. Times below are seconds from "workout chosen". Zone 4 is
156–167, hold band 158–165, aim 161.5 (logged as 162).

**30 Nov** (07:25; watch from 95 s; zone 4 on at 105 s, level 117):

| t | → km/h | level | sized by | move | wait |
|---|---|---|---|---|---|
| 174 | 10.7 | 125 | K 9.6 | +1.0 (cap) | first move, 113 s after a change by hand |
| 344 | 11.7 | 143 | K 9.6 | +1.0 (cap) | 169 s, levelled |
| 445 | 12.1 | 147 | K 9.6 | +0.4 (max auto) | 100 s, levelled |
| 557, 584 | — | 155, 157 | | **AT LIMIT** at 12.1 | |
| 946 | 11.7 | 165 | K 9.6 | −0.4 | 501 s, back out of the band |
| 1046 | 11.2 | 166 | K 9.6 | −0.5 | 100 s, levelled |
| 1146 | 10.8 | 165 | K 9.6 | −0.4 | 100 s, levelled |
| 1356 | 10.4 | 165 | K 9.6 | −0.4 | 209 s, back out of the band |

**3 Dec** (07:05; **watch only from 257 s**; zone 4 on at 263 s, level 136):

| t | → km/h | level | sized by | move | wait |
|---|---|---|---|---|---|
| 284 | 10.7 | 137 | K 9.6 | +1.0 (cap) | first move (the hand change was 223 s earlier, outside the 180 s window) |
| 426 | 11.7 | 144 | K 9.6 | +1.0 (cap) | 142 s, levelled |
| 541 | 12.1 | 153 | K 9.6 | +0.4 (max auto) | 115 s, levelled |
| 806 | 11.7 | 165 | K 9.6 | −0.4 | 264 s, back out of the band |
| 915 | 11.3 | 165 | K 9.6 | −0.4 | 109 s, back out of the band |
| 1016 | 10.7 | 168 | K 9.6 | −0.6 | 100 s, levelled |
| 1116 | 10.2 | 166 | K 9.6 | −0.5 | 100 s, levelled |
| 1457 | 9.8 | 165 | K 9.6 | −0.4 | 341 s, back out of the band |

**4 Dec** (07:13; watch from 17 s; zone 4 on at 77 s, level 94), **the first run
sized by the running K**:

| t | → km/h | level | sized by | move | wait |
|---|---|---|---|---|---|
| 197 | 10.7 | 132 | K 9.6/7.2 | +1.0 (cap) | first move, 131 s after a change by hand |
| 339 | 11.7 | 145 | K 9.6/7.2 | +1.0 (cap) | 142 s, levelled |
| 439 | 12.1 | 153 | K 9.6/7.2 | +0.4 (max auto) | 100 s, levelled |
| 636 | 11.6 | 165 | K 9.6/7.2 | −0.5 | 197 s, back out of the band |
| 736 | 10.9 | 167 | K 9.6/7.2 | −0.7 | 100 s, levelled |
| 836 | 10.3 | 166 | K 9.6/7.2 | −0.6 | 100 s, back out of the band |
| 1346 | 9.8 | 165 | K 9.6/7.2 | −0.5 | 509 s, back out of the band |
| 1574 | 9.3 | 165 | K 9.6/7.2 | −0.5 | 228 s, back out of the band |

**Side by side:**

| | 30 Nov | 3 Dec | 4 Dec |
|---|---|---|---|
| In zone 4 (30 s level ≥ 156), after switch-on | 456 s | 336 s | 384 s |
| … after the owner's 9.7 km/h step | 501 s | 539 s (strap late) | 396 s |
| Peak speed | 12.1 (max auto) | 12.1 | 12.1 |
| Highest 30 s level (ceiling 167) | **166.8** | **168.2** (82 s over) | **167.3** (15 s over) |
| Highest reading | 167 | 169 | 168 |
| Mean level once in the zone | 163.1 | 163.7 | 163.1 |
| Trims in the zone | 4, total −1.7 km/h | 5, −2.3 | 5, −2.8 |
| Trims per 10 min in the zone | 2.2 | 2.6 | 2.3 |
| End of zone 4 | 10.4 | 9.8 | 9.3 |
| AT LIMIT / NO RESPONSE | AT LIMIT (×2) / none | none / none | none / none |
| Override, RESUME | none | none | none |

**The end-of-walk merges** (each logs both regimes; τ and θ are not used):

| | walk's K (end / averaged) | walking K | running K | stored before → after |
|---|---|---|---|---|
| 30 Nov | 5.4 / 5.9 | 9.6 (0 s, 0 events) | **5.9 (781 s, 6 events)** | 9.6, τ 103/100, θ 6, 4 walks → **9.6/run 5.9**, τ 112/84, θ 11, 5 walks (1 running) |
| 3 Dec | 8.1 / 8.4 | 9.6 (0 s, 0 events) | **8.4 (906 s, 7 events)** | 9.6/run 5.9 → **9.6/run 7.2**, τ 118/100, θ 15, 6 walks (2 running) |
| 4 Dec | 8.4 / 8.3 | 9.6 (0 s, 0 events) | **8.3 (962 s, 7 events)** | 9.6/run 7.2 → **9.6/run 7.6**, τ 122/88, θ 14, 7 walks (3 running) |

The merge arithmetic checks: 3 Dec (5.9 × 6 + 8.4 × 7) / 13 = 7.25; 4 Dec
(7.2 × 13 + 8.3 × 7) / 20 = 7.59. **The running K's confidence is now at the cap
(20)**, so each further run moves it about a quarter of the way to its own
figure. Kg is still the 3.0 prior: 0 grade events on every walk.

#### Gate items

| Item | Result |
|---|---|
| (a) A loop move never logs "taken over by hand on the treadmill's keys" | **Pass.** 23 loop moves over three runs (including three to 12.1 km/h, the 7.5 mph max auto, which is off the board's 0.1 km/h grid) and no "taken over" line or RESUME anywhere. The trace's `auto` stayed true on every frame with zone 4 on. The open item from the 28 Nov gate walk is closed. |
| (b) Runs leave the walking K at 9.6; Monday learns a running K; the second run makes runWalks 2 | **Pass.** Walking K 9.6 after all three, 0 walking seconds in each. 30 Nov learned running K 5.9 (runWalks 1); 3 Dec made it 2 (7.2). |
| (c) Friday is the first run sized by the running K | **Pass**: every 4 Dec move logs "K 9.6/7.2". Its upward moves were the same as the other two runs (+1.0, +1.0, then +0.4 to the max auto speed), because every one was capped or stopped by the ceiling whichever K sized it. **The running K showed only in the trims**: −0.5, −0.7, −0.6, −0.5, −0.5 against −0.4/−0.5 sized by 9.6 (3.5 bpm over the aim is 0.36 km/h at K 9.6, 0.49 at 7.2). Same number of trims per 10 min (2.3 against 2.2 and 2.6), same highest level (within 1 bpm), lower end speed (9.3), because the run was longer in the zone. **Friday's quicker arrival (396 s from the 9.7 step, against 501 and 539) is the heart, not the gain**: the 4 Dec refit's baseline is 4–6 bpm higher than 30 Nov's and 3 Dec's. |
| (d) Learned running K against an open-loop refit | **The prediction did not hold, and the refit says the learned value is about right.** Learned 7.6 (per run 5.9, 8.4, 8.3), not ~6.6. The refit puts the heart's running K at 8–9, not 5 — see below. |
| (e) Replay on a refit heart | **The controller reproduces each run move for move**; where they differ, the heart differs. See below. |
| AT LIMIT | Pass (30 Nov), shown at the max auto speed below the zone. Logged twice, 27 s apart: `decide` clears `atLimit` on any frame it waits, and a flickering level-off test toggles it. Cosmetic in the log; the HUD badge may flicker the same way for a few frames. |
| No overshoot (≤ 4 bpm past the ceiling) | Pass. 3 Dec reached 168.2 (1.2 over, 82 s) after a −0.4 trim, during a +3 bpm excursion the refit heart does not have; 4 Dec 167.3 (0.3 over, 15 s). |
| No cut to walking pace, no ramp back | Pass. All 14 trims were downward, no reversal. |

#### The running K, refitted

Per run, open-loop on the real setpoints, the same structure as `OwnerHeart`
(walking K 9.5, fast τ 25/30 s) with the baseline, running K, drift, dead time,
slow share and slow τ free: running K **6.5 / 9.1 / 7.7**, 1.2 bpm rms each. On
its own each run barely tells running K from the baseline: the rms is flat
from about 6 to 9.

So the runs were fitted **jointly with the 28 Nov run and gate walk**: one
heart for all five (walking and running K, dead time, slow part), each day
with its own baseline and drift. That is `OwnerHeart.dec()`:

- Walking K 9.4, **running K 8.1**, θ 23 s, slow share 0.47, **slow τ 286 s**.
- Baselines 54 (30 Nov), 56 (3 Dec), 60 (4 Dec), 66 (28 Nov).
- Drift 0.4–0.8 bpm/min.
- 1.53 bpm rms overall, 1.26–1.42 on the December runs.

Profile over running K (rms with everything else refitted):

| running K | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 |
|---|---|---|---|---|---|---|---|---|
| rms, all five | 2.30 | 2.01 | 1.86 | 1.61 | 1.54 | **1.51** | 1.60 | 1.80 |

- **K 5 is clearly worse on every run, the 28 Nov run included** (1.98 rms
  against 1.48 at K 8). The 28 Nov "running K 5" came from holding the slow
  part at τ 150 s and a 0.4 share. Freed, the slow part comes back slower, and
  a slower tail needs a higher gain.
- **The two trade off, and that matters for the controller.** Within the
  loop's 100–180 s wait, a heart with K 8 and a 286 s tail delivers only
  about 5–6 bpm per km/h. The rest arrives over the following minutes, on top
  of the drift. That is the steady stream of small downward trims (2.2–2.6 per
  10 min), and why the level rides the top of the band (mean 163.1–163.7
  against an aim of 161.5).
- **The prediction of "learned high, ~6.6 against a true 5" was measured
  against the wrong truth.** The learned 7.6 is within 0.5 of the refit's 8.1.
  Whether the in-walk fit is still biased towards the stored walking K cannot
  be told from three runs whose per-run truth is itself ±1.5.

#### Replays (`ZoneControlReplayTest`, "December zone 4 runs replayed")

Each run on `OwnerHeart.dec()` with that day's baseline and drift, the real
hand step, switch-on, strap start and cool-down, and the gain as stored that
morning:

| | real moves (s → km/h) | replayed | highest level real / sim | end real / sim |
|---|---|---|---|---|
| 30 Nov | 174, 344, 445 ↑ 12.1; AT LIMIT 557; 946, 1046, 1146, 1356 ↓ | 161, 272, 384 ↑ 12.1; AT LIMIT 484; 888, 1010, 1176, 1485 ↓ | 166.8 / 165.6 | 10.4 / 10.5 |
| 3 Dec | 284, 426, 541 ↑; 806, 915, 1016, 1116, 1457 ↓ | 283, 385, 501 ↑; 812, 912, 1012, 1123, 1368, 1593 ↓ | 168.2 / 166.1 | 9.8 / 9.7 |
| 4 Dec | 197, 339, 439 ↑; 636, 736, 836, 1346, 1574 ↓ | 234, 334, 437 ↑; 662, 762, 947, 1288, 1593 ↓ | 167.3 / 166.2 | 9.3 / 9.5 |

Time to zone, simulated against real: 450 / 456 s, 302 / 336 s, 396 / 384 s.
Move sizes match to 0.1 km/h. **Where they differ, the heart differs:**

- **The real heart is sometimes slower to level after a climb.** 30 Nov's
  second move waited 169 s against the simulation's 110. The 30 s halves kept
  rising more than 2 bpm apart for longer than the fitted tail predicts.
- **3 Dec has a +3 bpm excursion** (165 → 168.2 within 90 s of a −0.4 trim)
  that no belt change explains. It is the same kind of thing as 28 Nov's zone 5
  jump, smaller. It caused the one −0.6 trim and the only time over the
  ceiling worth mentioning.
- **4 Dec's first move came 37 s sooner on the console.** The real pulse was
  climbing from a standing start (94 at switch-on) and levelled sooner. The
  simulated heart starts settled at 4.8 km/h.
- The simulated level peaks 1–2 bpm lower on every run. The refit
  under-reads the top of the zone slightly, and the real runs touch 167–168
  where the simulation stops at 166.

**The running K barely matters for a zone hold.** The same three runs replayed
with running K 5, 7.2, 7.6 and 8.1 make the same upward moves (all capped or
at max auto). They trim in 0.4–0.7 km/h steps, 3–6 times, and end within 0.4
km/h of each other with the highest level 165.5–166.7. It will matter for a big
move at running effort, such as switching zone 4 → 3 mid-run. There a K of 5
against a true 8 would make each move 60 % too big. **The stored 7.6 is close
to right.**

#### Phase 3: close it

- **Nothing needs retuning.** No overshoot, no reversal, no false override, no
  NO RESPONSE. The split K learned what it should and left the walking K
  alone.
- **Two things to watch, not change.** The level rides the top of the band
  (drift, and the slow tail). AT LIMIT flickers in the log.
- **Not closed by these runs: "a route walked at one pace teaches Kg".** No
  route has been walked with a pulse since `f1fae7a`. Lauren walked seven
  times between 29 Nov and 4 Dec, one of them Adams 5k on 2 Dec, and **every
  one had no pulse at all** (hr 0 throughout, no watch or strap connected), so
  nothing could be learned. Jeff has walked no route since.
  - That item moves into phase 4's gate, whose route walk exercises it anyway.
  - **Consequence for Lauren:** without a pulse source on her walks she gets
    no model, and zone targeting is not offered to a walker with no reading.
    Whether she has a strap or watch to pair is the owner's question, not the
    code's.

**Simulation for phase 4** (zone targeting on routes) is in
`HEART_RATE_ZONES.md`, "Phase 4 — plan", with its test
(`ZoneRouteSimTest`).

### The route runs on pace with the grade (December 2026)

The full analysis is in `HEART_RATE_ZONES.md`, "The route runs on pace with
the grade". In short, for this controller:

- **The level-off loop needed nothing new on routes.** It made 7, 5 and 5
  moves in zone 4 against the flat runs' 8. The move sizes and waits were
  those of a flat run, because it steers a flat speed and `HillPace` turns
  it into the belt.
- Highest 30 s level 166.5 and 165.7, and 166.6 on 11 Dec apart from a
  10 s, +5 bpm transient no belt change explains.
- **The joint refit of six zone 4 runs** (`OwnerHeart.routes`: running K
  6.8, θ 23, slow share 0.67, τ 197, hill cost 0.40; 1.4–1.9 bpm rms per run)
  replays the route runs move for move (`ZoneRouteReplayTest`).
- **What a paced walk teaches.** It teaches only the hill cost: walking 9.6
  and running 7.2 were untouched, and walks/runWalks stayed 6/2 by design.
  A flat run is still the only thing that teaches running K.
- **Fix, approved and built 11 Dec, not yet deployed.** Merge a paced walk's hill cost on the hill fit's own
  gate. As built, a bank fit out of bounds discards it: 5–6 of 16
  simulated Montour runs.

## Critical files

- `console/stride/app/src/main/java/dev/stride/hud/ZoneControl.kt`: the
  decision rewrite.
- `.../hud/HrModel.kt`, `.../hud/HrPredictor.kt`: new.
- `.../hud/MainActivity.kt`: `driveZone()` (around L2735), the poll
  loop, `resetSession` merge, and frame build (around L3750).
- `.../hud/Settings.kt`: `Person` model fields, `maxAutoKph`,
  `Bridge` setters and reset.
- `.../hud/Session.kt`: `hrPredicted`, `zoneNoResponse`.
- `assets/ui/stride-settings.js`, `assets/ui/original.html`,
  `assets/ui/stride-core.js`.
- `app/src/test/.../ZoneControlTest.kt`, new `HrPlant.kt`,
  `HrModelTest.kt`, `HrPredictorTest.kt`.
- `SAFETY.md`, `claudeDesign/HEART_RATE_ZONES.md`, `CLAUDE.md`.

## Verification (every phase)

1. Unit tests, using the Gradle-in-docker command in
   `HEART_RATE_ZONES.md` ("Build and deploy on this machine"), running
   `testDebugUnitTest`.
2. `tools/ui-test.sh all`.
3. Build: `../stride-build.sh debug`.
4. Back up first: `../stride-deploy.sh --backup-only`. This matters now
   that `Settings.Person` gains fields.
5. Install by hand with adb, because `stride-deploy.sh` never returns.
6. Check `logcat -d -s Stride:I | grep zone:` for model and decision
   lines.
7. Walk the phase gate with the watch on.
