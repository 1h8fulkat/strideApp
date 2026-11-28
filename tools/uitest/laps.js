/* ===========================================================================
   The oval's lap counter, walked against the distance banner.

   Loads original.html in jsdom, pushes the frames Kotlin would push for a
   casual walk — no plan, so the oval is the hero — and records two things at
   every frame: the lap number on the ring, and the distance in the banner at
   the top of the screen. A walker reads those two side by side, so they must
   turn over together: lap N appears at the moment the banner reaches N laps'
   worth of distance, never earlier, in either unit system.

   Why this exists. The ring was found counting 400 m laps on a console set
   to miles, where a lap is labelled 0.25 MI and is 402.336 m. 963d5dc fixed
   that in stride-core by making lapMetres() follow the unit setting — but it
   follows stride-core's own copy of the setting, which only adapt() updates,
   and original.html never calls adapt(): it reads the raw frame. So on this
   interface the ring stayed metric while the banner was imperial, 2.34 m
   early every lap, and the walker saw lap 12 at a banner of 2.98 MI.

   Run it through tools/ui-test.sh, which supplies node and jsdom.
   =========================================================================== */

const path_ = require('path');
const UI = path_.resolve(__dirname, '../../console/stride/app/src/main/assets/ui') + '/';
const { JSDOM } = require('jsdom');

function fakeCtx() {
  const grad = { addColorStop(){} };
  const noop = () => {};
  return new Proxy({}, {
    get(t, k) {
      if (k === 'createLinearGradient' || k === 'createRadialGradient') return () => grad;
      if (k === 'canvas') return { width: 732, height: 404 };
      if (k === 'measureText') return () => ({ width: 10 });
      return typeof t[k] === 'undefined' ? noop : t[k];
    },
    set() { return true; }
  });
}

function load() {
  const errors = [];
  return JSDOM.fromFile(UI + 'original.html', {
    url: 'file://' + UI + 'original.html',
    runScripts: 'dangerously', resources: 'usable', pretendToBeVisual: true,
    beforeParse(w) {
      w.HTMLCanvasElement.prototype.getContext = fakeCtx;
      w.addEventListener('error', e => errors.push(e.error && e.error.stack || e.message));
    }
  }).then(dom => new Promise(res => {
    if (dom.window.document.readyState === 'complete') return res(dom);
    dom.window.addEventListener('load', () => res(dom));
    setTimeout(() => res(dom), 8000);
  })).then(dom => ({ w: dom.window, errors }));
}

/* Twelve laps at a brisk walk, one frame per Kotlin push. 6.4 km/h at 5 Hz is
   0.36 m a frame — finer than the 0.01 mi (16 m) the banner can show, so the
   frame a number turns over on is pinned to within a third of a metre. */
const KPH = 6.4, HZ = 5, LAPS = 12;
const STEP_M = KPH / 3.6 / HZ;

function walk(w, units) {
  const lapM = units === 'mi' ? 1609.344 / 4 : 400;
  const perLap = units === 'mi' ? 0.25 : 400;     // what the banner reads per lap
  const doc = w.document;
  const lapAt = [], bannerAt = [];
  let lastLap = 0;
  const endM = lapM * LAPS + 5;
  for (let i = 0, d = 0; d <= endM; i++, d = i * STEP_M) {
    w.render({ mode: 'running', units, distance: d, elapsed: i / HZ,
               speed: KPH, targetSpeed: KPH, incline: 0, segments: 0 });
    const lap = +doc.getElementById('lap').textContent;
    const banner = +doc.getElementById('distance').textContent;
    if (lap > lastLap) { lapAt[lap] = d; lastLap = lap; }
    // The first frame the banner reads a whole number of laps.
    const n = Math.round(banner / perLap);
    if (n > 0 && !bannerAt[n] && Math.abs(banner - n * perLap) < 1e-9) bannerAt[n] = d;
  }
  return { lapM, lapAt, bannerAt };
}

load().then(({ w, errors }) => {
  let fail = 0;
  for (const units of ['mi', 'km']) {
    const { lapM, lapAt, bannerAt } = walk(w, units);
    const unitM = units === 'mi' ? 1609.344 : 1;
    const shown = units === 'mi' ? 'mi' : 'm';
    console.log(`\n${units === 'mi' ? 'Imperial' : 'Metric'} walk, ${LAPS} laps of ${lapM} m:`);
    console.log('  lap   ring turns over at   banner reaches lap at   ring early by');
    for (let n = 1; n <= LAPS; n++) {
      const early = (bannerAt[n] - lapAt[n]);
      console.log('  ' + String(n).padStart(3) +
        '   ' + (lapAt[n] == null ? '   never' : lapAt[n].toFixed(1).padStart(8) + ' m') +
        '           ' + (bannerAt[n] == null ? '   never' : bannerAt[n].toFixed(1).padStart(8) + ' m') +
        '         ' + early.toFixed(1).padStart(6) + ' m' +
        (units === 'mi' ? '  (' + (early / unitM).toFixed(4) + ' ' + shown + ')' : ''));
    }
    /* The banner rounds to the nearest 0.01 mi (or whole metre), so it reads
       "0.25" from 0.245 mi onwards: up to 8 m before the lap is really done.
       That is the banner's resolution, not a disagreement, so the test is
       against the true lap boundary — the ring turns over on the frame that
       crosses n × lap, and the banner already reads n laps when it does. */
    for (let n = 1; n <= LAPS; n++) {
      const boundary = n * lapM;
      const okRing = lapAt[n] != null && lapAt[n] >= boundary - 1e-6 && lapAt[n] < boundary + STEP_M + 1e-6;
      const okBanner = bannerAt[n] != null && bannerAt[n] <= lapAt[n];
      if (!okRing || !okBanner) {
        console.log(`  FAIL  lap ${n}: ring at ${lapAt[n] && lapAt[n].toFixed(2)} m, ` +
                    `true boundary ${boundary.toFixed(2)} m, banner at ${bannerAt[n] && bannerAt[n].toFixed(2)} m`);
        fail = 1;
      }
    }
    if (!fail) console.log(`  ok    every lap turns over on its true ${lapM} m boundary, with the banner already showing it`);
  }
  if (errors.length) { console.log('\nwindow errors:\n  ' + errors.join('\n  ')); fail = 1; }
  console.log(fail ? '\nFAIL' : '\nok');
  process.exit(fail);
});
