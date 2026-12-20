/* ===========================================================================
   STRIDE — Training Plans screens.
   ---------------------------------------------------------------------------
   Over the whole panel, like History: opened from step 2 for a walker with a
   profile. Guests are refused in Kotlin as well as here; a plan is weeks of
   remembering somebody, and a guest has not agreed to that.

   Views:
     home      the walker's plan, where they are in it, their paces
     distance  pick: 5K … marathon
     plan      pick: level, and the focus where a level has two plans
     dates     a Monday to start on, or a race day to count back from
     paces     a recent race seeds the paces; each is then the walker's to set
     day       one day of the week: what it asks for, and START / EDIT /
               MY WORKOUTS for a day on the belt
     swap      one of the walker's own HIIT workouts, run in a day's place

   Everything is in memory until START PLAN or SAVE PACES. Kotlin re-checks
   every figure (TrainingPlan.enroll / parseProfile); these screens only make
   the common mistakes hard to type.

   Speeds are km/h everywhere but on the screen. The units setting decides
   what is shown and what one step of a stepper is.
   =========================================================================== */
(function (global) {
  'use strict';

  var S = global.STRIDE;
  function $(id) { return document.getElementById(id); }
  function bridge() { return global.Stride || {}; }
  /* A bridge without the plan calls (an older stub, or a screenshot rig with
     its own) reads as "no plans", never as an exception on the welcome screen. */
  function call(name) {
    var b = bridge(), f = b[name];
    if (typeof f !== 'function') return null;
    try { return JSON.parse(f.apply(b, Array.prototype.slice.call(arguments, 1))); }
    catch (e) { return null; }
  }

  var MI = 1609.344;
  var DAY = 86400000;
  var DISTANCES = [
    { id: '5k', name: '5K' }, { id: '10k', name: '10K' }, { id: '15k-10mi', name: '15K / 10 mi' },
    { id: 'half', name: 'Half marathon' }, { id: 'marathon', name: 'Marathon' }
  ];
  var LEVELS = [
    { id: 'beginner', name: 'Beginner' }, { id: 'intermediate', name: 'Intermediate' },
    { id: 'advanced', name: 'Advanced' }
  ];
  var FOCUS = { speed: 'Speed', endurance: 'Endurance' };
  /* The race a pace profile is seeded from, with a time a newer runner might
     have run it in as the starting point of the stepper. */
  var RACES = [
    { m: MI, name: '1 MI', sec: 10 * 60 }, { m: 5000, name: '5K', sec: 32 * 60 },
    { m: 10000, name: '10K', sec: 67 * 60 }, { m: 21097.5, name: 'HALF', sec: 150 * 60 },
    { m: 42195, name: 'MARATHON', sec: 315 * 60 }
  ];
  var PACES = [
    { k: 'easy', name: 'Easy', hint: 'easy and long runs' },
    { k: 'fast', name: 'Fast', hint: 'fast days' },
    { k: 'tempo', name: 'Tempo', hint: 'the middle of a tempo run' },
    { k: 'interval', name: 'Intervals', hint: 'the work reps' },
    { k: 'recovery', name: 'Recovery', hint: 'between reps' },
    { k: 'walk', name: 'Walk', hint: 'walking days' }
  ];
  var DOW = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
  var DOW_LONG = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
  var MON = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  var AHEAD = 366;     // TrainingPlan.MAX_AHEAD_DAYS

  var open = false;
  var view = 'home';
  var st = {};         // planState from the bridge
  var index = [];
  var imperial = false;
  var pick = null;     // { distance, level, id }
  var dates = null;    // { mode, start, race }
  var race = null;     // { i, sec }
  var pace = null;     // km/h, being edited
  var paceOnly = false;
  var week = null;     // planWeek: { week, days } for the strip and the day view
  var dayAt = null;    // { week, weekday } of the day view
  var built = null;    // planDay for dayAt: { workout, warmupSec, plannedM }

  // --- calendar: epoch days, as TrainingPlan.kt counts them -----------------------

  function dayOf(iso) {
    var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso || '');
    return m ? Math.round(Date.UTC(+m[1], +m[2] - 1, +m[3]) / DAY) : null;
  }
  function isoOf(d) { return new Date(d * DAY).toISOString().slice(0, 10); }
  function weekday(d) { return ((d + 3) % 7 + 7) % 7; }
  function mondayOf(d) { return d - weekday(d); }
  function dateLabel(d, year) {
    var t = new Date(d * DAY);
    return DOW[weekday(d)] + ' ' + t.getUTCDate() + ' ' + MON[t.getUTCMonth()] + (year ? ' ' + t.getUTCFullYear() : '');
  }

  // --- labels ---------------------------------------------------------------------

  function distName(id) {
    for (var i = 0; i < DISTANCES.length; i++) if (DISTANCES[i].id === id) return DISTANCES[i].name;
    return id;
  }
  function levelName(e) {
    var l = LEVELS.filter(function (x) { return x.id === e.level; })[0];
    return (l ? l.name : e.level) + (e.focus ? ' (' + (FOCUS[e.focus] || e.focus) + ')' : '');
  }
  function planName(e) { return distName(e.distance) + ' · ' + levelName(e); }
  /* Rounded for a label only; the plan's own figure is never touched. */
  function longLabel(m) {
    return imperial ? (m / MI).toFixed(1) + ' mi' : (m / 1000).toFixed(1) + ' km';
  }
  function speedIn(kph) { return imperial ? kph / 1.609344 : kph; }
  function paceLabel(kph) {
    if (!(kph > 0)) return '—';
    var secPer = 3600 / speedIn(kph);
    return S.mmss(secPer) + (imperial ? ' /mi' : ' /km');
  }
  function speedLabel(kph) { return speedIn(kph).toFixed(1) + (imperial ? ' mph' : ' km/h'); }

  // --- opening and moving between views -------------------------------------------

  function load() {
    st = call('planState') || { guest: true };
    index = call('planIndex') || [];
    try { imperial = JSON.parse(bridge().settingsJson() || '{}').units === 'mi'; } catch (e) { imperial = false; }
  }

  function show(v) {
    view = v;
    $('tpMsg').textContent = '';
    render();
  }

  function render() {
    var body = $('tpBody');
    body.innerHTML = '';
    var steps = ['distance', 'plan', 'dates', 'paces'];
    var at = paceOnly ? -1 : steps.indexOf(view);
    $('tpSteps').innerHTML = at < 0 ? '' : ['Distance', 'Plan', 'Dates', 'Paces'].map(function (n, i) {
      return i === at ? '<b>' + n + '</b>' : n;
    }).join(' &nbsp;·&nbsp; ');
    $('tpAlt').style.display = 'none';
    $('tpNext').style.display = 'block';
    if (view === 'home') renderHome(body);
    else if (view === 'distance') renderDistance(body);
    else if (view === 'plan') renderPlan(body);
    else if (view === 'dates') renderDates(body);
    else if (view === 'day') renderDay(body);
    else if (view === 'swap') renderSwap(body);
    else renderPaces(body);
  }

  function el(tag, cls, html) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (html != null) e.innerHTML = html;
    return e;
  }

  // --- home -----------------------------------------------------------------------

  function renderHome(body) {
    $('tpNext').textContent = 'NEW PLAN →';
    if (st.guest) {
      body.appendChild(el('div', 'tpnone', 'Training plans are kept for people with a profile. ' +
        'Add yourself in Settings to start one.'));
      $('tpNext').style.display = 'none';
      return;
    }
    var e = st.enrollment, p = st.plan;
    if (!e || !p) {
      body.appendChild(el('div', 'tpnone', 'No plan yet. Pick a distance, a level and a start date: ' +
        'the console builds each day\'s run from it.'));
      $('tpNext').textContent = 'CHOOSE A PLAN →';
      return;
    }
    var start = dayOf(e.startDate), today = dayOf(st.today);
    var where;
    if (st.day) where = 'Week ' + st.day.week + ' of ' + p.weeks + ' · ' + DOW_LONG[st.day.weekday];
    else if (today != null && today < start) where = 'Starts ' + dateLabel(start, true);
    else where = 'Finished';
    var card = el('div', 'tphome');
    card.appendChild(el('div', 'n', S.esc(planName(p))));
    card.appendChild(el('div', 'w', S.esc(where)));
    card.appendChild(el('div', 'f', S.esc('Week 1 began ' + dateLabel(start, true) +
      (e.raceDate ? ' · race day ' + dateLabel(dayOf(e.raceDate), true) : ''))));
    if (!st.clock) card.appendChild(el('div', 'f', 'The console\'s clock is not set, so today is not known yet.'));
    body.appendChild(card);

    /* This week, or week 1 before the plan starts. A finished plan has no
       week to show. */
    var wk = st.day ? st.day.week : (today != null && today < start ? 1 : 0);
    week = wk ? call('planWeek', wk) : null;
    if (week && week.ok) body.appendChild(weekStrip(start, today));

    var tiles = el('div', 'tptiles');
    PACES.forEach(function (d) {
      var t = el('button', 'tptile');
      t.innerHTML = '<span class="k">' + d.name + '</span><span class="v">' +
        (st.pace ? paceLabel(st.pace[d.k]) : '—') + '</span>';
      S.tap(t, function () { editPaces(); });
      tiles.appendChild(t);
    });
    body.appendChild(tiles);
    body.appendChild(el('div', 'tphint', 'Tap a pace to change them.'));

    var alt = $('tpAlt');
    alt.style.display = 'block';
    alt.textContent = 'HOLD TO STOP PLAN';
  }

  // --- the week strip and a day ---------------------------------------------------

  var KIND = { rest: 'Rest', easy: 'Easy run', long: 'Long run', fast: 'Fast run', walk: 'Walk',
               interval: 'Intervals', tempo: 'Tempo', test: 'Test', race: 'Race',
               strength: 'Strength', crosstrain: 'Cross-training' };
  var SHORT = { easy: 'Easy', long: 'Long', fast: 'Fast', interval: 'Reps', crosstrain: 'Cross' };
  function onBelt(d) { return d && ['rest', 'strength', 'crosstrain'].indexOf(d.type) < 0; }
  function dist(m) { return S.formatDistance(m, imperial ? 'mi' : 'km'); }
  function amount(d, part) {
    return d[part + '_m'] != null ? dist(d[part + '_m']) : S.mmss(d[part + '_s']);
  }
  /* One line for a day, from the plan's own figures: rounded here, for
     reading, and nowhere else. */
  function describe(d) {
    var k = KIND[d.type] || d.type;
    if (d.type === 'interval') {
      return k + ' · ' + d.reps + ' × ' + amount(d, 'work') + ', ' + amount(d, 'recover') + ' recovery';
    }
    if (d.type === 'tempo') {
      return k + ' · ' + S.mmss(d.easy_s) + ' easy, ' + S.mmss(d.fast_s) + ' tempo, ' + S.mmss(d.cool_s) + ' easy';
    }
    if (d.distance_m != null) return k + ' · ' + dist(d.distance_m);
    if (d.duration_s != null) return k + ' · ' + S.mmss(d.duration_s);
    return k;
  }
  function brief(d) {
    // The strip's cell is narrow: a track rep's mile figure stays on the day.
    if (d.type === 'interval') return d.reps + ' × ' + amount(d, 'work').replace(/ \(.*\)$/, '');
    if (d.type === 'tempo') return S.mmss(d.fast_s);
    if (d.distance_m != null) return dist(d.distance_m).replace(/ \(.*\)$/, '');
    if (d.duration_s != null) return S.mmss(d.duration_s);
    return '';
  }

  function weekStrip(start, today) {
    var box = el('div', 'tpweek');
    week.days.forEach(function (d, i) {
      var date = start + (week.week - 1) * 7 + i;
      var cls = 'tpday' + (date === today ? ' on' : '') + (today != null && date < today ? ' past' : '') +
                (onBelt(d) ? '' : ' off');
      var b = el('button', cls);
      b.innerHTML = '<span class="d">' + DOW[i] + ' ' + new Date(date * DAY).getUTCDate() + '</span>' +
        '<span class="t">' + S.esc(SHORT[d.type] || KIND[d.type] || d.type) + '</span>' +
        '<span class="a">' + S.esc(brief(d)) + '</span>';
      S.tap(b, function () { openDay(week.week, i); });
      box.appendChild(b);
    });
    return box;
  }

  function openDay(w, i) {
    dayAt = { week: w, weekday: i };
    built = null;
    var d = week && week.week === w ? week.days[i] : null;
    if (onBelt(d)) {
      var r = call('planDay', w, i);
      built = r && r.ok ? r : null;
    }
    show('day');
  }

  function flatPhases(w) {
    var out = [];
    (w.items || []).forEach(function (it) {
      if (it.type === 'group') for (var r = 0; r < it.rounds; r++) out = out.concat(it.phases);
      else out.push(it);
    });
    return out;
  }
  function estSec(w) {
    return flatPhases(w).reduce(function (a, p) { return a + (p.m ? p.m / (p.kph / 3.6) : p.sec); }, 0);
  }

  function renderDay(body) {
    var d = week.days[dayAt.weekday];
    var start = dayOf(st.enrollment.startDate);
    var date = start + (dayAt.week - 1) * 7 + dayAt.weekday;
    var card = el('div', 'tpdaycard');
    card.appendChild(el('div', 'w', S.esc(DOW_LONG[dayAt.weekday] + ' ' + dateLabel(date).slice(4) +
      ' · week ' + dayAt.week)));
    card.appendChild(el('div', 'n', S.esc(describe(d))));
    if (d.note) card.appendChild(el('div', 's', S.esc(d.note)));
    if (built && built.workout) {
      var ph = flatPhases(built.workout), speeds = [];
      ph.forEach(function (p) { if (speeds.indexOf(p.kph) < 0) speeds.push(p.kph); });
      var parts = ['about ' + S.mmss(estSec(built.workout)) + ' after the warm-up',
                   speeds.map(speedLabel).join(' / ')];
      if (built.warmupSec > 0) parts.push('its first ' + S.mmss(built.warmupSec) + ' easy is the warm-up');
      card.appendChild(el('div', 'f', S.esc(parts.join(' · '))));
    } else if (onBelt(d)) {
      card.appendChild(el('div', 'f', 'Set your paces to run this day on the belt.'));
    } else {
      card.appendChild(el('div', 'f', 'Nothing to run on the belt today.'));
    }
    body.appendChild(card);
    $('tpNext').textContent = 'START';
    $('tpNext').style.display = built && built.workout ? 'block' : 'none';
    if (!(built && built.workout)) return;
    var acts = el('div', 'tpacts');
    var edit = el('button', 'tpact', 'EDIT');
    S.tap(edit, function () {
      if (typeof global.hiitEditPlanDay !== 'function') return;
      close();
      global.hiitEditPlanDay(built.workout, { week: dayAt.week, weekday: dayAt.weekday });
    });
    var mine = el('button', 'tpact', 'MY WORKOUTS');
    S.tap(mine, function () { show('swap'); });
    acts.appendChild(edit); acts.appendChild(mine);
    body.appendChild(acts);
    body.appendChild(el('div', 'tphint', 'EDIT changes this day only; save it there to keep a copy. ' +
      'MY WORKOUTS runs one of yours in its place.'));
  }

  function renderSwap(body) {
    var list = call('hiitList') || [];
    var date = dayOf(st.enrollment.startDate) + (dayAt.week - 1) * 7 + dayAt.weekday;
    $('tpSteps').textContent = 'Run one of your workouts in place of ' + dateLabel(date);
    var box = el('div', 'tpswap');
    list.forEach(function (w) {
      var c = el('button', 'tpplan');
      var m = flatPhases(w).some(function (p) { return !!p.m; });
      c.innerHTML = '<div class="n">' + S.esc(w.name) + '</div><div class="f">' +
        (m ? '≈' : '') + S.mmss(estSec(w)) + '</div>';
      S.tap(c, function () { runDay(w, true); });
      box.appendChild(c);
    });
    if (!list.length) box.appendChild(el('div', 'tpnone', 'No workouts of your own yet.'));
    body.appendChild(box);
    $('tpNext').style.display = 'none';
  }

  /* Starts the day: as built, edited, or one of the walker's own (swapped).
     The overlay goes first, because the age prompt (armWalk) is on the
     welcome screen beneath it; a refusal brings the day back to say why. */
  function runDay(workout, swapped) {
    var at = dayAt;
    var o = { week: at.week, weekday: at.weekday };
    if (workout) o.workout = workout;
    if (swapped) o.swapped = true;
    close();
    var go = function () {
      var r = call('choosePlanDay', JSON.stringify(o));
      if (!r || !r.ok) {
        reopen(at);
        $('tpMsg').textContent = 'Not started: ' + ((r && r.error) || 'the console did not answer');
      }
    };
    if (typeof global.armWalk === 'function') global.armWalk(go); else go();
  }

  /* Back to a day after the editor, or after a refusal. */
  function reopen(at) {
    open = true;
    $('screenPlan').classList.add('on');
    if (at && week && week.week === at.week) openDay(at.week, at.weekday);
    else show('home');
  }

  function editPaces() {
    paceOnly = true;
    pace = copy(st.pace);
    race = null;
    show('paces');
  }

  // --- distance -------------------------------------------------------------------

  function plansFor(distance, level) {
    return index.filter(function (e) {
      return e.distance === distance && (!level || e.level === level);
    });
  }

  function renderDistance(body) {
    $('tpNext').style.display = 'none';      // a card is the next step
    var box = el('div', 'tpcards');
    DISTANCES.forEach(function (d) {
      var n = plansFor(d.id).length;
      var c = el('button', 'tpcard' + (n ? '' : ' off'));
      c.innerHTML = '<span class="t">' + S.esc(d.name) + '</span><span class="h">' +
        (n ? n + (n === 1 ? ' plan' : ' plans') : 'coming') + '</span>';
      if (n) S.tap(c, function () {
        pick = { distance: d.id, level: null, id: null };
        var levels = LEVELS.filter(function (l) { return plansFor(d.id, l.id).length; });
        if (levels.length === 1) pick.level = levels[0].id;
        show('plan');
      });
      box.appendChild(c);
    });
    body.appendChild(box);
  }

  // --- level and focus ------------------------------------------------------------

  function renderPlan(body) {
    var chips = el('div', 'tpchips');
    LEVELS.forEach(function (l) {
      var has = plansFor(pick.distance, l.id).length > 0;
      var c = el('button', 'tpchip' + (pick.level === l.id ? ' on' : '') + (has ? '' : ' off'), l.name);
      if (has) S.tap(c, function () { pick.level = l.id; pick.id = null; render(); });
      chips.appendChild(c);
    });
    body.appendChild(chips);

    var list = pick.level ? plansFor(pick.distance, pick.level) : [];
    // One plan at a level is that level; the focus is a choice only where there are two.
    if (list.length === 1) pick.id = list[0].id;
    var cards = el('div', 'tpplans');
    list.forEach(function (e) {
      var c = el('button', 'tpplan' + (pick.id === e.id ? ' on' : ''));
      c.innerHTML = '<div class="n">' + S.esc(levelName(e)) + '</div>' +
        '<div class="f">' + e.weeks + ' weeks · ' + e.runsPerWeek + ' runs a week · longest ' +
        longLabel(e.longest) + '</div><div class="s">' + S.esc(e.summary) + '</div>';
      S.tap(c, function () { pick.id = e.id; render(); });
      cards.appendChild(c);
    });
    if (!pick.level) cards.appendChild(el('div', 'tpnone', 'Pick a level.'));
    body.appendChild(cards);
    $('tpNext').textContent = 'NEXT →';
    $('tpNext').style.display = pick.id ? 'block' : 'none';
  }

  function chosen() { return index.filter(function (e) { return e.id === pick.id; })[0]; }

  // --- dates ----------------------------------------------------------------------

  function firstDates() {
    var today = dayOf(st.today) || Math.round(Date.now() / DAY);
    var e = chosen();
    // The next Monday, or today when today is one: nobody starts a plan on
    // a day that has already gone.
    var start = weekday(today) === 0 ? today : mondayOf(today) + 7;
    dates = { mode: 'start', start: start, race: start + e.weeks * 7 - 1, today: today };
  }

  function weekOne() {
    var e = chosen();
    return dates.mode === 'start' ? dates.start : mondayOf(dates.race) - (e.weeks - 1) * 7;
  }

  function renderDates(body) {
    var e = chosen();
    var chips = el('div', 'tpchips');
    [['start', 'START ON A MONDAY'], ['race', 'COUNT BACK FROM A RACE']].forEach(function (m) {
      var c = el('button', 'tpchip wide' + (dates.mode === m[0] ? ' on' : ''), m[1]);
      S.tap(c, function () { dates.mode = m[0]; render(); });
      chips.appendChild(c);
    });
    body.appendChild(chips);

    var row = el('div', 'tpdate');
    var dn = el('button', 'agebtn', '&minus;'), up = el('button', 'agebtn', '+');
    var v = el('div', 'tpdv');
    row.appendChild(dn); row.appendChild(v); row.appendChild(up);
    body.appendChild(row);
    var note = el('div', 'tpnote');
    body.appendChild(note);

    var min, max;
    if (dates.mode === 'start') { min = mondayOf(dates.today); max = dates.today + AHEAD; }
    else { min = dates.today; max = dates.today + AHEAD + e.weeks * 7; }
    function paint() {
      var d = dates.mode === 'start' ? dates.start : dates.race;
      v.innerHTML = '<small>' + (dates.mode === 'start' ? 'Week 1 starts' : 'Race day') + '</small>' +
        dateLabel(d, true);
      var w1 = weekOne(), end = w1 + e.weeks * 7 - 1;
      var lines = ['Week 1 ' + (w1 < dates.today ? 'began ' : 'starts ') + dateLabel(w1, true) +
                   ' · week ' + e.weeks + ' ends ' + dateLabel(end, true)];
      if (w1 < dates.today) {
        lines.push('That joins the plan in week ' + (Math.floor((dates.today - w1) / 7) + 1) +
                   '. The weeks before it are shown as missed.');
      }
      note.innerHTML = lines.map(S.esc).join('<br>');
    }
    // A start date moves a week at a time, because a plan starts on a Monday;
    // a race date a day at a time, a week when held.
    var stepDays = dates.mode === 'start' ? [7, 7] : [1, 7];
    function move(n) {
      if (dates.mode === 'start') dates.start = Math.max(min, Math.min(max, dates.start + n));
      else dates.race = Math.max(min, Math.min(max, dates.race + n));
      paint();
    }
    S.stepper(dn, move, -stepDays[0], -stepDays[1]);
    S.stepper(up, move, stepDays[0], stepDays[1]);
    paint();
    $('tpNext').textContent = 'NEXT →';
  }

  // --- paces ----------------------------------------------------------------------

  function copy(o) { return o ? JSON.parse(JSON.stringify(o)) : null; }

  function seed() {
    var r = call('planSeed', RACES[race.i].m, race.sec);
    if (r && r.ok) { pace = r.pace; return true; }
    $('tpMsg').textContent = r && r.error ? r.error : 'that race time is out of range';
    return false;
  }

  function renderPaces(body) {
    var left = el('div', 'tprace'), right = el('div', 'tppaces');
    body.appendChild(left); body.appendChild(right);

    left.appendChild(el('div', 'k', paceOnly ? 'Or start again from a race' : 'A recent race'));
    var chips = el('div', 'tprchips');
    RACES.forEach(function (r, i) {
      var c = el('button', 'tprchip' + (race && race.i === i ? ' on' : ''), r.name);
      S.tap(c, function () {
        race = { i: i, sec: r.sec };
        seed();
        render();
      });
      chips.appendChild(c);
    });
    left.appendChild(chips);
    if (race) {
      var t = el('div', 'tptime');
      var vals = el('div', 'tptv');
      var paintTime = function () { vals.innerHTML = '<small>finish time</small>' + S.mmss(race.sec); };
      [['min', 60, 300], ['sec', 5, 15]].forEach(function (u) {
        var cell = el('div', 'tpcell');
        var dn = el('button', 'tpsm', '&minus;'), up = el('button', 'tpsm', '+');
        cell.appendChild(dn); cell.appendChild(el('div', 'u', u[0])); cell.appendChild(up);
        function move(n) {
          race.sec = Math.max(60, Math.min(8 * 3600, race.sec + n));
          paintTime();
          if (seed()) paintRows();
        }
        S.stepper(dn, move, -u[1], -u[2]);
        S.stepper(up, move, u[1], u[2]);
        t.appendChild(cell);
      });
      left.appendChild(vals);
      left.appendChild(t);
      paintTime();
    } else {
      left.appendChild(el('div', 'tphint', paceOnly
        ? 'Pick a distance to work the paces out again from a race time.'
        : 'Pick the distance of a race you ran recently. Its time sets your paces.'));
    }

    var rows = [];
    PACES.forEach(function (d) {
      var row = el('div', 'tpprow');
      var dn = el('button', 'tpsm', '&minus;'), up = el('button', 'tpsm', '+');
      var v = el('div', 'v');
      row.appendChild(el('div', 'k', d.name + '<small>' + d.hint + '</small>'));
      row.appendChild(dn); row.appendChild(v); row.appendChild(up);
      // One step is 0.1 of the unit shown, so the figure on screen moves
      // cleanly; km/h is what is kept.
      function move(n) {
        if (!pace) return;
        var shown = Math.round(speedIn(pace[d.k]) * 10) / 10 + n;
        shown = Math.max(1.0, Math.min(imperial ? 18.6 : 30, shown));
        pace[d.k] = imperial ? shown * 1.609344 : shown;
        paintRows();
      }
      S.stepper(dn, move, -0.1, -0.5);
      S.stepper(up, move, 0.1, 0.5);
      rows.push({ d: d, v: v });
      right.appendChild(row);
    });
    function paintRows() {
      rows.forEach(function (r) {
        r.v.innerHTML = pace ? paceLabel(pace[r.d.k]) + '<small>' + speedLabel(pace[r.d.k]) + '</small>' : '—';
      });
    }
    paintRows();
    $('tpNext').textContent = paceOnly ? 'SAVE PACES' : 'START PLAN';
    $('tpNext').style.display = pace ? 'block' : 'none';
  }

  // --- actions --------------------------------------------------------------------

  function next() {
    if (view === 'day') { if (built && built.workout) runDay(null, false); return; }
    if (view === 'home') {
      paceOnly = false;
      pick = null;
      show('distance');
    } else if (view === 'plan') {
      if (!pick.id) return;
      firstDates();
      show('dates');
    } else if (view === 'dates') {
      if (!pace && st.pace) pace = copy(st.pace);   // a second plan keeps the paces already set
      show('paces');
    } else if (view === 'paces') {
      if (!pace) return;
      var r;
      if (paceOnly) {
        r = call('planSavePace', JSON.stringify(pace));
      } else {
        var o = { planId: pick.id, pace: pace };
        if (dates.mode === 'start') o.startDate = isoOf(dates.start);
        else o.raceDate = isoOf(dates.race);
        r = call('planEnroll', JSON.stringify(o));
      }
      if (!r || !r.ok) { $('tpMsg').textContent = (r && r.error) || 'not saved'; return; }
      st = r;
      paceOnly = false;
      show('home');
    }
  }

  function back() {
    if (view === 'day') { show('home'); return; }
    if (view === 'swap') { show('day'); return; }
    if (view === 'home' || (view === 'distance' && !(st.enrollment && st.plan))) { close(); return; }
    if (paceOnly && view === 'paces') { paceOnly = false; show('home'); return; }
    var order = ['home', 'distance', 'plan', 'dates', 'paces'];
    show(order[order.indexOf(view) - 1]);
  }

  function stopPlan() {
    var r = call('planStop');
    if (r) st = r;
    show('home');
  }

  function openFor(walker, opts) {
    load();
    pick = null; dates = null; race = null; pace = null; paceOnly = false; week = null; dayAt = null;
    $('tpTitle').textContent = 'Training plan';
    $('tpSub').textContent = walker || '';
    open = true;
    $('screenPlan').classList.add('on');
    var want = opts && opts.view;
    // Somebody with no plan has nothing to see on home but a button to pick one.
    if (st.guest) show('home');
    else if (want === 'distance' || !(st.enrollment && st.plan)) show('distance');
    else show('home');
  }

  function close() {
    open = false;
    $('screenPlan').classList.remove('on');
  }

  var wired = false;
  function wire() {
    if (wired) return;
    wired = true;
    S.tap($('tpBack'), back);
    S.tap($('tpNext'), next);
    S.hold($('tpAlt'), 1500, stopPlan, function (p) {
      $('tpAlt').style.backgroundSize = Math.round(p * 100) + '% 100%';
    });
  }

  global.STRIDE_PLANS = {
    open: function (walker, opts) { wire(); openFor(walker, opts); },
    close: close,
    isOpen: function () { return open; },
    reopen: function (at) { wire(); load(); reopen(at); },
    back: back,
    // For tools/uitest: the arithmetic the screens and Kotlin must agree on.
    _dayOf: dayOf, _isoOf: isoOf, _weekday: weekday
  };
})(this);
