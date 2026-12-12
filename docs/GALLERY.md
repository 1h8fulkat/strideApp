# Screenshots

1280×800, straight off the console. Mocked-up numbers, made-up names.

## The interface

One layout in two themes, picked under Settings → Interface. The treadmill
behaves the same in both.

### Dark
Navy and cyan. A 400 m oval, lap count in the middle.

![Dark](screenshots/oval-dark.png)

### Light
The same screen on white and light grey, for a bright room.

## A guided walk

The oval is replaced by the ground ahead — the profile, where you are on it,
and the next segment. STRIDE moves the incline; "lift to 6.4 km/h" is a
suggestion, and the belt only sets its own speed when a target heart-rate zone
is switched on.

![Dark, guided walk](screenshots/ui-dark.png)

## Settings

On the treadmill's own screen. No config files, no rebuild.

### Who walks
Everyone gets their own totals. Coaching and recording are per person, and can
be linked to a Home Assistant `person`.

![Who walks](screenshots/settings-who-walks.png)

### Heart rate
Bluetooth chest straps, using the standard heart rate service — the scan
filters on service UUID, not brand, so most straps work.

![Heart rate](screenshots/settings-heart-rate.png)

### Display
Kilometres or miles, and everything that comes with living with a screen
that's on all day. Units change every screen and everything published; the
board stays metric underneath either way.

![Display](screenshots/settings-display.png)

### About
The board line is read over USB at startup.

![About](screenshots/settings-about.png)

## Welcome

Nobody is set up out of the box, so it offers a guest walk until you add
people.

![Welcome](screenshots/welcome.png)
