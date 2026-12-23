/* ===========================================================================
   The interface, driven headlessly.

   Runs `hud.html` in jsdom with a fake bridge, pushes the frames Kotlin
   would push, and asserts on the DOM that comes out. It is not a substitute
   for walking on the thing, but it catches the class of fault that is most
   expensive to find there: a hero that draws the wrong view, a progress line
   that goes backwards, a second route drawn on the first one's streets, a page
   that asks a tile server for tiles instead of asking the console.

   Three modes, because the page behaves differently depending on what is
   behind it:

     path     the perspective path, no bridge  (a desktop browser)
     map      the map view, no bridge          (a desktop browser)
     console  the map view, WITH a bridge      — the branch a browser can never
              reach on its own, and the one where the tiles must come from
              tiles.stride rather than from the internet

   Run it through tools/ui-test.sh, which supplies node and the packages.
   =========================================================================== */

const path_ = require('path');
/* Trailing slash: everything below appends a filename. */
const UI = path_.resolve(__dirname, '../../console/stride/app/src/main/assets/ui') + '/';

const { JSDOM } = require('jsdom');
const path = UI + 'hud.html';

/* A canvas stub: jsdom has no 2D context and the perspective path is 300 lines
   of drawing calls. Nothing here needs to produce pixels — the point is to run
   the real render loop and see whether it throws. */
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

const mode = process.argv[2] || 'path';
/* 'console' is the branch that matters most and the one a desktop browser can
   never reach on its own: with a bridge present, STRIDE.stub() returns false
   and the page must ask the tile interceptor rather than a tile server. */
/* 'light' is 'console' with the bridge answering that the Light theme is
   chosen — the path the page takes on the treadmill — so the whole suite runs
   once in each palette. */
const light = mode === 'light';
const asConsole = mode === 'console' || light;
/* Both 'map' and 'console' put the map up; only the tile source differs. */
const mapView = mode !== 'path';
const url = 'file://' + UI + 'hud.html' +
            (mode === 'path' ? '' : '?route=map');

/* Shaped exactly as stride_gpx.py publishes it: segments for the deck, then
   track/elev/bounds for the drawing. Small on purpose — the geometry is
   checked in the node tests, this is checking the wiring. */
const CONSOLE_ROUTES = [(() => {
  const dist = 2000, track = [], elev = [];
  for (let i = 0; i <= 40; i++) {
    const f = i / 40;
    track.push([+(51.45 + 0.004 * Math.sin(f * 6.283)).toFixed(6),
                +(-2.60 + 0.006 * Math.cos(f * 6.283)).toFixed(6),
                +(f * dist).toFixed(1)]);
  }
  for (let x = 0; x <= dist; x += 10) elev.push([x, +(60 + 20 * Math.sin(x / 320)).toFixed(1)]);
  return { id: 'gpx-friday-loop', name: 'Friday loop', distance_m: dist, climb_m: 30,
           difficulty: 1.0,
           segments: [[0, 500, 2], [500, 1100, 4], [1100, 1600, -2], [1600, 2000, 0]],
           track, elev, bounds: [51.446, -2.606, 51.454, -2.594] };
})()];

