/* Renders the STRIDE HUD with made-up data for docs/GALLERY.md. Run it with
   tools/screenshots.sh, not directly. Nothing here comes from a console:
   the people, routes, heart trace and settings are all invented, and the
   bridge the HUD talks to is a stub that answers with them. */
const { chromium } = require('playwright');
const fs = require('fs');
const UI = 'file:///repo/console/stride/app/src/main/assets/ui/hud.html';
const OUT = (process.env.OUT || '/out') + '/';
fs.mkdirSync(OUT, { recursive: true });
/* RES=1920x1080 renders the larger console panel: the viewport is that size
   and the stub bridge answers resolution() with it, so hud.html scales itself
   up the way it does on that console. */
const RES = /^\d+x\d+$/.test(process.env.RES || '') ? process.env.RES : '1280x800';
const VW = +RES.split('x')[0], VH = +RES.split('x')[1];

/* A 30 min run: 5 min warm walk, then running, pulse rising into zone 3-4. */
function trace() {
  const out = [];
  for (let t = 0; t <= 1800; t += 10) {
    const kph = t < 300 ? 5.5 : t < 600 ? 8.5 : t < 1500 ? 10.0 : 9.0;
    const target = t < 300 ? 105 : t < 600 ? 138 : t < 1500 ? 156 : 150;
    const prev = out.length ? out[out.length - 1][1] : 92;
    const bpm = Math.round(prev + (target - prev) * 0.12 + Math.sin(t / 37) * 1.2);
    const grade = t < 300 ? 0 : t < 600 ? 1 : t < 1100 ? 2 : t < 1500 ? 4 : 1;
    out.push([t, bpm, kph, grade]);
  }
  return out;
}
/* What a run keeps beside its trace since 19 Dec 2026: splits both ways for
   the summary's 4630 m in 1800 s, and five minutes of cool-down recovery. */
const KEPT = (() => {
  const mi = 1609.344, rec = [];
  for (let t = 0; t <= 300; t++) rec.push([t, Math.round(110 + 51 * Math.exp(-t / 75) + Math.sin(t / 9) * 1.5)]);
  return {
    splitsKm: [[1, 395, 1000, 128, 0], [2, 384, 1000, 141, 4.2], [3, 380, 1000, 149, 9.5], [4, 372, 1000, 154, 6.1], [5, 269, 630, 158, 4.4]],
    splitsMi: [[1, 620, mi, 133, 2.4], [2, 598, mi, 148, 12.8], [3, 582, 4630 - 2 * mi, 156, 9.0]],
    recovery: rec };
})();
/* A made-up 3 km loop with a hill, in a public park. */
function route() {
  const dist = 3000, track = [], elev = [];
  const c = [40.7812, -73.9665];
  for (let i = 0; i <= 60; i++) {
    const f = i / 60, a = f * 2 * Math.PI;
    track.push([+(c[0] + 0.0052 * Math.sin(a)).toFixed(6), +(c[1] + 0.0068 * Math.cos(a)).toFixed(6), +(f * dist).toFixed(1)]);
  }
  for (let x = 0; x <= dist; x += 10) elev.push([x, +(30 + 14 * Math.sin(x / 480) + 6 * Math.sin(x / 150)).toFixed(1)]);
  return { id: 'gpx-lakeside', name: 'Lakeside loop', distance_m: dist, climb_m: 42, difficulty: 1.2,
    segments: [[0, 600, 1], [600, 1300, 4], [1300, 1900, -2], [1900, 2500, 3], [2500, 3000, 0]],
    track, elev, bounds: [40.775, -73.974, 40.787, -73.959] };
}
/* A real 5 km rail-trail track (out of the owner's console, 22 Dec 2026),
   renamed, for the route shots: a made-up circle sold the map short. */
const TRAIL = JSON.parse(fs.readFileSync(['/repo/tools/screenshots', __dirname].map(d => require('path').join(d, 'rail-trail.json')).filter(f => fs.existsSync(f))[0], 'utf8'));
const TRACE = trace();
const ROUTES = [TRAIL,
  Object.assign(route(), { id: 'gpx-hill', name: 'Hill repeats', distance_m: 2400, climb_m: 66 }),
  Object.assign(route(), { id: 'gpx-river', name: 'River path 5k', distance_m: 5000, climb_m: 18 })];
