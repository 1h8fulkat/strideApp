# STRIDE v1.0.2

Released 23 December 2026, tested on the NordicTrack Commercial 1750
console (Android 7.0, 10-inch display). Two fixes found on a test interval
run with v1.0.1.

- **The treadmill's own INCLINE keys are a hand on the deck.** On a HIIT or
  plan phase, a guided walk or a route, a press on the treadmill's keys
  started the deck moving and STRIDE put it straight back to the phase's
  incline, so the incline seemed to reset to 0 and never reached the
  screen. Only the screen's INCLINE buttons counted. Now the keys count
  too: the deck stays where you put it until the next phase or segment,
  as it already did for the screen's buttons and the speed keys.
- **No 0.0% under the countdown on any interval phase.** v1.0.1 removed it
  from zoned plan days only. The line under the countdown now gives the
  phase's speed, and its incline only when the incline changes over the
  phase ("0.0 → 2.0%"); a steady incline is the incline gauge's target.

# STRIDE v1.0.1

Released 23 December 2026, tested on the NordicTrack Commercial 1750
console (Android 7.0, 10-inch display). Three fixes found on the first plan
run after v1.0.0.

- **The summary's achievements stay open.** Tapping "+N" showed the rest of
  the pills for a moment and then folded them away again, because the live
  summary repaints itself five times a second and every repaint started from
  folded. The tap now lasts until the next summary.
- **A zone on a plan day shows just the zone.** With a zone chosen, the
  line under the countdown read "Zone 3 · 0.0%", which looked like progress
  stuck at nothing. The 0.0% was the phase's incline, already on the incline
  gauge, so the line now reads "Zone 3". The progress bar above NEXT was
  right all along.
- **The countdown follows the belt.** On a distance phase, Remaining and
  the "left of" line counted down at the plan's speed, so running faster
  under a zone (or with the speed keys) left them minutes behind. They now
  divide the distance left by the speed the belt is set to. Later distance
  phases use that speed too while a zone has the belt, and their planned
  speed otherwise. A pause holds the countdown where it was.

# STRIDE v1.0.0

Released 22 December 2026, tested on the NordicTrack Commercial 1750
console (Android 7.0, 10-inch display). Everything since v0.8.0: training
plans, the summary and History screens, the redone run picker, and the
changes from Scott-Ain's fork.

From here on a bug-fix release bumps the last number (1.0.1), a new
feature the middle one (1.1.0), and a release of several features at once
the first (2.0.0).