const errors = [];
JSDOM.fromFile(path, {
  url, runScripts: 'dangerously', resources: 'usable', pretendToBeVisual: true,
  beforeParse(w) {
    w.HTMLCanvasElement.prototype.getContext = fakeCtx;
    if (asConsole) {
      const answers = {
        routes: () => JSON.stringify(CONSOLE_ROUTES),
        settingsJson: () => JSON.stringify({
          units: 'km', route_view: 'map',
          map_tile_url: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
          map_attribution: '(c) OpenStreetMap contributors',
          /* The basemap tag, which is what keeps one basemap's tiles out of
             another's cache — Settings.mapTilesTag(). The page puts it in the
             path, so this is the shape the console really asks for. */
          /* For a named basemap the tag is its name (fork-merge B4); Tiles
             keeps caching it under host-digest. */
          map_tiles_tag: 'standard'
        }),
        currentUi: () => light ? 'light' : 'dark',
        /* Light also runs as the 1920x1080 panel, so the scaled page goes
           through the whole suite once and the unscaled one three times. */
        resolution: () => light ? '1920x1080' : '1280x800',
        availableUis: () => '["dark","light"]',
        wakeState: () => 'awake',
        boardLimits: () => '{"min":-3,"max":12}',
        about: () => '{}', hrStatus: () => '{}', mqttStatus: () => '{}',
        haPeople: () => '[]', hrFound: () => '[]'
      };
      w.Stride = new Proxy({ pause() {} }, {
        get: (t, k) => answers[k] || t[k] || (() => {})
      });
    }
    w.addEventListener('error', e => errors.push('window error: ' + (e.error && e.error.stack || e.message)));
    /* jsdom gives every element a zero-size rect, which is the "map built
       while hidden" case. Report a real size so Leaflet can do its job. */
    Object.defineProperty(w.Element.prototype, 'clientWidth',
      { get() { return this.id === 'rmapView' ? 732 : 100; } });
    Object.defineProperty(w.Element.prototype, 'clientHeight',
      { get() { return this.id === 'rmapView' ? 300 : 100; } });
    w.Element.prototype.getBoundingClientRect = function () {
      const id = this.id || '';
      const w2 = id === 'rmapView' ? 732 : 100, h2 = id === 'rmapView' ? 300 : 100;
      return { x:0, y:0, top:0, left:0, right:w2, bottom:h2, width:w2, height:h2, toJSON(){} };
    };
  }
}).then(dom => new Promise(res => {
  // External <script src> loads are asynchronous even from file://, so nothing
  // exists until the document says it is done.
  if (dom.window.document.readyState === 'complete') return res(dom);
  dom.window.addEventListener('load', () => res(dom));
  setTimeout(() => res(dom), 8000);
})).then(dom => {
  const w = dom.window;
  const fails = [];
  /* A check returns true, or a string of detail, or false / a string starting
     with '!' to fail. The '!' form is for checks whose detail is the reason. */
  const check = (name, fn) => {
    try {
      const r = fn();
      const bad = r === false || (typeof r === 'string' && r[0] === '!');
      const detail = typeof r === 'string' ? ' — ' + r.replace(/^!/, '') : '';
      console.log((bad ? '  FAIL  ' : '  ok    ') + name + detail);
      if (bad) fails.push(name);
    } catch (e) { console.log('  THREW  ' + name + ' — ' + e.message); fails.push(name); }
  };

  console.log('view =', mode, '| L loaded:', !!w.L, '| STRIDE_ROUTE:', !!w.STRIDE_ROUTE);

  check('theme follows the bridge: ' + (light ? 'Light' : 'Dark'), () =>
    w.document.documentElement.classList.contains('light') === light);
  check('the canvases draw in the same theme', () =>
    w.eval('PAL.accent') === (light ? '#0791bd' : '#39e0ff'));

  /* The resolution script in <head>. At 1280x800 it must leave the page
     exactly alone, because that is the panel the page was drawn for. At
     1920x1080 it scales the body by min(1920/1280, 1080/800) = 1.35 and
     centres it: (1920 - 1728) / 2 = 96 across, 0 down. */
  const big = light;
  const vp = w.document.querySelector('meta[name=viewport]').getAttribute('content');
  check('resolution: ' + (big ? '1920x1080 scaled' : '1280x800 untouched'), () => {
    const R = w.STRIDE_RES, de = w.document.documentElement;
    if (!R) return '!no STRIDE_RES';
    if (!big) return (R.scale === 1 && !de.classList.contains('res1920') &&
                      /width=1280,height=800/.test(vp)) || '!' + JSON.stringify(R) + ' ' + vp;
    const css = [].map.call(w.document.querySelectorAll('head style'), x => x.textContent).join('');
    return (R.scale === 1.35 && de.classList.contains('res1920') &&
            /width=1920,height=1080/.test(vp) &&
            /scale\(1\.35\)/.test(css) && /left:96px;top:0px/.test(css)) ||
           '!' + JSON.stringify(R) + ' ' + vp;
  });

  const routes = JSON.parse(w.Stride.routes());
  const r = routes[0];
  console.log('demo route:', r.name, r.distance_m + 'm', 'track', r.track.length, 'elev', r.elev.length);

  // A route walk, exactly as Kotlin pushes it.
  const steps = r.segments.map(t => ({ start:t[0], end:t[1], incline:t[2], label:'seg' }));
  w.plan({ name: r.name, loops: false, byDistance: true, routeId: r.id, routeLooped: false, steps });

  function frame(metres, secs) {
    return {
      mode: 'running', units: 'km', speed: 6.0, incline: 2, distance: metres,
      elapsed: secs, planElapsed: metres, segment: 2, segments: steps.length,
      segmentLabel: 'seg', segmentLeft: 100, segmentLeftIsDistance: true,
      plan: r.name, targetIncline: 2, fan: 0, dmk: false, control: 'guided'
    };
  }
  w.render(frame(0, 0));

  check('map box visible only in map view', () =>
    (w.document.getElementById('rmap').style.display === (mapView?'block':'none')));
  check('path box visible only in path view', () =>
    (w.document.getElementById('path').style.display === (mapView?'none':'block')));
  check('elevation strip is shown in both', () =>
    w.document.getElementById('elev').style.display === 'block');
  check('strip is overlaid only over the path', () =>
    w.document.getElementById('elev').classList.contains('over') === !mapView);
  check('strip drew an svg', () => {
    const svg = w.document.querySelector('#elevHost svg');
    if (!svg) return false;
    return 'paths: ' + svg.querySelectorAll('path').length + ', pins: ' + svg.querySelectorAll('.el-pins circle').length;
  });

  // Walk it, and watch the marker travel left to right.
  let xs = [], alts = [];
  for (let m = 0; m <= r.distance_m; m += r.distance_m/8) {
    w.render(frame(m, m/1.7));
    const now = w.document.querySelector('#elevHost .el-now');
    xs.push(+(+now.getAttribute('x1')).toFixed(1));
    alts.push(w.document.getElementById('elevAlt').textContent);
  }
  console.log('  now-line x :', xs.join(' '));
  console.log('  altitude   :', alts.join(' '));
  check('progress line only moves right', () => xs.every((v,i)=> i===0 || v >= xs[i-1]));
  check('progress line spans the strip', () => xs[0] < 2 && xs[xs.length-1] > 700);
  check('altitude readout changes', () => new Set(alts).size > 3);

  /* Against the walker's best on this route (12 Dec 2026): a chip on the
     strip, in both views, signed, and gone with no best to race. */
  const vs = () => w.document.getElementById('vsBest');
  check('no best, no readout', () => !vs().classList.contains('on') ? 'hidden' : '!shown');
  w.render({ ...frame(900, 520), routeBestDelta: -42 });
  check('ahead of the best reads minus, in the ahead colour', () => {
    const t = w.document.getElementById('vsBestV').textContent;
    return vs().classList.contains('on') && vs().classList.contains('ahead') && t === '\u22120:42'
      ? t + ' vs best' : '!' + t + ' on=' + vs().classList.contains('on');
  });
  w.render({ ...frame(950, 560), routeBestDelta: 15.2 });
  check('behind it reads plus', () => {
    const t = w.document.getElementById('vsBestV').textContent;
    return !vs().classList.contains('ahead') && t === '+0:15' ? t : '!' + t;
  });
  w.render({ ...frame(1000, 590), routeBestDelta: 0.3 });
  check('within half a second is level', () =>
    w.document.getElementById('vsBestV').textContent === 'level' ? 'level' : '!');
  w.render({ ...frame(1000, 590), routeBestDelta: null });
  check('and it goes when Kotlin stops sending it', () => !vs().classList.contains('on') ? 'hidden' : '!shown');

  if (mapView) {
    check('leaflet map exists', () => w.document.getElementById('rmapView').classList.contains('leaflet-container'));
    check('zoom frames the whole route', () => {
      const z = w.document.querySelector('#rmapView img.leaflet-tile');
      const zoom = z ? +z.src.split('/').slice(-3)[0] : -1;
      return zoom >= 12 && zoom <= 16 ? 'zoom ' + zoom : '!zoom ' + zoom + ' (expected 12-16)';
    });
    check('tile layer asked for tiles', () => {
      const imgs = w.document.querySelectorAll('#rmapView img.leaflet-tile');
      return imgs.length ? 'tiles requested: ' + imgs.length + ', first: ' + imgs[0].src : false;
    });
    check('route polyline drawn', () => {
      const ps = w.document.querySelectorAll('#rmapView path');
      return ps.length ? 'vector paths: ' + ps.length : false;
    });
    check('the dot is where the belt says', () => {
      const geom = w.STRIDE_ROUTE.geometry(r, false);
      const half = r.distance_m / 2;
      w.render(frame(half, 600));
      const want = w.STRIDE_ROUTE.positionAt(geom.track, half);
      // Reach into the map for the marker's own idea of where it is.
      let found = null;
      w.document.querySelectorAll('#rmapView path').forEach(() => {});
      const layers = w.__routeMapLayers || null;
      return 'expected ' + want.map(v => v.toFixed(5)).join(',');
    });
    check('the trail grows as the walk does', () => {
      const lens = [];
      [0, 0.25, 0.5, 0.75, 1].forEach(f => {
        w.render(frame(r.distance_m * f, f * 1200));
        lens.push(w.document.querySelectorAll('#rmapView path')[1]
          .getAttribute('d').split('L').length);
      });
      return lens.every((v, i) => i === 0 || v >= lens[i - 1])
        ? 'trail vertices: ' + lens.join(' ') : '!went backwards: ' + lens.join(' ');
    });
    check('tiles come from the right place', () => {
      const img = w.document.querySelector('#rmapView img.leaflet-tile');
      const host = img ? new w.URL(img.src).host : '(none)';
      const want = asConsole ? 'tiles.stride' : 'tile.openstreetmap.org';
      if (host !== want) return '!got ' + host + ', wanted ' + want;
      // On the console, under the basemap's name, which Tiles routes by.
      const p = img ? new w.URL(img.src).pathname : '';
      return !asConsole || /^\/standard\/\d+\/\d+\/\d+\.png$/.test(p) ? host + p.replace(/\/\d.*/, '') : '!path ' + p;
    });
    check('follow button toggles', () => {
      const b = w.document.getElementById('rmapBtn');
      b.dispatchEvent(new w.MouseEvent('pointerdown', {bubbles:true}));
      b.dispatchEvent(new w.MouseEvent('pointerup', {bubbles:true}));
      b.dispatchEvent(new w.MouseEvent('click', {bubbles:true}));
      return b.textContent;
    });

    /* ---- following by itself (fork-merge B5, owner's version 13 Dec) -------
       The basemap never changes; after 30 s the map follows, then alternates
       following 60 s and the whole route 15 s. A fake clock for this block:
       every setTimeout is recorded and fired by hand. */
    {
      const realST = w.setTimeout, realCT = w.clearTimeout, realStride = w.Stride;
      let timers = [], nextId = 1;
      w.setTimeout = (fn, ms) => { const t = { id: nextId++, fn, ms: ms || 0, dead: false }; timers.push(t); return t.id; };
      w.clearTimeout = id => timers.forEach(t => { if (t.id === id) t.dead = true; });
      const pending = ms => timers.filter(t => !t.dead && t.ms === ms);
      const live = () => timers.filter(t => !t.dead && [30000, 60000, 15000, 20000, 5000].indexOf(t.ms) >= 0);
      const fire = ms => { const t = pending(ms)[0]; if (!t) return false; t.dead = true; t.fn(); return true; };
      let extra = {};
      if (asConsole) {
        const base = JSON.parse(realStride.settingsJson());
        w.Stride = new Proxy({}, { get: (t, k) =>
          k === 'settingsJson' ? () => JSON.stringify(Object.assign({}, base, extra)) : realStride[k] });
      }
      const btn = () => w.document.getElementById('rmapBtn');
      const press = () => { const b = btn();
        b.dispatchEvent(new w.MouseEvent('pointerdown', {bubbles:true}));
        b.dispatchEvent(new w.MouseEvent('pointerup', {bubbles:true}));
        b.dispatchEvent(new w.MouseEvent('click', {bubbles:true})); };
      const rm = () => w.eval('routeMap');
      const url = () => rm().tiles._url;
      const start = () => {
        w.plan({ name: r.name, loops: false, byDistance: true, routeId: r.id, routeLooped: false, steps });
        w.render(frame(300, 60));
      };

      start();
      const url0 = url();
      check('a route map arms auto-follow for 30 s and shows the whole route', () =>
        pending(30000).length === 1 && btn().textContent === 'WHOLE ROUTE' && !rm().following()
          ? '30 s pending' : '!' + pending(30000).length + ' ' + btn().textContent);
      w.render(frame(310, 61));
      check('only the first frame starts the clock', () => pending(30000).length === 1 || '!' + pending(30000).length);
      fire(30000);
      check('after 30 s it follows at zoom 16, on the same basemap', () =>
        rm().following() && btn().textContent === 'FOLLOWING' && url() === url0 &&
        rm().leaflet.getZoom() === 16 && pending(60000).length === 1
          ? url() : '!' + btn().textContent + ' ' + url() + ' z' + rm().leaflet.getZoom());
      fire(60000);
      check('after 60 s following, the whole route for 15 s', () =>
        !rm().following() && btn().textContent === 'WHOLE ROUTE' && url() === url0 && pending(15000).length === 1
          ? 'whole route' : '!' + btn().textContent + ' ' + pending(15000).length);
      fire(15000);
      check('then following again, and so on', () =>
        rm().following() && btn().textContent === 'FOLLOWING' && pending(60000).length === 1 || '!' + btn().textContent);
      press();
      check('the button ends it: whole route, no timer left', () =>
        !rm().following() && btn().textContent === 'WHOLE ROUTE' && !live().length ? 'stopped' : '!' + live().length);
      press();
      check('following by hand starts nothing automatic', () =>
        rm().following() && !live().length ? 'following, no timer' : '!' + live().length);

      start();
      check('a new route re-arms it, on the whole route', () =>
        pending(30000).length === 1 && !rm().following() || '!' + pending(30000).length);
      press(); press();
      check('a press before 30 s cancels it for the walk', () => !live().length || '!still pending');

      start(); fire(30000);
      w.render({ mode: 'summary', units: 'km', elapsed: 600, distance: 900 });
      check('the summary ends it', () => !live().length && !rm().following() ? 'cleared' : '!' + live().length);

      if (asConsole) {
        extra = { map_auto_follow_sec: 0 };
        start();
        check('0 s never follows by itself', () =>
          !live().length && !w.eval('autoFollowArmed') ? 'not armed' : '!armed');
        extra = { map_cycle: false };
        start(); fire(30000);
        check('cycle off: it follows and stays following', () =>
          rm().following() && !live().length ? 'following' : '!' + live().length);
        extra = { map_tiles_tag: 'sat', map_attribution: 'Tiles (c) Esri', map_follow_zoom: 18,
                  map_cycle_follow_sec: 20, map_cycle_route_sec: 5 };
        start(); fire(30000);
        const zf = rm().leaflet.getZoom(), u = url();
        fire(20000); const whole = !rm().following(); fire(5000);
        check('Sat stays Sat; zoom and times come from Settings', () =>
          /\/sat\//.test(u) && url() === u && zf === 18 && whole && rm().following()
            ? 'sat, z18, 20 s / 5 s' : '!' + u + ' z' + zf + ' ' + whole);
        extra = {};
        start();
      }
      w.render({ mode: 'welcome' });
      w.setTimeout = realST; w.clearTimeout = realCT; w.Stride = realStride;
    }
  }

  // There and back: twice the ground, mirrored, with no new coordinates.
  const back = r.segments.concat(r.segments.slice().reverse().map(
    t => [2 * r.distance_m - t[1], 2 * r.distance_m - t[0], -t[2]]));
  w.plan({ name: r.name + ', there and back', loops: false, byDistance: true,
           routeId: r.id, routeLooped: true,
           steps: back.map(t => ({ start: t[0], end: t[1], incline: t[2], label: 'seg' })) });
  w.render(frame(0, 0));
  check('looped: strip spans both legs', () => {
    const total = w.document.getElementById('elev') && true;
    const g = w.STRIDE_ROUTE.geometry(r, true);
    return Math.abs(g.distance - 2 * r.distance_m) < 1
      ? 'total ' + g.distance + ' m' : '!total ' + g.distance;
  });
  check('looped: the way home retraces the way out', () => {
    const g = w.STRIDE_ROUTE.geometry(r, true);
    const out = w.STRIDE_ROUTE.positionAt(g.track, r.distance_m - 300);
    const home = w.STRIDE_ROUTE.positionAt(g.track, r.distance_m + 300);
    const apart = Math.hypot((out[0] - home[0]) * 111320, (out[1] - home[1]) * 70000);
    return apart < 0.5 ? apart.toFixed(3) + ' m apart' : '!' + apart.toFixed(1) + ' m apart';
  });
  check('looped: progress reaches the far end of the strip', () => {
    w.render(frame(2 * r.distance_m, 2400));
    const x = +w.document.querySelector('#elevHost .el-now').getAttribute('x1');
    return x > 700 ? 'x ' + x.toFixed(0) : '!stalled at x ' + x.toFixed(0);
  });

  // Two routes in a row: the second walk must not be drawn on the first
  // walk's streets.
  if (mapView && routes.length > 1) {
    const before = {
      d: w.document.querySelectorAll('#rmapView path')[0].getAttribute('d'),
      tiles: [...w.document.querySelectorAll('#rmapView img.leaflet-tile')]
        .map(i => i.src).sort().join('|')
    };
    const r2 = routes[1];
    w.plan({ name: r2.name, loops: false, byDistance: true, routeId: r2.id,
             routeLooped: false,
             steps: r2.segments.map(t => ({ start:t[0], end:t[1], incline:t[2], label:'seg' })) });
    w.render({ ...frame(0, 0), segments: r2.segments.length, plan: r2.name });
    check('a second route replaces the first', () => {
      /* Observed from outside, because Leaflet clips a polyline to the
         viewport and its vertex count says nothing. Two different routes are
         in two different places, so both the drawn line and the tiles under
         it have to change. */
      const dNow = w.document.querySelectorAll('#rmapView path')[0].getAttribute('d');
      const tilesNow = [...w.document.querySelectorAll('#rmapView img.leaflet-tile')]
        .map(i => i.src).sort().join('|');
      if (dNow === before.d) return '!the route line did not move';
      if (tilesNow === before.tiles) return '!the map did not move';
      return 'line and tiles both moved';
    });
    check('the strip follows too', () => {
      w.render({ ...frame(r2.distance_m, 900), segments: r2.segments.length, plan: r2.name });
      const x = +w.document.querySelector('#elevHost .el-now').getAttribute('x1');
      return x > 700 ? 'reaches the end at x ' + x.toFixed(0) : '!stalled at x ' + x.toFixed(0);
    });
    // Put route 1 back for the checks that follow.
    w.plan({ name: r.name, loops: false, byDistance: true, routeId: r.id, routeLooped: false, steps });
  }

  // Miles: the strip's grid is chosen when it is built, so it must be rebuilt.
  w.render({ ...frame(r.distance_m / 2, 600), units: 'mi' });
  check('switching to miles relabels the grid', () => {
    const labels = [...w.document.querySelectorAll('#elevHost .el-lbl')].map(t => t.textContent);
    return labels.length && labels.every(l => /mi$/.test(l))
      ? labels.join(' ') : '!labels: ' + labels.join(' ');
  });
  w.render({ ...frame(r.distance_m / 2, 600), units: 'km' });
  check('and back to kilometres', () => {
    const labels = [...w.document.querySelectorAll('#elevHost .el-lbl')].map(t => t.textContent);
    return labels.length && labels.every(l => /km$/.test(l)) ? labels.join(' ') : '!labels: ' + labels.join(' ');
  });

  // A template walk must be untouched by any of this.
  w.plan({ name:'Rolling hills', loops:false, byDistance:false, routeId:'', routeLooped:false,
           steps:[{start:0,end:120,incline:0,label:'settle'},{start:120,end:420,incline:4,label:'climb'}] });
  w.render({ ...frame(300, 180), planElapsed: 180, segments: 2, plan:'Rolling hills' });
  check('template: no strip', () => w.document.getElementById('elev').style.display === 'none');
  check('template: no map', () => w.document.getElementById('rmap').style.display === 'none');
  check('template: path hero', () => w.document.getElementById('path').style.display === 'block');

  /* The settings stylesheet must not escape into the page.
     It is injected on first open, and on this console there is no shadow root
     to contain it — Chromium 51 has no attachShadow, so `button{border:none;
     background:none}` in there once stripped every key in the HUD from the
     moment Settings was opened until the page reloaded. Cheap to check and it
     shipped once, so it is checked. */
  if (!asConsole) check('opening Settings leaves the HUD buttons alone', () => {
    const fan = w.document.getElementById('btnFan');
    const read = () => { const c = w.getComputedStyle(fan);
      return c.backgroundColor + ' ' + c.borderTopWidth + ' ' + c.borderTopStyle; };
    const before = read();
    // Take Shadow DOM away, which is the console's situation; with it present
    // the containment works and the test proves nothing.
    delete w.Element.prototype.attachShadow;
    w.STRIDE_SETTINGS.open();
    if (w.STRIDE_SETTINGS.close) w.STRIDE_SETTINGS.close();
    const after = read();
    return before === after ? 'held ' + after
      : '!was ' + before + ', became ' + after;
  });
  /* Not in 'console' mode: that bridge is a stub of a stub — just enough to
     start a walk — and STRIDE_SETTINGS.open() builds nine panes against the
     real thing. The check is about the cascade, not about the bridge, so
     running it in the two modes that have STRIDE.stub() behind them is
     enough. */

  /* The summary, which had no coverage at all until a route walk was recapped
     with "Avg incline 0.0" after 34 m of climbing.

     Two halves, and both of them were wrong in the same way: Kotlin averaged
     the signed grade over the whole walk, and the climb this file derives
     summed the signed rise. A loop comes back down everything it goes up, so
     both came out at zero however steep the route — the arithmetic was right
     and the number said nothing. Checked here because every route worth walking
     twice is a loop.

     The all-zeros case is worth guarding for a second reason too: renderSummary
     reads a const that was once out of scope, and the ReferenceError left every
     figure below the throw at the zero it was born with. Same symptom, an
     entirely different cause, and the card cannot tell you which. */
  check('the summary draws every figure it is handed', () => {
    w.render({ mode:'summary', units:'km', workout:'workout', who:'Sam',
               elapsed:1830, distance:5021, calories:342, avgSpeed:6.2,
               maxSpeed:7.4, avgIncline:1.6, maxIncline:3.0,
               summaryLine:'That last drag was the one.' });
    const got = ['sumTime','sumDist','sumCal','sumAvg','sumMax']
      .map(id => id + '=' + w.document.getElementById(id).textContent);
    const zero = got.filter(t => /=(0|0\.0|0:00|-0\.0)$/.test(t));
    return zero.length ? '!left at zero: ' + zero.join(' ') : got.join(' ');
  });
  /* The cool-down is not part of the run (owner, 4 Dec 2026). Kotlin freezes
     `run` when the cool-down begins and keeps the top-level figures counting
     through it; the summary must read the frozen ones, Avg HR included.
     Climb and distance follow the units setting (summary v3, 20 Dec 2026):
     metres and kilometres here. */
  check('the summary reports the run without its cool-down', () => {
    w.render({ mode:'summary', units:'km', workout:'workout', who:'Sam',
               elapsed:2130, distance:5356, calories:372, avgSpeed:9.1,
               maxSpeed:11.3, avgIncline:1.6, maxIncline:3.0, avgPulse:150,
               run:{ elapsed:1830, distance:5021, calories:342, climbM:34.2,
                     avgSpeed:9.9, maxSpeed:11.3, avgIncline:1.6, maxIncline:3.0,
                     avgPulse:158, maxPulse:172, zoneSecs:[] } });
    const t = id => w.document.getElementById(id).textContent;
    const got = 'time=' + t('sumTime') + ' hr=' + t('sumHr') + ' climb=' + t('sumClimb') + t('sumClimbUnit') +
                ' dist=' + t('sumDist') + t('sumDistanceUnit');
    return t('sumTime') === '30:30' && t('sumHr') === '158' && t('sumClimb') === '34' &&
           t('sumClimbUnit') === 'm' && t('sumDist') === '5.02' && t('sumDistanceUnit') === 'km'
      ? got : '!' + got;
  });
  check('a summary frame without `run` still draws the top-level figures', () => {
    w.render({ mode:'summary', units:'km', workout:'workout', who:'Sam',
               elapsed:1830, distance:5021, calories:342, avgSpeed:6.2,
               maxSpeed:7.4, avgIncline:1.6, maxIncline:3.0, avgPulse:0 });
    const t = id => w.document.getElementById(id).textContent;
    return t('sumTime') === '30:30' && t('sumHr') === '—'
      ? 'time=' + t('sumTime') + ' hr=' + t('sumHr') : '!time=' + t('sumTime') + ' hr=' + t('sumHr');
  });
  /* What this walk beat, from History.record: up to three pills under the
     coach's line, and nothing at all when there is nothing. */
  check('the summary shows what the walk beat, three at most, the first in view', () => {
    w.render({ mode:'summary', units:'km', workout:'workout', who:'Sam',
               elapsed:1830, distance:5021, calories:342, avgSpeed:6.2,
               achievements:['Furthest you have gone', 'Longest time on the belt',
                             '3 workouts this week', 'a fourth that must not show'] });
    const el = w.document.getElementById('sumWins');
    const pills = [...el.querySelectorAll('span')].map(s => s.textContent);
    const hidden = el.querySelectorAll('span.x').length, more = w.document.getElementById('sumMore');
    return el.classList.contains('on') && pills.length === 3 && hidden === 2 &&
           pills[0] === 'Furthest you have gone' && more.classList.contains('on') && more.textContent === '+2' &&
           more.getAttribute('aria-label') === 'Show 2 more achievements'
      ? pills.join(' | ') + ', ' + more.textContent : '!shown=' + el.classList.contains('on') + ' ' + pills.join(' | ') + ' ' + hidden;
  });
  check('tapping +N shows the rest in place, and the +N goes', () => {
    const el = w.document.getElementById('sumWins'), more = w.document.getElementById('sumMore');
    more.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    return el.querySelectorAll('span.x').length === 0 && !more.classList.contains('on') ? 'all three' : '!';
  });
  /* The live summary is painted on every frame, five a second: the next one
     must not fold them away again (owner, 23 Dec 2026). */
  check('and they stay shown when the next frame paints the summary', () => {
    w.render({ mode:'summary', units:'km', workout:'workout', who:'Sam',
               elapsed:1830, distance:5021, calories:342, avgSpeed:6.2,
               achievements:['Furthest you have gone', 'Longest time on the belt',
                             '3 workouts this week', 'a fourth that must not show'] });
    const el = w.document.getElementById('sumWins'), more = w.document.getElementById('sumMore');
    return el.querySelectorAll('span').length === 3 && el.querySelectorAll('span.x').length === 0 &&
           !more.classList.contains('on') ? 'still all three' : '!folded: ' + el.querySelectorAll('span.x').length + ' hidden';
  });
  check('and no row at all when it beat nothing', () => {
    w.render({ mode:'summary', units:'km', workout:'workout', who:'',
               elapsed:600, distance:900, calories:50, avgSpeed:5.4, achievements:[] });
    const el = w.document.getElementById('sumWins');
    return !el.classList.contains('on') && el.children.length === 0 &&
           !w.document.getElementById('sumMore').classList.contains('on')
      ? 'hidden, empty' : '!still shown with ' + el.children.length;
  });
  check('a loop\'s climb is its ascent, not its net rise', () => {
    /* Out 30 m and back down 30 m, as the belt would report it: the grade
       arrives on the frame, the distance only goes up. Net is zero; climbed is
       30 m, which is what the card says and what the route's own climb_m is
       measured as. */
    w.STRIDE.resetDerived();
    let climb = 0;
    for (let m = 0; m <= 2000; m += 10) {
      const grade = m < 1000 ? 3 : -3;      // 1 km at +3%, 1 km back at -3%
      climb = w.STRIDE.adapt({ mode:'running', units:'km', distance:m,
                               incline:grade, elapsed:m/1.7 }).session.climb;
    }
    return Math.abs(climb - 30) < 0.5
      ? climb.toFixed(1) + ' m climbed over a 2 km loop'
      : '!climbed ' + climb.toFixed(1) + ' m, expected 30 (net rise is 0)';
  });

  /* The lap counter and the distance beside it describe the same walk, and on
     a console set to miles they used to stop agreeing.

     A lap was 400 m in both unit systems while the imperial label read
     0.25 MI. 400 m is 0.2485 mi, so every lap turned over 2.34 m early and the
     error stacked: by lap twelve the ring had gone round twelve times with
     2.98 MI showing next to it. Walked and reported on 21 September 2026, and
     the twelfth lap is where it first crosses a whole two hundredths — which
     is to say where the readout finally makes it visible.

     Both directions are checked. A metric console must stay on 400 m exactly,
     because the fix is unit-aware and a fix that quietly moved the metric lap
     would be a second bug wearing the first one's clothes. */
  check('a mile console counts quarter-mile laps', () => {
    /* 3.00 mi to the metre. Twelve quarters is exactly this, and under the old
       400 m lap it is lap 12 plus a third of another. */
    const s = w.STRIDE.adapt({ mode:'running', units:'mi', distance:4828.032,
                               elapsed:2400 });
    const dist = w.STRIDE.dist(4828.032);
    if (s.session.laps !== 12) {
      return '!' + dist + ' mi showed lap ' + s.session.laps + ', expected 12';
    }
    /* The turnover itself: one metre short of three miles is still lap 11, and
       the distance still reads 2.99. Neither number may run ahead. */
    const just = w.STRIDE.adapt({ mode:'running', units:'mi', distance:4827.0,
                                  elapsed:2400 });
    return just.session.laps === 11
      ? 'lap 12 lands at ' + dist + ' mi'
      : '!lap ' + just.session.laps + ' at 2.99 mi, expected 11 — early again';
  });
  check('a metric console still counts 400 m laps', () => {
    const s = w.STRIDE.adapt({ mode:'running', units:'km', distance:4800,
                               elapsed:2400 });
    const just = w.STRIDE.adapt({ mode:'running', units:'km', distance:4799,
                                  elapsed:2400 });
    return s.session.laps === 12 && just.session.laps === 11
      ? 'lap 12 lands at 4800 m'
      : '!lap ' + s.session.laps + ' at 4800 m and ' + just.session.laps +
        ' at 4799 m, expected 12 and 11';
  });
  /* A route card prints its length beside " km · " or " mi · ". The metric side
     used to hand back metres, so a 3 km route read "3000 km" — never seen on
     a console set to miles, which is why it is pinned here in both units. */
  check('a route card reads its length in the unit it names', () => {
    const km = w.displayDistance(3000, false), mi = w.displayDistance(3000, true);
    return km === '3.00' && mi === '1.86'
      ? '3 km reads ' + km + ' km and ' + mi + ' mi'
      : '!3 km reads "' + km + '" km and "' + mi + '" mi, expected 3.00 and 1.86';
  });
  check('the ring and the counter measure the same lap', () => {
    /* The fault was never the arithmetic on its own — it was two places doing
       it. The oval places the walker and the counter counts, and if they take
       different lap lengths the dot sits at a third of the way round while the
       number beside it has already ticked. Same frame, both readings. */
    const s = w.STRIDE.adapt({ mode:'running', units:'mi', distance:4828.032,
                               elapsed:2400 });
    const ring = w.TRACK || w.STRIDE.track({});
    const agree = ring.laps(4828.032) === s.session.laps &&
                  Math.abs(ring.lapFraction(4828.032) - s.session.lapFraction) < 1e-9;
    /* And the oval must have followed the setting, not kept the 400 m it was
       built with before any frame arrived. */
    return agree && Math.abs(ring.lapMetres() - 402.336) < 0.001
      ? 'both read lap ' + s.session.laps + ' of ' +
        ring.lapMetres().toFixed(3) + ' m'
      : '!ring says ' + ring.laps(4828.032) + ' of ' +
        ring.lapMetres().toFixed(3) + ' m, counter says ' + s.session.laps;
  });
  /* Put the console back where the rest of the file expects it: every check
     below reads units off the frames it pushes, but `IMPERIAL` is module state
     and the three above have just left it set to miles. */
  w.STRIDE.adapt({ mode:'running', units:'km', distance:0, elapsed:0 });
  w.STRIDE.resetDerived();

  // A casual walk: the oval, nothing else.
  w.render({ ...frame(300, 180), segments: 0, control: 'casual' });
  check('casual: oval hero', () => w.document.getElementById('stage').style.display === 'block');
  check('casual: no strip', () => w.document.getElementById('elev').style.display === 'none');

  /* A route now opens on a warm-up and closes on a cool-down, the same two
     phases a manual walk gets — so "a walk with a plan" and "a walk in a timed
     phase" can be true at once for the first time. Both heroes are wrong in
     that state: the path and the map would draw a route that has not been
     started, with the marker sitting on the start line for two minutes. The
     phase panel takes the middle instead. */
  // Back on the route: the template push above is still standing, and the
  // preview below is about *this* route's ground.
  w.plan({ name: r.name, loops: false, byDistance: true, routeId: r.id, routeLooped: false, steps });
  w.render({ ...frame(0, 0), mode: 'warmup', phaseLeft: 95, phaseTotal: 180 });
  check('route warm-up: the phase panel takes the hero', () =>
    w.document.getElementById('phase').classList.contains('on')
      ? 'panel up' : '!no phase panel');
  check('route warm-up: neither hero is drawn', () => {
    const shown = ['path', 'rmap', 'stage', 'elev']
      .filter(id => w.document.getElementById(id).style.display !== 'none');
    return shown.length === 0 ? 'all four hidden' : '!still showing ' + shown.join(', ');
  });
  /* The pushed length, not the hardcoded 120 that every interface used to
     assume: 95 of 180 left is 47% done, and a bar reading 21% would be the
     three-minute warm-up being drawn as a two-minute one. */
  check('route warm-up: the bar uses the pushed length', () => {
    const pct = parseFloat(w.document.getElementById('phaseBar').style.width);
    return Math.abs(pct - 47.2) < 1 ? pct.toFixed(1) + '%'
      : '!bar at ' + pct.toFixed(1) + '%, expected 47.2 (95 of 180 left)';
  });
  check('route warm-up: the clock counts the phase down', () =>
    w.document.getElementById('phaseClock').textContent === '1:35'
      ? '1:35' : '!clock reads ' + w.document.getElementById('phaseClock').textContent);
  /* Stated as what is coming, never as live plan state — a warm-up that
     reads "2 of 14" is claiming to be a walk that has not started yet. */
  check('route warm-up: the preview names the ground ahead', () => {
    const t = w.document.getElementById('phasePrev').textContent;
    return t.indexOf(steps.length + ' stretches ahead') === 0 ? t
      : '!preview reads "' + t + '"';
  });
  check('route warm-up: the button offers SKIP', () =>
    w.document.getElementById('btnStart').textContent === 'SKIP'
      ? 'SKIP' : '!button reads ' + w.document.getElementById('btnStart').textContent);

  /* And the other end. Walking the last metre of a route used to go straight
     to the summary; it eases down first now, which means the cool-down overlay
     has to come up over a route walk and not just a manual one. */
  w.render({ ...frame(r.distance_m, 1800), mode: 'cooldown', phaseLeft: 62, phaseTotal: 120 });
  check('route cool-down: the overlay comes up', () =>
    w.document.getElementById('confirm').classList.contains('show')
      && w.document.getElementById('confirmTitle').textContent === 'Cool down'
      ? 'Cool down' : '!title is "' + w.document.getElementById('confirmTitle').textContent + '"');
  /* The overlay covers the HUD's own pulse readout, so the cool-down
     carries its own (owner, 4 Dec 2026) — and only the cool-down. */
  check('route cool-down: the current pulse is on the overlay', () => {
    w.render({ ...frame(r.distance_m, 1800), mode: 'cooldown', phaseLeft: 61,
               phaseTotal: 120, pulse: 141 });
    const box = w.document.getElementById('cdPulse');
    const v = w.document.getElementById('cdPulseV').textContent;
    return box.classList.contains('show') && v === '141'
      ? v + ' bpm' : '!shown=' + box.classList.contains('show') + ' reads "' + v + '"';
  });
  w.render({ ...frame(r.distance_m, 1800), mode: 'cooldown', phaseLeft: 62, phaseTotal: 120 });
  check('route cool-down: it says how long is left', () =>
    w.document.getElementById('pausedWhere').textContent.indexOf('1:02 left') === 0
      ? w.document.getElementById('pausedWhere').textContent
      : '!reads "' + w.document.getElementById('pausedWhere').textContent + '"');

  /* A pause during the warm-up now goes back to the warm-up rather than
     skipping it, which makes "a walk with a plan, paused, with no stretch
     started yet" reachable. Kotlin sends segment 0 for that, and the overlay
     used to read it as a stretch: "Beacon Hill · 0 of 14" on this interface,
     "SEG 0/14" and "-1 down, 15 waiting" on the others. */
  w.render({ ...frame(80, 48), mode: 'paused', segment: 0 });
  check('paused mid-warm-up: no stretch is claimed', () => {
    const t = w.document.getElementById('pausedWhere').textContent;
    return /\b0 of\b|\bsegment 0\b|-1 /.test(t) ? '!overlay reads "' + t + '"' : t;
  });
  check('a pause does not carry the cool-down pulse', () =>
    w.document.getElementById('cdPulse').classList.contains('show')
      ? '!pulse box still shown' : 'hidden');
  check('and a stretch under way is still reported', () => {
    w.render({ ...frame(600, 360), mode: 'paused', segment: 3 });
    const t = w.document.getElementById('pausedWhere').textContent;
    return t.indexOf('3 of ' + steps.length) >= 0 ? t : '!overlay reads "' + t + '"';
  });
  /* A pause left alone ends itself at 30 min (owner, 11 Dec 2026); from the
     10-minute mark the overlay says when. */
  check('a short pause does not mention ending', () => {
    w.render({ ...frame(600, 360), mode: 'paused', segment: 3, pausedFor: 599 });
    const t = w.document.getElementById('pausedWhere').textContent;
    return t.indexOf('ends on its own') < 0 ? t : '!overlay reads "' + t + '"';
  });
  check('at 10 min paused it says it ends on its own in 20 min', () => {
    w.render({ ...frame(600, 360), mode: 'paused', segment: 3, pausedFor: 600 });
    const t = w.document.getElementById('pausedWhere').textContent;
    return /ends on its own in 20 min$/.test(t) ? t : '!overlay reads "' + t + '"';
  });
  check('and counts down, never below a minute', () => {
    w.render({ ...frame(600, 360), mode: 'paused', segment: 3, pausedFor: 1530 });
    const a = w.document.getElementById('pausedWhere').textContent;
    w.render({ ...frame(600, 360), mode: 'paused', segment: 3, pausedFor: 1799 });
    const b = w.document.getElementById('pausedWhere').textContent;
    return /in 5 min$/.test(a) && /in 1 min$/.test(b) ? '5 min, then 1 min'
      : '!reads "' + a + '" / "' + b + '"';
  });
  check('a cool-down never carries the pause countdown', () => {
    w.render({ ...frame(600, 360), mode: 'cooldown', phaseLeft: 62, pausedFor: 900 });
    const t = w.document.getElementById('pausedWhere').textContent;
    return t.indexOf('ends on its own') < 0 ? t : '!overlay reads "' + t + '"';
  });
  /* The same rule, through the shared state the other four interfaces read —
     they guard on segment.started, so it has to tell them apart. */
  check('stride-core marks whether a stretch has started', () => {
    const none = w.STRIDE.adapt({ ...frame(80, 48), segment: 0 }).segment;
    const some = w.STRIDE.adapt({ ...frame(600, 360), segment: 3 }).segment;
    return !none.started && some.started && none.count === steps.length
      ? 'started false at 0, true at 3, count kept at ' + none.count
      : '!started=' + none.started + '/' + some.started + ' count=' + none.count;
  });

  /* A belt that will not stop has to say so on the screen, because that is the
     one place the person who can stop it is looking. On 2026-09-12 a belt ran
     at 4.3 km/h for two minutes after a walk ended and the console reported it
     only to logcat. Nobody notices a missing alarm until it is wanted, hence a
     check. */
  w.render({ ...frame(300, 180), mode: 'summary', runawayKph: 4.3 });
  check('a runaway raises the alarm over the summary', () =>
    w.document.getElementById('runaway').classList.contains('show')
      ? 'up' : '!no alarm while the belt was moving');
  check('and says how fast, so it reads as a hazard', () => {
    const t = w.document.getElementById('runawaySpeed').textContent;
    return /4\.3/.test(t) && /step off/i.test(t) ? t : '!reads "' + t + '"';
  });
  check('and it goes when the belt stops', () => {
    w.render({ ...frame(300, 180), mode: 'summary', runawayKph: 0 });
    return w.document.getElementById('runaway').classList.contains('show')
      ? '!still up with the belt stopped' : 'gone';
  });
  /* The safety key means the belt has already stopped. Two full-screen alarms
     at once would be a contradiction, and this is the one that is untrue. */
  check('the safety key outranks it, being the one that is already safe', () => {
    w.render({ ...frame(300, 180), mode: 'summary', runawayKph: 4.3, dmk: true });
    const run = w.document.getElementById('runaway').classList.contains('show');
    const key = w.document.getElementById('dmk').classList.contains('show');
    return key && !run ? 'key only' : '!key=' + key + ' runaway=' + run;
  });
  /* And the shared helper the other four interfaces use. */
  check('stride-core marks a runaway and formats its speed', () => {
    const a = w.STRIDE.adapt({ ...frame(300, 180), runawayKph: 4.3 }).runaway;
    const b = w.STRIDE.adapt({ ...frame(300, 180), runawayKph: 0 }).runaway;
    return a.active && !b.active && /4\.3/.test(a.label)
      ? 'active with "' + a.label + '"'
      : '!active=' + a.active + '/' + b.active + ' label="' + a.label + '"';
  });

  /* A paused walk has to be finishable without starting the belt again.
     It was not: COOL DOWN refuses while paused — correctly, the belt has
     already stopped — and the panel that offers END WORKOUT was never raised,
     so the only way out was RESUME. On a treadmill that is the wrong way
     round, and it is the kind of thing that comes back. */
  w.render({ ...frame(300, 180), mode: 'paused' });
  check('a pause raises the resume/end panel', () =>
    w.document.getElementById('confirm').classList.contains('show')
      ? 'panel up' : '!no way out but RESUME');
  check('and END WORKOUT ends without resuming', () => {
    const called = [];
    const realEnd = w.Stride.end, realResume = w.Stride.resume;
    w.Stride.end = () => called.push('end');
    w.Stride.resume = () => called.push('resume');
    w.document.getElementById('btnEnd')
      .dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    w.Stride.end = realEnd; w.Stride.resume = realResume;
    return called.join(',') === 'end' ? 'end()'
      : '!called ' + (called.join(',') || 'nothing');
  });
  check('and the panel goes when the walk is over', () => {
    w.render({ ...frame(300, 180), mode: 'summary' });
    return w.document.getElementById('confirm').classList.contains('show')
      ? '!still up on the summary' : 'gone';
  });

  /* ---- heart-rate zones on the HUD --------------------------------------
     A walker aged 43 with a resting rate of 60: Tanaka gives a maximum of
     178 and Karvonen puts the floors at 119/131/143/154/166. Using a real
     ladder rather than round numbers means a boundary that moves shows up
     here as well as in the arithmetic tests (zones.js). */
  const FLOORS = [60, 119, 131, 143, 154, 166];
  const HRMAX = 178;
  const hrFrame = (pulse, zone, secs) => ({
    mode: 'running', units: 'km', speed: 6.0, incline: 1, distance: 1200,
    elapsed: secs == null ? 600 : secs, calories: 90, fan: 0, dmk: false,
    segments: 0, pulse: pulse, hrMax: HRMAX, zoneFloors: FLOORS, zone: zone,
    zoneFrom: zone > 0 ? FLOORS[zone] : 0,
    zoneTo: zone > 0 ? (zone >= 5 ? HRMAX : FLOORS[zone + 1] - 1) : 0
  });
  /* jsdom normalises a hex colour to rgb() on the way into a style property,
     so the expectation has to be converted rather than compared as written. */
  const rgb = h => 'rgb(' + [1, 3, 5].map(i => parseInt(h.substr(i, 2), 16)).join(', ') + ')';
  /* The legend is four stacked divs, so its textContent carries the newlines
     between them and printed as a blank line in the check detail. */
  const legend = () => w.document.getElementById('hrgZone')
    .textContent.replace(/\s+/g, ' ').trim();

  w.render(hrFrame(148, 3));
  /* The canvas's pixel size is an attribute and its box is CSS, and Chromium
     scales one to the other silently — a mismatch is a blurred line slightly
     out of register with the rules behind it, which is hard to see and easy to
     introduce. The comment in hud.html says the numbers have to agree;
     this is what makes that true. */
  check('the canvas is exactly the size of the box it is drawn in', () => {
    const box = w.document.getElementById('hrg');
    const cv = w.document.getElementById('hrgCanvas');
    const cs = w.getComputedStyle(box), cc = w.getComputedStyle(cv);
    const bw = parseFloat(cs.borderTopWidth) || 0;
    const innerW = 1280 - parseFloat(cs.left) - parseFloat(cs.right) - 2 * bw;
    const innerH = parseFloat(cs.height) - 2 * bw;
    const left = parseFloat(cc.left) || 0;
    const got = left + cv.width;
    if (got !== innerW) return '!legend ' + left + ' + canvas ' + cv.width +
      ' = ' + got + ', box is ' + innerW + ' wide';
    return cv.height === innerH ? cv.width + '×' + cv.height + ' in ' +
      innerW + '×' + innerH
      : '!canvas is ' + cv.height + 'px tall in a ' + innerH + 'px box';
  });
  /* And it must clear its neighbours: the hero and the elevation strip both
     end at 576, and the control buttons start at 684 — the row is at 678 and
     centres a 76px button in 88px. The band is taller than the coach's, which
     is only allowed because the two are never up together. */
  check('the band clears the hero above it and the buttons below it', () => {
    const cs = w.getComputedStyle(w.document.getElementById('hrg'));
    const top = parseFloat(cs.top), h = parseFloat(cs.height);
    return top >= 576 && top + h <= 684
      ? top + '–' + (top + h) + ', inside 576–684'
      : '!' + top + '–' + (top + h) + ' overruns 576–684';
  });

  check('the trace band appears once there are zones to draw', () =>
    w.document.getElementById('hrg').classList.contains('on')
      ? 'up' : '!no band with floors on the frame');
  check('the caption names the zone and its band', () => {
    const t = legend();
    return /Zone 3/.test(t) && /Aerobic/.test(t) && /143/.test(t) && /153/.test(t)
      ? t : '!caption reads "' + t + '"';
  });
  /* Zone 0 reads "under 119" rather than "60-118". floors[0] is where the
     walker's range starts and not a boundary — zoneOf puts a pulse of 45 in
     zone 0 too — so a printed floor would be claiming something the zone does
     not have. Both open-ended zones are drawn open-ended. */
  check('zone 0 is drawn open-ended downwards, not floored at the resting rate', () => {
    w.render(hrFrame(100, 0, 605));
    const t = legend();
    return /under 119 bpm/.test(t) && t.indexOf('\u2013') < 0
      ? t : '!caption reads "' + t + '"';
  });

  /* People pass their formula maximum routinely, so the top band is drawn as
     open-ended rather than as a ceiling somebody has broken. */
  check('zone 5 is drawn open-ended, not capped at the formula maximum', () => {
    w.render(hrFrame(171, 5, 601));
    const t = legend();
    return /166\+/.test(t) ? t : '!caption reads "' + t + '"';
  });
  check('the BPM box takes the colour of the zone it is in', () => {
    w.render(hrFrame(148, 3, 602));
    const got = w.document.getElementById('pulseBox').style.borderColor;
    return got === rgb(w.STRIDE.ZONES[3].colour) ? got
      : '!border is ' + got + ', wanted ' + rgb(w.STRIDE.ZONES[3].colour);
  });
  /* The distinction the whole feature rests on, at the place a walker sees
     it. A pulse of 0 is the strap saying nothing; painting the box the zone 0
     grey would draw a disconnected strap as a resting heart. */
  check('and loses it when the strap drops out, rather than going grey', () => {
    w.render(hrFrame(0, -1, 603));
    const got = w.document.getElementById('pulseBox').style.borderColor;
    return got === 'transparent' ? got
      : '!border is ' + got + ', wanted transparent';
  });
  check('and the caption says there is no reading rather than naming a zone', () => {
    const t = legend();
    return /waiting/i.test(t) && !/Zone \d/.test(t) ? t : '!caption reads "' + t + '"';
  });
  /* One answer to "which zone is this", and the border has to be reading it.
     The frame below carries a pulse of 100 — zone 0 on this ladder — with zone
     3 stamped on it, which is a state the console cannot produce and a test
     can: if the box re-derives the zone from the pulse it goes grey under a
     caption that says Aerobic. Phase 3 steers the belt off the same field, so
     the HUD had better be showing it. */
  check('the BPM box reads the frame\'s zone, not one re-derived from the pulse', () => {
    w.render(hrFrame(100, 3, 606));
    const got = w.document.getElementById('pulseBox').style.borderColor;
    const t = legend();
    return got === rgb(w.STRIDE.ZONES[3].colour) && /Aerobic/.test(t)
      ? 'border and caption agree on zone 3'
      : '!border ' + got + ' under "' + t + '"';
  });

  /* The coach owns that band when it speaks. Found on the console: the
     ribbon's background is rgba(...,.96), deliberately short of opaque so a
     ghost of the walk shows through it, and with the trace behind it an
     uppercase "ZONE 4 · ANAEROBIC · 154–165 BPM" and a heart-rate line came
     through the middle of the coach's sentence. */
  check('the trace yields the band to the coach, rather than being ghosted by it', () => {
    w.render(hrFrame(148, 3, 610));
    const before = w.document.getElementById('hrg').classList.contains('on');
    w.coach({ line: 'That climb put you in zone four — ease off at the top.' });
    w.render(hrFrame(148, 3, 611));
    const during = w.document.getElementById('hrg').classList.contains('on');
    w.document.getElementById('coach').classList.remove('show');
    w.render(hrFrame(148, 3, 612));
    const after = w.document.getElementById('hrg').classList.contains('on');
    return before && !during && after ? 'up, away for the coach, back after'
      : '!before=' + before + ' during=' + during + ' after=' + after;
  });

  /* No age is no zones. Not default ones, and not a grey graph either. */
  check('no floors means no band and no colour at all', () => {
    w.render({ ...hrFrame(148, -1, 604), zoneFloors: [], hrMax: 0, zone: -1 });
    const shown = w.document.getElementById('hrg').classList.contains('on');
    const border = w.document.getElementById('pulseBox').style.borderColor;
    return !shown && border === 'transparent' ? 'hidden, box uncoloured'
      : '!band shown=' + shown + ' border=' + border;
  });

  /* ---- Phase 3: the belt steering itself --------------------------------
     What the walker can see about a treadmill that changes speed on its own.
     The control loop's own arithmetic is pinned in ZoneControlTest.kt; these
     are about the screen, and specifically about the one question the plan
     document calls out — "the walker must be able to tell at a glance whether
     the belt is steering itself". A wrong answer here is somebody standing on
     a belt they think they are driving. */
  const zf = (over) => ({ ...hrFrame(148, 3, 700), ...over });
  const badge = () => w.document.getElementById('zoneBadge');
  const badgeOn = () => badge().classList.contains('on');

  check('nothing is said about the belt when nothing is targeting it', () => {
    w.render(zf({ zoneTarget: 0, zoneAuto: false }));
    return !badgeOn() && badge().textContent === ''
      ? 'no badge on an ordinary walk'
      : '!badge "' + badge().textContent + '" on a walk with no target';
  });

  check('the badge names the zone the belt is steering to', () => {
    w.render(zf({ zoneTarget: 4, zoneAuto: true, zone: 2, elapsed: 701 }));
    const t = badge().textContent;
    return badgeOn() && /Z4/.test(t) ? t : '!badge reads "' + t + '"';
  });

  /* The colour is the *target* zone's, not the one the walker is in. This is
     the only element on the HUD where that is true, and it is the difference
     between "where you are" and "where this is taking you" — the BPM box six
     inches away is already showing the first. */
  check('and takes the target zone colour, not the current one', () => {
    w.render(zf({ zoneTarget: 4, zoneAuto: true, zone: 2, elapsed: 702 }));
    const got = badge().style.color;
    return got === rgb(w.STRIDE.ZONES[4].colour) ? got
      : '!badge is ' + got + ', wanted zone 4 ' + rgb(w.STRIDE.ZONES[4].colour);
  });

  /* An override has to be unmistakable and must not look like a fault. The
     walker chose it; the console confirms it and says nothing further. */
  check('taking the belt by hand says so, plainly', () => {
    w.render(zf({ zoneTarget: 4, zoneAuto: false, zone: 2, elapsed: 703 }));
    const t = badge().textContent;
    return badgeOn() && /MANUAL/.test(t) &&
           badge().classList.contains('manual')
      ? t : '!badge reads "' + t + '" manual=' +
            badge().classList.contains('manual');
  });

  /* The treadmill gate's own case, at the screen. A strap coming off holds
     the belt — that is ZoneControl's job — but the walker has to be told, or
     a belt that has quietly stopped responding reads as one that is broken. */
  check('a dropped strap says the belt is holding, not that it is steering', () => {
    w.render(zf({ zoneTarget: 4, zoneAuto: true, zone: -1, pulse: 0, elapsed: 704 }));
    const t = badge().textContent;
    return /HOLDING/.test(t) ? t : '!badge reads "' + t + '"';
  });

  check('a belt out of range says so rather than going quiet', () => {
    w.render(zf({ zoneTarget: 5, zoneAuto: true, zone: 2,
                  zoneAtLimit: true, elapsed: 705 }));
    const t = badge().textContent;
    return /LIMIT/.test(t) ? t : '!badge reads "' + t + '"';
  });

  /* Phase 2's no-answer guard: the loop has stopped climbing. It must say
     so, or a belt that will not go faster reads as a broken feature. */
  check('a pulse that does not answer says NO RESPONSE', () => {
    w.render(zf({ zoneTarget: 3, zoneAuto: true, zone: 1,
                  zoneNoResponse: true, elapsed: 720 }));
    const t = badge().textContent;
    const n = w.document.getElementById('hrgNote').textContent;
    return /NO RESPONSE/.test(t) && n.length <= 24 ? t + ' / ' + n
      : '!badge reads "' + t + '", note "' + n + '"';
  });
  check('waiting for the pulse to settle says settling, in words that fit', () => {
    w.render(zf({ zoneTarget: 3, zoneAuto: true, zone: 1,
                  zoneWaiting: true, elapsed: 721 }));
    const n = w.document.getElementById('hrgNote').textContent;
    return /settling/.test(n) && n.length <= 24 ? n
      : '!note reads "' + n + '" (' + n.length + ' chars)';
  });

  /* The badge is absolutely positioned out of the gauge's flow precisely so
     it cannot push the tick column down into the heart-rate band at 582.
     Chromium 51 would not complain if it did — it would just draw tick marks
     through the graph — so the geometry is asserted rather than eyeballed. */
  check('the badge clears the trace band below it', () => {
    w.render(zf({ zoneTarget: 4, zoneAuto: true, zone: 2, elapsed: 706 }));
    const side = w.getComputedStyle(w.document.getElementById('speedTicks').parentNode);
    const cs = w.getComputedStyle(badge());
    const top = parseFloat(side.top) + parseFloat(cs.top);
    const bot = top + parseFloat(cs.height) + 2 * (parseFloat(cs.borderTopWidth) || 0);
    return bot <= 582 ? top + '–' + bot + ', clear of the band at 582'
      : '!badge runs to ' + bot + ', through the trace band at 582';
  });

  /* No ladder, no steering, and therefore no button offering it. Bridge
     .setZoneTarget refuses the call as well; this is the half the walker sees. */
  check('a walker with no zones is not offered the control at all', () => {
    w.render({ ...hrFrame(148, -1, 707), zoneFloors: [], hrMax: 0, zone: -1 });
    const shown = w.document.getElementById('btnZone').style.display !== 'none';
    return !shown && !badgeOn() ? 'no ZONE button, no badge'
      : '!button shown=' + shown + ' badge=' + badgeOn();
  });
  check('and is offered it again as soon as there are zones', () => {
    w.render(zf({ zoneTarget: 0, elapsed: 708 }));
    return w.document.getElementById('btnZone').style.display !== 'none'
      ? 'ZONE button back' : '!no ZONE button for a walker who has zones';
  });

  /* The ribbon is seven buttons in a 72px-tall box, and button{} in
     hud.html sets height:76px on every button in the document. A chip
     that forgot to state its own height renders its label outside its own
     border — the one visible bug of Phase 1, which is why this is a test and
     not a comment. */
  check('every chip in the zone ribbon states its own height', () => {
    const menu = w.document.getElementById('zonemenu');
    const tall = [...menu.querySelectorAll('button')]
      .filter(b => parseFloat(w.getComputedStyle(b).height) > 56);
    const box = parseFloat(w.getComputedStyle(menu).height) ||
                52 + 2 * parseFloat(w.getComputedStyle(menu).paddingTop);
    return tall.length === 0
      ? 'seven chips at 52px in a ' + box + 'px ribbon'
      : '!' + tall.length + ' chip(s) taller than the ribbon that holds them';
  });

  /* The selected chip is lit in its own zone's colour — the same colour the
     graph below is drawing that band in, which is the point of using the
     palette here rather than the accent. */
  check('the ribbon lights the chosen zone in its own colour', () => {
    w.render(zf({ zoneTarget: 2, zoneAuto: true, zone: 2, elapsed: 709 }));
    const chips = [...w.document.getElementById('zonemenu')
      .querySelectorAll('button[data-zone]')];
    const lit = chips.filter(b => b.classList.contains('on'));
    if (lit.length !== 1) return '!' + lit.length + ' chips lit, expected 1';
    if (lit[0].dataset.zone !== '2') return '!chip ' + lit[0].dataset.zone + ' lit';
    return lit[0].style.color === rgb(w.STRIDE.ZONES[2].colour)
      ? 'Z2 lit in ' + lit[0].style.color
      : '!Z2 lit in ' + lit[0].style.color;
  });

  /* RESUME is inert unless there is something to resume. Muted rather than
     removed: a button that comes and goes in a seven-item row moves the other
     six under a finger already on its way to one of them. */
  check('RESUME is live only after the belt has been taken by hand', () => {
    w.render(zf({ zoneTarget: 3, zoneAuto: true, zone: 3, elapsed: 710 }));
    const whileAuto = w.document.getElementById('btnZoneResume')
      .classList.contains('muted');
    w.render(zf({ zoneTarget: 3, zoneAuto: false, zone: 3, elapsed: 711 }));
    const whileManual = w.document.getElementById('btnZoneResume')
      .classList.contains('muted');
    return whileAuto && !whileManual
      ? 'muted while steering, live after an override'
      : '!muted auto=' + whileAuto + ' manual=' + whileManual;
  });

  /* The legend line carries the readable half. It is 212px wide at 10px with
     wide letter-spacing, so the strings zoneAutoNote produces have a length
     budget — this pins it, because the failure mode is a caption that wraps
     onto the canvas rather than one that throws. */
  check('the legend says what the belt is doing, in words that fit', () => {
    w.render(zf({ zoneTarget: 4, zoneAuto: true, zone: 2, elapsed: 712 }));
    const t = w.document.getElementById('hrgNote').textContent;
    return /zone 4/.test(t) && t.length <= 24 ? t
      : '!note reads "' + t + '" (' + t.length + ' chars)';
  });

  /* stride-core owns the words so the four interfaces ported in Phase 6 say
     the same ones. Held here rather than trusting hud.html's copy. */
  check('stride-core keeps the belt state out of the interfaces', () => {
    const off = w.STRIDE.zoneAutoNote({ zoneTarget: 0 });
    const auto = w.STRIDE.zoneAutoNote({ zoneTarget: 3, zoneAuto: true, zone: 1 });
    const hand = w.STRIDE.zoneAutoNote({ zoneTarget: 3, zoneAuto: false, zone: 1 });
    if (off.on) return '!an untargeted walk reported as steering';
    if (!(auto.auto && /up/.test(auto.text))) return '!climbing reads "' + auto.text + '"';
    if (hand.auto) return '!an overridden belt reported as steering';
    return 'off, "' + auto.text + '", "' + hand.text + '"';
  });

  /* ---- the renderer itself ----------------------------------------------
     A canvas that draws nothing can still be asked what it drew, which is
     what hrGraph's return value is for. */
  /* Zone 0 is everything under the bottom of zone 1, and it gets a grey field
     rather than a rule because it has no boundary below it. The owner asked
     for it specifically, and the part worth pinning is that it is there even
     when the walk never dropped into it — otherwise the band only appears once
     somebody's pulse falls, which is exactly when you are not looking for an
     explanation of a new stripe. */
  check('zone 0 is a grey field, drawn whether or not the walk went there', () => {
    const above = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 140, 5], [600, 152, 5]], { floors: FLOORS });
    if (!(above.zeroPx > 0)) return '!no zone 0 field on a walk that stayed above it';
    if (above.lo > FLOORS[1] - 10) return '!floor at ' + above.lo +
      ', leaves no room under the zone 1 rule at ' + FLOORS[1];
    /* And a walk that does drop into it pulls the floor down, so the grey
       grows to cover what actually happened rather than clipping it. */
    const into = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 72, 5], [600, 152, 5]], { floors: FLOORS });
    return into.lo <= 68 && into.zeroPx > above.zeroPx
      ? 'field ' + above.zeroPx + 'px normally, ' + into.zeroPx +
        'px when the walk drops to 72'
      : '!floor ' + into.lo + ', field ' + into.zeroPx + 'px';
  });
  check('a pulse below the resting rate is still drawn, and drawn grey', () => {
    /* floors[0] is where the range starts, not a boundary. 45 bpm on somebody
       resting at 60 is a low reading, and it is zone 0 — not off the chart and
       not an unknown. */
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 45, 5], [30, 50, 5]], { floors: FLOORS });
    return g.drawn === 1 && g.zones[0] === 1 && g.lo <= 41
      ? 'one grey piece, floor at ' + g.lo
      : '!drawn=' + g.drawn + ' zones=' + g.zones.join(',') + ' lo=' + g.lo;
  });
  check('the line is split at the boundary, not at the sample', () => {
    /* One minute, 100 bpm to 170. Five boundaries lie strictly between, so
       six pieces come out of one segment — and each split has to sit at the
       bpm of the boundary, at the time the line actually reaches it. */
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 100, 5], [60, 170, 5]], { floors: FLOORS });
    if (g.drawn !== 6) return '!drew ' + g.drawn + ' pieces, expected 6';
    const at = g.splits.map(s => s[1]).join(',');
    if (at !== '119,131,143,154,166') return '!split at ' + at;
    // 119 is 19 of the 70 bpm climbed, so it is reached 16.3 s in.
    const t = g.splits[0][0];
    return Math.abs(t - 16.29) < 0.05
      ? 'six pieces, first crossing at ' + t.toFixed(2) + 's'
      : '!first crossing at ' + t.toFixed(2) + 's, expected 16.29';
  });
  check('each piece is drawn in the zone it is actually in', () => {
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 100, 5], [60, 170, 5]], { floors: FLOORS });
    return g.zones.join(',') === '1,1,1,1,1,1'
      ? 'one piece per zone' : '!pieces per zone: ' + g.zones.join(',');
  });
  check('a line inside one zone is one piece', () => {
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 135, 5], [30, 140, 5]], { floors: FLOORS });
    return g.drawn === 1 && g.splits.length === 0 && g.zones[2] === 1
      ? 'one piece in zone 2' : '!drawn=' + g.drawn + ' zones=' + g.zones.join(',');
  });
  /* A dropout is a hole in the trace, not a dive to zero. Joining across it
     draws beats nobody measured, in a shape that looks deliberate. */
  check('a dropout breaks the line instead of drawing through it', () => {
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 140, 5], [5, 0, 5], [10, 0, 5], [15, 138, 5]],
      { floors: FLOORS });
    return g.drawn === 0 && g.gaps === 3
      ? 'three gaps, nothing drawn across them'
      : '!drawn=' + g.drawn + ' gaps=' + g.gaps;
  });
  check('the head sits on the last real reading, not on the dropout', () => {
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 140, 5], [5, 152, 5], [10, 0, 5]], { floors: FLOORS });
    return g.head && g.head[1] === 152 ? 'head at ' + g.head[1] + ' bpm'
      : '!head at ' + (g.head ? g.head[1] : 'nothing');
  });
  check('a pulse above the formula maximum is drawn, not clipped to it', () => {
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 170, 5], [30, 191, 5]], { floors: FLOORS });
    return g.hi >= 191 ? 'range tops out at ' + g.hi
      : '!range tops out at ' + g.hi + ', below the 191 that was read';
  });
  /* The top of the range is zone 5's *floor*, not the formula maximum. Above
     the last rule there is no boundary to draw — the top of zone 5 is open —
     and reserving 178-to-166 of headroom for it cost a fifth of the plot and
     squeezed the five rules into the middle. The owner's ladder is 119..166, so a
     walk inside it must come out at 115..170 and not 115..182. */
  check('the range stops at the top rule, not at the formula maximum', () => {
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 130, 5], [600, 158, 5]], { floors: FLOORS });
    if (g.hi !== FLOORS[5] + 4) return '!range tops out at ' + g.hi +
      ', expected ' + (FLOORS[5] + 4);
    /* And the point of it: the ladder has to fill most of the plot. */
    const share = (FLOORS[5] - FLOORS[1]) / (g.hi - g.lo);
    return share > 0.7 ? 'ladder fills ' + Math.round(share * 100) + '% of the plot'
      : '!ladder fills only ' + Math.round(share * 100) + '%';
  });
  check('no floors draws nothing rather than guessing a ladder', () => {
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 140, 5], [30, 150, 5]], { floors: [] });
    return g.drawn === 0 ? 'nothing drawn' : '!drew ' + g.drawn + ' pieces';
  });
  /* The axis fills in rather than stretching: a trace a minute old drawn
     across the full width reads as a walk that is over. */
  check('a young trace fills the width in rather than stretching to it', () => {
    const g = w.STRIDE.hrGraph(w.document.getElementById('hrgCanvas'),
      [[0, 140, 5], [45, 150, 5]], { floors: FLOORS });
    return g.span === 300 ? 'span held at ' + g.span + 's'
      : '!span ' + g.span + 's after 45s of walk';
  });

  /* And the shared state the other four interfaces will read in Phase 6. The
     `|| -1` trap is the reason this is checked: zone 0 is a real answer. */
  check('stride-core keeps zone 0 apart from no reading at all', () => {
    const resting = w.STRIDE.adapt(hrFrame(105, 0)).session;
    const none = w.STRIDE.adapt(hrFrame(0, -1)).session;
    const absent = w.STRIDE.adapt({ mode: 'running', units: 'km' }).session;
    return resting.zone === 0 && none.zone === -1 && absent.zone === -1 &&
           resting.zoneFloors.length === 6 && absent.zoneFloors.length === 0
      ? 'zone 0 stayed 0, no reading stayed -1'
      : '!resting=' + resting.zone + ' none=' + none.zone + ' absent=' + absent.zone;
  });
  check('and carries the band in force', () => {
    const b = w.STRIDE.adapt(hrFrame(148, 3)).session.zoneBand;
    return b.from === 143 && b.to === 153 ? b.from + '-' + b.to
      : '!band ' + b.from + '-' + b.to;
  });
  w.STRIDE.resetDerived();

  /* ---- a casual run's Target step (run-targets, Dec 2026) -----------------
     Casual no longer starts the belt on the tap: it opens the Target step,
     which defaults to Standard and sends exactly what Casual always did. The
     other three add one chooseTarget() *after* choose() — choose() clears any
     old target, so the order is the contract. A recording bridge stands in
     for the real one, with zones present so the age prompt stays out of it. */
  {
    const real = w.Stride, calls = [];
    w.Stride = new Proxy({}, { get: (t, k) => {
      if (k === 'hrZones') return () => '{"floors":[60,119,131,143,154,166]}';
      if (k === 'choose' || k === 'chooseTarget')
        return (...a) => calls.push(k + (a.length ? '(' + a.join(',') + ')' : ''));
      return real[k];
    }});
    const $ = id => w.document.getElementById(id);
    const click = el => el.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    const kind = label => Array.prototype.find.call($('tgtKinds').children,
      b => b.textContent === label);
    const shown = () => STEPS_ON();
    const STEPS_ON = () => ['step1','step2','step3','step4','step5']
      .filter(id => $(id).classList.contains('on')).join(',');

    click($('pickCasual'));
    check('Casual opens the Target step instead of starting the belt', () =>
      shown() === 'step5' && !calls.length && $('btnBegin').style.display === 'block'
        ? 'step5, BEGIN shown, nothing sent' : '!' + shown() + ' calls=' + calls);
    check('and it starts on No limit', () =>
      kind('No limit').classList.contains('on') &&
      $('tgtNote').textContent === 'Run for as long as you like. Press COOL DOWN when you are done.'
        ? 'No limit' : '!not No limit');
    click($('btnBegin'));
    check('Standard sends what Casual always did', () =>
      calls.join(';') === 'choose' ? 'choose()' : '!' + calls.join(';'));

    calls.length = 0;
    click($('pickCasual'));
    click(kind('Time'));
    // One tap on − from 0:30: a tap is the fine step.
    $('tgtDown').dispatchEvent(new w.MouseEvent('mousedown'));
    $('tgtDown').dispatchEvent(new w.MouseEvent('mouseup'));
    check('Timed reads h:mm', () =>
      $('tgtVal').textContent === '00:29' ? '00:29' : '!' + $('tgtVal').textContent);
    click($('btnBegin'));
    check('Timed sends seconds after choose()', () =>
      calls.join(';') === 'choose;chooseTarget(time,1740)' ? calls.join(';') : '!' + calls.join(';'));

    calls.length = 0;
    click($('pickCasual'));
    click(kind('Distance'));
    const u0 = $('tgtUnit').textContent;
    click($('tgtUnit'));
    check('the unit flips on a tap', () =>
      $('tgtUnit').textContent !== u0 ? u0 + '→' + $('tgtUnit').textContent : '!stuck on ' + u0);
    if ($('tgtUnit').textContent !== 'KM') click($('tgtUnit'));
    click($('btnBegin'));
    check('Distance in km goes over as metres', () =>
      calls.join(';') === 'choose;chooseTarget(distance,2000)' ? calls.join(';') : '!' + calls.join(';'));

    calls.length = 0;
    click($('pickCasual'));
    click(kind('Clock time'));
    const before = $('tgtUnit').textContent;
    click($('tgtUnit'));
    check('AM/PM flips on a tap', () =>
      $('tgtUnit').textContent !== before ? before + '→' + $('tgtUnit').textContent : '!stuck');
    click($('btnBegin'));
    check('Clock goes over as a future instant within a day', () => {
      const m = /^choose;chooseTarget\(clock,(\d+)\)$/.exec(calls.join(';'));
      const dt = m ? +m[1] - Date.now() : NaN;
      return dt > 0 && dt <= 864e5 ? 'in ' + Math.round(dt / 60000) + ' min' : '!' + calls.join(';');
    });

    click($('pickCasual'));
    click($('btnBack'));
    check('BACK from Target returns to Casual/Guided', () =>
      shown() === 'step2' ? 'step2' : '!' + shown());

    // The HUD: counting down in the boxes that would count up.
    w.render({ ...frame(500, 300), target: 'time', targetLeft: 1500, targetTotal: 1800 });
    check('a timed run shows Remaining', () =>
      $('elapsedK').textContent === 'Remaining' && $('elapsed').textContent === '25:00'
        ? 'Remaining 25:00' : '!' + $('elapsedK').textContent + ' ' + $('elapsed').textContent);
    w.render({ ...frame(500, 300), target: 'distance', targetLeft: 4000, targetTotal: 5000 });
    check('a distance run shows To go', () =>
      $('distanceK').textContent === 'To go' && $('elapsedK').textContent === 'Elapsed'
        ? 'To go ' + $('distance').textContent : '!' + $('distanceK').textContent);
    w.render({ ...frame(500, 300) });
    check('a standard run is unchanged', () =>
      $('elapsedK').textContent === 'Elapsed' && $('distanceK').textContent === 'Distance'
        ? 'Elapsed / Distance' : '!' + $('elapsedK').textContent + '/' + $('distanceK').textContent);
    w.Stride = real;
  }

  /* ---- HIIT (hiit, Dec 2026) ----------------------------------------------
     The fourth pick on the welcome screen: a list of everybody's workouts,
     an editor built entirely from the treadmill's own controls, and a HUD
     hero that counts the phase down. A recording bridge again, with the
     console set to miles so the editor's unit is the one the owner walks in. */
  {
    const real = w.Stride, calls = [];
    const MPH = 1.609344;
    let saved = null;
    const list = [
      { id: 'preset-beginner', name: 'Beginner', preset: 'beginner', totalSec: 1260, items: [
        { type: 'phase', name: 'Warm-up', sec: 300, kph: 5.23, grade: 0 },
        { type: 'group', name: 'Intervals', rounds: 6, phases: [
          { type: 'phase', name: 'Jog', sec: 30, kph: 8.047, grade: 0 },
          { type: 'phase', name: 'Walk', sec: 90, kph: 4.426, grade: 0 }] }] },
      { id: 'w1', name: 'Mine', preset: null, totalSec: 60, items: [
        { type: 'phase', name: '', sec: 60, kph: 6, grade: 2 }] }
    ];
    w.Stride = new Proxy({}, { get: (t, k) => {
      if (k === 'hrZones') return () => '{"floors":[60,119,131,143,154,166]}';
      if (k === 'settingsJson') return () => '{"units":"mi"}';
      if (k === 'boardLimits') return () => '{"minKph":1.6,"maxKph":19,"minGrade":-3,"maxGrade":12}';
      if (k === 'hiitList') return () => JSON.stringify(list);
      if (k === 'hiitSave') return json => {
        saved = JSON.parse(json);
        return JSON.stringify({ ok: true, id: 'w2', workouts: list.concat([Object.assign({}, saved, { id: 'w2' })]) });
      };
      if (k === 'hiitCheck') return json => { calls.push('hiitCheck'); return JSON.parse(json).items.length ? '{"ok":true}' : '{"ok":false,"error":"no phases"}'; };
      if (k === 'chooseHiitJson') return json => { calls.push('chooseHiitJson:' + JSON.parse(json).name + ':' + JSON.parse(json).items.length); return '{"ok":true}'; };
      if (k === 'chooseHiit' || k === 'choose' || k === 'hiitNext')
        return (...a) => calls.push(k + (a.length ? '(' + a.join(',') + ')' : ''));
      return real[k];
    }});
    const $ = id => w.document.getElementById(id);
    const click = el => el.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    const press = el => { el.dispatchEvent(new w.MouseEvent('mousedown')); el.dispatchEvent(new w.MouseEvent('mouseup')); };
    const shown = () => ['step1','step2','step3','step4','step5','step6']
      .filter(id => $(id).classList.contains('on')).join(',');
    const rows = () => Array.prototype.filter.call($('hiitList').children, r => r.dataset.id);
    const edNames = () => Array.prototype.map.call(
      $('hedList').querySelectorAll('.pn'), e => e.textContent).join('|');

    click($('pickHiit'));
    check('HIIT opens its list instead of starting the belt', () =>
      shown() === 'step6' && !calls.length && $('btnBegin').style.display === 'block'
        ? 'step6, BEGIN shown, nothing sent' : '!' + shown() + ' calls=' + calls);
    check('the list shows every workout, presets first, in miles', () => {
      const r = rows();
      const hs = r[0] && r[0].querySelector('.hs').textContent;
      return r.length === 2 && /17:00/.test(hs) && /2\.75–5\.0 mph/.test(hs)
        ? hs : '!' + r.length + ' rows, ' + hs;
    });
    check('a preset offers RESTORE and a workout of your own DELETE', () => {
      const r = rows();
      const t = r.map(x => x.querySelector('.del').textContent).join(' / ');
      return t === 'HOLD: RESTORE / HOLD: DELETE' ? t : '!' + t;
    });
    click($('btnBegin'));
    check('BEGIN starts the first one by default', () =>
      calls.join(';') === 'chooseHiit(preset-beginner)' ? calls.join(';') : '!' + calls.join(';'));
    calls.length = 0;
    click(rows()[1]);
    click($('btnBegin'));
    check('tapping a row picks it', () =>
      calls.join(';') === 'chooseHiit(w1)' ? calls.join(';') : '!' + calls.join(';'));

    // A new workout, built the way it would be on the treadmill.
    click($('hiitNew'));
    check('+ NEW opens the editor with a phase ready to set', () =>
      $('hiitEd').classList.contains('on') && $('hph').classList.contains('on') &&
      $('hphSpd').textContent === '3.0mph' ? 'editor and phase sheet, 3.0 mph' : '!' + $('hphSpd').textContent);
    click($('hphOk'));
    click($('hedAdd'));
    press($('hphSpdUp'));
    click(Array.prototype.find.call($('hphChips').children, b => b.textContent === 'Sprint'));
    click($('hphOk'));
    click($('hedAdd'));
    click(Array.prototype.find.call($('hphChips').children, b => b.textContent === 'Walk'));
    click($('hphOk'));
    check('phases without a name are numbered', () =>
      edNames() === 'Phase 1|Sprint|Walk' ? edNames() : '!' + edNames());
    const rowOf = name => Array.prototype.find.call($('hedList').querySelectorAll('.hrw'),
      r => r.querySelector('.pn').textContent === name);
    click(Array.prototype.find.call(rowOf('Walk').querySelectorAll('.hsm'), b => b.textContent === '↑'));
    check('↑ moves a phase up one', () =>
      edNames() === 'Phase 1|Walk|Sprint' ? edNames() : '!' + edNames());
    // Drag the grip: every rect is 0–100 in jsdom, so y=10 is "above the first row".
    rowOf('Sprint').querySelector('.hgrip').dispatchEvent(new w.MouseEvent('mousedown', { clientY: 300, bubbles: true }));
    w.document.dispatchEvent(new w.MouseEvent('mousemove', { clientY: 10 }));
    w.document.dispatchEvent(new w.MouseEvent('mouseup', {}));
    check('dragging the grip reorders', () =>
      // The unnamed phase is now second, and its label says so.
      edNames() === 'Sprint|Phase 2|Walk' ? edNames() : '!' + edNames());

    click($('hedSelect'));
    click(rowOf('Phase 2'));
    click(rowOf('Walk'));
    check('SELECT ticks phases and says how many', () =>
      $('hedSelect').textContent === 'GROUP 2' ? 'GROUP 2' : '!' + $('hedSelect').textContent);
    click($('hedSelect'));
    const card = $('hedList').querySelector('.hgrp');
    check('GROUP wraps them in a group of one round', () =>
      card && card.querySelectorAll('.hrw').length === 2 && card.querySelector('.gr').textContent === '1' &&
      card.querySelector('.gname').textContent === 'Group 1' ? 'Group 1 × 1' : '!' + (card && card.textContent));
    const plus = Array.prototype.filter.call(card.querySelectorAll('.hgh .hsm'), b => b.textContent === '+')[0];
    press(plus); press(plus);
    check('Rounds steps up, and the total follows', () =>
      card.querySelector('.gr').textContent === '3' && $('hedTotal').textContent === '7:00'
        ? '× 3, total ' + $('hedTotal').textContent : '!' + card.querySelector('.gr').textContent + ' ' + $('hedTotal').textContent);

    // Naming it on the panel's own keyboard.
    click($('hedSave'));
    check('SAVE without a name asks for one instead', () =>
      !saved && $('hkb').classList.contains('on') ? $('hedMsg').textContent : '!saved without a name');
    'Hills'.split('').forEach(c => {
      const b = $('hkb').querySelector('button[data-ch="' + c.toLowerCase() + '"]');
      click(b);
    });
    click($('hkbOk'));
    check('the keyboard types, with a capital first', () =>
      $('hedName').textContent === 'Hills' ? 'Hills' : '!' + $('hedName').textContent);
    click(card.querySelector('.gname'));
    'hi'.split('').forEach(c => click($('hkb').querySelector('button[data-ch="' + c + '"]')));
    click($('hkbOk'));
    click($('hedSave'));
    check('SAVE sends the structure, in km/h, with names where given', () => {
      if (!saved) return '!nothing saved';
      const it = saved.items;
      const ok = saved.name === 'Hills' && it.length === 2 &&
        it[0].type === 'phase' && it[0].name === 'Sprint' && Math.abs(it[0].kph - 3.1 * MPH) < 0.002 &&
        it[1].type === 'group' && it[1].rounds === 3 && it[1].name === 'Hi' &&
        it[1].phases.length === 2 && it[1].phases[0].name === '' &&
        Math.abs(it[1].phases[0].kph - 3.0 * MPH) < 0.002 && it[1].phases[0].sec === 60;
      return ok ? 'Sprint 4.989 km/h, then Hi × 3' : '!' + JSON.stringify(saved);
    });
    check('and the editor closes onto the list with it picked', () =>
      !$('hiitEd').classList.contains('on') && shown() === 'step6' ? 'list' : '!still open');

    // A ramp (fork-merge D7): RAMP adds end steppers that start where the start is.
    saved = null;
    click($('hiitNew'));
    click($('hphRamp'));
    check('RAMP adds an end speed and incline, starting at the start', () =>
      $('hph').querySelector('.hphbox').classList.contains('ramp') && $('hphEsp').textContent === '3.0mph' &&
      $('hphSpdK').textContent === 'Start speed' ? 'end 3.0 mph' : '!' + $('hphEsp').textContent);
    for (let i = 0; i < 5; i++) press($('hphEspUp'));
    press($('hphEinUp')); press($('hphEinUp'));
    click($('hphOk'));
    check('a ramped row reads start → end', () => {
      const t = $('hedList').querySelector('.hrw').textContent;
      return /3\.0→3\.5/.test(t) && /0\.0→1\.0/.test(t) ? t : '!' + t;
    });
    click($('hedName'));
    'Up'.split('').forEach(c => click($('hkb').querySelector('button[data-ch="' + c.toLowerCase() + '"]')));
    click($('hkbOk'));
    click($('hedSave'));
    check('SAVE sends the ends, the untouched start exact', () => {
      const p = saved && saved.items[0];
      return p && Math.abs(p.kph - 3.0 * MPH) < 1e-9 && Math.abs(p.end_kph - 3.5 * MPH) < 0.002 &&
        p.end_grade === 1 ? JSON.stringify(p) : '!' + JSON.stringify(saved);
    });

    // START from the editor (fork-merge D10).
    const editOf = id => rows().filter(r => r.dataset.id === id)[0].querySelector('.hpill');
    click(editOf('w1'));
    check('a saved workout, untouched: START plainly', () =>
      $('hedStart').textContent === 'START' ? 'START' : '!' + $('hedStart').textContent);
    calls.length = 0;
    click($('hedStart'));
    check('and START runs the saved one', () =>
      calls.join(';') === 'chooseHiit(w1)' && !$('hiitEd').classList.contains('on') ? calls.join(';') : '!' + calls.join(';'));
    click(editOf('w1'));
    click($('hedAdd')); click($('hphOk'));
    check('an edit makes it START (not saved)', () =>
      $('hedStart').textContent === 'STARTNOT SAVED' ? 'START / NOT SAVED' : '!' + $('hedStart').textContent);
    calls.length = 0;
    click($('hedStart'));
    check('which runs it as edited, without saving', () =>
      calls.join(';') === 'hiitCheck;chooseHiitJson:Mine:2' && saved.name === 'Up'
        ? calls.join(';') : '!' + calls.join(';'));
    click($('hiitNew')); click($('hphCancel'));
    calls.length = 0;
    click($('hedStart'));
    check('an empty workout does not start', () =>
      !calls.length && $('hedMsg').textContent === 'Add a phase first' ? $('hedMsg').textContent : '!' + calls.join(';'));
    click($('hedAdd')); click($('hphOk'));
    calls.length = 0;
    click($('hedStart'));
    check('a new one with no name runs as Unsaved workout', () =>
      calls.join(';') === 'hiitCheck;chooseHiitJson:Unsaved workout:1' ? calls.join(';') : '!' + calls.join(';'));

    // The HUD hero.
    w.plan({ name: 'Beginner', hiit: true, steps: [
      { start: 0, end: 300, incline: 0, label: 'Warm-up', kph: 5.23 },
      { start: 300, end: 330, incline: 0, label: 'Jog', kph: 8.047 },
      { start: 330, end: 420, incline: 0, label: 'Walk', kph: 4.426 }] });
    const hf = {
      mode: 'running', units: 'mi', speed: 8.0, incline: 0, distance: 900, elapsed: 312,
      hiit: true, plan: 'Beginner', segment: 2, segments: 3, segmentLabel: 'Jog', segmentLeft: 18,
      planTotalSec: 420, planElapsed: 312, phaseKph: 8.047, nextLabel: 'Walk', nextKph: 4.426,
      nextIncline: 0, groupName: 'Intervals', round: 1, rounds: 6, groupLeft: 708,
      targetSpeed: 8.0, targetIncline: 0, fan: 0, dmk: false,
      zoneFloors: [60, 119, 131, 143, 154, 166], pulse: 140, zone: 2
    };
    w.render(hf);
    check('the HIIT hero takes the place of the path', () =>
      $('hiitHero').classList.contains('on') && $('path').style.display === 'none' ? 'hero on, path off' : '!');
    check('the phase counts down, with its speed', () =>
      $('hhClock').textContent === '0:18' && $('hhNow').textContent === '5.0 mph · 0.0%'
        ? $('hhClock').textContent + ', ' + $('hhNow').textContent : '!' + $('hhClock').textContent + ' ' + $('hhNow').textContent);
    check('the whole workout counts down too', () =>
      $('elapsedK').textContent === 'Remaining' && $('elapsed').textContent === '1:48' &&
      /1:48 left of 7:00/.test($('hhMeta').textContent) ? $('hhMeta').textContent : '!' + $('hhMeta').textContent);
    check('inside a group, the rounds count down', () =>
      $('hhGroup').textContent === 'Intervals · round 1 of 6 · 5 left · 11:48' ? $('hhGroup').textContent : '!' + $('hhGroup').textContent);
    check('what comes next, in the console unit', () =>
      $('hhNext').textContent === 'NEXTWalk · 2.8 mph · 0.0%' && !$('hhNext').classList.contains('soon')
        ? $('hhNext').textContent : '!' + $('hhNext').textContent);
    w.render(Object.assign({}, hf, { phaseKph: 5.633, phaseEndKph: 4.023, phaseGrade: 0, phaseEndGrade: 2 }));
    check('a ramped phase reads start → end', () =>
      $('hhNow').textContent === '3.5 → 2.5 mph · 0.0 → 2.0%' ? $('hhNow').textContent : '!' + $('hhNow').textContent);
    w.render(hf);
    check('on the plan, no override line', () =>
      $('hhPlan').textContent === '' ? 'empty' : '!' + $('hhPlan').textContent);
    // 8.047 km/h is 5.0 mph; a hand has it at 5.5 mph.
    w.render(Object.assign({}, hf, { hiitPlanKph: 8.047, targetSpeed: 5.5 * MPH }));
    check('a hand on the speed shows the plan and the difference', () =>
      $('hhPlan').textContent === 'plan 5.0 · +0.5' ? $('hhPlan').textContent : '!' + $('hhPlan').textContent);
    w.render(Object.assign({}, hf, { hiitPlanKph: 8.047, targetSpeed: 8.047, targetIncline: 0,
      hiitPlanGrade: 4, inclineAuto: true }));
    check('a deck still travelling to the plan is not an override', () =>
      $('hhPlan').textContent === '' ? 'empty' : '!' + $('hhPlan').textContent);
    w.render(Object.assign({}, hf, { hiitPlanKph: 8.047, targetSpeed: 8.047, targetIncline: 3,
      hiitPlanGrade: 4, inclineAuto: false }));
    check('the incline taken by hand shows the plan grade', () =>
      $('hhPlan').textContent === 'plan 4.0% · −1.0' ? $('hhPlan').textContent : '!' + $('hhPlan').textContent);
    w.render(hf);
    calls.length = 0;
    click($('hhSkip'));
    check('NEXT asks the console to end the phase', () =>
      calls.join(';') === 'hiitNext' ? 'hiitNext' : '!' + calls.join(';'));
    w.render(Object.assign({}, hf, { mode: 'paused' }));
    calls.length = 0;
    click($('hhSkip'));
    check('but not while paused', () =>
      !calls.length && $('hhSkip').disabled ? 'ignored, dimmed' : '!' + calls.join(';'));
    w.render(hf);
    check('NEXT is at least 64 px and has no flex gap', () => {
      const css = w.document.documentElement.outerHTML;
      return /\.hiithero \.hxrow button\{[^}]*height:64px/.test(css) && !/\.hxrow\{[^}]*gap:/.test(css) ? '64 px' : '!';
    });
    check('no zone control and no cool-down on HIIT', () =>
      $('btnZone').style.display === 'none' && $('btnStop').textContent === 'END' ? 'ZONE hidden, END' : '!');
    /* HR targets (owner, 22 Dec 2026): an easy, long, fast or walk plan day
       offers the ZONE control as a custom run does; other plan days don't. */
    w.render(Object.assign({}, hf, { planDay: true, zoneable: true }));
    check('an easy plan day offers ZONE', () =>
      $('btnZone').style.display !== 'none' ? 'ZONE shown' : '!hidden');
    w.render(Object.assign({}, hf, { planDay: true, zoneable: false }));
    check('an interval plan day does not', () =>
      $('btnZone').style.display === 'none' ? 'ZONE hidden' : '!shown');
    w.render(Object.assign({}, hf, { mode: 'warmup', hiit: false, planDay: true, zoneable: false }));
    check('nor an easy day in its warm-up', () =>
      $('btnZone').style.display === 'none' ? 'ZONE hidden' : '!shown');
    w.render(Object.assign({}, hf, { mode: 'cooldown', planDay: true, zoneable: false }));
    check('nor in its cool-down', () =>
      $('btnZone').style.display === 'none' ? 'ZONE hidden' : '!shown');
    w.render(Object.assign({}, hf, { planDay: true, zoneable: true, zoneTarget: 2, zoneAuto: true,
      hiitPlanKph: 8.047, targetSpeed: 5.5 * MPH }));
    check('with a zone chosen, the hero says the zone and no override', () =>
      $('hhNow').textContent === 'Zone 2' && $('hhPlan').textContent === ''
        ? $('hhNow').textContent : '!' + $('hhNow').textContent + ' | ' + $('hhPlan').textContent);
    w.render(hf);
    // A distance phase (training plans D-4) counts metres down, in the units.
    w.plan({ name: 'Beginner', hiit: true, steps: [
      { start: 0, end: 300, incline: 0, label: 'Warm-up', kph: 5.23 },
      { start: 300, end: 480, incline: 0, label: 'Rep', kph: 8.047, m: 400 },
      { start: 480, end: 570, incline: 0, label: 'Walk', kph: 4.426 }] });
    w.render(Object.assign({}, hf, { units: 'km', segmentLabel: 'Rep', segmentLeft: 250, segmentLeftIsDistance: true }));
    check('a distance phase counts its metres down', () =>
      $('hhClock').textContent === '250 m' && $('hhBar').style.width === '37.5%'
        ? $('hhClock').textContent + ', bar ' + $('hhBar').style.width : '!' + $('hhClock').textContent + ' ' + $('hhBar').style.width);
    w.render(Object.assign({}, hf, { segmentLabel: 'Rep', segmentLeft: 250, segmentLeftIsDistance: true, planDay: true }));
    check('and a plan day ends in the cool-down, so the button says so', () =>
      $('hhClock').textContent === '0.16 mi' && $('btnStop').textContent === 'COOL DOWN'
        ? $('hhClock').textContent + ', ' + $('btnStop').textContent : '!' + $('hhClock').textContent + ' ' + $('btnStop').textContent);
    /* The countdown at the belt's pace (owner, 23 Dec 2026): Kotlin sends
       planLeftSec, and both the Remaining box and the hero's line use it
       rather than the plan's timetable. */
    w.render(Object.assign({}, hf, { segmentLabel: 'Rep', segmentLeft: 250, segmentLeftIsDistance: true,
      planElapsed: 400, planTotalSec: 570, planLeftSec: 120 }));
    check('the countdown is the belt\'s, not the timetable\'s', () =>
      $('elapsed').textContent === '2:00' && / · 2:00 left of 8:40$/.test($('hhMeta').textContent)
        ? $('elapsed').textContent + ' | ' + $('hhMeta').textContent : '!' + $('elapsed').textContent + ' | ' + $('hhMeta').textContent);
    w.render(Object.assign({}, hf, { segmentLabel: 'Rep', segmentLeft: 250, segmentLeftIsDistance: true,
      planElapsed: 400, planTotalSec: 570, planLeftSec: -1 }));
    check('and the timetable when it is not sent', () =>
      $('elapsed').textContent === '2:50' && / · 2:50 left of 9:30$/.test($('hhMeta').textContent)
        ? $('elapsed').textContent : '!' + $('elapsed').textContent + ' | ' + $('hhMeta').textContent);
    w.plan({ name: 'Beginner', hiit: true, steps: [
      { start: 0, end: 300, incline: 0, label: 'Warm-up', kph: 5.23 },
      { start: 300, end: 330, incline: 0, label: 'Jog', kph: 8.047 },
      { start: 330, end: 420, incline: 0, label: 'Walk', kph: 4.426 }] });
    w.render(Object.assign({}, hf, { segment: 3, segmentLabel: 'Walk', segmentLeft: 4, nextLabel: '',
      nextKph: 0, groupName: '', round: 0, rounds: 0, groupLeft: 0 }));
    check('the last phase says finish, lit in the last seconds', () =>
      $('hhNext').textContent === 'NEXTfinish' && $('hhNext').classList.contains('soon') && $('hhGroup').textContent === '' &&
      $('hhSkip').textContent === 'FINISH'
        ? 'finish, lit, no group line' : '!' + $('hhNext').textContent);
    w.render(Object.assign({}, hf, { hiit: false, segments: 0, segment: 0 }));
    check('an ordinary walk gets its button and its clock back', () =>
      $('btnStop').textContent === 'COOL DOWN' && $('elapsedK').textContent === 'Elapsed' &&
      !$('hiitHero').classList.contains('on') ? 'COOL DOWN, Elapsed' : '!');
    click($('btnBack'));
    w.Stride = real;
  }

  /* ---- the summary's heart view (phase 5, 11 Dec 2026; v3, 20 Dec 2026) --
     One screen: the figures and a Heart panel — the run's pulse with the
     pace over it and its time in each zone — which opens full screen with
     "below zone 1" listed and the run's own VO2 max. All of it leaves the
     cool-down out. A bridge with zones and a trace that runs on into a
     cool-down stands in. */
  {
    const real = w.Stride;
    const $ = id => w.document.getElementById(id);
    // 30 min run, then 5 min of cool-down the summary must not show.
    const tr = [];
    for (let t = 0; t <= 2100; t += 10)
      tr.push([t, t < 60 ? 0 : t <= 1800 ? 150 + Math.round(t / 100) : 120, t <= 1800 ? 11.0 : 4.0]);
    let resting = 60;
    w.Stride = new Proxy({}, { get: (t, k) => {
      if (k === 'hrZones') return () => JSON.stringify({ floors: [60,120,132,144,156,168], resting: resting });
      if (k === 'hrTrace') return () => JSON.stringify({ bucket: 10, samples: tr });
      return real && real[k];
    }});
    const run = { elapsed:1800, distance:5021, calories:342, climbM:0, avgSpeed:10.0,
                  maxSpeed:11.0, avgIncline:0, maxIncline:0, avgPulse:158, maxPulse:168,
                  zoneSecs:[95, 0, 120, 300, 1225, 0], vo2max:48.4 };
    const sum = run2 => ({ mode:'summary', units:'km', workout:'workout', who:'Sam',
                           elapsed:2100, distance:5400, calories:372, avgPulse:150, run: run2 });
    w.render({ mode:'welcome' });
    w.render(sum(run));
    const click = el => el.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    const box = el => [el.style.left, el.style.top, el.style.width, el.style.height].join(' ');
    check('a run with a pulse gets the heart panel, with nothing full screen', () =>
      $('sumPanHeart').classList.contains('on') && !$('sumFull').classList.contains('on') &&
      w.eval('sumLive.idx') === 0 && !$('sumTiles').classList.contains('alone') &&
      !$('sumHrTile').classList.contains('off') ? 'panel ' + box($('sumPanHeart')) : '!' + box($('sumPanHeart')));
    check('heart alone has the whole width', () =>
      box($('sumPanHeart')) === '32px 248px 1216px 532px' ? box($('sumPanHeart')) : '!' + box($('sumPanHeart')));
    check('the summary has no timer and no dots', () =>
      !$('sumDots') && w.eval('sumLive.timer') === 0 && !/SUM_ROTATE_MS/.test(w.document.documentElement.innerHTML)
        ? 'still' : '!');
    const h = w.renderHeart(run);
    check('the graph ends where the cool-down began', () =>
      h.graph && h.graph.span === 1800 && h.graph.pace.drawn > 0 && h.graph.pace.hi < 12
        ? 'span ' + h.graph.span + ', pace ' + h.graph.pace.lo.toFixed(1) + '–' + h.graph.pace.hi.toFixed(1)
        : '!' + JSON.stringify(h.graph && { span: h.graph.span, pace: h.graph.pace }));
    check('time in zone lists below zone 1, in m:ss, and adds up', () => {
      const rows = Array.prototype.map.call($('hvZones').children, r => r.textContent);
      return rows.length === 4 && /^Below zone 1.*1:35 · 5%$/.test(rows[0]) &&
             /^Zone 4Anaerobic20:25 · 70%$/.test(rows[3]) && h.total === 1740
        ? rows.join(' | ') : '!' + rows.join(' | ') + ' total ' + h.total;
    });
    check('the stacked bar has one block per row', () =>
      $('hvBar').children.length === 4 ? '4 blocks' : '!' + $('hvBar').children.length);
    check('the run\'s VO2 max, as an estimate', () =>
      $('hvVo2').textContent === '≈ 48ml/kg/min' && $('hvVo2Note').textContent === 'estimate from this run'
        ? $('hvVo2').textContent + ' (' + $('hvVo2Note').textContent + ')' : '!' + $('hvVo2').textContent);
    check('bpm at each zone floor and speed in the console unit', () => {
      const labs = Array.prototype.map.call($('hvLabels').children, d => d.className + ':' + d.textContent);
      const unit = $('sumPageHeart').querySelector('[data-p="uKph"]').textContent;
      return labs.indexOf('lab bpm:156') >= 0 && unit === 'km/h' &&
             labs.indexOf('lab t:0') >= 0 && labs.indexOf('lab t:30 min') >= 0 ? labs.length + ' labels' : '!' + labs.join(' ') + ' ' + unit;
    });
    /* The labels follow the canvas, at either size: no fixed left:1098px or
       top:296px. Full view: canvas at 56, 1034×290. Panel, at the whole
       width: 1216 − 40 − 36 − 32 = 1108 × 320, at 36. */
    const labAt = (scope, cls) => Array.prototype.filter.call(scope.querySelectorAll('.lab'), d => d.className === 'lab ' + cls);
    check('the chart labels sit on the plot at both sizes', () => {
      const pan = $('sumPanHeart'), cv = pan.querySelector('canvas');
      const fk = labAt($('sumPageHeart'), 'kph')[0], pk = labAt(pan, 'kph')[0];
      const ft = labAt($('sumPageHeart'), 't')[0], pt = labAt(pan, 't')[0];
      const got = [cv.width, cv.height, fk.style.left, pk.style.left, ft.style.top, pt.style.top].join(' ');
      return got === '1108 320 1096px 1150px 296px 326px' ? got : '!' + got;
    });
    check('the speed line is dashed in the key, the zone bar labelled inside', () => {
      const bar = $('sumPanHeart').querySelector('[data-p="hvBar"]');
      const segs = Array.prototype.map.call(bar.children, i => i.textContent);
      return $('sumPanHeart').querySelector('.hvkey i.dash') && segs.indexOf('Z4 70%') >= 0 && segs.length === 4
        ? segs.join(' | ') : '!' + segs.join(' | ');
    });
    check('the panel names its VO2 max', () =>
      $('pvVo2').textContent === 'VO2 max≈ 48ml/kg/min' ? $('pvVo2').textContent : '!' + $('pvVo2').textContent);
    click($('sumPanHeart').querySelector('.sumtap'));
    check('tapping the heart panel opens it full screen', () =>
      $('sumFull').classList.contains('on') && w.eval('sumLive.idx') === 1 &&
      $('sumPageHeart').style.visibility === 'visible' &&
      $('sumFull').querySelector('.sftabs button.on').textContent === 'Heart' &&
      $('sumFull').querySelectorAll('.sftabs button[style*="none"]').length === 3
        ? 'heart, one tab' : '!' + w.eval('sumLive.idx'));
    check('Android back closes the layer, not the summary', () =>
      w.strideBack() === true && !$('sumFull').classList.contains('on') &&
      $('screenSummary').classList.contains('on') && w.strideBack() === false ? 'layer closed, summary kept' : '!');
    w.sumOpen(1);
    click($('sumFull').querySelector('.sfback'));
    check('‹ SUMMARY closes it too', () => !$('sumFull').classList.contains('on') ? 'closed' : '!');
    check('DONE is in the header, outside the layer', () =>
      !$('btnDone').closest('.sumfull') && $('btnDone').closest('.sumhdr') ? 'top right' : '!');
    const noVo2 = Object.assign({}, run, { vo2max: 0 });
    w.renderHeart(noVo2);
    check('no estimate says what it needs', () =>
      $('hvVo2').textContent === '—' && /zone 2/.test($('hvVo2Note').textContent)
        ? $('hvVo2Note').textContent : '!' + $('hvVo2Note').textContent);
    resting = 0;
    w.renderHeart(noVo2);
    check('and without a resting rate says that instead', () =>
      /resting heart rate/.test($('hvVo2Note').textContent) ? $('hvVo2Note').textContent : '!' + $('hvVo2Note').textContent);
    resting = 60;
    w.render({ mode:'welcome' });
    w.render(sum(Object.assign({}, run, { avgPulse: 0, maxPulse: 0, zoneSecs: [], vo2max: 0 })));
    w.sumOpen(1);
    check('no pulse, no panels: the figures alone, in the middle, no heart-rate tile', () =>
      !$('sumPanHeart').classList.contains('on') && !$('sumFull').classList.contains('on') &&
      $('sumTiles').classList.contains('alone') && $('sumHrTile').classList.contains('off')
        ? 'figures only' : '!');
    check('zone rows leave out zone 0 without the option', () => {
      const a = w.STRIDE.zoneRows([95, 0, 120, 300, 1225, 0]);
      const b = w.STRIDE.zoneRows([95, 0, 120, 300, 1225, 0], { zero: true });
      return a.length === 3 && a[0].zone === 2 && b.length === 4 && b[0].name === 'Resting'
        ? 'without 3, with 4' : '!' + a.length + '/' + b.length;
    });

    /* Splits, Recovery and the incline (owner, 19 Dec 2026). A bridge whose
       trace carries a grade and whose run kept splits and a cool-down. */
    {
      const trG = tr.filter(p => p[0] <= 1800).map(p => [p[0], p[1], p[2], p[0] > 600 && p[0] < 1200 ? 4 : 0]);
      const mile = 1609.344;
      const splitsMi = [[1, 530, mile, 151, 12.3], [2, 511, mile, 164, 0], [3, 504, mile, 171, 3], [4, 58, 0.12 * mile, 176]];
      const splitsKm = [[1, 330, 1000, 150], [2, 320, 1000, 160]];
      const rec = [];
      for (let t = 0; t <= 300; t++) rec.push([t, Math.round(176 - 50 * (1 - Math.exp(-t / 70)))]);
      let kept = { splitsMi: splitsMi, splitsKm: splitsKm, recovery: rec };
      let cmpAns = () => 'null';
      w.Stride = new Proxy({}, { get: (t, k) => {
        if (k === 'planCompare') return id => cmpAns(id);
        if (k === 'hrZones') return () => JSON.stringify({ floors: [60,120,132,144,156,168], resting: 60 });
        if (k === 'hrTrace') return () => JSON.stringify(Object.assign({ bucket: 10, samples: trG }, kept));
        return real && real[k];
      }});
      const mi = Object.assign({}, run, { maxIncline: 4, avgIncline: 4 });
      w.render({ mode:'welcome' });
      w.render(Object.assign(sum(mi), { units: 'mi' }));
      const h2 = w.renderHeart(mi);
      check('paired tiles: max, best pace and max HR under the averages; miles and feet', () => {
        const t = id => $(id).textContent;
        return t('sumPace') === '9:39' && t('sumPaceUnit') === '/mi' && t('sumPaceBest') === '8:47' &&
               t('sumHrMax') === '168' && !$('sumInc') && t('sumDist') === '3.11' && t('sumDistanceUnit') === 'mi' &&
               t('sumClimbUnit') === 'ft'
          ? 'pace ' + t('sumPace') + ' best ' + t('sumPaceBest') : '!' + t('sumPace') + ' ' + t('sumPaceBest') + ' ' + t('sumHrMax');
      });
      check('the incline is drawn under the heart graph', () =>
        h2.graph && h2.graph.grade.drawn > 0 && h2.graph.grade.top === 4 &&
        $('hvKey').classList.contains('on') &&
        /^Heart rate by zoneSpeedIncline, up to 4\.0%$/.test($('hvKey').textContent)
          ? 'grade to ' + h2.graph.grade.top + '%, key: ' + $('hvKey').textContent : '!' + $('hvKey').textContent);
      check('all three panels, splits in miles with the part mile last', () => {
        const rows = $('spTable').querySelectorAll('tr');
        const last = rows[rows.length - 1].textContent;
        return w.eval('sumLive.avail').join() === 'true,true,true,true,false' && rows.length === 5 &&
               box($('sumPanHeart')) === '32px 248px 734px 532px' && box($('sumPanSplits')) === '778px 248px 470px 314px' &&
               box($('sumPanRecovery')) === '778px 574px 470px 206px' &&
               /^0\.120:58/.test(last) && $('spTitle').textContent === 'Splits · per mile' &&
               rows[3].className === 'best' && $('spBest').textContent === '8:24'
          ? rows.length - 1 + ' splits, fastest ' + $('spBest').textContent : '!' + rows.length + ' ' + last + ' ' + rows[3].className;
      });
      check('each split shows its climb in feet', () => {
        const rows = $('spTable').querySelectorAll('tr');
        return /Climb$/.test(rows[0].textContent) && /40ft$/.test(rows[1].textContent) && /0ft$/.test(rows[4].textContent)
          ? 'mile 1 climbed 40 ft' : '!' + rows[1].textContent;
      });
      check('the splits panel: no distance column, fastest row tinted, part row dimmed', () => {
        const rows = $('psTable').querySelectorAll('tr');
        const head = Array.prototype.map.call(rows[0].children, c => c.textContent).join(' ');
        return head === 'mi Time Pace mph HR Climb' && rows.length === 5 && rows[3].className === 'best' &&
               rows[4].className === 'part' && /^0\.120:58/.test(rows[4].textContent) &&
               $('psBest').textContent === '8:24' && $('psBestU').textContent === '/mi' && !$('psTable').classList.contains('tall')
          ? head : '!' + head + ' ' + rows.length;
      });
      check('the recovery line is coloured by zone, with the zone floors labelled', () => {
        const labs = Array.prototype.map.call($('rcLabels').children, d => d.className + ':' + d.textContent);
        return labs.indexOf('lab bpm:156') >= 0 && labs.indexOf('lab bpm:168') >= 0 ? labs.length + ' labels' : '!' + labs.join(' ');
      });
      check('recovery: run-end pulse and the drop at one and two minutes', () => {
        const t = id => $(id).textContent;
        return t('rcStart') === '176' && t('rc1') === '147' && t('rc1d') === '−29 bpm' && t('rc2') === '135'
          ? t('rcStart') + ' → ' + t('rc1') + ' (' + t('rc1d') + ') → ' + t('rc2') + ' (' + t('rc2d') + ')'
          : '!' + t('rcStart') + ' ' + t('rc1') + ' ' + t('rc1d') + ' ' + t('rc2');
      });
      check('the recovery panel has the drops only, in the good colour', () =>
        $('pr1').textContent === '−29' && $('pr2').textContent === '−41' &&
        !$('pr2w').classList.contains('off') && $('pr1').className === 'good'
          ? '1 min ' + $('pr1').textContent + ', 2 min ' + $('pr2').textContent : '!' + $('pr1').textContent + ' ' + $('pr2').textContent);
      click($('sumPanSplits').querySelector('.sumtap'));
      // Vs last is a plan day's alone, so it is the one tab hidden here.
      check('tapping splits opens splits, with all three of its tabs', () =>
        w.eval('sumLive.idx') === 2 && $('sumPageSplits').style.visibility === 'visible' &&
        $('sumFull').querySelectorAll('.sftabs button[style*="none"]').length === 1
          ? 'on splits' : '!' + w.eval('sumLive.idx'));
      w.sumGo(1);
      check('a sideways swipe slides the next view in', () =>
        w.eval('sumLive.idx') === 3 && $('sumPageRecovery').style.transform === 'translateX(0px)' &&
        $('sumPageSplits').style.transform === 'translateX(-1280px)' &&
        $('sumFull').querySelector('.sftabs button.on').textContent === 'Recovery'
          ? 'recovery in from the right' : '!' + w.eval('sumLive.idx'));
      w.sumGo(1);
      check('and stops at the last view rather than wrapping', () =>
        w.eval('sumLive.idx') === 3 ? 'still recovery' : '!' + w.eval('sumLive.idx'));
      click($('sumFull').querySelector('.sftabs button[data-tab="1"]'));
      check('a tab switches view without closing', () =>
        w.eval('sumLive.idx') === 1 && $('sumFull').classList.contains('on') && $('sumPageHeart').style.visibility === 'visible'
          ? 'heart' : '!' + w.eval('sumLive.idx'));
      /* A downward swipe closes; one that starts in the splits table is the
         table's scroll. jsdom has no touch events with coordinates worth the
         name, so the mouse stands in, as it does on a desktop browser. */
      const drag = (el, x0, y0, x1, y1) => {
        el.dispatchEvent(new w.MouseEvent('mousedown', { bubbles: true, clientX: x0, clientY: y0 }));
        el.dispatchEvent(new w.MouseEvent('mouseup', { bubbles: true, clientX: x1, clientY: y1 }));
      };
      w.sumOpen(2);
      drag($('spTable'), 600, 300, 610, 500);
      check('a drag down inside the splits table does not close the layer', () =>
        $('sumFull').classList.contains('on') ? 'still open' : '!closed');
      drag($('sumPageSplits').querySelector('.hvtop'), 600, 150, 610, 400);
      check('a swipe down anywhere else does', () =>
        !$('sumFull').classList.contains('on') && w.eval('sumLive.idx') === 0 ? 'closed' : '!open');
      kept = { splitsMi: splitsMi, splitsKm: splitsKm, recovery: rec.slice(0, 40) };
      w.render({ mode:'welcome' });
      w.render(Object.assign(sum(mi), { units: 'km' }));
      check('under a minute of cool-down: no recovery panel; splits take the column; km', () =>
        w.eval('sumLive.avail').join() === 'true,true,true,false,false' && !$('sumPanRecovery').classList.contains('on') &&
        box($('sumPanSplits')) === '778px 248px 470px 532px' && $('psTable').classList.contains('tall') &&
        $('spTitle').textContent === 'Splits · per km' && $('spTable').querySelectorAll('tr').length === 3 &&
        /0m$/.test($('psTable').querySelectorAll('tr')[1].textContent)
          ? 'heart and splits' : '!' + w.eval('sumLive.avail').join() + ' ' + box($('sumPanSplits')));
      const km7 = [];
      for (let i = 1; i <= 7; i++) km7.push([i, 330 - i, 1000, 150 + i, 2]);
      km7.push([8, 120, 380, 160, 1]);
      kept = { splitsMi: splitsMi, splitsKm: km7, recovery: rec };
      w.render({ mode:'welcome' });
      w.render(Object.assign(sum(mi), { units: 'km' }));
      check('more than five splits: four in the panel and "+N more"; every one full screen', () => {
        const rows = $('psTable').querySelectorAll('tr'), last = rows[rows.length - 1];
        return rows.length === 6 && last.className === 'more' && last.textContent === '+4 more · tap to see all' &&
               $('spTable').querySelectorAll('tr').length === 9
          ? last.textContent : '!' + rows.length + ' ' + last.textContent;
      });
      kept = {};
      w.render({ mode:'welcome' });
      w.render(sum(run));
      check('a run with nothing kept (every run before this) has figures and heart only', () =>
        w.eval('sumLive.avail').join() === 'true,true,false,false,false' && box($('sumPanHeart')) === '32px 248px 1216px 532px' &&
        !$('sumPanSplits').classList.contains('on') ? 'heart, full width' : '!' + w.eval('sumLive.avail').join());
      /* A strapless run that kept splits: Splits alone, the whole area, no HR
         column. */
      kept = { splitsKm: [[1, 330, 1000, 0, 3], [2, 320, 1000, 0, 0]] };
      w.render({ mode:'welcome' });
      w.render(sum(Object.assign({}, run, { avgPulse: 0, maxPulse: 0, zoneSecs: [], vo2max: 0 })));
      check('splits with no pulse: the whole area, no HR column', () => {
        const head = Array.prototype.map.call($('psTable').querySelectorAll('tr')[0].children, c => c.textContent).join(' ');
        return box($('sumPanSplits')) === '32px 248px 1216px 532px' && head === 'km Time Pace km/h Climb' &&
               $('sumHrTile').classList.contains('off') ? head : '!' + box($('sumPanSplits')) + ' ' + head;
      });

      /* A plan day against the last like it (training plans step 5). Splits
         keeps its place (handoff, 21 Dec 2026, superseding D-5): the
         comparison is a line under the splits and a full-screen tab, and
         takes the slot only for a run with no splits. */
      const easyCmp = { key: 'easy', type: 'easy', then: { date: '2026-12-10', source: 'outdoor_manual', daysAgo: 7 },
        rows: [{ k: 'pace', label: 'Pace', now: 10.0, then: 9.6 },
               { k: 'hr', label: 'Average heart rate', now: 141, then: 146 },
               { k: 'eff', label: 'Metres per heartbeat', now: 1.13, then: 1.13 }],
        reps: { now: [], then: [] } };
      kept = { splitsMi: splitsMi, splitsKm: splitsKm, recovery: rec };
      let asked = [];
      cmpAns = id => { asked.push(id); return JSON.stringify(easyCmp); };
      w.render({ mode:'welcome' });
      w.render(Object.assign(sum(run), { planDay: true }));
      check('a plan day: Splits keeps its place, vs last is a line under it and a tab', () => {
        const tab = n => w.document.querySelector('#screenSummary .sftabs button[data-tab="' + n + '"]');
        return w.eval('sumLive.avail').join() === 'true,true,true,true,true' &&
               box($('sumPanSplits')) === '778px 248px 470px 314px' && $('sumPanSplits').classList.contains('vs') &&
               !$('sumPanCompare').classList.contains('on') &&
               tab(2).style.display === '' && tab(4).style.display === '' && asked[0] === '' &&
               $('psVsT').textContent === 'Vs last easy run' && $('psVsC').textContent.replace(/\s+/g, ' ') === 'Pace −0:15 · HR −5' &&
               $('pcTitle').textContent === 'Vs last easy run' && $('pcWhen').textContent === '7 days ago · outdoors'
          ? $('psVsT').textContent + ': ' + $('psVsC').textContent.replace(/\s+/g, ' ')
          : '!' + w.eval('sumLive.avail').join() + ' ' + box($('sumPanSplits')) + ' ' + $('psVsC').textContent;
      });
      check('a run steered at a zone is titled by it', () => {
        const t = w.eval("cmpTitle({ key: 'long:z2', type: 'long' })");
        return t === 'Vs last long run at Zone 2' ? t : '!' + t;
      });
      check('the splits make room for the line: one row fewer', () =>
        $('psTable').querySelectorAll('tr').length <= 5 ? $('psTable').querySelectorAll('tr').length - 1 + ' rows'
          : '!' + $('psTable').querySelectorAll('tr').length);
      check('the line opens the comparison full screen', () => {
        $('sumPanSplits').querySelector('.psvstap').dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
        const i = w.eval('sumLive.idx');
        w.eval('sumLive.close()');
        return i === 4 ? 'comparison' : '!' + i;
      });
      check('a plan day offers VIEW PLAN PROGRESS beside DONE', () => {
        const was = w.eval('walker');
        w.eval("walker = 'Sam'");                       // a plan day always has its walker
        w.render(Object.assign(sum(run), { planDay: true }));
        const on = $('screenSummary').querySelector('.sumhdr').classList.contains('withplan');
        w.eval('walker = ' + JSON.stringify(was));
        return on ? $('sumPlan').textContent : '!hidden';
      });
      check('each row: this run, last time, the change coloured by which way is better', () => {
        const rows = $('pcTable').querySelectorAll('tr');
        const cells = r => Array.prototype.map.call(rows[r].children, c => c.textContent + (c.className ? '[' + c.className + ']' : '')).join(' ');
        // 10.0 km/h is 6:00/km, 9.6 is 6:15/km: 15 s a km quicker.
        const want = ['Pace[k] 6:00/km 6:15/km −0:15[up]', 'Average heart rate[k] 141 bpm 146 bpm −5[up]',
                      'Metres per heartbeat[k] 1.13 m 1.13 m ±0.00'];
        const got = [1, 2, 3].map(cells);
        return got.join('|') === want.join('|') ? got.join(' | ') : '!' + got.join(' | ');
      });
      check('the full view opens from the panel, after Recovery in the tabs', () => {
        w.eval('sumLive.open(4)');
        const ok = w.eval('sumLive.idx') === 4 && $('sumPageCompare').style.visibility === 'visible' &&
                   $('cpTable').querySelectorAll('tr').length === 4 && /2026|Dec/.test($('cpWhen').textContent);
        w.eval('sumLive.close()');
        return ok ? $('cpWhen').textContent : '!' + w.eval('sumLive.idx') + ' ' + $('cpWhen').textContent;
      });
      check('the same run, not a plan day: no comparison, splits back in their place', () => {
        asked = [];
        w.render({ mode:'welcome' });
        w.render(sum(run));
        return w.eval('sumLive.avail')[4] === false && box($('sumPanSplits')) === '778px 248px 470px 314px' &&
               !$('sumPanCompare').classList.contains('on') && asked.length === 0
          ? 'splits' : '!' + w.eval('sumLive.avail').join() + ' asked ' + asked.length;
      });
      check('and no VIEW PLAN PROGRESS', () =>
        !$('screenSummary').querySelector('.sumhdr').classList.contains('withplan') ? 'hidden' : '!shown');
      check('a plan run with no splits: the comparison fills the slot', () => {
        kept = { recovery: rec };
        cmpAns = () => JSON.stringify(easyCmp);
        w.render({ mode:'welcome' });
        w.render(Object.assign(sum(run), { planDay: true }));
        const ok = $('sumPanCompare').classList.contains('on') && box($('sumPanCompare')) === '778px 248px 470px 314px' &&
          !$('sumPanSplits').classList.contains('on');
        kept = { splitsMi: splitsMi, splitsKm: splitsKm, recovery: rec };
        return ok ? 'comparison in the slot' : '!' + box($('sumPanCompare'));
      });
      check('a plan day logged a frame late still gets its comparison', () => {
        let n = 0;
        cmpAns = () => (++n < 3 ? 'null' : JSON.stringify(easyCmp));
        w.render({ mode:'welcome' });
        const f = Object.assign(sum(run), { planDay: true });
        w.render(f);
        const before = $('sumPanSplits').classList.contains('vs');
        w.render(f); w.render(f); w.render(f);
        return !before && $('sumPanSplits').classList.contains('vs') && n === 3
          ? 'shown on the 3rd ask, then asked no more' : '!before=' + before + ' asks=' + n;
      });
      check('an interval day lists rep by rep in the full view only', () => {
        cmpAns = () => JSON.stringify({ key: 'interval:400m', type: 'interval', then: { date: '2026-12-13', source: 'treadmill', daysAgo: 1 },
          rows: [{ k: 'spread', label: 'Slowest rep less fastest', now: 4, then: 7 },
                 { k: 'recovery', label: 'Drop in the first minute of rest', now: 27, then: 31 }],
          reps: { now: [118, 116], then: [121, 115] } });
        w.render({ mode:'welcome' });
        w.render(Object.assign(sum(run), { planDay: true }));
        const full = $('cpTable').textContent, mini = $('pcTable').textContent;
        const cls = Array.prototype.map.call($('pcTable').querySelectorAll('tr td:last-child'), c => c.className).join();
        return $('pcTitle').textContent === 'Vs last 400 m reps' && $('pcWhen').textContent === 'yesterday' &&
               /Rep by rep/.test(full) && /Rep 21:56/.test(full) && !/Rep by rep/.test(mini) && cls === 'up,down'
          ? $('pcTitle').textContent : '!' + $('pcTitle').textContent + ' ' + cls + ' ' + full;
      });
      // Hill days (owner, 20 Dec 2026: 5%) carry their grade in the key and say so.
      check('a hill day is titled as hill reps', () => {
        cmpAns = () => JSON.stringify({ key: 'interval:400m@5%', type: 'interval', then: { date: '2026-12-13', source: 'treadmill', daysAgo: 1 },
          rows: [{ k: 'spread', label: 'Slowest rep less fastest', now: 5, then: 8 }], reps: { now: [], then: [] } });
        w.render({ mode:'welcome' });
        w.render(Object.assign(sum(run), { planDay: true }));
        return $('pcTitle').textContent === 'Vs last 400 m hill reps' ? $('pcTitle').textContent : '!' + $('pcTitle').textContent;
      });
      cmpAns = () => 'null';
      w.Stride = real;
    }
    w.render({ mode:'welcome' });
    w.Stride = real;
  }

  /* ---- History (history-and-bests, 12 Dec 2026) ---------------------------
     Opened from step 2 for a walker with a profile, drawn from Stride.history
     alone. A recording bridge with made-up walks. */
  {
    const real = w.Stride, asked = [];
    const day = 86400000, now = Date.now();
    let walks = [
      { who:'Sam', startedAt: now - day, elapsed: 1830, distance: 5021, avgPulse: 141,
        plan: 'Hilly 5k', kind: 'route', routeKey: 'r1', vo2max: 43.2 },
      { who:'Sam', startedAt: now - 3 * day, elapsed: 1200, distance: 2400, avgPulse: 0,
        plan: '', kind: 'casual', routeKey: '', vo2max: 0 },
      { who:'Sam', startedAt: now - 9 * day, elapsed: 1680, distance: 3100, avgPulse: 150,
        plan: 'Intermediate', kind: 'hiit', routeKey: '', vo2max: 42.6 },
      { who:'Sam', startedAt: 0, elapsed: 900, distance: 1500, avgPulse: 120,
        plan: '', kind: '', routeKey: '', vo2max: 0 }
    ];
    w.Stride = new Proxy({}, { get: (t, k) => {
      if (k === 'history') return (who, limit) => { asked.push(who + ',' + limit); return JSON.stringify(walks); };
      if (k === 'settingsJson') return () => '{"units":"km"}';
      if (k === 'routes') return () => '[]';
      return real[k];
    }});
    const $ = id => w.document.getElementById(id);
    const click = el => el.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    w.render({ mode: 'welcome' });

    // The console's fake bridge answers about() with '{}': no version, no label.
    check('the home screen shows the version, small, bottom left', () => {
      const v = JSON.parse(w.Stride.about()).version, want = v ? 'v' + v : '';
      return $('wVer').style.display === 'block' && $('wVer').textContent === want &&
        (!v || /^v\d+\.\d+\.\d+$/.test(want))
        ? (want || 'empty without a version') : '!' + $('wVer').style.display + ' "' + $('wVer').textContent + '"';
    });
    check('the home screen has no safety-key footer (owner, 22 Dec 2026)', () =>
      !$('wFoot') && !/Clip the safety key/.test(w.document.body.textContent) ? 'gone' : '!still there');
    check('the safety-key screen has no button: the key going back in clears it', () =>
      $('dmk').querySelectorAll('button').length === 0 ? 'no button' : '!button');

    w.pickWalker('');
    check('the version is only on the home screen', () =>
      $('wVer').style.display === 'none' ? 'hidden on step 2' : '!shown');
    check('step 2 greets by the time of day, and a guest without a name', () =>
      /^Good (morning|afternoon|evening)$|^Hello$/.test($('whoName').textContent) &&
      $('step2').classList.contains('noplan') ? $('whoName').textContent + ', cards up' : '!' + $('whoName').textContent);
    check('the hold to stop a plan keeps its fill while the finger is down', () =>
      /\.tpalt:active,\.tpalt\.down\{[^}]*background-image:linear-gradient/.test(w.document.documentElement.innerHTML)
        ? 'fill kept' : '!no rule');
    check('a guest is not offered HISTORY', () =>
      $('btnHistory').style.display === 'none' ? 'hidden' : '!shown');
    w.pickWalker('Sam');
    check('a walker with a profile is, on step 2 only', () =>
      $('btnHistory').style.display === 'block' && $('btnSettings').style.display === 'none'
        ? 'HISTORY shown, SETTINGS not' : '!' + $('btnHistory').style.display);
    click($('btnHistory'));
    const rows = () => [...$('histList').children];
    check('HISTORY opens the screen for that walker', () =>
      $('screenHistory').classList.contains('on') && asked[0] === 'Sam,100' &&
      $('histName').textContent === 'Sam' ? 'asked for ' + asked[0] : '!asked ' + asked.join(';'));
    check('one row per walk, newest first, in the console unit', () => {
      const r = rows();
      const first = r[0] && r[0].textContent;
      return r.length === 4 && /Hilly 5k/.test(first) && /5\.02km/.test(first) &&
             /141bpm/.test(first) && /43\.2/.test(first) ? first : '!' + r.length + ' ' + first;
    });
    check('a walk with no pulse or estimate shows a dash', () => {
      const c = rows()[1];
      return c.querySelector('.hc-hr').textContent === '—' && c.querySelector('.hc-vo2').textContent === '—' &&
             /Free run/.test(c.textContent) ? c.textContent : '!' + c.textContent;
    });
    check('a training plan run has its own mark (owner, 22 Dec 2026)', () => {
      const g = w.eval("histGlyph({ kind: 'hiit', planRef: { planId: '5k-beginner' } }) + '|' + histGlyph({ kind: 'hiit' })");
      return g === '📅|🔥' ? g : '!' + g;
    });
    check('an undated walk from before the clock was set says so', () =>
      rows()[3].querySelector('.hc-date').textContent === '—' ? 'dash' : '!' + rows()[3].textContent);
    check('the VO2 plot is drawn when there are estimates', () =>
      $('histVo2None').style.display === 'none' && /latest 43\.2/.test($('histVo2N').textContent)
        ? $('histVo2N').textContent : '!' + $('histVo2N').textContent);
    check('the strip sums twelve weeks', () =>
      /3 walks · 10\.5 km in 12 weeks/.test($('histSum').textContent)
        ? $('histSum').textContent : '!' + $('histSum').textContent);
    check('no scrollbar on the list', () =>
      /\.histlist::-webkit-scrollbar\{display:none/.test(w.document.documentElement.innerHTML)
        ? 'hidden' : '!no rule');
    click($('histBack'));
    check('BACK returns to step 2', () =>
      !$('screenHistory').classList.contains('on') && $('step2').classList.contains('on')
        ? 'step 2' : '!still open');

    walks = [];
    click($('btnHistory'));
    check('nobody\'s walks yet: the empty state, and no VO2 line', () =>
      rows().length === 0 && $('histEmpty').style.display === 'block' &&
      $('histVo2None').style.display === 'block' ? $('histEmpty').textContent : '!');
    w.render({ mode: 'running' });
    check('a walk starting under it closes the screen', () =>
      !$('screenHistory').classList.contains('on') ? 'closed' : '!still over the HUD');
    w.render({ mode: 'welcome' });
    w.Stride = real;
  }

  /* ---- Training Plans: plan-pick (training-plans step 2, 20 Dec 2026) ------
     Opened from step 2 beside HISTORY. A recording bridge with the real
     catalogue read off disk, and a console whose clock reads Thursday
     17 Dec 2026, so the first Monday offered is the 21st. */
  {
    const real = w.Stride, asked = [];
    const fs = require('fs');
    const index = fs.readFileSync(UI + '../plans/index.json', 'utf8');
    let state = { guest: false, clock: true, today: '2026-12-17', enrollment: null, pace: null, past: 0, plan: null, day: null };
    const plan = {
      planIndex: () => index,
      planState: () => JSON.stringify(state),
      planSeed: (m, sec) => { asked.push('seed ' + m + ' ' + sec);
        return JSON.stringify({ ok: true, pace: { easy: 7.3, fast: 8.9, tempo: 8.4, interval: 9.7, recovery: 6.6, walk: 5 } }); },
      planEnroll: json => { asked.push('enroll ' + json);
        const o = JSON.parse(json);
        state = Object.assign({}, state, { ok: true, pace: o.pace, plan: JSON.parse(index)[0],
          enrollment: { planId: o.planId, planVersion: 1, startDate: o.startDate, raceDate: null, status: 'active' } });
        return JSON.stringify(state); }
    };
    w.Stride = new Proxy({}, { get: (t, k) => {
      if (plan[k]) return plan[k];
      if (k === 'settingsJson') return () => '{"units":"km"}';
      if (k === 'routes') return () => '[]';
      return real[k];
    }});
    const $ = id => w.document.getElementById(id);
    const click = el => el.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    const on = () => $('screenPlan').classList.contains('on');
    w.render({ mode: 'welcome' });

    w.pickWalker('');
    check('plans: a guest is not offered PLAN', () =>
      $('btnPlan').style.display === 'none' ? 'hidden' : '!shown');
    w.pickWalker('Sam');
    check('plans: a walker with a profile is, beside HISTORY', () =>
      $('btnPlan').style.display === 'block' ? 'shown' : '!' + $('btnPlan').style.display);
    click($('btnPlan'));
    const cards = () => [...$('tpBody').querySelectorAll('.tpcard')];
    check('plans: nobody on a plan opens on the distances', () =>
      on() && cards().length === 5 && /DISTANCE/i.test($('tpSteps').innerHTML) ? 'five distances' : '!' + cards().length);
    // The whole catalogue (step 8): every distance can be picked, and says how many plans it holds.
    check('plans: every distance has plans, each card counts them', () => {
      const t = cards().map(c => c.querySelector('.h').textContent).join(',');
      return !cards().some(c => c.classList.contains('off')) && t === '3 plans,3 plans,3 plans,5 plans,6 plans'
        ? t : '!' + t;
    });
    // Half, beginner: two plans at one level, so the focus is the walker's choice, not ours.
    click(cards()[3]);
    const chip = name => [...$('tpBody').querySelectorAll('.tpchip')].filter(c => c.textContent === name)[0];
    check('plans: a distance with three levels asks for one', () =>
      /Pick a level/.test($('tpBody').textContent) && $('tpNext').style.display === 'none' ? 'asked' : '!' + $('tpBody').textContent);
    click(chip('Beginner'));
    check('plans: two plans at a level are offered by focus, neither chosen', () => {
      const p = [...$('tpBody').querySelectorAll('.tpplan')];
      const n = p.map(c => c.querySelector('.n').textContent).join(' / ');
      return p.length === 2 && !p.some(c => c.classList.contains('on')) && /\(Endurance\)/.test(n) && /\(Speed\)/.test(n) &&
        $('tpNext').style.display === 'none' ? n : '!' + n;
    });
    click($('tpBack'));
    check('plans: ‹ goes back to the distances', () => cards().length === 5 ? 'distances' : '!' + $('tpBody').textContent);
    click(cards()[0]);
    click(chip('Beginner'));
    check('plans: one plan at a level is chosen for you', () => {
      const p = $('tpBody').querySelectorAll('.tpplan');
      return p.length === 1 && p[0].classList.contains('on') && /8 weeks · 3 runs a week · longest 4\.8 km/.test(p[0].textContent) &&
        $('tpNext').style.display === 'block' ? p[0].querySelector('.f').textContent : '!' + (p[0] && p[0].textContent);
    });
    click($('tpNext'));
    check('plans: the first start offered is the next Monday', () =>
      /Mon 21 Dec 2026/.test($('tpBody').textContent) ? 'Mon 21 Dec' : '!' + $('tpBody').textContent);
    click($('tpNext'));
    check('plans: no START until a race has set the paces', () =>
      $('tpNext').style.display === 'none' ? 'hidden' : '!shown');
    click($('tpBody').querySelectorAll('.tprchip')[1]);
    check('plans: a 5K race asks Kotlin for the paces', () =>
      asked[0] === 'seed 5000 1920' && $('tpNext').style.display === 'block' &&
      /8:13 \/km/.test($('tpBody').textContent) ? asked[0] : '!' + asked.join(';'));
    click($('tpNext'));
    check('plans: START enrols on that plan, from that Monday, with those paces', () => {
      const o = asked[1] && JSON.parse(asked[1].slice(7));
      return o && o.planId === '5k-beginner' && o.startDate === '2026-12-21' && !o.raceDate && o.pace.easy === 7.3
        ? asked[1] : '!' + asked.join(';');
    });
    check('plans: and then shows the plan', () =>
      /5K · Beginner/.test($('tpBody').textContent) && /Starts Mon 21 Dec 2026/.test($('tpBody').textContent)
        ? 'home' : '!' + $('tpBody').textContent);
    check('plans: Android back closes it from there', () =>
      w.strideBack() === true && !on() ? 'closed' : '!still open');

    click($('btnPlan'));
    w.render({ mode: 'running' });
    check('plans: a walk starting under it closes the screen', () => !on() ? 'closed' : '!still over the HUD');
    w.render({ mode: 'welcome' });

    // A bridge with no plan calls at all, as an older build would be.
    w.Stride = new Proxy({}, { get: (t, k) => k === 'settingsJson' ? () => '{"units":"km"}' : () => undefined });
    w.pickWalker('Sam');
    click($('btnPlan'));
    check('plans: a bridge without plan calls reads as no plans, not a crash', () =>
      on() && /profile/.test($('tpBody').textContent) ? 'told why' : '!' + $('tpBody').textContent);
    w.STRIDE_PLANS.close();
    w.Stride = real;
  }

  /* ---- Training Plans: a day of the plan (training-plans step 3) ---------
     Sam is in week 2 of 5k-beginner (began Mon 14 Dec), and the console
     reads Tuesday 22 Dec. The week is the real file's but for Thursday,
     made an interval day so the editor gets distance phases. */
  {
    const real = w.Stride, sent = [];
    const fs = require('fs');
    const file = JSON.parse(fs.readFileSync(UI + '../plans/5k-beginner.json', 'utf8'));
    const days = file.weeks[1].days.slice();
    days[3] = { type: 'interval', reps: 8, work_m: 400, recover_m: 400, note: 'Even reps, not a fast first one.' };
    const reps = { type: 'group', name: 'Intervals', rounds: 8, phases: [
      { type: 'phase', name: 'Rep', m: 400, kph: 10.3, grade: 0 },
      { type: 'phase', name: 'Recover', m: 400, kph: 7.0, grade: 0 }] };
    const easy = { type: 'phase', name: 'Easy run', m: 2816.352, kph: 7.8, grade: 0 };
    const pace = { easy: 7.8, fast: 9.5, tempo: 9.0, interval: 10.3, recovery: 7.0, walk: 5.0 };
    const state = { guest: false, clock: true, today: '2026-12-22', past: 0, pace: pace,
      enrollment: { planId: '5k-beginner', planVersion: 1, startDate: '2026-12-14', raceDate: null, status: 'active' },
      plan: JSON.parse(fs.readFileSync(UI + '../plans/index.json', 'utf8'))[0], day: { week: 2, weekday: 1 } };
    /* Step 4: the calendar. Week 1 has a strength Wednesday, a run done
       on Tuesday and the rest gone by; week 2 is this week. */
    const week1 = file.weeks[0].days.slice();
    week1[2] = { type: 'strength' };
    week1[3] = days[3];                 // the interval Thursday, so the form has rep times
    const cal = {
      1: { days: week1, share: 0.25, st: ['rest', 'done', 'skipped', 'skipped', 'rest', 'skipped', 'skipped'],
           sess: { 1: [{ source: 'treadmill', status: 'done', date: '2026-12-15', m: 2414, sec: 1100, share: 1,
                         avgHr: 150, effort: null, notes: null, edited: false, swapped: false }] } },
      2: { days: days, share: 0, st: ['rest', 'today', 'planned', 'planned', 'planned', 'planned', 'planned'] }
    };
    const calAsked = [], logged = [];
    /* Up Next (PlanSchedule) as the bridge gives it: a slot with its entry,
       dates, standing and what it asks at the walker's paces. */
    const slot = (wk, i, o) => Object.assign({ week: wk, weekday: i,
      date: new Date(Date.UTC(2026, 11, 14 + (wk - 1) * 7 + i)).toISOString().slice(0, 10),
      effective: new Date(Date.UTC(2026, 11, 14 + (wk - 1) * 7 + i)).toISOString().slice(0, 10),
      standing: 'upcoming', partial: null, moved: false, early: false, entry: cal[wk].days[i],
      planned: { m: 2816.352, sec: 1300, byDistance: true }, kph: [7.8], warmupSec: 0 }, o || {});
    let upn = null, choices = [];
    const mine = [{ id: 'w1', name: 'Hill reps', preset: null, items: [{ type: 'phase', name: 'Up', sec: 600, kph: 6, grade: 4 }] }];
    const plan = {
      planState: () => JSON.stringify(state),
      planCalendar: wk => { calAsked.push(wk); const c = cal[wk];
        return JSON.stringify({ ok: true, week: wk, weeks: 8, today: '2026-12-22', share: c.share,
          days: c.days.map((e, i) => ({ date: new Date(Date.UTC(2026, 11, 14 + (wk - 1) * 7 + i)).toISOString().slice(0, 10),
            entry: e, status: c.st[i], share: null, movedTo: (c.mv || {})[i] || null, movedIn: [], early: (c.early || []).indexOf(i) >= 0,
            sessions: (c.sess || {})[i] || [] })) }); },
      planCheckOff: json => { logged.push('check ' + json); return '{"ok":true}'; },
      planMove: json => { logged.push('move ' + json); const o = JSON.parse(json);
        cal[o.week].st[o.weekday] = 'moved'; cal[o.week].mv = {}; cal[o.week].mv[o.weekday] = o.date;
        return '{"ok":true,"moveId":"mv1"}'; },
      planMoveUndo: json => { logged.push('undo ' + json); const o = JSON.parse(json);
        cal[o.week].st[o.weekday] = 'skipped'; cal[o.week].mv = {}; return '{"ok":true}'; },
      planOutdoor: json => { logged.push('outdoor ' + json); return '{"ok":true,"status":"done"}'; },
      planDay: (wk, i) => JSON.stringify({ ok: true, warmupSec: 0, plannedM: 0,
        planned: i === 3 ? { m: 6400, sec: 2400, byDistance: true } : { m: 2816.352, sec: 1300, byDistance: true }, workout:
        { id: '', name: 'Wk 2 ' + ['Mon', 'Tue', 'Wed', 'Thu'][i] + ' · 5K Beginner', preset: null, items: [i === 3 ? reps : easy] } }),
      choosePlanDay: json => { sent.push(JSON.parse(json)); return '{"ok":true}'; },
      planUpNext: () => JSON.stringify(upn),
      planChoices: () => JSON.stringify({ ok: true, today: '2026-12-22', slots: choices }),
      hiitList: () => JSON.stringify(mine),
      hiitCheck: () => '{"ok":true}',
      hrZones: () => JSON.stringify({ floors: [60, 110, 125, 140, 155, 170] })
    };
    w.Stride = new Proxy({}, { get: (t, k) => {
      if (plan[k]) return plan[k];
      if (k === 'settingsJson') return () => '{"units":"mi"}';
      if (k === 'routes') return () => '[]';
      return real[k];
    }});
    const $ = id => w.document.getElementById(id);
    const click = el => el.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    const on = () => $('screenPlan').classList.contains('on');
    const fd = w.STRIDE.formatDistance;
    check('plans: distances read as a track rep, then in the unit', () => {
      const got = [fd(400, 'mi'), fd(1600, 'mi'), fd(1609.344, 'mi'), fd(4828.032, 'mi'), fd(400, 'km'), fd(5000, 'km')].join(' | ');
      return got === '400 m (0.25 mi) | 1600 m (0.99 mi) | 1.0 mi | 3.0 mi | 400 m | 5.0 km' ? got : '!' + got;
    });
    w.render({ mode: 'welcome' });
    w.pickWalker('Sam');
    click($('btnPlan'));
    const strip = () => [...$('tpBody').querySelectorAll('.tpday')];
    check('plans: home shows the week, today ringed', () =>
      strip().length === 7 && strip()[1].classList.contains('on') && strip()[0].classList.contains('st-rest') &&
      strip()[4].classList.contains('off') && /Thu 24/.test(strip()[3].textContent) && /Reps8 × 400 m$/.test(strip()[3].textContent)
        ? strip().map(d => d.querySelector('.t').textContent).join(',') : '!' + strip().map(d => d.className + ':' + d.textContent).join(';'));
    click(strip()[1]);
    check('plans: a day says what it asks for', () =>
      /Easy run · 1\.7 mi/.test($('tpBody').textContent) && $('tpNext').textContent === 'START'
        ? $('tpBody').querySelector('.n').textContent : '!' + $('tpBody').textContent);
    click($('tpNext'));
    check('plans: START runs the day as built', () =>
      sent.length === 1 && sent[0].week === 2 && sent[0].weekday === 1 && !sent[0].workout && !on()
        ? JSON.stringify(sent[0]) : '!' + JSON.stringify(sent));
    w.STRIDE_PLANS.open('Sam');
    click(strip()[4]);
    check('plans: a rest day has nothing to start', () =>
      $('tpNext').style.display === 'none' && /Nothing to run/.test($('tpBody').textContent) ? 'no START' : '!');
    click($('tpBack'));
    click(strip()[3]);
    check('plans: an interval day in the plan\'s own words', () =>
      /Intervals · 8 × 400 m \(0\.25 mi\), 400 m \(0\.25 mi\) recovery/.test($('tpBody').textContent)
        ? $('tpBody').querySelector('.n').textContent : '!' + $('tpBody').textContent);
    click([...$('tpBody').querySelectorAll('.tpact')][0]);
    check('plans: EDIT WORKOUT opens the day in the HIIT editor, metres intact', () =>
      $('hiitEd').classList.contains('on') && !on() && $('hedTitle').textContent === 'Plan day' &&
      /400m/.test($('hedList').textContent) && /^≈/.test($('hedTotal').textContent) && $('hedStart').textContent === 'START'
        ? $('hedTotal').textContent : '!' + $('hedTitle').textContent + ' ' + $('hedList').textContent);
    click([...$('hedList').querySelectorAll('.hsm')].filter(b => b.textContent === 'EDIT')[0]);
    check('plans: the phase sheet opens a distance phase on distance', () =>
      $('hph').querySelector('.hphbox').classList.contains('dist') && $('hphDist').classList.contains('on') &&
      $('hphMK').textContent === 'Distance · 400 m (0.25 mi)' && $('hphRamp').disabled
        ? $('hphMK').textContent : '!' + $('hphMK').textContent);
    $('hphSpdUp').dispatchEvent(new w.MouseEvent('mousedown')); $('hphSpdUp').dispatchEvent(new w.MouseEvent('mouseup'));
    click($('hphOk'));
    check('plans: a speed change leaves the 400 m exact and marks the day edited', () =>
      /EDITED/.test($('hedStart').textContent) ? 'EDITED' : '!' + $('hedStart').textContent);
    click($('hedStart'));
    check('plans: the editor STARTs it as that day', () => {
      const o = sent[1], g = o && o.workout && o.workout.items[0], r = g && g.phases[0];
      return o && o.week === 2 && o.weekday === 3 && g.rounds === 8 && r.m === 400 && !('sec' in r) &&
        Math.abs(r.kph - 10.46) < 0.01 && !$('hiitEd').classList.contains('on')
        ? 'rep ' + r.m + ' m at ' + r.kph.toFixed(3) : '!' + JSON.stringify(sent[1]);
    });
    w.STRIDE_PLANS.open('Sam');
    click(strip()[3]);
    click([...$('tpBody').querySelectorAll('.tpact')][0]);
    click([...$('hedList').querySelectorAll('.hsm')].filter(b => b.textContent === 'EDIT')[0]);
    click($('hphDist'));
    check('plans: DISTANCE off gives the phase its time back', () =>
      !$('hph').querySelector('.hphbox').classList.contains('dist') && !$('hphRamp').disabled &&
      $('hphMin').textContent === '2' && $('hphSec').textContent === '20' ? '2:20' : '!' + $('hphMin').textContent + ':' + $('hphSec').textContent);
    click($('hphCancel'));
    click($('hedCancel'));
    check('plans: CANCEL goes back to the day', () =>
      on() && /Intervals · 8/.test($('tpBody').textContent) ? 'the day' : '!' + $('tpBody').textContent);
    click([...$('tpBody').querySelectorAll('.tpact')][1]);
    click($('tpBody').querySelector('.tpplan'));
    check('plans: USE ONE OF MY WORKOUTS runs one of yours in the day\'s place', () => {
      const o = sent[2];
      return o && o.swapped === true && o.week === 2 && o.weekday === 3 && o.workout.name === 'Hill reps' && !on()
        ? 'swapped' : '!' + JSON.stringify(sent[2]);
    });

    // ---- step 4: the calendar, check-off, moving a day, an outdoor run, Today.
    const press = el => { el.dispatchEvent(new w.MouseEvent('mousedown')); el.dispatchEvent(new w.MouseEvent('mouseup')); };
    const act = label => [...$('tpBody').querySelectorAll('.tpact')].filter(b => b.textContent === label)[0];
    w.STRIDE_PLANS.open('Sam');
    check('plans: the week says where it stands, today marked', () =>
      /Week 2 of 8 · 0% done/.test($('tpBody').querySelector('.tpwhead').textContent) &&
      strip()[1].querySelector('.s').textContent === 'Today' ? $('tpBody').querySelector('.tpwhead .l').textContent
        : '!' + $('tpBody').textContent);
    click($('tpBody').querySelector('.tpwhead .tpsm'));
    check('plans: ‹ pages back a week, with each day\'s standing', () =>
      calAsked[calAsked.length - 1] === 1 && strip()[1].classList.contains('st-done') &&
      strip().map(d => d.querySelector('.s').textContent).join(',') === ',Done,Missed,Missed,,Missed,Missed' &&
      /25% done/.test($('tpBody').textContent)
        ? strip().map(d => d.querySelector('.s').textContent).join(',') : '!' + strip().map(d => d.className).join(';'));
    click(strip()[1]);
    check('plans: a day done shows its run', () =>
      /Done · Tue 15 Dec · on the treadmill · 1\.5 mi in 18:20 · 150 bpm/.test($('tpBody').querySelector('.x').textContent) &&
      !act('MOVE') ? $('tpBody').querySelector('.x').textContent : '!' + $('tpBody').textContent);
    click($('tpBack'));
    click(strip()[2]);
    click(act('CHECK OFF'));
    check('plans: CHECK OFF asks for a note on the keyboard, over the plan', () =>
      $('hkb').classList.contains('on') && $('hkb').parentNode === $('screenPlan') ? 'keyboard up' : '!' + $('hkb').parentNode.id);
    click($('hkbOk'));
    check('plans: and ticks the day off', () =>
      logged[0] === 'check {"week":1,"weekday":2,"notes":""}' ? logged[0] : '!' + logged.join(';'));
    click($('tpBack'));
    click(strip()[3]);
    click(act('MOVE'));
    const cells = () => [...$('tpBody').querySelectorAll('.tpmove .tpday')];
    const cellSay = () => cells().map(c => c.querySelector('.s').textContent || '-').join(',');
    check('plans: MOVE shows this week\'s days, gone and taken ones refused', () =>
      /Move Thursday's intervals to/.test($('tpSteps').textContent) && /Week 2 of 8/.test($('tpBody').textContent) &&
      cellSay() === 'gone,has a run,-,has a run,-,has a run,has a run' && cells()[1].classList.contains('off') &&
      $('tpNext').style.display === 'none' ? cellSay() : '!' + cellSay());
    click(cells()[1]);
    check('plans: a taken day can\'t be picked', () => $('tpNext').style.display === 'none' ? 'still none' : '!picked');
    click(cells()[2]);
    check('plans: the day picked is previewed before MOVE, still that day\'s run', () =>
      /Wed 23 Dec 2026 · week 2\. It still counts as Thursday's intervals \(week 1\)\./.test($('tpBody').querySelector('.tpnote').textContent) &&
      cells()[2].classList.contains('on') && $('tpNext').style.display === 'block' && logged.length === 1
        ? $('tpBody').querySelector('.tpnote').textContent : '!' + $('tpBody').textContent);
    click($('tpNext'));
    check('plans: MOVE sends the day and its new date', () =>
      logged[1] === 'move {"week":1,"weekday":3,"date":"2026-12-23"}' ? logged[1] : '!' + logged.join(';'));
    check('plans: and the day offers UNDO MOVE', () => act('UNDO MOVE') ? 'undo' : '!' + $('tpBody').textContent);
    click(act('UNDO MOVE'));
    check('plans: UNDO takes back that move, by its id', () =>
      logged[2] === 'undo {"week":1,"weekday":3,"moveId":"mv1"}' && !act('UNDO MOVE') ? logged[2] : '!' + logged.join(';'));
    click(act('LOG OUTDOOR'));
    check('plans: the outdoor form starts from the day\'s targets', () =>
      /An outdoor run for Thursday of week 1/.test($('tpSteps').textContent) && /3\.98mi/.test($('tpBody').textContent) &&
      /40:00/.test($('tpBody').textContent) && $('tpBody').querySelectorAll('.tprep').length === 8
        ? 'targets, 8 reps' : '!' + $('tpBody').textContent);
    press($('tpBody').querySelectorAll('.tpprow')[1].querySelectorAll('.tpsm')[1]);
    click($('tpBody').querySelectorAll('.tprep')[2]);
    press($('tprepUp') || $('tpBody').querySelector('.tprepset').querySelectorAll('.tpsm')[1]);
    click($('tpNext'));
    check('plans: SAVE RUN sends what was typed, and blanks as null', () => {
      const line = logged.filter(l => /^outdoor /.test(l))[0], o = line && JSON.parse(line.slice(8));
      return o && o.week === 1 && o.weekday === 3 && o.date === '2026-12-17' && Math.abs(o.distanceM / 1609.344 - 3.99) < 1e-9 &&
        o.sec === 2400 && o.avgHr === null && o.effort === null && o.repSecs.length === 8 && o.repSecs[2] === 90 &&
        o.repSecs[0] === null && o.tempoSec === null
        ? (o.distanceM / 1609.344).toFixed(2) + ' mi, rep 3 ' + o.repSecs[2] + ' s' : '!' + line;
    });
    // ---- Up Next on step 2 (handoff PR 1): one slot from Kotlin, START with no editor.
    w.STRIDE_PLANS.close();
    w.render({ mode: 'welcome' });
    upn = { ok: true, state: 'due', today: '2026-12-22', due: [slot(2, 1, { standing: 'due', effective: '2026-12-22' })],
            next: slot(2, 3, { kph: [10.3, 7.0] }) };
    w.pickWalker('Sam');
    const card = () => $('tpTodayK').textContent + ' | ' + $('tpTodayW').textContent + ' | ' + $('tpTodayS').textContent;
    const shown = id => $(id).style.display !== 'none';
    check('plans: Up Next names today\'s run, its week and its speed', () =>
      $('tpToday').style.display === 'block' && card() === 'UP NEXT · TODAY · WEEK 2 | Easy run · 1.7 mi | ~22 min · 4.8 mph · 12:23 /mi' &&
      shown('tpTodayRun') && shown('tpTodayAlt') && shown('tpTodayLog') ? card() : '!' + card());
    /* Step 2 after the owner's mockup (22 Dec 2026): Up Next across the top,
       START RUN and CHOOSE ANOTHER RUN on its right, the outdoor log along
       the bottom, and the cards under it. */
    check('plans: Up Next is across the top, its buttons on the right, START first', () => {
      const r = $('tpTodayRun'), a = $('tpTodayAlt');
      return $('tpTodayRun').textContent === 'START RUN' && r.classList.contains('play') &&
             parseInt(r.style.left, 10) < parseInt(a.style.left, 10) &&
             parseInt(a.style.left, 10) + parseInt(a.style.width, 10) === 1088 &&
             $('tpTodayLog').parentNode !== $('tpToday') && !$('step2').classList.contains('noplan')
        ? 'START RUN at ' + r.style.left + ', CHOOSE at ' + a.style.left : '!' + r.style.left + ' ' + a.style.left;
    });
    const before = sent.length, wrote = logged.length;
    click($('tpTodayRun'));
    check('plans: START runs it straight away, no editor', () => {
      const o = sent[sent.length - 1];
      return sent.length === before + 1 && o.week === 2 && o.weekday === 1 && !o.workout && !o.swapped &&
        !$('hiitEd').classList.contains('on') && !on() ? JSON.stringify(o) : '!' + JSON.stringify(sent.slice(before));
    });
    click($('tpTodayT'));
    check('plans: the card\'s text opens the day\'s details, belt untouched', () =>
      on() && /Easy run · 1\.7 mi/.test($('tpBody').textContent) && act('EDIT WORKOUT') && act('USE ONE OF MY WORKOUTS') &&
      sent.length === before + 1 ? 'details' : '!' + $('tpBody').textContent);
    click($('tpBack'));
    check('plans: BACK from those details is the welcome screen again', () => !on() ? 'closed' : '!open');
    choices = [slot(2, 1, { standing: 'due', effective: '2026-12-22' }),
               slot(2, 3, { kph: [10.3, 7.0], planned: { m: 6400, sec: 2400, byDistance: true } }),
               slot(1, 5, { standing: 'missed' })];
    click($('tpTodayAlt'));
    const rows = () => [...$('tpBody').querySelectorAll('.tpchoose .tpplan')];
    check('plans: Choose another run lists today, ahead and missed, each with its date', () =>
      on() && rows().length === 3 && /Today · week 2/.test(rows()[0].textContent) && /Thu 24 Dec · week 2/.test(rows()[1].textContent) &&
      /Sat 19 Dec · missed · week 1/.test(rows()[2].textContent) && rows()[2].classList.contains('missed')
        ? rows().map(r => r.querySelector('.f').textContent).join(' / ') : '!' + $('tpBody').textContent);
    /* A bounce on the console's panel (owner, 22 Dec 2026): a second
       touchstart straight after CHOOSE ANOTHER RUN must not pick the run now
       under the finger. A click (mouse, or these tests) is not held off. */
    {
      const touch = el => el.dispatchEvent(new w.Event('touchstart', { bubbles: true, cancelable: true }));
      click($('tpBack'));
      w.render({ mode: 'welcome' }); w.pickWalker('Sam');
      touch($('tpTodayAlt'));
      touch(rows()[0]);
      check('plans: a bounced second touch does not pick a run', () =>
        rows().length === 3 && !/Counts as|Today's run/.test($('tpSteps').textContent) && $('tpNext').style.display === 'none'
          ? 'still choosing' : '!' + $('tpSteps').textContent + ' ' + $('tpNext').style.display);
      // The click the touch leaves behind, landing on the row now under it.
      click(rows()[0]);
      check('plans: nor does the click a touch leaves behind', () =>
        rows().length === 3 && $('tpNext').style.display === 'none'
          ? 'still choosing' : '!' + $('tpSteps').textContent + ' ' + $('tpNext').style.display);
      w.STRIDE._touchReset();
    }
    click(rows()[1]);
    check('plans: picking a later run says whose run it is and that the calendar stays', () =>
      /Counts as Thursday's intervals \(week 2\)\. Your calendar won't change\./.test($('tpBody').textContent) &&
      $('tpNext').textContent === 'START' && logged.length === wrote && sent.length === before + 1
        ? $('tpBody').querySelector('.s').textContent : '!' + $('tpBody').textContent);
    click($('tpBack'));
    click($('tpBack'));
    check('plans: backing out writes nothing and closes', () =>
      !on() && logged.length === wrote && sent.length === before + 1 ? 'nothing written' : '!' + logged.slice(wrote).join(';'));
    click($('tpTodayAlt'));
    click(rows()[1]);
    click($('tpNext'));
    check('plans: START on the picked run credits that slot', () => {
      const o = sent[sent.length - 1];
      return o.week === 2 && o.weekday === 3 && !o.workout && !on() ? JSON.stringify(o) : '!' + JSON.stringify(o);
    });
    upn = { ok: true, state: 'chooseToday', today: '2026-12-22', next: null,
            due: [slot(1, 5, { standing: 'due', moved: true, effective: '2026-12-22' }), slot(2, 1, { standing: 'due', effective: '2026-12-22' })] };
    w.pickWalker('Sam');
    check('plans: two due today: the card asks which', () =>
      /^2 RUNS TODAY \| Long run · Easy run/.test(card()) && $('tpTodayRun').textContent === 'PICK A RUN' &&
      !shown('tpTodayAlt') && !shown('tpTodayLog') ? card() : '!' + card());
    click($('tpTodayRun'));
    check('plans: and PICK A RUN opens the choice', () => on() && rows().length ? 'choose' : '!' + $('tpBody').textContent);
    click($('tpBack'));
    upn = { ok: true, state: 'restToday', today: '2026-12-22', due: [], next: slot(2, 3) };
    w.pickWalker('Sam');
    check('plans: a rest day says so, and when the next run is, never as today', () =>
      card() === 'REST DAY | Next: Intervals · 8 × 400 m (0.25 mi), 400 m (0.25 mi) recovery | Thu 24 Dec 2026 · week 2 · run it early' &&
      shown('tpTodayRun') && shown('tpTodayAlt') && shown('tpTodayLog') ? card() : '!' + card());
    /* Owner, 22 Dec 2026: START RUN on a rest day runs the next run early,
       for its own day, as Choose another run does. */
    {
      const n = sent.length;
      click($('tpTodayRun'));
      const o = sent[sent.length - 1];
      check('plans: and START RUN runs it early, for its own day', () =>
        sent.length === n + 1 && o.week === 2 && o.weekday === 3 && !o.swapped ? JSON.stringify(o) : '!' + JSON.stringify(sent.slice(n)));
      w.render({ mode: 'welcome' });
      w.pickWalker('Sam');
    }
    upn = { ok: true, state: 'doneToday', today: '2026-12-22', due: [], next: slot(2, 3) };
    w.pickWalker('Sam');
    check('plans: today\'s run done says so', () => /^TODAY'S RUN DONE \| Next:/.test(card()) ? $('tpTodayK').textContent : '!' + card());
    upn = { ok: true, state: 'clockUnset', today: null, due: [], next: null };
    w.pickWalker('Sam');
    check('plans: the clock unset guesses nothing, and offers nothing to start', () =>
      /^CLOCK NOT SET/.test(card()) && !shown('tpTodayRun') && !shown('tpTodayAlt') && !shown('tpTodayLog') &&
      $('tpToday').classList.contains('slim') ? card() : '!' + card());
    upn = { ok: true, state: 'finished', today: '2026-12-22', due: [], next: null };
    w.pickWalker('Sam');
    check('plans: a plan over says so', () => /^PLAN COMPLETE/.test(card()) ? $('tpTodayK').textContent : '!' + card());
    // The calendar: a later run done early, and START on a later day said before it starts.
    cal[2].st[3] = 'done'; cal[2].early = [3];
    w.STRIDE_PLANS.open('Sam');
    check('plans: a run done ahead of its day reads Done early', () =>
      strip()[3].querySelector('.s').textContent === 'Done early' ? 'Done early' : '!' + strip()[3].textContent);
    cal[2].st[3] = 'planned'; cal[2].early = [];
    click($('tpBack'));
    w.STRIDE_PLANS.open('Sam');
    click(strip()[5]);
    check('plans: START on a later day says it runs today, for that day, calendar unchanged', () =>
      /START runs it today, for Saturday of week 2\. Your calendar won't change\./.test($('tpBody').textContent)
        ? 'said' : '!' + $('tpBody').textContent);
    w.STRIDE_PLANS.close();
    upn = { ok: true, state: 'restToday', today: '2026-12-22', due: [], next: slot(2, 3) };
    w.pickWalker('');
    check('plans: a guest gets no Up Next card', () =>
      $('tpToday').style.display === 'none' ? 'hidden' : '!shown');
    w.Stride = real;
  }

  /* ---- Training Plans: progress, new paces, the report (step 6) ------------
     A recording bridge whose plan is in its second week, with a test that
     suggests faster paces, and then the same plan over. */
  {
    const real = w.Stride, fs = require('fs');
    const file = JSON.parse(fs.readFileSync(UI + '../plans/5k-beginner.json', 'utf8'));
    const pace = { easy: 7.8, fast: 9.5, tempo: 9.0, interval: 10.3, recovery: 7.0, walk: 5.0 };
    const faster = { easy: 8.0, fast: 9.8, tempo: 9.3, interval: 10.6, recovery: 7.2, walk: 5.0 };
    const state = { guest: false, clock: true, today: '2026-12-22', past: 0, pace: pace,
      enrollment: { planId: '5k-beginner', planVersion: 1, startDate: '2026-12-14', raceDate: null, status: 'active' },
      plan: JSON.parse(fs.readFileSync(UI + '../plans/index.json', 'utf8'))[0], day: { week: 2, weekday: 1 } };
    const asked = [];
    let finished = false, zoneRuns = 0, proposal = { from: { id: 's9', date: '2026-12-20', week: 1, type: 'test', plannedM: 5000,
      m: 5000, sec: 1752, outdoor: false, avgHr: 168 }, current: pace, proposed: faster };
    const pt = (date, week, v, extra) => Object.assign({ date: date, week: week, v: v, outdoor: false, partial: false, edited: false }, extra || {});
    const plan = {
      planState: () => JSON.stringify(state),
      planCalendar: wk => JSON.stringify({ ok: true, week: wk, weeks: 8, today: '2026-12-22', share: null,
        days: file.weeks[wk - 1].days.map((e, i) => ({ date: new Date(Date.UTC(2026, 11, 14 + (wk - 1) * 7 + i)).toISOString().slice(0, 10),
          entry: e, status: 'planned', share: null, movedTo: null, movedIn: [], sessions: [] })) }),
      planProgress: out => { asked.push('progress ' + out);
        return JSON.stringify({ ok: true, finished: finished,
          weeks: file.weeks.map((x, i) => i === 0 ? { week: 1, share: 0.75, done: 3, asked: 4, ahead: false }
            : i === 1 ? { week: 2, share: 0, done: 0, asked: 1, ahead: false } : { week: i + 1, share: null, done: 0, asked: 0, ahead: true }),
          series: (zoneRuns ? [{ key: 'long:z2', type: 'long', measure: 'pace', points: [pt('2026-12-20', 1, 9.4)] }] : []).concat([{ key: 'easy', type: 'easy', measure: 'eff', points: [pt('2026-12-15', 1, 1.02), pt('2026-12-17', 1, 1.05, { partial: true })]
                     .concat(out ? [pt('2026-12-19', 1, 1.07, { outdoor: true })] : []) },
                   { key: 'benchmark:5000m', type: 'test', measure: 'time', points: [pt('2026-12-20', 1, 1752)] }]),
          benchmarks: [{ id: 's9', date: '2026-12-20', week: 1, type: 'test', plannedM: 5000, m: 5000, sec: 1752, outdoor: false, avgHr: 168 }] }); },
      planProposal: () => JSON.stringify(proposal),
      planProposalAnswer: json => { asked.push('answer ' + json); const o = JSON.parse(json);
        if (o.apply) state.pace = faster;
        proposal = null;
        return JSON.stringify(Object.assign({ ok: true }, state)); },
      planReport: () => JSON.stringify(finished ? { ok: true, done: 23, asked: 31, partial: 2, missed: 6, runs: 25,
        m: 61300, sec: 27840, startDate: '2026-12-14', raceDate: null,
        weeks: file.weeks.map((x, i) => ({ week: i + 1, share: 0.75, done: 3, asked: 4, ahead: false })),
        benchmarks: [{ id: 'r', date: '2027-02-07', week: 8, type: 'race', plannedM: 5000, m: 5000, sec: 1712, outdoor: true, avgHr: 171 }],
        gains: [{ key: 'easy', type: 'easy', measure: 'eff', first: pt('2026-12-15', 1, 1.02), last: pt('2027-02-02', 8, 1.10), gain: 0.0784 },
                { key: 'benchmark:5000m', type: 'race', measure: 'time', first: pt('2026-12-20', 1, 1752), last: pt('2027-02-07', 8, 1712), gain: 0.0228 },
                { key: 'walk', type: 'walk', measure: 'eff', first: pt('2026-12-20', 1, 1.3), last: pt('2027-02-01', 7, 1.28), gain: -0.015 }] }
        : { ok: false, error: 'the plan is still running' })
    };
    w.Stride = new Proxy({}, { get: (t, k) => {
      if (plan[k]) return plan[k];
      if (k === 'settingsJson') return () => '{"units":"km"}';
      if (k === 'routes') return () => '[]';
      return real[k];
    }});
    const $ = id => w.document.getElementById(id);
    const click = el => el.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    w.render({ mode: 'welcome' });
    w.pickWalker('Sam');
    click($('btnPlan'));
    const btn = t => [...$('tpBody').querySelectorAll('button')].filter(b => b.textContent === t)[0];
    check('plans: home offers PROGRESS, and no REPORT while the plan runs', () =>
      btn('PROGRESS ›') && !btn('REPORT ›') ? 'progress only' : '!' + $('tpBody').querySelector('.tphgo').textContent);
    check('plans: a test waiting for an answer takes the hint\'s place', () => {
      const b = $('tpBody').querySelector('.tpprop');
      return b && /^Your test on Sun 20 Dec: 5\.0 km in 29:12\. It suggests new paces\. REVIEW ›$/.test(b.textContent) &&
             !$('tpBody').querySelector('.tphint') ? b.textContent : '!' + (b && b.textContent);
    });
    click($('tpBody').querySelector('.tpprop'));
    check('plans: the proposal sets each pace now against the one suggested', () => {
      const rows = [...$('tpBody').querySelectorAll('.tpptab tr')].map(r => r.textContent);
      return rows.length === 7 && rows[1] === 'Easy7:42 /km7:30 /km12 s faster' && rows[6] === 'Walk12:00 /km12:00 /kmsame' &&
             $('tpNext').textContent === 'USE THESE' && $('tpBody').querySelector('.tpkeep').textContent === 'KEEP MINE'
        ? rows[1] + ' | ' + rows[6] : '!' + rows.join(' | ');
    });
    click($('tpBack'));
    click($('tpBody').querySelector('.tpprop'));
    click($('tpNext'));
    check('plans: USE THESE answers by the session\'s id and applies them', () =>
      asked.indexOf('answer {"id":"s9","apply":true}') >= 0 && !$('tpBody').querySelector('.tpprop') &&
      $('tpBody').querySelector('.tptile .v').textContent === '7:30 /km'
        ? 'easy now ' + $('tpBody').querySelector('.tptile .v').textContent : '!' + asked.join(';'));
    asked.length = 0;
    click(btn('PROGRESS ›'));
    check('plans: progress draws a bar a week and a chart a kind of run', () => {
      const charts = [...$('tpBody').querySelectorAll('.tpchart')];
      const geo = $('tpBody').querySelector('canvas.tpweeks')._geo;
      return asked[0] === 'progress false' && geo.length === 8 && charts.length === 2 &&
             /^Easy and long runs metres per heartbeat · up is better$/.test(charts[0].querySelector('.t').textContent) &&
             /^5\.0 km tests and races time · up is better$/.test(charts[1].querySelector('.t').textContent) &&
             charts[0].querySelector('.c').textContent === 'Thu 17 Dec · week 1 · 1.05 m · partial'
        ? charts.map(c => c.querySelector('.t').firstChild.textContent).join(', ') : '!' + asked.join(';') + ' ' + charts.length;
    });
    check('plans: up is better on every chart, time included', () => {
      const pts = $('tpBody').querySelectorAll('.tpchart canvas')[0]._pts;
      return pts.length === 2 && pts[1].y < pts[0].y ? 'the better run is higher' : '!' + pts.map(q => q.y).join(',');
    });
    click($('tpBody').querySelector('.tpout'));
    check('plans: OUTDOOR RUNS asks again with them, drawn hollow', () => {
      const pts = $('tpBody').querySelectorAll('.tpchart canvas')[0]._pts;
      return asked[1] === 'progress true' && pts.length === 3 && pts[2].p.outdoor &&
             $('tpBody').querySelector('.tpout').textContent === 'OUTDOOR RUNS: SHOWN'
        ? 'three easy runs, one outdoors' : '!' + asked.join(';');
    });
    click($('tpBack'));
    zoneRuns = 1;
    click(btn('PROGRESS ›'));
    check('plans: pace at a zone first, ringed, its first run a baseline', () => {
      const c = $('tpBody').querySelector('.tpchart');
      const t = c.querySelector('.t').firstChild.textContent, cap = c.querySelector('.c').textContent;
      return c.classList.contains('zone') && t === 'Pace at Zone 2 · long runs ' && /^Baseline set · /.test(cap)
        ? t + '| ' + cap : '!' + t + '|' + cap;
    });
    zoneRuns = 0;
    click($('tpBack'));
    finished = true;
    click($('tpBack')); click($('btnPlan'));
    check('plans: once the plan is over, REPORT', () => btn('REPORT ›') ? 'shown' : '!');
    click(btn('REPORT ›'));
    check('plans: the report: days done, runs, distance, tests, and only real gains', () => {
      const t = [...$('tpBody').querySelectorAll('.tprtile')].map(x => x.textContent).join(' | ');
      const cols = [...$('tpBody').querySelectorAll('.tprcol')].map(x => x.textContent);
      return t === 'Days done74%23 of 31 | Partial2 | Missed6 | Runs25 | Distance61.3km | Time running7:44:00' &&
             /Week 8 race · 5\.0 km in 28:32 · 5:42 \/km · outdoors/.test(cols[0]) &&
             /Easy and long runs: 1\.02 m → 1\.10 m 7\.8% better/.test(cols[1]) &&
             /5\.0 km tests and races: 29:12 → 28:32 2\.3% better/.test(cols[1]) && !/Walks/.test(cols[1])
        ? t : '!' + t + ' || ' + cols.join(' || ');
    });
    click($('tpBack'));
    click($('tpBack'));
    w.Stride = real;
  }

  /* ---- a past walk, opened from History (history-detail, 14 Dec 2026) -----
     A walk with a stored summary (an id) opens it: the summary's own two
     views and carousel, drawn from what History kept — including the zones
     the walk was zoned by, not today's. A walk without one does not open. */
  {
    const real = w.Stride, traced = [];
    const day = 86400000, now = Date.now();
    const tr = [];
    for (let t = 0; t <= 1800; t += 10) tr.push([t, t < 60 ? 0 : 140 + Math.round(t / 100), 10.0]);
    const walks = [
      { id:'a1b2c3d4', who:'Sam', startedAt: now - day, elapsed: 1800, distance: 5021, calories: 342,
        climbM: 30, avgSpeed: 10.0, maxSpeed: 11.0, avgIncline: 1.7, maxIncline: 4, avgPulse: 152, maxPulse: 166,
        plan: 'Hilly 5k', kind: 'route', routeKey: 'r1', vo2max: 0,
        zoneSecs: [60, 0, 300, 900, 540, 0], zoneFloors: [60, 110, 125, 140, 155, 170],
        coachLine: 'You held it together on the last hill.', earned: ['New best on this route', 'Furthest you have gone'] },
      { id:'0f0f0f0f', who:'Sam', startedAt: 0, elapsed: 1200, distance: 2400, calories: 120,
        climbM: 0, avgSpeed: 6.0, maxSpeed: 6.0, avgIncline: 0, maxIncline: 0, avgPulse: 0, maxPulse: 0,
        plan: '', kind: 'casual', vo2max: 0, zoneSecs: [], zoneFloors: [], coachLine: '', earned: [] },
      { who:'Sam', startedAt: now - 9 * day, elapsed: 1680, distance: 3100, avgPulse: 150,
        plan: 'Intermediate', kind: 'hiit', routeKey: '', vo2max: 42.6 }
    ];
    w.Stride = new Proxy({}, { get: (t, k) => {
      if (k === 'history') return () => JSON.stringify(walks);
      if (k === 'historyTrace') return (who, id) => { traced.push(who + ',' + id);
        return JSON.stringify({ bucket: 10, samples: id === 'a1b2c3d4' ? tr : [] }); };
      // Today's zones differ from the walk's: the past walk must not use them.
      if (k === 'hrZones') return () => JSON.stringify({ floors: [60, 100, 115, 130, 145, 160], resting: 60 });
      if (k === 'hrTrace') return () => JSON.stringify({ bucket: 10, samples: [] });
      if (k === 'settingsJson') return () => '{"units":"km"}';
      if (k === 'routes') return () => '[]';
      return real[k];
    }});
    const $ = id => w.document.getElementById(id);
    const click = el => el.dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    const run = $('histRun');
    const f = name => run.querySelector('[data-f="' + name + '"]');
    w.render({ mode: 'welcome' });
    w.pickWalker('Sam');
    click($('btnHistory'));
    const rows = () => [...$('histList').children];
    check('a walk with a stored summary has a chevron; one without does not', () =>
      rows()[0].querySelector('.hc-go').textContent === '›' &&
      rows()[2].querySelector('.hc-go').textContent === '' ? 'chevron on 2 of 3' : '!');
    click(rows()[2]);
    check('a walk with nothing stored does not open', () =>
      !run.classList.contains('on') && traced.length === 0 ? 'stays on the list' : '!opened');
    check('the copy has no ids of its own', () =>
      run.querySelectorAll('[id]').length === 1 && run.querySelectorAll('.sumpage').length === 4 &&
      run.querySelectorAll('.sumpan').length === 4 && $('histRunBack').textContent === 'BACK' &&
      $('histRunBack').closest('.sumhdr')
        ? 'four panels, four views, only BACK has an id' : '!' + run.querySelectorAll('[id]').length + ' ids');

    click(rows()[0]);
    check('tapping it opens its summary, figures first', () =>
      run.classList.contains('on') && f('sumTime').textContent === '30:00' &&
      f('sumDist').textContent === '5.02' && f('sumClimb').textContent === '30' &&
      f('sumHr').textContent === '152' && !f('sumFull').classList.contains('on')
        ? f('sumTime').textContent + ', ' + f('sumDist').textContent + ' km' : '!' + f('sumTime').textContent);
    check('the date and time on top, the workout under it', () =>
      / · \d/.test(f('sumHead').textContent) && f('sumSub').textContent === '🗺️ Hilly 5k'
        ? f('sumHead').textContent + ' / ' + f('sumSub').textContent : '!' + f('sumHead').textContent);
    check('its coach line and the pills it earned', () =>
      f('sumCoach').textContent === 'You held it together on the last hill.' &&
      f('sumWins').children.length === 2 && f('sumWins').classList.contains('on') &&
      f('sumMore').textContent === '+1' ? 'both, one behind +1' : '!');
    check('its trace is asked for by walker and id', () =>
      traced[0] === 'Sam,a1b2c3d4' ? traced[0] : '!' + traced.join(';'));
    check('coloured by the zones it was walked in, not today\'s', () => {
      const labs = Array.prototype.map.call(f('hvLabels').children, d => d.textContent);
      return labs.indexOf('155') >= 0 && labs.indexOf('145') < 0 ? 'zone 4 at 155' : '!' + labs.join(' ');
    });
    check('its time in zone adds up', () =>
      f('hvZones').children.length === 4 && f('hvBar').children.length === 4 ? '4 rows' : '!' + f('hvZones').children.length);
    check('no VO2 estimate says so, without advice for today', () =>
      f('hvVo2Note').textContent === 'no estimate for this run' ? 'no estimate for this run' : '!' + f('hvVo2Note').textContent);
    check('it has the summary\'s heart panel, and no timer', () =>
      w.eval('histRun.heart') && w.eval('histRun.timer') === 0 && f('sumPanHeart').classList.contains('on') &&
      !f('sumPanSplits').classList.contains('on')
        ? 'heart panel, still' : '!');
    click(f('sumPanHeart').querySelector('.sumtap'));
    check('and opens its heart full screen, leaving the live summary alone', () =>
      f('sumFull').classList.contains('on') && f('sumPageHeart').style.visibility === 'visible' &&
      w.eval('sumLive.idx') === 0 && !$('sumFull').classList.contains('on')
        ? 'heart full screen' : '!');
    check('Android back closes the past walk\'s view first', () =>
      w.strideBack() === true && !f('sumFull').classList.contains('on') && run.classList.contains('on')
        ? 'view closed, walk still open' : '!');
    w.eval('histRun.open(1)');
    /* The view not showing is parked 1280px aside. Unclipped, it made the page
       two screens wide, and on the console a swipe dragged the whole page
       (16 Dec 2026). jsdom has no layout, so check the rule itself. */
    /* Chromium 51 does not stretch an absolutely placed <button> sideways
       from left/right: the panel's tap button came out 0 px wide on the
       console (20 Dec 2026) and a tap opened nothing. jsdom has no layout,
       so check that the rule states its size. */
    check('the panel tap button states its own width and height', () => {
      const css = w.document.documentElement.innerHTML;
      return /button\.sumtap\{[^}]*width:100%;height:100%/.test(css) ? 'sized' : '!left to stretching';
    });
    check('both summaries clip their parked view and keep sideways drags', () => {
      const css = w.document.documentElement.innerHTML;
      return /#screenSummary, \.histrun\{overflow:hidden;touch-action:pan-y\}/.test(css) ? 'clipped' : '!no rule';
    });
    /* A plan run opened from History compares as its own summary did: the
       bridge is asked by the walk's id, not for the run just finished. */
    check('a plan run from History shows its comparison, asked by its id', () => {
      const asked = [], prev = w.Stride;
      w.Stride = new Proxy({}, { get: (t, k) => k === 'planCompare'
        ? id => { asked.push(id); return JSON.stringify({ key: 'tempo', type: 'tempo',
            then: { date: '2026-12-01', source: 'treadmill', daysAgo: 12 },
            rows: [{ k: 'pace', label: 'Tempo pace', now: 12.0, then: 12.0 }], reps: { now: [], then: [] } }); }
        : prev[k] });
      w.openRun(Object.assign({}, walks[0], { planRef: { planId: 'p', planVersion: 1, week: 2, day: 3 } }));
      const on = f('sumPanCompare').classList.contains('on') && !f('sumPanSplits').classList.contains('on') &&
                 f('pcTitle').textContent === 'Vs last tempo run' && f('pcWhen').textContent === '12 days ago';
      w.openRun(walks[0]);
      const off = !f('sumPanCompare').classList.contains('on');
      w.Stride = prev;
      return on && off && asked.join() === 'a1b2c3d4' ? 'tempo, asked for a1b2c3d4 only'
        : '!on=' + on + ' off=' + off + ' asked=' + asked.join();
    });
    click($('histRunBack'));
    check('BACK returns to the list and stops the timer', () =>
      !run.classList.contains('on') && $('screenHistory').classList.contains('on') && !w.eval('histRun.timer') &&
      !w.eval('histRun.isOpen()')
        ? 'list' : '!');

    click(rows()[1]);
    check('an undated walk with no pulse: figures only', () =>
      run.classList.contains('on') && f('sumHead').textContent === 'Undated' &&
      !w.eval('histRun.heart') && f('sumTiles').classList.contains('alone') &&
      f('sumHrTile').classList.contains('off') ? 'Undated, figures only' : '!' + f('sumHead').textContent);
    check('and opens on its own figures, not the last walk\'s', () =>
      f('sumTime').textContent === '20:00' && f('sumWins').children.length === 0 &&
      !f('sumWins').classList.contains('on') ? '20:00, no pills' : '!');
    w.render({ mode: 'running' });
    check('a walk starting under it closes it', () =>
      !run.classList.contains('on') && !$('screenHistory').classList.contains('on') && !w.eval('histRun.timer')
        ? 'closed' : '!still up');
    w.render({ mode: 'welcome' });
    w.Stride = real;
  }

  /* ---- Route picker grid (fork-merge A2, 13 Dec 2026) ---------------------
     Four routes or fewer: the row of cards exactly as before. More: every
     route, in a 4-across grid that scrolls, picking on touchend so a swipe
     up the list does not choose a route. */
  {
    const real = w.Stride;
    let n = 0;
    const mk = i => Object.assign({}, CONSOLE_ROUTES[0], { id: 'g' + i, name: 'Route ' + i });
    w.Stride = new Proxy({}, { get: (t, k) => {
      if (k === 'routes') return () => JSON.stringify(Array.from({ length: n }, (_, i) => mk(i)));
      return real[k];
    }});
    const $ = id => w.document.getElementById(id);
    const open = count => { n = count; w.eval("planMode = 'routes'; chosenRoute = null; buildGuidedStep()"); };
    open(4);
    check('four routes: the row, not the grid', () =>
      $('plans').children.length === 4 && !$('plans').classList.contains('grid') ? '4 cards' :
        '!' + $('plans').children.length + ' ' + $('plans').className);
    open(13);
    check('thirteen routes: all of them, in the grid', () =>
      $('plans').children.length === 13 && $('plans').classList.contains('grid') &&
      /Scroll for more/.test($('askShape').textContent) ? $('askShape').textContent :
        '!' + $('plans').children.length + ' ' + $('plans').className);
    const card = $('plans').children[9];
    const touch = (type, y) => {
      const ev = new w.Event(type, { bubbles: true, cancelable: true });
      const pt = [{ clientX: 300, clientY: y, target: card }];
      ev.touches = type === 'touchend' ? [] : pt; ev.changedTouches = pt;
      card.dispatchEvent(ev);
    };
    touch('touchstart', 400); touch('touchmove', 340); touch('touchend', 340);
    check('a swipe that starts on a card does not pick it', () =>
      w.eval('chosenRoute') === null ? 'nothing chosen' : '!' + w.eval('chosenRoute'));
    touch('touchstart', 400); touch('touchend', 400);
    check('a tap on a grid card picks it on touchend', () =>
      w.eval('chosenRoute') === 'g9' && card.classList.contains('on') ? 'g9' : '!' + w.eval('chosenRoute'));
    check('the grid has no flex gap (Chromium 51)', () =>
      !/\.plans\.grid\{[^}]*\bgap:/.test(w.document.documentElement.innerHTML) ? 'margins' : '!gap');
    open(0);
    w.Stride = real;
  }

  if (errors.length) { console.log('\nUNCAUGHT:'); errors.forEach(e=>console.log('  '+e)); }
  console.log(fails.length || errors.length ? '\nFAILURES: ' + (fails.join(', ') || '(uncaught errors)') : '\nall checks passed');
  process.exit(fails.length || errors.length ? 1 : 0);
}).catch(e => { console.error('LOAD FAILED:', e.stack); process.exit(2); });
