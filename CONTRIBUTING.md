# Contributing

Fork it, change it, ship it. STRIDE is [Apache-2.0](LICENSE), so you can do all
of that commercially and without asking me. There's no CLA and you keep the
copyright on what you write.

I built this for my own treadmill. If it's useful to you, take it somewhere I
wouldn't have.

## The most useful thing you can do

**Tell me what board your treadmill has.** Working or not.

Right now the known-good list is one machine, a NordicTrack Commercial 1750 with a
FitPro board, and that's the single biggest thing standing between this working
on my treadmill and working on yours. I'm not buying more treadmills to find
out, so the list can only come from other people.

[`console/usbprobe`](console/usbprobe) asks your board what it is and changes
nothing. Run it and [open an issue](https://github.com/1h8fulkat/strideApp/issues)
with the result, even if the answer is "it didn't work".

Second most useful: **the install guide is unproven.** Nobody who didn't
already know the answers has followed [docs/INSTALL.md](docs/INSTALL.md) end to
end. If you get stuck, the place you got stuck is a bug in the guide. Tell me
where, or send a pull request that fixes it.

## Getting set up

You need the Android SDK and a console you can reach over ADB.

```sh
git clone https://github.com/1h8fulkat/strideApp.git
cd strideApp/console/stride
./run.sh          # builds, installs, launches, tails the log
```

`run.sh` sets `JAVA_HOME` for you. Calling `./gradlew` directly tends to fail
in a way that blames the wrong thing.

The interface is plain HTML —
[`hud.html`](console/stride/app/src/main/assets/ui/hud.html), one document in
two themes, Dark and Light — and it opens standalone in a desktop browser with
a stubbed bridge behind it. You can redesign a screen without going anywhere
near a treadmill:

```sh
open console/stride/app/src/main/assets/ui/hud.html
```

Add `?theme=light` for the Light theme. On the console the theme comes from
Settings → Interface instead. `tools/ui-test.sh ui` drives the page through a
walk in both.

## Where things live

| | |
|---|---|
| `console/stride/` | The Android app. Kotlin drives the machine, HTML draws the screen. |
| `console/usbprobe/` | Read-only board identifier. Writes nothing, moves nothing. |
| `protocol/` | The [FitPro serial protocol](protocol/FITPRO_PROTOCOL.md), decoded. Start here for a different machine. |
| `homeassistant/` | Optional coach, reminders and dashboard scripts. |
| `tools/unchain.sh` | Disables the iFit packages in the order that matters. |

## If you touch anything that moves the belt

This is the one place I'd ask you to be careful, because it's a motor with a
person standing on it.

- **The safety key is the stop of record.** It's hardware and it cuts the
  motor. Nothing in software gets to be the last line.
- **"Speed is only suggested" is no longer true, and isn't a rule to restore.**
  This project used to guarantee that it drove the incline and never chose your
  pace. That was dropped on purpose so the console can hold a heart-rate zone,
  which needs belt speed. If you find a comment or a doc still claiming it,
  that's a leftover — fix it rather than coding to it. The two rules below did
  not go anywhere.
- **Every request is clamped** to the range the board reports for itself, in
  Kotlin, not in the interface. A layout can't outrun the machine, and it
  should stay that way.
- **Say what you tested on.** "Built and installed, board idle, no errors" is
  worth knowing. So is "I haven't walked on this".

Read [SAFETY.md](SAFETY.md) before changing anything in that area.

## Style

Nothing strict. Two habits that make the code readable:

- **Comments explain why, not what.** The tricky parts of this project are all
  "the board reports 0.00 at every speed" or "this console boots at 2010", and
  those facts are invisible from the code alone.
- **Commit messages carry the reasoning.** Look at the log for the shape.

## What I can promise

Not much. This is a side project on one treadmill and I may be slow. If you
send something and I go quiet, chase me, or fork it and carry on without me.
That's what the licence is for.