const PERSON = (id, name, bday, age, rhr) => ({ id, name, coached: true, publish: true, ha_person: 'person.' + id,
  birthday: bday, resting_hr: rhr, max_hr: 0, max_auto_kph: 12.0, age,
  hr_model_walks: 6, hr_model_run_walks: 3, hr_model_grade_walks: 2,
  hr_model: { k: 9.0, kg: 3.0, tau_up: 110, tau_down: 95, theta: 12, walks: 6, conf: 0.8, conf_up: 0.7, conf_down: 0.6,
    conf_grade: 0.5, k_run: 7.0, conf_run: 0.6, run_walks: 3, grade_walks: 2, kgs_run: 0.4, conf_grade_run: 0.5, grade_run_walks: 2 } });
const SETTINGS = {
  people: [PERSON('alex', 'Alex', '1985-04-12', 41, 58), PERSON('sam', 'Sam', '1992-09-03', 34, 62)],
  allow_guest: true, default_walker: '', brightness: 'normal', carry_warmup: false, clock_24: false,
  coach_milestones: true, coach_on: true, coach_remote: true, coach_talk: 'normal', coach_voice: 'Friendly',
  cooldown_kph: 4.0, cooldown_min: 5, warmup_kph: 4.8, warmup_min: 3, ha_enabled: true,
  ha_gpx_path: 'treadmill/routes', ha_index: 'index.json', ha_routes_sensor: 'sensor.treadmill_routes',
  ha_token_set: true, ha_url: 'http://homeassistant.local:8123', hr_addr: 'A0:B1:C2:D3:E4:F5', hr_name: 'Polar H10',
  hr_source: 'auto', hr_straps: [{ addr: 'A0:B1:C2:D3:E4:F5', name: 'Polar H10 1A2B3C4D' }],
  incline_rate: 'normal', keep_awake: true, map_attribution: '© OpenStreetMap contributors', map_cache_mb: 128,
  map_tile_url: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png', map_tiles_tag: 'tile.openstreetmap.org',
  mqtt_host: 'homeassistant.local', mqtt_pass_set: true, mqtt_port: 1883, mqtt_prefix: 'stride', mqtt_tls: false,
  mqtt_user: 'stride', open_lap_min: 20, route_fetch: true, route_view: 'map', sleep_min: 5, units: 'km'
};

