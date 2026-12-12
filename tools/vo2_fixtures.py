#!/usr/bin/env python3
"""
Write the made-up runs Vo2EstimateTest reads, in the shape of the console's
1 Hz `zone: trace` log lines.

Made up on purpose: the owner's own captures were the first fixtures and were
replaced before the branch was pushed, so no real heart-rate recording is in
the repository. These are built to look like one rather than to be easy:

- a heart with a known VO2 max (TRUE_VO2), resting 60, max 180, obeying
  %HRR = %VO2R through the same lag the console learns (dead time 15 s, rise
  118 s) — so the estimate has a right answer to come back to;
- a zone 4 run shaped like the owner's: 60 s warm-up at 4.8 km/h, 9.7 km/h by
  hand, loop moves up to 11.6, rolling grades 0-4 %, a 226 s cool-down;
- the things a real strap does: no reading for the first 75 s, a 20 s
  dropout, +/-2 bpm noise, and 3 bpm of cardiac drift over the run;
- a 37 min walk, flat and on a 5 % hill, that never reaches zone 2.

Seeded, so the files are the same every time it is run:

    python3 tools/vo2_fixtures.py
"""
import math
import os
import random

TRUE_VO2 = 48.0
REST, MAX = 60, 180
THETA, TAU = 15, 118.0
OUT = os.path.join(os.path.dirname(__file__),
                   '../console/stride/app/src/test/resources/vo2')


def cost(kph, grade):
    """ACSM, as Vo2Estimate.cost has it."""
    if kph < 1.0:
        return 3.5
    v = kph * 1000 / 60
    g = max(0.0, grade / 100)
    return 3.5 + 0.1 * v + 1.8 * v * g if kph < 7.0 else 3.5 + 0.2 * v + 0.9 * v * g


def heart(plan, rnd, read_from=75, dropout=None, drift=3.0):
    """plan: list of (kph, grade, state) per second. Returns CSV rows."""
    hist, lag, rows = [], 3.5, []
    n = len(plan)
    for t, (kph, grade, state) in enumerate(plan):
        hist.append(cost(kph, grade))
        c = hist[t - THETA] if t >= THETA else 3.5
        lag += (c - lag) * (1 - math.exp(-1 / TAU))
        frac = (lag - 3.5) / (TRUE_VO2 - 3.5)
        bpm = REST + frac * (MAX - REST) + drift * t / n + rnd.gauss(0, 1.0)
        bpm = max(REST, min(MAX + 5, round(bpm)))
        if t < read_from or (dropout and dropout[0] <= t < dropout[1]):
            bpm = 0
        rows.append(f"{t}.0,{bpm},{kph:.1f},{grade:.1f},{state}")
    return rows


def run_plan():
    plan = [(4.8, 0.0, 1)] * 60
    speeds = [(9.7, 240), (10.6, 120), (11.2, 120), (11.6, 600), (11.2, 300),
              (11.6, 160)]
    for kph, secs in speeds:
        for _ in range(secs):
            plan.append((kph, 0.0, 2))
    # Rolling grades over the run proper, as a route would give them.
    for t in range(60, len(plan)):
        g = max(0.0, 2.0 + 2.0 * math.sin((t - 60) / 140.0))
        plan[t] = (plan[t][0], round(g * 2) / 2, 2)
    plan += [(4.0, 0.0, 4)] * 226
    return plan


def walk_plan():
    plan = [(4.8, 0.0, 1)] * 60
    plan += [(6.0, 0.0, 2)] * 900
    plan += [(5.5, 5.0, 2)] * 600
    plan += [(6.0, 0.0, 2)] * 674
    return plan


def write(name, note, rows):
    with open(os.path.join(OUT, name), 'w') as f:
        f.write(f"# MADE UP by tools/vo2_fixtures.py ({note}): seconds, bpm, belt km/h, "
                "deck grade %, session state (1 warm-up, 2 active, 4 cool-down)\n")
        f.write("\n".join(rows) + "\n")


if __name__ == '__main__':
    os.makedirs(OUT, exist_ok=True)
    write('synthetic-run.csv', f'zone 4 run, true VO2 max {TRUE_VO2:.0f}',
          heart(run_plan(), random.Random(11), dropout=(900, 920)))
    write('synthetic-walk.csv', 'walk that never reaches zone 2',
          heart(walk_plan(), random.Random(10)))
    print('wrote', OUT)
