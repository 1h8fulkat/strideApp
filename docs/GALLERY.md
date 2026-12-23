# Screenshots

Every picture here is the console's own interface (`hud.html`) at its native
1280×800, rendered headlessly with **made-up people, routes and numbers**.
Nothing was taken from a real treadmill or a real person. Re-render them with
[`tools/screenshots.sh`](../tools/screenshots.sh).

STRIDE has one interface in two themes, **Dark** and **Light**, picked under
Settings → Interface. Most screens are shown in Dark; a few are shown in both.

- [Starting a walk](#starting-a-walk)
- [During a walk](#during-a-walk)
- [After a walk](#after-a-walk)
- [Alarms](#alarms)
- [Settings](#settings)

---

## Starting a walk

### Who's walking?
Everyone on the console gets their own card, plus Guest if guest walks are
allowed. The version sits small at the bottom left.

![Welcome, Dark](screenshots/dark-welcome.png)

![Welcome, Light](screenshots/light-welcome.png)

### What kind of run?
A greeting, then Free run (you choose everything, with an optional time,
distance or clock target), My routes, Guided and HIIT. With a training plan,
Up Next sits across the top (below). PLAN and HISTORY are at the bottom right.

![Choose a workout, Dark](screenshots/dark-choose.png)

![Choose a workout, Light](screenshots/light-choose.png)

### History
HISTORY, in the corner of that screen, opens the walker's recorded walks:
distance per week and the VO2 max estimate over the last twelve weeks, and
every walk underneath with its date, kind, time, distance, average pulse and
VO2. Guests are not recorded, so they are not offered it.

![History, Dark](screenshots/dark-history.png)

![History, Light](screenshots/light-history.png)

Tap a workout with a › to open its summary again: the same pages as at the
end of a workout, with its date and time on top and BACK to return to
the list.

![A past workout, Dark](screenshots/dark-history-run.png)

![A past workout's heart view, Dark](screenshots/dark-history-run-heart.png)

![A past workout, Light](screenshots/light-history-run.png)

### Training plans
PLAN, beside HISTORY, opens the walker's training plan. With none yet, it
starts on the distances: 5K, 10K, 15K / 10 mi, half marathon and marathon,
each with the number of plans it holds. Pick a level; where a level has two
plans, they are told apart by focus (Endurance or Speed). Each card gives the
weeks, the most runs in a week, the longest run, and what the plan is like.
Then a start date (the next Monday) or a race date, and paces from a recent
race time.

![Picking a plan, Dark](screenshots/dark-plan-pick.png)

The plan's week: every day with what it asks and how it went, today ringed,
‹ › for other weeks, and the paces the treadmill days run at. Tap a pace to
change them. PROGRESS shows the weeks done and how each kind of run is
going; after a test or race, the plan offers new paces and keeps the old
ones unless you take them.

![A plan's week, Dark](screenshots/dark-plan-home.png)

![A plan's week, Light](screenshots/light-plan-home.png)

![Progress, Dark](screenshots/dark-plan-progress.png)

![Progress, Light](screenshots/light-plan-progress.png)

Tap a day to see it in full. START runs it on the treadmill with the
console's warm-up and cool-down. EDIT WORKOUT opens it in the HIIT editor
first, and USE ONE OF MY WORKOUTS runs one of your own in its place. LOG
OUTDOOR records a run done outside, and MOVE puts it on another day.

![A plan day, Dark](screenshots/dark-plan-day.png)

After you pick your name, **Up Next** shows what to run today across the
top, with START RUN and CHOOSE ANOTHER RUN; **Log outdoor run** is along the
bottom. Tap the card's text for the day's details. On a rest day it shows the next run and its date.

![Up Next, Dark](screenshots/dark-plan-upnext.png)

![Up Next, Light](screenshots/light-plan-upnext.png)

**Choose another run** lists today's runs, the week ahead and this week's
missed runs. The run counts for the day it was planned, and the calendar
stays as it is.

![Choose another run, Dark](screenshots/dark-plan-choose.png)

**Move** shows the week's days. Days that already have a run, or have gone
by, can't be picked. The new day is previewed before MOVE, and UNDO MOVE
takes it back.

![Moving a run, Dark](screenshots/dark-plan-move.png)

### Which route?
Routes come from a folder on Home Assistant. Each card shows the length, the
climb and the elevation profile. The loop button turns a route into a there
and back.

![Pick a route](screenshots/dark-routes-pick.png)

With more than four routes the row becomes a grid, four across, that scrolls.

![Pick a route, many routes](screenshots/dark-routes-grid.png)

---

## During a walk

### Free run, with zone targeting
The 400 m oval with the lap count, incline on the left, speed on the right,
and the heart-rate strip along the bottom with the current zone and the pulse
so far. **AUTO Z4** under the speed means zone targeting is driving the belt
towards zone 4.

![Free run with zone targeting, Dark](screenshots/dark-oval-zone.png)

![Free run with zone targeting, Light](screenshots/light-oval-zone.png)

### The ZONE control
OFF, a zone from Z1 to Z5, or RESUME after a press of SPEED has taken the belt
back.

![Zone menu](screenshots/dark-zone-menu.png)

### A guided walk
The oval is replaced by the ground ahead. STRIDE moves the incline; the line
under the path suggests a pace, and the belt only follows it on its own when
a target zone is switched on.

![Guided walk](screenshots/dark-guided-path.png)

### A route
The same path-ahead view, with the route's elevation along the bottom and a
marker for where you are on it. Settings → My routes can switch this to a map
of the route on OpenStreetMap. Once you have finished a route, later walks of
it show, under the elapsed time, how far ahead of or behind your best you are
at the same point, and the summary says whether you beat it.

![Walking a route, Dark](screenshots/dark-route-path.png)

![Walking a route, Light](screenshots/light-route-path.png)

The same route on the map, with the walked part drawn over OpenStreetMap
tiles and the walker's dot following along.

![A route on the map, Dark](screenshots/dark-route-map.png)

![A route on the map, Light](screenshots/light-route-map.png)

### HIIT
The current phase and its countdown, the round, and what comes next. NEXT
skips to the next phase (FINISH on the last one). END finishes the workout
straight to the summary.

![HIIT](screenshots/dark-hiit.png)

Workouts are built on the treadmill. A phase can ramp, with its speed and
incline sliding from a start value to an end value over the phase. Built a
one-off you don't want to keep? **START / NOT SAVED** runs it straight away
without saving it.

![HIIT editor](screenshots/dark-hiit-editor.png)

![A ramped phase](screenshots/dark-hiit-ramp.png)

---

## After a walk

### The summary
One screen. Time, distance, calories and climb, then speed, pace and heart
rate, each with its maximum (or best pace) underneath. Below the figures are the
Heart graph, the splits and the recovery curve. The warm-up and cool-down are
left out. Next to the coach's line is the first thing this walk beat (a record
against earlier walks of the same kind, or a streak), with **+N** for the rest.
Tap Heart, Splits or Recovery to open it full screen. A panel with nothing to
show is left out, and the others grow to fill the space.

![Summary, Dark](screenshots/dark-summary.png)

![Summary, Light](screenshots/light-summary.png)

### The Heart view
Full screen, from the Heart panel. Use the tabs or a sideways swipe to switch
views; tap ‹ SUMMARY, swipe down or press back to close. Pulse and belt speed over the walk on the zone bands, with the incline shaded
underneath and a legend for all three under the graph, time spent in each zone,
average and peak heart rate, and a VO2 max estimate from this run.

![Heart view, Dark](screenshots/dark-summary-heart.png)

![Heart view, Light](screenshots/light-summary-heart.png)

### Splits
Each mile or km of the run (following the units setting): its time, distance,
pace, average speed, average heart rate and climb, then the part left over. The fastest whole split is highlighted.

![Splits, Dark](screenshots/dark-summary-splits.png)

![Splits, Light](screenshots/light-summary-splits.png)

### Recovery
Your pulse through the cool-down, coloured by heart-rate zone, from the moment
the run ended, and how far it fell after one and two minutes. Shown when the
cool-down ran for at least a minute with a heart-rate strap on.

![Recovery, Dark](screenshots/dark-summary-recovery.png)

![Recovery, Light](screenshots/light-summary-recovery.png)

### A plan day
On a day from a training plan, Splits keep their place and gain a line
along the bottom: **vs last**, this run against the last one of the same
kind, with what got better in green. Tap the line for the full comparison:
intervals rep for rep, tempo runs by the tempo part, easy runs by metres per
heartbeat, and hill reps only with hill reps. **VIEW PLAN PROGRESS** beside
DONE opens the plan's progress.

![A plan day's summary, Dark](screenshots/dark-summary-compare.png)

---

## Alarms

### Belt still moving
Shown when the console has told the treadmill to stop and the belt has not.
See [SAFETY.md](../SAFETY.md#a-belt-that-will-not-stop).

![Belt still moving](screenshots/dark-alarm-runaway.png)

### Safety key removed
Pulling the key stops the belt in hardware; the console notices and shows this
until the key is back in. It goes away by itself, with no button to press, and
RESUME starts the belt again.

![Safety key removed](screenshots/dark-alarm-key.png)

---

## Settings

All on the treadmill's own screen, in the same theme as the rest of the
interface. No config files, no rebuild.

### Who walks
Each person keeps their own totals and history, can be linked to a Home
Assistant person, and chooses whether they are coached and recorded. Inside a
person: date of birth, resting and maximum heart rate, their zones, what the
console has learned about their heart, and their max auto speed.

![Who walks, Dark](screenshots/dark-settings-people.png)

![Who walks, Light](screenshots/light-settings-people.png)

### Heart rate
Where the pulse comes from (a strap, the board's grips, or whichever is
there), and the paired straps. Any monitor using the standard Bluetooth heart
rate service works, and more than one can be paired.

![Heart rate](screenshots/dark-settings-hr.png)

### Home Assistant
The MQTT broker the treadmill publishes to, and where the console reads its
routes from. All optional.

![Home Assistant](screenshots/dark-settings-ha.png)

### Treadmill
Warm-up and cool-down length and speed, how quickly the deck moves, the open
lap, and the range the board reports.

![Treadmill](screenshots/dark-settings-deck.png)

### My routes
The routes on the console, and whether a route shows the path ahead or the map,
which basemap, and how many tiles to keep.

![My routes](screenshots/dark-settings-routes.png)

### Coach
How much it talks, in what voice, and whether Home Assistant writes the lines.

![Coach](screenshots/dark-settings-coach.png)

### Interface
Dark or Light. The treadmill behaves identically in both.

![Interface](screenshots/dark-settings-ui.png)

### Display
Kilometres or miles everywhere, screen resolution, sleep, clock, brightness,
and the HIIT warning over other apps.

![Display](screenshots/dark-settings-screen.png)

On a 1920 × 1080 panel the same screens are scaled up to fill it.

![Welcome at 1920 × 1080](screenshots/dark-welcome-1920.png)

### About
The app version, and the motor board read over USB at start-up.

![About](screenshots/dark-settings-about.png)
