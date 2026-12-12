# Security

STRIDE drives a motorised treadmill. Here a security problem and a safety
problem are often the same problem: anything that lets someone or something
move the belt when the person standing on it did not ask for it. Read
[SAFETY.md](SAFETY.md) alongside this.

This is a fork of [keranm/strideApp](https://github.com/keranm/strideApp).
Reports about this repository come here, not upstream.

## Reporting

Open a
[private security advisory on this fork](https://github.com/1h8fulkat/strideApp/security/advisories/new)
rather than a public issue, so it can be looked at before it is widely known.
If the problem is also in upstream STRIDE, report it to
[keranm/strideApp](https://github.com/keranm/strideApp/security) as well.

Please include what you were running (the commit you built from), what you
did, and what happened. If it involves the belt or deck moving, say so
first; those are read first.

This is a hobby fork maintained by one person, not a company with a response
team. You will get an acknowledgement and an honest answer about whether and
when it can be fixed.

## Supported versions

The tip of `main`. There are no releases, release branches or backports for
this fork: you update by building from source and reinstalling. A build from
months ago is a build nobody is looking after.

## What this software assumes

These are design decisions, not oversights. Knowing them is most of the
security model.

**Your network is the boundary.** Keep the console, the MQTT broker and Home
Assistant on a network you trust. Nothing here is meant to be exposed to the
internet.

- **MQTT** is plain TCP with a username and password by default. Settings →
  Home Assistant has a **Use TLS** switch (port 8883), but the console's clock
  and certificate store are old, so plain MQTT on a home network is the
  expected setup.
- **The coach's voice** is fetched from Home Assistant over plain HTTP on the
  local network, because certificate validation fails on this console.
- **Routes** are fetched from Home Assistant's `/local/` folder, which Home
  Assistant serves **without authentication**. Anyone who can reach Home
  Assistant and guess a filename can download a route, and a route usually
  starts at somebody's front door. See
  [docs/ROUTE_MAP.md](docs/ROUTE_MAP.md#privacy-since-it-is-now-a-real-question).
- **Map tiles** are fetched over HTTPS from the tile server set in Settings →
  My routes (OpenStreetMap by default), which therefore sees the console's IP
  address and the area of each route walked. The console caches tiles so a
  route walked twice is fetched once. Leave the map view off if that matters.
- **Bluetooth.** The console advertises a standard Fitness Machine (FTMS)
  service that anyone nearby can connect to and read: speed, incline,
  distance and pulse. It is **telemetry only**: there is no control point, so a
  connected app cannot start, stop or change the belt.

**ADB is a key to the treadmill.** Installing STRIDE means enabling ADB over
Wi-Fi, and anyone who can use it can install software and start the belt. It
is authenticated (the console only accepts host keys it has been shown), so
guard the computer's ADB key as you would an SSH key, and never authorise a
host you do not control.

**The console holds credentials in the clear.** The broker password and, if
you use the folder-sensor route listing, a Home Assistant **long-lived access
token** live in the app's private storage, readable by root and by anything
running as the app. That token has the full rights of the Home Assistant user
who created it; create it for a user with as little access as you can. The
settings screen is never sent the stored password or token, only whether one
exists. The token is optional: a plain `index.json` beside the routes needs
none.

**Debug builds are for the bench.** A debug build is `debuggable`: other
software on the console can read its stored settings, and the WebView's
DevTools socket is open. A release build (`tools/docker-build.sh release` or
`./run.sh release`, with a signing key named in `local.properties`) closes
both. See
[docs/DOCKER.md](docs/DOCKER.md#release-builds).

**Build-time credentials end up in the APK.** Broker details, Home Assistant
address and token placed in `console/stride/local.properties` are compiled
into the app as first-run defaults. `local.properties` is gitignored; also
never share an APK built with them in place.

**The physical safety key outranks everything.** No software failure should be
able to keep the belt running when that key is pulled. If you find a way it
can, that is the most serious report this project can receive.

## Out of scope

- Anything that needs physical access to an unlocked console. Whoever is
  standing at the treadmill can already press the buttons.
- The treadmill's own firmware and its stock software. Those belong to their
  vendor, though reports are still welcome.
- Home Assistant, Mosquitto, OpenStreetMap or any other service you point this
  at.