async function page(b, theme, opts) {
  // opts.res renders one page at another panel size (the 1920 gallery shot);
  // opts.routes swaps the three fixture routes for more (the picker grid).
  const res = (opts && opts.res) || RES;
  const p = await b.newPage({ viewport: { width: +res.split('x')[0], height: +res.split('x')[1] } });
  await p.addInitScript(([S, T, R, theme, opts, res, K]) => {
    delete Element.prototype.attachShadow;   // lay out like Chromium 51
    let ui = theme, view = opts.view || 'path', walker = 'Alex';
    const st = Object.assign({}, S, { route_view: view });
    const age = { Alex: [41, 58], Sam: [34, 62] };
    const zones = () => { const [a, r] = age[walker] || [41, 58];
      return { floors: window.STRIDE ? STRIDE.zoneFloorsFor(a, r, 0) : [], max: STRIDE.maxPulse(a, 0), age: a, resting: r,
        karvonen: true, maxMeasured: false, guest: false, assumed: false }; };
    const answers = {
      settingsJson: () => JSON.stringify(st), currentUi: () => ui, resolution: () => res, availableUis: () => '["dark","light"]',
      hrZones: () => JSON.stringify(zones()), hrTrace: () => JSON.stringify(Object.assign({ bucket: 10, samples: opts.trace ? T : [] }, opts.trace ? K : {})),
      routes: () => JSON.stringify(R), wakeState: () => 'awake',
      boardLimits: () => '{"minKph":0.8,"maxKph":19.31,"minGrade":-3,"maxGrade":15}',
      about: () => '{"version":"1.0.2","build":7,"board":"FitPro · device 0x04","android":"7.0"}',
      hrStatus: () => JSON.stringify({ available: true, scanning: false, connected: true, bpm: 128, battery: 80,
        straps: S.hr_straps, name: 'Polar H10 1A2B3C4D', address: 'A0:B1:C2:D3:E4:F5' }),
      mqttStatus: () => '{"enabled":true,"connected":true,"broker":"homeassistant.local"}',
      tileCache: () => '{"tiles":420,"bytes":7340032,"cap_mb":128}',
      routeSyncStatus: () => '{"status":"3 route(s)","count":3,"ready":true}',
      haPeople: () => '[]', hrFound: () => '[]', setWalker: n => { walker = n; },
      hiitList: () => window.__hiit || '[]',
      planCompare: () => window.__cmp || 'null',
      // Every made-up walk but the oldest few has its summary stored, and
      // they all share the synthetic trace.
      historyTrace: () => JSON.stringify(Object.assign({ bucket: 10, samples: T }, K)),
      // A made-up history: about three walks a week of every kind, a VO2
      // estimate on the longer ones, newest first.
      history: (who) => {
        const out = [], day = 86400000, now = Date.now();
        const kinds = ['casual', 'route', 'guided', 'casual', 'hiit'];
        const plans = { casual: '', route: 'Hilly 5k', guided: 'Rolling hills', hiit: 'Intermediate' };
        for (let i = 0; i < 40; i++) {
          const kind = kinds[i % 5], km = kind === 'route' ? 5.0 : 2.4 + (i * 7 % 13) / 5;
          const mins = kind === 'hiit' ? 28 : km * 11;
          out.push({ who, startedAt: now - Math.round(i * 2.3 * day) - 3600000 * (i % 5),
            elapsed: Math.round(mins * 60), distance: Math.round(km * 1000),
            avgPulse: i % 6 === 5 ? 0 : 128 + (i * 11 % 19), plan: plans[kind], kind,
            vo2max: mins >= 25 && i % 3 !== 1 ? Math.round((44 - i * 0.12 + (i % 4) * 0.4) * 10) / 10 : 0 });
          if (i < 30) Object.assign(out[i], { id: 'w' + i, calories: Math.round(km * 70), climbM: kind === 'route' ? 42 : 6,
            avgSpeed: Math.round(km / mins * 600) / 10, maxSpeed: 10.0, avgIncline: kind === 'route' ? 2.1 : 1.0,
            maxPulse: out[i].avgPulse ? out[i].avgPulse + 14 : 0,
            zoneSecs: out[i].avgPulse ? [0, 180, 260, 690, 640, 30] : [], zoneFloors: zones().floors,
            coachLine: i === 0 ? 'You kept the climb honest all the way round.' : '',
            earned: i === 0 ? ['Most climb in one workout', '3 workouts this week'] : [] });
        }
        return JSON.stringify(out);
      }
    };
    window.Stride = new Proxy({ pause() {} }, { get: (t, k) => answers[k] || t[k] || (() => {}) });
  }, [SETTINGS, TRACE, (opts && opts.routes) || ROUTES, theme, opts || {}, res, KEPT]);
  p.on('pageerror', e => console.log(theme, 'pageerror', e.message));
  /* opts.tiles: the map view asks https://tiles.stride/..., which the
     console's Tiles.kt answers from its cache. Here they come from
     OpenStreetMap, only while the screenshots are rendered: a few dozen tiles
     around the made-up route. */
  if (opts && opts.tiles) await p.route('https://tiles.stride/**', async rt => {
    const m = /\/(\d+)\/(\d+)\/(\d+)\.png/.exec(rt.request().url());
    if (!m) return rt.abort();
    try {
      const r = await rt.fetch({ url: `https://tile.openstreetmap.org/${m[1]}/${m[2]}/${m[3]}.png`,
        headers: { 'User-Agent': 'STRIDE-screenshots/1.0 (documentation render)' } });
      await rt.fulfill({ response: r });
    } catch (e) { await rt.abort(); }
  });
  await p.clock.setFixedTime(new Date('2026-12-12T07:15:00'));
  await p.goto(UI);
  await p.waitForTimeout(1300);
  return p;
}
const shot = async (p, name) => { await p.waitForTimeout(350); await p.screenshot({ path: OUT + name + '.png' }); console.log(name); };
const run = (o) => Object.assign({ mode: 'running', units: 'km', speed: 10.0, incline: 1.0, distance: 3420,
  elapsed: 1265, calories: 268, fan: 2, dmk: false, segments: 0, who: 'Alex', workout: 'run' }, o);

