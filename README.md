# STRIDE

**Your treadmill, without the subscription.** STRIDE replaces the iFit software
on a NordicTrack console with an app that runs training plans, holds your heart
rate in a zone, walks real outdoor routes, runs HIIT, and tells you how every
run went. No login, no internet, nothing to pay.

**v1.0.0** · runs on the **NordicTrack Commercial 1750** (Android 7 and later,
the modern 10-inch display) · Apache-2.0

| | |
|---|---|
| ![A run holding heart-rate zone 2](docs/screenshots/light-oval-zone.png) | ![An outdoor route on the map while you walk it](docs/screenshots/light-route-map.png) |
| ![Today's plan run on the home screen, one tap to start](docs/screenshots/light-plan-upnext.png) | ![The summary after a run](docs/screenshots/light-summary.png) |

<sub>Rendered from the console's own interface with made-up people and numbers.
**[Every screen, in Light and Dark →](docs/GALLERY.md)**</sub>

> ⚠️ **STRIDE drives a motorised treadmill, belt speed included.** Read
> [SAFETY.md](SAFETY.md) before you install anything. The physical safety key
> is always the stop that counts, and every speed the app asks for is clamped to
> the range the motor board reports for itself.

---

## Why you'll want it

- **A coach that plans your weeks.** 21 training plans, from a first 5k to a
  marathon, and today's run waiting on the home screen.
- **A treadmill that holds your heart rate.** Pick a zone and the belt
  speeds up or slows down to keep you in it. It learns how *your* heart
  answers.
- **Outdoor routes, indoors.** Load a GPX of a walk or run you love and the
  deck climbs its hills while the map follows you along it.
- **Every number afterwards.** Splits, heart-rate graph, time in zone,
  recovery, VO2 max, and how today compares with last time.
- **Everything in Home Assistant**, with no integration to install.
- **It all stays on your treadmill.** No account and no cloud.

---

## Run types

Pick a person on the home screen and choose what kind of run it is.

| | |
|---|---|
| **Plan run** | Today's workout from your training plan: easy, long, intervals, tempo, hills, tests and races. One tap from the home screen. |
| **Free run** | You set the pace and the incline. You can add an end: a time, a distance, or a clock time, and the console cools you down when you get there. |
| **My routes** | A real outdoor route from a GPX file, replayed as incline, with a live map or the path ahead. |
| **Guided** | Steady, Rolling hills, Pyramid or Long climb. The console moves the deck; the pace is yours. |
| **HIIT** | Timed phases of speed and incline, grouped into rounds. Build and edit them on the treadmill, or start from Beginner, Intermediate or Advanced. |

Every run gets a warm-up and a **COOL DOWN**, and you can pause, skip ahead or
end it at any point.

| | |
|---|---|
| ![What kind of run are we doing today?](docs/screenshots/light-choose.png) | ![A HIIT workout in progress](docs/screenshots/light-hiit.png) |

---

## Training plans

**21 plans**, from a first 5k up to an advanced marathon, 8 to 18 weeks long.
Pick a distance, a level and a start or race date, then set your paces from a
recent race time.

- **Up Next** on the home screen has today's run ready: tap **START RUN**. On a
  rest day you can still run the next session early, or choose another day's run.
- **Each day runs itself.** Intervals by the metre, tempo runs that build to a
  peak and ease off, hill reps at 5 %, and long runs at your easy pace.
- **Pick a heart-rate zone during the run** on easy, long, fast and walk days
  if you'd rather run by heart rate than by the plan's speed.
- **Rest, strength and cross-training days** are ticked off by hand, and
  **outdoor runs** can be logged with whatever your watch measured.
- **Move a day** when life gets in the way.
- **Progress** shows each week, compares every run with your last of the same
  kind, and offers new paces after a test run.
- Plan runs carry their own 📅 mark in History.

| | |
|---|---|
| ![A plan's week](docs/screenshots/light-plan-home.png) | ![Plan progress over the weeks](docs/screenshots/light-plan-progress.png) |
| ![One plan day, step by step](docs/screenshots/light-plan-day.png) | ![Choose another run from the plan](docs/screenshots/light-plan-choose.png) |

---

## Heart-rate zones that drive the belt

Pair one or more Bluetooth chest straps, or use the handlebar grips. Five zones
are worked out for each person from age, resting and maximum heart rate, and
the HUD shows your zone and a live heart-rate graph.

**Zone targeting:** choose a zone from the **ZONE** control and the console
moves the belt to keep your pulse in it. It learns how each person's heart
answers a change of pace, walking and running apart, so it makes one move and
waits for your pulse to follow instead of overshooting. On a route it also
changes pace with the grade before the hill reaches your heart.

Each person has a maximum auto speed, and **any press of SPEED takes the belt
back**. Zone targeting is off until you switch it on, and is never remembered
between runs. [SAFETY.md](SAFETY.md) has the exact rules.

| | |
|---|---|
| ![The ZONE control](docs/screenshots/light-zone-menu.png) | ![Heart-rate zone settings for a person](docs/screenshots/light-settings-hr.png) |

---

## Mapped routes

Walk your favourite outdoor route on the treadmill. The console fetches GPX
files from a folder on Home Assistant, works out each route's hills, and
replays them as incline. While you walk you can watch your dot move along an
**OpenStreetMap** map (street or satellite, tiles cached on the console), or
the **path ahead** with the next climb coming. Walk a route there and back, and
STRIDE remembers your best time on each one.

| | |
|---|---|
| ![A route on the map](docs/screenshots/light-route-map.png) | ![The path ahead on a route](docs/screenshots/light-route-path.png) |
| ![Picking a route](docs/screenshots/light-routes-grid.png) | ![A guided hill profile](docs/screenshots/light-guided-path.png) |

More in [docs/ROUTE_MAP.md](docs/ROUTE_MAP.md).

---

## Summaries and metrics

**During the run:** speed, pace, incline, distance, time, calories, climb,
heart rate and zone, plus a countdown for every phase of a plan or HIIT
workout.

**After the run,** one screen has the totals and averages (time, distance,
calories, climb, speed, pace, heart rate and incline) and three panels. Tap any
of them to open it full screen:

- **Heart:** pulse, speed and incline over the run, time in each zone, and a
  VO2 max estimate.
- **Splits:** every mile or kilometre with its pace, pulse and climb.
- **Recovery:** how fast your heart rate fell during the cool-down.

Warm-up and cool-down don't count toward the totals. On a plan day, a
**vs last** panel compares the run with your last one of the same kind.

| | |
|---|---|
| ![The Heart panel full screen](docs/screenshots/light-summary-heart.png) | ![Splits](docs/screenshots/light-summary-splits.png) |
| ![Recovery after the cool-down](docs/screenshots/light-summary-recovery.png) | ![A plan run against the last one](docs/screenshots/light-summary-compare.png) |

---

## History

Each person's runs stay on the console: distance per week and VO2 max over the
last twelve weeks, and every run listed with its time, distance, pulse and VO2.
Tap a run to open its whole summary again. Guests aren't recorded.

| | |
|---|---|
| ![History](docs/screenshots/light-history.png) | ![A past run opened again](docs/screenshots/light-history-run-heart.png) |

---

## And also

- **Home Assistant with nothing installed.** Enter your MQTT broker on the
  console and a **Treadmill** device appears: speed, incline, distance, pace,
  pulse, zone, calories, climb, alarms and more. Each person gets a **Last
  Run** record, a **VO2 Max** trend, and their training plan's status. The
  [`homeassistant/`](homeassistant) folder has optional extras: an AI coach
  that talks during the run, reminders, weekly totals and a dashboard.
- **Bluetooth FTMS.** The console advertises itself as a standard fitness
  machine, so Zwift, Kinomap and similar apps can read it.
- **Dark and Light** themes.
- **Everything is set on the treadmill's own screen:** people, heart rate,
  Home Assistant, routes, the coach and the display. No config files.

| | |
|---|---|
| ![People on this treadmill](docs/screenshots/light-settings-people.png) | ![The Dark theme](docs/screenshots/dark-oval-zone.png) |

---

## Will it work on my treadmill?

| | |
|---|---|
| **Known good** | **NordicTrack Commercial 1750** |
| Console | Gen 6 embedded, **Android 7.0 or later**, the modern **10-inch** display (laid out at 1280 × 800, and scales up to 1920 × 1080 panels) |
| Motor board | FitPro, device id `0x04` |
| Reported ranges | incline −3 to +15 %, speed 0.8 to 19.31 km/h |

Other Gen 6 NordicTrack and ProForm consoles on a FitPro board are likely
candidates, but nobody has tried yet. You also need a console you can reach
with `adb`, which varies most by model and year.
[`console/usbprobe`](console/usbprobe) asks your board what it is and changes
nothing.

**Please [report your board](https://github.com/1h8fulkat/strideApp/issues/new/choose)**,
working or not. It's the most useful thing you can do for the project.

> **Gen 7 / iFit 2.0.** Second-hand reports say this update closes the route
> everything here depends on. Decline it until somebody knows either way.

---

## Install it

**[docs/INSTALL.md](docs/INSTALL.md)** walks through every step with pictures.
In short:

1. **Factory reset the console** and stay offline.
2. **Enable privileged mode:** tap ten times, wait seven seconds, tap ten more,
   then answer the challenge code.
3. **Stop iFit locking you out:** force stop iFit Admin and remove its two
   permissions, then uninstall iFit.
4. **Enable ADB over Wi-Fi.**
5. **Run [`tools/unchain.sh`](tools/unchain.sh)** to disable the iFit packages.
6. **Identify your board** with [`console/usbprobe`](console/usbprobe).
7. **Build and install STRIDE.** All you need is Docker:

   ```sh
   git clone https://github.com/1h8fulkat/strideApp.git
   cd strideApp
   tools/docker-build.sh
   STRIDE_DEVICE=<console-ip>:5555 tools/docker-deploy.sh
   ```

   See [docs/DOCKER.md](docs/DOCKER.md) for the details.
8. **Optional:** enter your MQTT broker under Settings → Home Assistant, and
   point the console at your routes folder.

After step 7 you have a treadmill with no subscription. A factory reset always
puts the original software back.

---

## Contribute

STRIDE is built by the people who use it, and there's plenty to do:

- **Report your treadmill.** Run `usbprobe` and
  [open an issue](https://github.com/1h8fulkat/strideApp/issues/new/choose)
  with the result, even if it didn't work.
- **Fix the install guide.** If you got stuck anywhere, that's a bug in the guide.
- **Design screens without a treadmill.** The interface is one HTML page,
  [`hud.html`](console/stride/app/src/main/assets/ui/hud.html), that opens in
  any desktop browser with a stubbed treadmill behind it.
- **Test it headlessly.** `tools/ui-test.sh all` drives the interface in both
  themes, and `tools/screenshots.sh` re-renders every picture in this README.

Start with **[CONTRIBUTING.md](CONTRIBUTING.md)**. It covers the layout,
testing in a browser, the console's old browser engine (Chromium 51, so
ES2015 and no flex `gap`), and the rules for anything that moves the belt.
What changed in each version is in [docs/RELEASE_NOTES.md](docs/RELEASE_NOTES.md).

### What's in here

| | |
|---|---|
| [`console/stride`](console/stride) | The Android app: Kotlin runs the treadmill, HTML draws the screen. |
| [`console/usbprobe`](console/usbprobe) | Reads the motor board's identity and ranges. Changes nothing. |
| [`homeassistant/`](homeassistant) | Optional scripts: coach, reminders, totals, dashboard, route tools. |
| [`protocol/`](protocol) | The [FitPro serial protocol](protocol/FITPRO_PROTOCOL.md), decoded. Start here for a different machine. |
| [`tools/`](tools) | Install, build, deploy, test and screenshot scripts. |
| [`docs/`](docs) | Install guide, Docker build, route map, gallery, release notes. |

---

## A fork, and thanks

STRIDE was created by Keran McKenzie ([The Idea Works](https://theidea.works))
as **[keranm/strideApp](https://github.com/keranm/strideApp)**: the jailbreak,
the FitPro protocol work, the console app, the Home Assistant side and most of
the install guide start there. Read the
[original write-up of how the jailbreak works](https://theidea.works/blog/jailbreak-nordictrack-treadmill/).

This fork makes STRIDE work on the **NordicTrack Commercial 1750** with an
Android 7 console and the 10-inch display, and adds training plans, heart-rate
zone targeting that drives the belt, HIIT, run targets, the route map, run
summaries and History. Upstream promised that the app only ever suggested
speed; **this fork drives it**, which is why [SAFETY.md](SAFETY.md) matters.
Upstream's signed APK doesn't contain any of this and is signed with a
different key. Problems belong on
[this fork's issues](https://github.com/1h8fulkat/strideApp/issues).

**[nordictrack-ftms-bridge](https://github.com/ciarancoffey/nordictrack-ftms-bridge)**
by [ciarancoffey](https://github.com/ciarancoffey) showed that an iFit console
can be a Bluetooth LE peripheral. That project is AGPL-3.0, so no code moves
between them; STRIDE's FTMS is built from the published Bluetooth SIG
specification. The install guide's [own credit](docs/INSTALL.md#credit) covers
the community Gen 6 guide its first steps follow.

---

## Licence

[Apache-2.0](LICENSE), as upstream; the upstream copyright notice is kept in
[NOTICE](NOTICE). Hobby software with no warranty; see [SAFETY.md](SAFETY.md).

STRIDE is an independent project, built for compatibility with hardware its
authors own. Not affiliated with or endorsed by iFIT, ICON Health & Fitness,
NordicTrack, ProForm, Apple or Home Assistant. Trademarks belong to their
owners and are used here only to say what this works with. This repository
contains no code from any of those companies.