Several of these come from [Scott-Ain's fork](https://github.com/Scott-Ain/strideApp).
His changes were rewritten for this tree rather than copied, so any bugs are
ours. Thank you, Scott.

## From Scott's fork

- **1920 × 1080 panels.** STRIDE measures the screen at start-up and scales
  its 1280 × 800 layout up to fill a larger panel. Override it under Settings
  → Display → Screen resolution.
- **A route grid.** With more than four routes, the picker becomes a grid,
  four across, that scrolls.
- **Map styles.** Standard (OpenStreetMap), Topo, Cycle and **Sat** (Esri
  satellite imagery) under Settings → My routes. Map tiles are stored as
  whatever image type the server sends, so satellite JPEGs cache properly.
- **The map follows you by itself.** On a route, the map switches from the
  whole route to following you after a set time. It can then alternate
  between following and the whole route. Pressing the map button stops all
  of that for the walk.
- **Make routes steeper.** Settings → My routes can add 0.5% or 1% to every
  route's incline, for the effort a treadmill takes away outdoors. Heart
  models, climb and the summary still count the route's real grade.
- **HIIT warning over other apps.** Run a HIIT workout under a film: for the
  last 10 seconds of each phase, a card over whatever app is in front shows
  the next phase's speed and incline. Off by default, under Settings →
  Display. Android asks for "draw over other apps" the first time.
- **No false "Belt still moving" alarm at the end of a run.** After STRIDE
  stops the belt, the belt now has a few seconds to run down (3 s plus 0.7 s
  per km/h, at most 12) before it counts as a runaway. Before, a run ending
  at jogging pace often raised the alarm. The stop commands still go out at
  once. See [SAFETY.md](https://github.com/keranm/strideApp/blob/main/SAFETY.md).

## HIIT

- **Ramps.** A phase can slide its speed, its incline or both from a start
  value to an end value. The Beginner and Advanced cool-downs are now a
  single 4-minute ramp from 3.5 to 2.5 mph. Pressing SPEED during a ramp
  holds your speed until the next phase.
- **NEXT** skips to the next phase, or reads FINISH on the last one.
- **"plan 7.0 · +0.5"** shows when you have moved the speed or incline away
  from what the workout wants. It clears at the next phase.
- **START in the editor** runs the workout as edited, without saving it.

## History

- **Open a past workout.** Tap a workout in History to see its summary
  again: the figures, the coach's line, what it beat, and the Heart view
  with its pulse and pace, time in each zone and VO2 max. It is the same
  screen as the summary at the end of a workout, with BACK in place of DONE.
  The zones are the ones the workout was walked in, even if yours have
  changed since. Workouts recorded before this version don't keep enough
  to show, so they stay in the list without the › and don't open.
- Each recorded workout's heart-rate trace is now kept on the console, about
  7 KB each, and deleted with its workout.

## The summary

- **One screen.** The summary no longer changes page by itself. The header,
  the figures, the Heart graph, the splits and the recovery curve are all on
  one screen. Tap Heart, Splits or Recovery to open it full screen. Switch
  views there with the tabs or a sideways swipe. To close, tap ‹ SUMMARY,
  swipe down or press back. DONE is now at the top right.
- **Units follow your setting everywhere.** Climb is in metres or feet, and
  distance in km or miles, like every other figure. Before, climb was always
  in feet and a metric distance was in metres.
- With two or three achievements, the summary shows the first and a **+N**
  pill. Tap the pill to see the rest.
- If a workout has no heart rate, the Heart rate figure and the Heart panel
  are left out and the rest of the screen closes up. The Incline figure is
  gone; incline is still shaded on the Heart graph.
- **Avg and max side by side.** The figures pair speed, pace (per mile or
  per km, following the units setting), heart rate and incline with their
  maximum. "Best" pace is this workout's fastest: the pace at its top speed.
- **Splits.** A new panel lists each mile or km with its time, distance,
  pace, average speed, average heart rate and climb, then the part left
  over. A 5k in miles is three miles and 0.11. The fastest whole split is
  highlighted. Pauses don't count against a split.
- **Recovery.** A new panel shows your pulse through the cool-down, coloured
  by heart-rate zone, with where it was when the run ended and how far it
  had fallen after one and two minutes. It needs a minute of cool-down with
  a strap on.
- **Incline on the Heart graph,** as a faint shaded area under the pulse and
  speed lines. A legend under the graph names the heart-rate line, the speed
  line and the incline.
- Splits and Recovery are only kept for workouts recorded from this version
  on. Older workouts open without those two panels.

## The run picker, redone

- **After you pick your name**, a greeting ("Good morning, Alex") and, with
  a training plan, **Up Next** across the top with START RUN and CHOOSE
  ANOTHER RUN. The four ways to run sit below it, each with a line on what
  it is and a count (routes, hill profiles, workouts). **Log outdoor run**,
  PLAN and HISTORY are along the bottom; PLAN and HISTORY have icons.
- **On a rest day, or with today's run done**, Up Next still offers START
  RUN and Log outdoor run, for the next run: run early, it counts for its
  own day, as it does from Choose another run.
- **Casual is now Free run**, on the picker and in History.
- **Free run's end, in plain words.** "When should this run end?" with No
  limit, Time, Distance and Clock time, each saying what it does.
- **The safety-key screen clears itself** when the key goes back in, so it
  no longer has a button. The belt still waits for RESUME.
- **The version is on the home screen**, small, at the bottom left. The
  line about clipping the safety key on is gone from it.
- **Plan runs have their own icon** (📅) in History.
- **Hold to stop a plan** now shows its fill: red crosses the button from
  left to right over three seconds, and the plan stops when it reaches the
  right edge. Before, the pressed-button colour hid the fill.

## Training plans

- **21 plans, per person.** 5K, 10K and 15K / 10 mi at three levels; half
  marathon and marathon at three levels, some with two plans told apart by
  focus (Endurance or Speed). 8 to 18 weeks. PLAN is next to HISTORY.
  Guests don't get plans.
- **Start on a Monday, or count back from a race date.** The console's clock
  must be set.
- **Paces from a race.** Enter a recent race distance and time and the plan
  works out easy, fast, tempo, interval, recovery and walking paces. Tap a
  pace on the plan's week to change it.
- **Treadmill days run as workouts** on the HIIT engine, with the console's
  warm-up before and its cool-down after. The belt is set to each phase's
  pace, within the treadmill's own limits, and pressing SPEED holds your own
  speed until the next phase. Easy, long, test and race days teach your
  heart-rate model; intervals, tempo and fast runs don't.
- **Hill reps climb at 5%** and the jog between them is flat.
- **Tempo runs rise and fall smoothly.** After the warm-up the belt builds
  steadily to tempo pace, peaks about two-thirds of the way through, holds
  it for 1 to 6 minutes, then eases back to easy pace. No sudden jumps in
  speed. Tempo pace from a race time now sits just under 10K race pace.
- Hill days read **Hills** on the week and **Hill reps** on the day.
- **Every day has a standing:** done, partly done (less than 90% of it),
  missed, moved or still to come. Rest days count as done. Strength and
  cross-training days are ticked off with an optional note.
- **Log an outdoor run** against a plan day with whatever you measured. A
  blank field stays blank; it never counts as zero.
- **Up Next** on the welcome screen, after you pick your name, shows what to
  run: its kind, distance or time, week and speed. START runs it straight
  away, through the usual checks and warm-up, without opening the editor.
  Tap the card for the day's details, which never move the belt. A rest
  day, or a day whose run is done, shows the next run and its date.
- **Choose another run** lists today's runs, the week ahead and this week's
  missed runs. Before START it says which plan day the run counts for, and
  that your calendar won't change. A later day run early reads **Done
  early**.
- **Move a day** by tapping a day on its week, from today to the plan's
  end, with a preview before MOVE. A day that already has a run to do can't
  take another one. **UNDO MOVE** takes a move back, as long as nothing has
  been logged for that day since.
- **vs last.** On a plan day the summary compares the run with your last of
  the same kind, in a line under the splits and full screen. Splits keep
  their place. Runs on a different incline from the plan, and runs where
  you ran one of your own workouts instead, are left out. **VIEW PLAN
  PROGRESS** beside DONE opens the plan's progress.
- **Progress** shows the weeks done and a graph for each kind of run, with
  tests and races marked. Outdoor runs can be shown or hidden.
- **ZONE on easy, long, fast and walk days.** These days start at your plan
  paces, as every plan day does, and the HUD's ZONE control works on them
  as it does on a custom run: pick any zone after the warm-up and the
  console steers the belt by your heart rate from then on, with SPEED and
  RESUME as usual. Switch it off and the belt goes straight back to the
  plan's speed; RESUME after a pause does too. No zone in the warm-up or
  the cool-down.
  The heart model learns from the steered part. A run steered at one zone
  from start to end, on the flat, with a strap pulse most of the way, gets
  its own **Pace at Zone** graph on Progress and its own "vs last" line.
  Intervals, hills, tempo runs, tests and races have no ZONE control.
- **New paces after a test.** After a full test or race the plan offers new
  paces. Nothing changes unless you take them.
- **The end-of-plan report** sums up the plan when its last week is over.
- **Home Assistant** gets each person's plan, week, today's workout, the
  week's progress, the next key workout, the last test or race and the easy
  run trend, if that person publishes to Home Assistant. The coach knows
  the plan too, and says how long ago anything it compares with was.

## HIIT: distance phases

- **A phase can end at a distance** as well as after a time. Turn DISTANCE
  on in the phase sheet and enter it in your units. It ends when the
  treadmill's own distance reaches it. The HUD counts the metres left.

## Fixes

- **The cool-down no longer leaks into the Heart graph.** The graph is drawn
  from 10-second averages, and the last one could include the first seconds
  of the cool-down, so the speed line dropped at the very end. The graph now
  stops at the instant the cool-down begins. Warm-up and cool-down count
  toward no workout figure. The one exception is the new Recovery panel.
- The Heart view's speed unit no longer runs into the last minute label.
- **A walk started from the results screen now starts the belt.** The
  treadmill refuses to start from its own results screen, so STRIDE now
  returns it to idle first.
- **STRIDE no longer runs twice.** With STRIDE as the console's home app,
  pressing the home button mid-workout could start a second STRIDE. The
  second one stopped the belt and then fought the first for the treadmill.
  There is now only ever one, and every way back (home button, app icon,
  Recents) returns to it.

---

# STRIDE v0.8.0

Zwift can see your treadmill now.

**Read [SAFETY.md](https://github.com/keranm/strideApp/blob/main/SAFETY.md)
first.** This software drives a motorised treadmill. The safety key remains the
emergency stop; STRIDE is not what stops the belt.

---

## FTMS: pair the treadmill with Zwift

The console publishes the Bluetooth SIG's Fitness Machine Service, so it turns
up in Zwift, Kinomap and anything else that speaks FTMS, next to the commercial
machines. No phone in the middle, nothing to install anywhere else.

It advertises as **STRIDE Treadmill** and sends speed, incline, distance,
elapsed time and heart rate. In Zwift, pick **RUN**, then pair it under **Run
Speed**. Leave Cadence unpaired: this treadmill has no step sensor, and
inventing a cadence from speed would be a number with no source behind it.

**Telemetry only, deliberately.** FTMS also defines a control point that lets
the far end set speed and incline. It is not implemented. Nothing sets the belt
speed except the person standing on the belt, and handing that to software in
another room is a different decision.

**Your heart strap and Zwift compete for the radio.** This console cannot scan
for a strap and hold a Bluetooth connection at the same time, so STRIDE stops
hunting for a strap while something is paired. A strap that is already
connected is kept. Put it on before you pair and you get both. A hunt refused
for that reason is retried rather than abandoned — it used to be abandoned,
which lost the strap until the next restart.

**A strap switched off and on again comes back on its own.** It did not, and
the workaround was to pair it a second time. Android can leave a Bluetooth
connection in `STATE_CONNECTED` after the strap on the other end has gone —
no disconnect is ever reported, so nothing went looking. The console now
watches whether the link is *delivering* rather than whether the platform
says it exists, and throws away a connection that has carried nothing for
thirty seconds. Pressing pair again works immediately too, instead of being
refused as already connected.

Thanks to [ciarancoffey/nordictrack-ftms-bridge](https://github.com/ciarancoffey/nordictrack-ftms-bridge),
which showed this console can be a Bluetooth peripheral at all.

## Belt telemetry

The console publishes what the belt is *doing* (`Belt Speed`, `Belt RPM`)
alongside what it was *told*, and raises `Belt Short Of Pace` when they
disagree for more than a few seconds. Episodes are written to an on-console
incident log that survives a reboot.

## Units are on the Display page

Kilometres or miles. It was under Treadmill, where nobody found it.

---

## Install

Download `stride-v0.8.0.apk` below:

```
adb install -r stride-v0.8.0.apk
adb shell am start -n dev.stride.hud/.MainActivity
```

Upgrading from v0.7.0 keeps your settings. Getting adb onto the console in the
first place is covered in
[docs/INSTALL.md](https://github.com/keranm/strideApp/blob/main/docs/INSTALL.md).

Every release here is signed with the same certificate, SHA-256
`274a6f2e308df50e1e4219f5bd1f4aca5fda8ccd5feccc7c52579c0c8dd302e8`. Check with
`apksigner verify --print-certs stride-v0.8.0.apk`.

The build ships with no broker credentials. Everything is configured on the
console, and STRIDE runs standalone with no network at all.

## What is confirmed

One machine: NordicTrack C 1750, Gen 6 "CLASSIC" console, FitPro board
`0x04`. Speed and incline limits are read off the board rather than compiled
in, so another FitPro machine has a fair chance.
[Say what happened](https://github.com/keranm/strideApp/issues) either way.

## Known limits

- FTMS incline and heart rate work but have not been walked through a full
  session yet.
- `Belt Short Of Pace` compares the setpoint against the odometer, and the
  odometer counts the drive roller. A belt slipping over that roller moves
  neither number.
- The deck declines to −3% and no further.