(async () => {
  // File access: the plan pages' desk stub reads the plan files beside hud.html.
  const b = await chromium.launch({ args: ['--allow-file-access-from-files'] });
  for (const theme of ['dark', 'light']) {
    let p = await page(b, theme, { trace: true });
    const floors = await p.evaluate(() => STRIDE.zoneFloorsFor(41, 58, 0));
    const max = await p.evaluate(() => STRIDE.maxPulse(41, 0));
    const zf = z => ({ zoneFloors: floors, hrMax: max, zone: z, zoneFrom: floors[z], zoneTo: z >= 5 ? max : floors[z + 1] - 1 });

    await p.waitForTimeout(1300);
    await shot(p, `${theme}-welcome`);
    await p.evaluate(() => pickWalker('Alex'));
    await shot(p, `${theme}-choose`);
    // History, from the stub's made-up walks (stride-core stub().history).
    await p.evaluate(() => openHistory());
    await shot(p, `${theme}-history`);
    // A past walk opened from it: its summary, then its heart full screen.
    await p.evaluate(() => openRun(historyWalks()[0]));
    await shot(p, `${theme}-history-run`);
    await p.evaluate(() => histRun.open(1));
    await shot(p, `${theme}-history-run-heart`);
    await p.evaluate(() => closeHistory());
    await p.evaluate(() => $('pickRoutes').click());
    await shot(p, `${theme}-routes-pick`);

    // Casual run on the oval, zone 4 targeted and the belt steering.
    await p.evaluate(f => { window.render(f); window.render(f); },
      run(Object.assign({ pulse: 152, zoneTarget: 4, zoneAuto: true, targetSpeed: 10.0, hrPredicted: 154 }, zf(3))));
    await shot(p, `${theme}-oval-zone`);
    await p.evaluate(() => $('btnZone').click());
    await shot(p, `${theme}-zone-menu`);
    await p.close();

    // A guided walk: the path ahead.
    p = await page(b, theme, { trace: true });
    const steps = [[0, 180, 0, 'Settle in'], [180, 420, 4, 'First rise'], [420, 600, -1, 'Down the far side'],
      [600, 960, 6.5, 'The long one'], [960, 1140, 1, 'Short recovery'], [1140, 1440, 9.5, 'The wall'], [1440, 1800, 0, 'Cool down']]
      .map(s => ({ start: s[0], end: s[1], incline: s[2], label: s[3] }));
    await p.evaluate(st => { window.plan({ name: 'Rolling hills', loops: false, byDistance: false, steps: st }); }, steps);
    const g = run({ speed: 5.8, incline: 4.0, distance: 1180, elapsed: 512, planElapsed: 512, control: 'guided', plan: 'Rolling hills',
      segment: 2, segments: 7, segmentLabel: 'First rise', segmentLeft: 88, segmentLeftIsDistance: false, targetIncline: 4,
      suggestPace: 6.4, pulse: 128, workout: 'walk', ...zf(2) });
    await p.evaluate(f => { window.render(f); window.render(Object.assign({}, f, { elapsed: f.elapsed + 1, planElapsed: f.planElapsed + 1 })); }, g);
    await shot(p, `${theme}-guided-path`);
    await p.close();

    // A route on the map, with the elevation strip.
    p = await page(b, theme, { trace: true, view: 'path' });
    const r = ROUTES[0];
    await p.evaluate(r => window.plan({ name: r.name, loops: false, byDistance: true, routeId: r.id, routeLooped: false,
      steps: r.segments.map(t => ({ start: t[0], end: t[1], incline: t[2], label: 'Rail trail' })) }), r);
    const rf = run({ speed: 9.6, incline: 3, distance: 2000, elapsed: 750, planElapsed: 2000, control: 'guided', plan: r.name,
      segment: 9, segments: r.segments.length, segmentLabel: 'Rail trail', segmentLeft: 100, segmentLeftIsDistance: true, targetIncline: 3,
      pulse: 146, routeBestDelta: -42, ...zf(3) });
    for (let i = 0; i < 4; i++) { await p.evaluate(f => window.render(f), Object.assign({}, rf, { elapsed: rf.elapsed + i, distance: rf.distance + i * 3, planElapsed: rf.planElapsed + i * 3 })); await p.waitForTimeout(400); }
    await p.waitForTimeout(2500);
    await shot(p, `${theme}-route-path`);
    await p.close();

    // The same route on the map (OpenStreetMap tiles, fetched for the render).
    p = await page(b, theme, { trace: true, view: 'map', tiles: true });
    await p.evaluate(r => window.plan({ name: r.name, loops: false, byDistance: true, routeId: r.id, routeLooped: false,
      steps: r.segments.map(t => ({ start: t[0], end: t[1], incline: t[2], label: 'Rail trail' })) }), r);
    for (let i = 0; i < 4; i++) { await p.evaluate(f => window.render(f), Object.assign({}, rf, { elapsed: rf.elapsed + i, distance: rf.distance + i * 3, planElapsed: rf.planElapsed + i * 3 })); await p.waitForTimeout(400); }
    await p.waitForTimeout(5000);
    await shot(p, `${theme}-route-map`);
    await p.close();

    // HIIT.
    p = await page(b, theme, { trace: true });
    await p.evaluate(f => window.render(f), {
      mode: 'running', units: 'km', speed: 9.7, incline: 1, distance: 1450, elapsed: 512, calories: 96, who: 'Alex',
      hiit: true, plan: 'Intermediate', segment: 4, segments: 12, segmentLabel: 'Run', segmentLeft: 41,
      planTotalSec: 1500, planElapsed: 512, phaseKph: 9.7, nextLabel: 'Recover', nextKph: 5.6, nextIncline: 1,
      groupName: 'Intervals', round: 2, rounds: 6, groupLeft: 620, targetSpeed: 9.7, targetIncline: 1, fan: 3,
      dmk: false, pulse: 158, ...zf(4) });
    await shot(p, `${theme}-hiit`);

    // Summary: the single screen, then each panel full screen.
    const runTot = { elapsed: 1800, distance: 4630, calories: 352, climbM: 24, avgSpeed: 9.3, maxSpeed: 10.0,
      avgIncline: 1.0, maxIncline: 2.0, avgPulse: 147, maxPulse: 161, zoneSecs: [0, 180, 260, 690, 640, 30], vo2max: 46.2 };
    await p.evaluate(rt => { window.render({ mode: 'welcome' }); window.render({ mode: 'summary', units: 'km', workout: 'run',
      who: 'Alex', elapsed: 2100, distance: 4980, calories: 381, avgPulse: 143, run: rt,
      summaryLine: 'Steady all the way through the last kilometre.',
      achievements: ['Furthest you have gone', 'Fastest average pace', '3 workouts this week'] }); }, runTot);
    await shot(p, `${theme}-summary`);
    await p.evaluate(() => { sumOpen(1); });
    await shot(p, `${theme}-summary-heart`);
    await p.evaluate(() => { sumGo(1); });
    await p.waitForTimeout(900);
    await shot(p, `${theme}-summary-splits`);
    await p.evaluate(() => { sumGo(1); });
    await p.waitForTimeout(900);
    await shot(p, `${theme}-summary-recovery`);
    await p.close();

    // The two alarms.
    p = await page(b, theme, {});
    await p.evaluate(() => { window.render({ mode: 'summary', units: 'km', runawayKph: 4.3, elapsed: 600, distance: 900 }); });
    await shot(p, `${theme}-alarm-runaway`);
    await p.evaluate(f => window.render(f), run({ dmk: true, speed: 0 }));
    await shot(p, `${theme}-alarm-key`);
    await p.close();

    // Settings, every section.
    p = await page(b, theme, {});
    await p.evaluate(() => STRIDE_SETTINGS.open());
    for (const id of ['people', 'hr', 'ha', 'deck', 'routes', 'coach', 'ui', 'screen', 'about']) {
      await p.evaluate(i => document.querySelector('[data-go=' + i + ']').click(), id);
      await shot(p, `${theme}-settings-${id}`);
    }
    await p.close();
  }

  // From the fork-merge work (14 Dec 2026). The grid is in both themes for the README (22 Dec 2026).
  // The route picker as a grid, once there are more routes than fit a row.
  const names = ['Lakeside loop', 'Hill repeats', 'River path 5k', 'Harbour 10k', 'Old mill climb',
    'Park run', 'Ridge 8k', 'Canal towpath', 'Forest loop'];
  let p;
  for (const theme of ['dark', 'light']) {
    p = await page(b, theme, { routes: names.map((n, i) => Object.assign(route(),
      { id: 'gpx-' + i, name: n, distance_m: 3000 + i * 700, climb_m: 18 + i * 11 })) });
    await p.evaluate(() => pickWalker('Alex'));
    await p.evaluate(() => $('pickRoutes').click());
    await shot(p, `${theme}-routes-grid`);
    await p.close();
  }

  // A HIIT phase that ramps: the editor, then the phase sheet with RAMP on.
  p = await page(b, 'dark', {});
  await p.evaluate(() => { pickWalker('Alex'); openEditor({ id: 'w', name: 'Hills', items: [
    { type: 'phase', name: 'Warm-up', sec: 300, kph: 5.2, grade: 0 },
    { type: 'group', name: 'Climbs', rounds: 4, phases: [
      { type: 'phase', name: 'Climb', sec: 120, kph: 6.0, grade: 1, end_kph: 8.0, end_grade: 5 },
      { type: 'phase', name: 'Walk', sec: 90, kph: 4.8, grade: 0 }] },
    { type: 'phase', name: 'Cool-down', sec: 240, kph: 5.633, grade: 0, end_kph: 4.023 }] });
    ed.items.push({ type: 'phase', name: 'Stretch', sec: 60, kph: 3.2, grade: 0 }); drawEditor(); });
  await shot(p, 'dark-hiit-editor');
  await p.evaluate(() => openPhase(ed.items[1].phases[0], ed.items[1]));
  await shot(p, 'dark-hiit-ramp');
  await p.close();

  // Training plans (20 Dec 2026). These pages run on hud.html's own desk stub
  // (stride-core.js), not the bridge above: it already holds a made-up walker
  // part way through a plan, with sessions, comparisons and a pace profile,
  // and reads the real plan files from the assets folder.
  const stubPage = async (theme, query) => {
    const sp = await b.newPage({ viewport: { width: 1280, height: 800 } });
    await sp.addInitScript(() => { delete Element.prototype.attachShadow; });
    sp.on('pageerror', e => console.log(theme, 'pageerror', e.message));
    await sp.clock.setFixedTime(new Date('2026-12-17T07:15:00'));
    await sp.goto(UI + '?' + query + (theme === 'light' ? '&theme=light' : ''));
    await sp.waitForTimeout(1300);
    return sp;
  };
  for (const theme of ['dark', 'light']) {
    p = await stubPage(theme, 'screen=plan&plan=on');
    await shot(p, `${theme}-plan-home`);
    await p.evaluate(() => document.querySelector('.tphgo .tphbtn').click());
    await shot(p, `${theme}-plan-progress`);
    await p.close();
  }
  // Picking a plan: the marathon's advanced level offers two, by focus.
  p = await stubPage('dark', 'screen=plan-pick');
  await p.evaluate(() => document.querySelectorAll('.tpcard')[4].click());
  await p.evaluate(() => [...document.querySelectorAll('.tpchip')].filter(c => c.textContent === 'Advanced')[0].click());
  await p.evaluate(() => document.querySelector('.tpplan').click());
  await shot(p, 'dark-plan-pick');
  await p.close();
  // Today's day, as the plan writes it.
  for (const theme of ['dark', 'light']) {
    p = await stubPage(theme, 'screen=plan&plan=on');
    await p.evaluate(() => document.querySelector('.tpday.on').click());
    await shot(p, `${theme}-plan-day`);
    await p.close();
  }
  // Up Next on step 2, Choose another run, and moving a run (handoff,
  // 21 Dec 2026), on the desk stub like the plan pages above.
  for (const theme of ['dark', 'light']) {
    p = await stubPage(theme, 'plan=on');
    await p.evaluate(() => pickWalker('Alex'));
    await shot(p, `${theme}-plan-upnext`);
    await p.close();
  }
  for (const theme of ['dark', 'light']) {
    p = await stubPage(theme, 'plan=on');
    await p.evaluate(() => { pickWalker('Alex'); document.getElementById('tpTodayAlt').click(); });
    await shot(p, `${theme}-plan-choose`);
    await p.close();
  }
  p = await stubPage('dark', 'screen=plan&plan=on');
  await p.evaluate(() => {
    document.querySelector('.tpday.on').click();
    [...document.querySelectorAll('.tpact')].filter(b => b.textContent === 'MOVE')[0].click();
    document.querySelectorAll('.tpmove .tpday')[4].click();
  });
  await shot(p, 'dark-plan-move');
  await p.close();
  // A plan day's summary: Splits with "vs last" along their foot. On the
  // bridge above, for its heart trace; the comparison is PlanMetrics'
  // shape, for a hill day (5% reps) against the one a week before.
  for (const theme of ['dark', 'light']) {
    p = await page(b, theme, { trace: true });
    await p.evaluate(rt => { window.__cmp = JSON.stringify({ key: 'interval:400m@5%', type: 'interval',
        then: { date: '2026-12-05', source: 'treadmill', daysAgo: 7 },
        rows: [{ k: 'pace', label: 'Rep pace', now: 11.6, then: 11.3 },
               { k: 'spread', label: 'Slowest rep less fastest', now: 5, then: 8 },
               { k: 'hr', label: 'Heart rate on the reps', now: 169, then: 172 },
               { k: 'recovery', label: 'Drop in the first minute of rest', now: 28, then: 26 }],
        reps: { now: [126, 124, 125, 123, 127, 124], then: [129, 127, 131, 125, 128, 126] } });
      window.render({ mode: 'welcome' });
      window.render({ mode: 'summary', units: 'km', workout: 'run', who: 'Alex', elapsed: 2280, distance: 4710, calories: 362,
        avgPulse: 150, run: rt, planDay: true, hiit: true,
        summaryLine: 'Six hills, and the last two were your quickest.', achievements: [] });
      // VIEW PLAN PROGRESS shows for a walker on a plan day.
      walker = 'Alex'; window.render({ mode: 'summary', units: 'km', workout: 'run', who: 'Alex', elapsed: 2280, distance: 4710,
        calories: 362, avgPulse: 150, run: rt, planDay: true, hiit: true,
        summaryLine: 'Six hills, and the last two were your quickest.', achievements: [] }); },
      { elapsed: 1800, distance: 4210, calories: 318, climbM: 60, avgSpeed: 8.4, maxSpeed: 11.6, avgIncline: 2.4, maxIncline: 5.0,
        avgPulse: 150, maxPulse: 174, zoneSecs: [0, 150, 280, 560, 640, 170], vo2max: 0 });
    await p.waitForTimeout(1200);
    await shot(p, `${theme}-summary-compare`);
    await p.close();
  }

  // The 1280 layout scaled up to fill a 1920 x 1080 panel.
  p = await page(b, 'dark', { res: '1920x1080' });
  await p.waitForTimeout(1300);
  await shot(p, 'dark-welcome-1920');
  await p.close();
  await b.close();
})();
