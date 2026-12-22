# STRIDE

**Replace the iFit software on a NordicTrack treadmill. Keep the belt, lose the subscription.**

> **This is a fork.** STRIDE was created by Keran McKenzie
> ([The Idea Works](https://theidea.works)) as [keranm/strideApp](https://github.com/keranm/strideApp), and the jailbreak,
> the FitPro protocol work, the console app and the Home Assistant side all
> start there. Read the
> [original write-up of how the jailbreak works](https://theidea.works/blog/jailbreak-nordictrack-treadmill/)
> for the story behind it. This fork adapts STRIDE to an older console
> (Android 7.0) and has since grown a good deal of its own: heart-rate zone
> targeting that drives the belt, HIIT, run targets, a route map, a single
> Dark/Light interface and more. See [What this fork changes](#what-this-fork-changes).
> Problems with anything here belong on
> [this fork's issues](https://github.com/1h8fulkat/strideApp/issues), not
> upstream's.

> ⚠️ **This drives a motorised treadmill, and it drives the belt speed.** Read
> [SAFETY.md](SAFETY.md) before you install anything. Upstream STRIDE promised
> that only the incline was driven and speed was only ever suggested. **This
> fork withdraws that promise** so the console can hold a heart-rate zone.
> Zone targeting is off unless you switch it on for a walk. The physical
> safety key is still the stop that matters, and every commanded speed is
> clamped to the range the board reports for itself.

> 🚧 **Hobby software, one known-good machine.** Nothing here is supported.
> It is in daily use on one treadmill. A factory reset puts the original
> software back.

> **Gen 7 / iFit 2.0.** Second-hand reports say this update closes the
> privileged-mode route everything here depends on. Decline it until somebody
> knows either way.

The console on a NordicTrack is an Android tablet talking to a separate motor
board. STRIDE replaces what runs on the tablet and leaves the motor board
alone. The belt and the deck work with no login, no subscription and no
internet. If you want it, everything the machine knows also turns up in Home
Assistant as ordinary entities.

![STRIDE on a NordicTrack console, Dark theme](docs/screenshots/dark-oval-zone.png)

<sub>Rendered from the console's own interface with made-up people and numbers.
**[Every screen, in Dark and Light →](docs/GALLERY.md)**</sub>

---

## What it does

**Four ways to walk or run**, picked per person on the welcome screen:

| | |
|---|---|
| **Free run** | You set the pace and the incline. Optionally a **target**: run for a time, a distance, or until a clock time, then cool down on its own. Time and distance count from the end of the warm-up. |
| **My routes** | An outdoor walk from a GPX file, replayed as incline. The console fetches routes from Home Assistant itself and can draw them on OpenStreetMap while you walk, or show the path ahead. A route can be walked there and back. |
| **Guided** | Steady, Rolling hills, Pyramid or Long climb, for a set time or open-ended. The console moves the deck; the pace is yours unless zone targeting is on. |
| **HIIT** | Timed phases of speed and incline, grouped into rounds, built and edited on the treadmill. Beginner, Intermediate and Advanced presets. |

**Heart-rate zones.** Pair one or more Bluetooth chest straps (or use the
board's handlebar grips, where the machine has them). Five zones are worked
out per person from age, resting and maximum heart rate. The HUD shows your
zone and a live heart-rate graph.

**Zone targeting.** Pick a zone from the ZONE control and the console moves
the belt to keep your pulse in it. It learns how each person's heart answers
a change of pace (walking and running separately), makes one move at a time
and waits for your pulse to answer. On a route or guided walk it also changes
pace with the grade as the deck tilts. On easy, long, fast and walk
training-plan days the ZONE control is offered during the run in the same
way, and the plan's speeds stop while a zone is set. It stops climbing and shows NO
RESPONSE if your pulse does not follow, respects a per-person **max auto
speed**, and any press of SPEED takes the belt back. Off by default, never
remembered between walks. [SAFETY.md](SAFETY.md) has the exact rules.

**Starting and stopping.** A warm-up you can skip or pause. **COOL DOWN**
eases the belt to the cool-down pace and runs the cool-down to zero; routes
and guided walks end through it too. The summary leaves the cool-down out.

**After the walk.** One screen with time, distance, calories, climb, speed,
pace and heart rate, plus panels for the Heart graph (pulse, speed and incline
over the walk, time in each zone, a VO2 max estimate), the splits and the
recovery after the cool-down. Tap a panel to open it full screen.

**History.** Each person's workouts stay on the console: distance per week and
VO2 max over the last twelve weeks, and every workout listed with its time,
distance, pulse and VO2. Tap a workout to open its summary again, with its
panels, its heart-rate graph, and what it beat at the time. Workouts recorded
before this feature can't be opened. Guests are not recorded.

| | |
|---|---|
| ![History, Dark](docs/screenshots/dark-history.png) | ![A past workout's Heart view, Dark](docs/screenshots/dark-history-run-heart.png) |

**Training plans.** 21 plans from a first 5k to an advanced marathon, 8 to
18 weeks long, per person. Pick a distance, a level and a start or race date,
then set your paces from a recent race time. Each treadmill day runs as a
workout with the console's warm-up and cool-down, and Up Next on the
welcome screen starts today's in one tap: easy and long runs,
intervals by the metre, tempo runs, hill reps at 5%, tests and races. Rest,
strength and cross-training days are ticked off by hand, and outdoor runs
can be logged with whatever you measured. The plan keeps the week's
progress, compares each run with your last of the same kind, offers new
paces after a test, and sends the plan to Home Assistant and the coach.
Guests don't get plans.

| | |
|---|---|
| ![A plan's week, Dark](docs/screenshots/dark-plan-home.png) | ![A plan day's summary, Dark](docs/screenshots/dark-summary-compare.png) |

**A stop that stops.** If the belt keeps moving after the console has told it
to stop, the console works through different stop commands and puts a
full-screen **Belt still moving** alarm up, telling you to press the red
button or pull the key. Pulling the safety key during the warm-up holds the
warm-up rather than skipping it.

**Dark or Light.** One interface in two palettes, picked under Settings →
Interface. The treadmill behaves identically in both.

**Kilometres or miles** on every screen, summary and published value. The
board stays metric underneath.

**Bluetooth FTMS.** The console advertises itself as a standard fitness
machine, so Zwift, Kinomap and similar apps can pair with it directly.
Telemetry only: they can read the treadmill but cannot drive it.

**Everything is set on the treadmill's own screen.** Who walks, heart rate,
Home Assistant, treadmill behaviour, routes, the coach, the interface and the
display. No config files, no rebuild.

---

## Home Assistant needs nothing installed

Enter your MQTT broker in Settings → Home Assistant and a **Treadmill** device
appears through MQTT discovery: speed, incline, distance, elapsed time, pulse,
calories, mode, workout, pace, average and maximum speed and incline, climb,
heart-rate zone, target zone, predicted pulse, walker, zone control, and
runaway and belt-slip alarms. Each person gets their own device with a **Last
Run** record of their latest walk, and a **VO2 Max** sensor that takes each
run's estimate when the run gives one, so Home Assistant's statistics draw the
trend.

No integration, no YAML, no custom component. Build whatever dashboard you
like from those entities.

The [`homeassistant/`](homeassistant) folder holds optional extras: a coach
that writes its lines with your AI integration, reminders, weekly and monthly
totals, and a health dashboard.

---

## What this fork changes

Compared with [keranm/strideApp](https://github.com/keranm/strideApp):

* **Runs on Android 7.0.** `minSdk` 24 instead of 28, for an older console,
  with STRIDE as the home app.
* **Heart-rate zone targeting that drives the belt**, predictive rather than
  reactive, with a per-person heart model learned on the console. The
  "speed is only suggested" rule is withdrawn. See [SAFETY.md](SAFETY.md).
* **Routes pace with the grade** while zone targeting is on, from a learned
  per-person hill cost.
* **HIIT workouts** and **run targets** (time, distance, clock).
* **Post-walk analytics**: the Heart view, time in zone, a per-run VO2 max
  estimate, and the cool-down left out of the figures.
* **COOL DOWN replaces STOP**, and every route and guided walk ends with a
  cool-down. Routes are warmed up to. Pausing in the warm-up returns to it.
* **A stop that actually stops**, and a full-screen alarm when it does not.
  This board accepted a pause, reported itself paused and kept the belt
  turning. The details are in [SAFETY.md](SAFETY.md#a-belt-that-will-not-stop).
* **A route map** on OpenStreetMap, with tiles fetched and cached by the
  console. See [docs/ROUTE_MAP.md](docs/ROUTE_MAP.md).
* **The console fetches its own routes** from a folder on Home Assistant,
  instead of waiting for a retained MQTT message.
* **Imperial units everywhere.**
* **One interface in Dark and Light.** Upstream's five interfaces became one
  HUD with two themes, and the settings screen follows the theme.
* **More in Home Assistant**: pace, zone, predicted pulse, climb, a
  retained per-person last-run record, and a per-person VO2 max trend.
* **[docs/DOCKER.md](docs/DOCKER.md)**: build and deploy with nothing installed
  but Docker.

---

## Will it work on my treadmill?

Maybe. It is proven on two consoles of the same model:

| | This fork | Upstream |
|---|---|---|
| Model | NordicTrack C 1750 | NordicTrack C 1750 |
| Console | Gen 6 embedded, Android 7.0 | Gen 6 embedded "CLASSIC", Android 9 |
| Motor board | FitPro, device id `0x04` | FitPro, device id `0x04` |
| Reported ranges | incline −3 to +15 %, speed 0.8 to 19.31 km/h | incline −3 to +12 %, speed 1.6 to 20 km/h |

Other Gen 6 NordicTrack and ProForm consoles on a FitPro board are likely
candidates, but nobody has tried. You also need a console you can reach with
`adb`, which is the part that varies most by model and year.
[`console/usbprobe`](console/usbprobe) asks your board what it is and changes
nothing. It runs on the console, so it comes after ADB is set up (step 6
below).

**Please [report your board](https://github.com/1h8fulkat/strideApp/issues/new/choose)**,
working or not.

---

## Installing

**[docs/INSTALL.md](docs/INSTALL.md)** has the full step-by-step. In outline:

1. **Factory reset the console.** Stay offline afterwards.
2. **Enable privileged mode.** Tap ten times, wait seven seconds, tap ten more,
   then answer the challenge code.
3. **Force stop iFit Admin** (`com.ifit.eru`) and remove its two permissions,
   then force stop and uninstall iFit (`com.ifit.standalone`).
4. **Enable ADB over Wi-Fi.**
5. **Run [`tools/unchain.sh`](tools/unchain.sh)** to disable the iFit packages
   and install a launcher.
6. **Identify your board** with [`console/usbprobe`](console/usbprobe).
7. **Build and install STRIDE from this repository.** The easy way needs only
   Docker: `tools/docker-build.sh`, then `tools/docker-deploy.sh`. See
   [docs/DOCKER.md](docs/DOCKER.md). Upstream's signed release APK does not
   contain this fork's changes, and is signed with a different key, so it
   cannot be installed over a build of this fork (or the other way round)
   without uninstalling first and losing your settings.
8. **Optional:** enter broker details on the console to get the treadmill into
   Home Assistant, and point it at your routes folder.

Stop after step 7 and you have a treadmill with no subscription.

---

## Configuration

**The console configures itself**, on its own screen, under Settings. See the
[settings screenshots](docs/GALLERY.md#settings).

**The optional Home Assistant scripts read one file:**

```sh
cp homeassistant/stride.conf.example homeassistant/stride.conf
```

Every key is documented in the example. Leave a subject blank and it is simply
left out. `stride.conf` is gitignored. For weekly and monthly totals, copy
[`homeassistant/packages/stride.yaml`](homeassistant/packages/stride.yaml) into
your Home Assistant config.

---

## What's in here

| | |
|---|---|
| [`console/stride`](console/stride) | The Android app: Kotlin for the treadmill, HTML for the screen. |
| [`console/usbprobe`](console/usbprobe) | Reads the motor board's identity and ranges. Changes nothing. |
| [`homeassistant/`](homeassistant) | Optional scripts: coach, reminders, totals, dashboard, route tools. |
| [`protocol/`](protocol) | The [FitPro serial protocol](protocol/FITPRO_PROTOCOL.md), decoded and written down. Start here for a different machine. |
| [`tools/`](tools) | Install, build, deploy and test scripts. `tools/ui-test.sh all` runs the interface tests headlessly; `tools/screenshots.sh` re-renders the gallery. |
| [`docs/`](docs) | Install guide, Docker build, route map, gallery. |

---

## How it's put together

- **Kotlin owns the treadmill, HTML owns the screen.** The interface is one
  HTML page in the console's WebView. A tap on SPEED+ goes through Kotlin,
  which clamps it to what the board says it can do.
- **The console is old.** Android 7.0 ships a Chromium 51 WebView with no way
  to update it, so the page is held to ES2015 and to the CSS that engine
  understands. `tools/ui-test.sh es` enforces it.
- **Every decision about moving the belt on its own is in pure, tested Kotlin**
  (`ZoneControl.kt`, `HillPace.kt`), with simulated hearts in the unit tests.
- **The coach decides when to speak, Home Assistant decides what it says.** With
  Home Assistant unreachable it still marks your kilometres with built-in lines.
- **Coaching and recording are per person.** Guests get neither.

[CONTRIBUTING.md](CONTRIBUTING.md) covers the layout, testing in a browser,
and the rules for anything that moves the belt.

---

## Thanks

**[keranm/strideApp](https://github.com/keranm/strideApp)** by Keran McKenzie,
which this is a fork of: the jailbreak, the FitPro protocol notes, the console
app, the Home Assistant side and most of the install guide.

**[nordictrack-ftms-bridge](https://github.com/ciarancoffey/nordictrack-ftms-bridge)**
by [ciarancoffey](https://github.com/ciarancoffey) showed upstream that an iFit
console can be a Bluetooth LE peripheral, which is what makes FTMS possible.
That project is AGPL-3.0 and STRIDE is Apache-2.0, so no code moves between
them; STRIDE's FTMS is built from the published Bluetooth SIG specification.

The install guide's [own credit](docs/INSTALL.md#credit) covers the community
Gen 6 modding guide its first steps follow.

---

## Licence

[Apache-2.0](LICENSE), as upstream; the upstream copyright notice is kept in
[NOTICE](NOTICE). No warranty; see [SAFETY.md](SAFETY.md).

STRIDE is an independent project, built for compatibility with hardware its
authors own. Not affiliated with or endorsed by iFIT, ICON Health & Fitness,
NordicTrack, ProForm, Apple or Home Assistant. Trademarks belong to their
owners and are used here only to say what this works with. This repository
contains no code from any of those companies.
