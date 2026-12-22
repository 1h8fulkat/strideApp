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
     choose    Choose another run: today's, the week ahead, this week's missed
     chooseGo  one picked: whose run it counts as, then START (nothing written before)
     move      a run day put on another date, today or later
     outdoor   a run done away from the treadmill, typed in
     progress  the plan so far: each week kept, and each kind of run over time
     proposal  new paces from the latest whole test or race, to take or leave
     report    the plan from end to end, once it is over

   Up Next on step 2 (upNextCard) is not a view: a card on the welcome
   screen, from Kotlin's PlanSchedule via planUpNext.

   The week strip on home is the plan's calendar: each day's status from
   Kotlin (TrainingPlan.dayStatus), the week's share done, and ‹ › to page
   through the weeks.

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
  var week = null;     // planCalendar: { week, weeks, share, days } for the strip and the day view
  var weekShown = 0;   // the week the strip is on; 0 until home picks one
  var dayAt = null;    // { week, weekday } of the day view
  var built = null;    // planDay for dayAt: { workout, warmupSec, plannedM }
  var prog = null;     // planProgress, for the progress view
  var withOutdoor = false;
  var prop = null;     // planProposal: { from, current, proposed }, or null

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
    else if (view === 'choose') renderChoose(body);
    else if (view === 'chooseGo') renderChooseGo(body);
    else if (view === 'move') renderMove(body);
    else if (view === 'outdoor') renderOutdoor(body);
    else if (view === 'progress') renderProgress(body);
    else if (view === 'proposal') renderProposal(body);
    else if (view === 'report') renderReport(body);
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
    /* The plan so far, and once it is over, its report. Kotlin says when
       it is over (PlanProgress.finished): the race run whole is enough. */
    var go = el('div', 'tphgo');
    var pb = el('button', 'tphbtn', 'PROGRESS ›');
    S.tap(pb, function () { openProgress(); });
    go.appendChild(pb);
    var over = call('planProgress', false);
    if (over && over.finished) {
      var rb = el('button', 'tphbtn on', 'REPORT ›');
      S.tap(rb, function () { show('report'); });
      go.appendChild(rb);
    }
    card.appendChild(go);
    body.appendChild(card);

    /* This week; week 1 before the plan starts, the last once it is over.
       Kept while paging, so coming back from a day lands on its week. */
    if (!weekShown) weekShown = st.day ? st.day.week : (today != null && today < start ? 1 : p.weeks);
    week = call('planCalendar', weekShown);
    if (week && week.ok) {
      body.appendChild(weekHead());
      body.appendChild(weekStrip());
    }

    var tiles = el('div', 'tptiles');
    PACES.forEach(function (d) {
      var t = el('button', 'tptile');
      t.innerHTML = '<span class="k">' + d.name + '</span><span class="v">' +
        (st.pace ? paceLabel(st.pace[d.k]) : '—') + '</span>';
      S.tap(t, function () { editPaces(); });
      tiles.appendChild(t);
    });
    body.appendChild(tiles);
    prop = call('planProposal');
    if (prop && prop.from) {
      var f = prop.from;
      var pr = el('button', 'tpprop', S.esc('Your ' + benchName(f) + ' on ' + dateLabel(dayOf(f.date)) + ': ' +
        bare(f.m) + ' in ' + S.mmss(f.sec) + '. It suggests new paces.') + ' <b>REVIEW ›</b>');
      S.tap(pr, function () { show('proposal'); });
      body.appendChild(pr);
    } else {
      body.appendChild(el('div', 'tphint', 'Tap a pace to change them.'));
    }

    var alt = $('tpAlt');
    alt.style.display = 'block';
    alt.textContent = 'HOLD TO STOP PLAN';
  }

  // --- the week strip and a day ---------------------------------------------------

  var KIND = { rest: 'Rest', easy: 'Easy run', long: 'Long run', fast: 'Fast run', walk: 'Walk',
               interval: 'Intervals', tempo: 'Tempo', test: 'Test', race: 'Race',
               strength: 'Strength', crosstrain: 'Cross-training' };
  var SHORT = { easy: 'Easy', long: 'Long', fast: 'Fast', interval: 'Reps', crosstrain: 'Cross' };
  /* What a day's status reads as on the strip, and on the day. */
  var STATUS = { done: 'Done', partial: 'Partial', moved: 'Moved', skipped: 'Missed', today: 'Today',
                 planned: '', rest: '' };
  /* A hill day is intervals with a climbing rep (work_grade, owner 20 Dec
     2026: 5%). It says so everywhere a day is named, or it reads as flat reps. */
  function hilly(d) { return !!d && d.type === 'interval' && d.work_grade > 0; }
  function onBelt(d) { return !!d && !!d.type && ['rest', 'strength', 'crosstrain'].indexOf(d.type) < 0; }
  function checkable(d) { return !!d && (d.type === 'strength' || d.type === 'crosstrain'); }
  function dist(m) { return S.formatDistance(m, imperial ? 'mi' : 'km'); }
  function bare(m) { return dist(m).replace(/ \(.*\)$/, ''); }
  function amount(d, part) {
    return d[part + '_m'] != null ? dist(d[part + '_m']) : S.mmss(d[part + '_s']);
  }
  /* One line for a day, from the plan's own figures: rounded here, for
     reading, and nowhere else. */
  function describe(d) {
    var k = hilly(d) ? 'Hill reps' : (KIND[d.type] || d.type);
    if (d.type === 'interval') {
      return k + ' · ' + d.reps + ' × ' + amount(d, 'work') + (d.work_grade > 0 ? ' at ' + d.work_grade + '% incline' : '') +
        ', ' + amount(d, 'recover') + ' recovery';
    }
    // Built as a smooth rise to a short peak and back (PlanWorkout.tempoParts),
    // so the plan's three blocks are not what is run: only the length is.
    if (d.type === 'tempo') {
      return k + ' · ' + S.mmss(d.easy_s + d.fast_s + d.cool_s) + ', building to tempo pace and easing off';
    }
    if (d.distance_m != null) return k + ' · ' + dist(d.distance_m);
    if (d.duration_s != null) return k + ' · ' + S.mmss(d.duration_s);
    return k;
  }
  function brief(d) {
    // The strip's cell is narrow: a track rep's mile figure stays on the day.
    if (d.type === 'interval') return d.reps + ' × ' + amount(d, 'work').replace(/ \(.*\)$/, '');
    if (d.type === 'tempo') return S.mmss(d.easy_s + d.fast_s + d.cool_s);
    if (d.distance_m != null) return bare(d.distance_m);
    if (d.duration_s != null) return S.mmss(d.duration_s);
    return '';
  }
  function pct(x) { return Math.round(x * 100) + '%'; }
  /* A day's status as it reads under the day: a partial run with its share. */
  function statusWord(day) {
    if (day.status === 'done' && day.early) return 'Done early';
    if (day.status === 'partial' && day.share != null) return 'Partial ' + pct(day.share);
    if (day.status === 'moved' && day.movedTo) return 'Moved → ' + DOW[weekday(dayOf(day.movedTo))];
    return STATUS[day.status] || '';
  }

  function weekHead() {
    var head = el('div', 'tpwhead');
    var prev = el('button', 'tpsm', '‹'), next = el('button', 'tpsm', '›');
    if (week.week <= 1) prev.className += ' off';
    if (week.week >= week.weeks) next.className += ' off';
    S.tap(prev, function () { if (weekShown > 1) { weekShown--; render(); } });
    S.tap(next, function () { if (weekShown < week.weeks) { weekShown++; render(); } });
    head.appendChild(prev);
    head.appendChild(el('div', 'l', 'Week ' + week.week + ' of ' + week.weeks +
      (week.share != null ? ' · <b>' + pct(week.share) + '</b> done' : '')));
    head.appendChild(next);
    return head;
  }

  function weekStrip() {
    var box = el('div', 'tpweek');
    week.days.forEach(function (day, i) {
      var d = day.entry, date = dayOf(day.date);
      var cls = 'tpday st-' + day.status + (day.status === 'today' || date === dayOf(st.today) ? ' on' : '') +
                (onBelt(d) || checkable(d) ? '' : ' off');
      var b = el('button', cls);
      b.innerHTML = '<span class="d">' + DOW[i] + ' ' + new Date(date * DAY).getUTCDate() + '</span>' +
        '<span class="t">' + S.esc(hilly(d) ? 'Hills' : (SHORT[d.type] || KIND[d.type] || d.type)) + '</span>' +
        '<span class="a">' + S.esc(brief(d)) + '</span>' +
        '<span class="s">' + S.esc(statusWord(day)) + (day.movedIn.length ? ' <i>+' + day.movedIn.length + '</i>' : '') +
        '</span>';
      S.tap(b, function () { openDay(week.week, i); });
      box.appendChild(b);
    });
    return box;
  }

  /* Opens a day, loading its week first when it is not the one on show (a
     run moved in from another week). */
  function openDay(w, i) {
    if (!week || week.week !== w) {
      var c = call('planCalendar', w);
      if (!c || !c.ok) return;
      week = c; weekShown = w;
    }
    dayAt = { week: w, weekday: i };
    built = null;
    var d = week.days[i].entry;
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
  var SOURCE = { treadmill: 'on the treadmill', outdoor_manual: 'outdoors', outdoor_import: 'outdoors',
                 check_off: 'ticked off' };
  function sessionLine(x) {
    var bits = [x.status === 'done' ? 'Done' : 'Partial' + (x.share != null ? ' ' + pct(x.share) : ''),
                dateLabel(dayOf(x.date)), SOURCE[x.source] || x.source];
    if (x.m != null && x.sec != null) bits.push(bare(x.m) + ' in ' + S.mmss(x.sec));
    if (x.avgHr != null) bits.push(x.avgHr + ' bpm');
    if (x.effort != null) bits.push('effort ' + x.effort);
    if (x.edited) bits.push('edited');
    if (x.swapped) bits.push('your own workout');
    return bits.join(' · ') + (x.notes ? ' — ' + x.notes : '');
  }

  function renderDay(body) {
    var day = week.days[dayAt.weekday], d = day.entry;
    var date = dayOf(day.date), today = dayOf(st.today);
    var card = el('div', 'tpdaycard');
    var word = statusWord(day);
    card.appendChild(el('div', 'w', S.esc(DOW_LONG[dayAt.weekday] + ' ' + dateLabel(date).slice(4) +
      ' · week ' + dayAt.week) + (word ? ' · <b>' + S.esc(word) + '</b>' : '')));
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
    } else if (!checkable(d)) {
      card.appendChild(el('div', 'f', 'Nothing to run today.'));
    }
    // START here on any other day is that day's run, done today: said
    // before it starts, as Choose another run says it.
    if (built && built.workout && today != null && day.status !== 'done') {
      var eff = dayOf(day.movedTo || day.date);
      if (eff !== today) card.appendChild(el('div', 'x', S.esc('START runs it today, for ' + DOW_LONG[dayAt.weekday] +
        ' of week ' + dayAt.week + '. Your calendar won\'t change.')));
    }
    day.sessions.forEach(function (x) { card.appendChild(el('div', 'x', S.esc(sessionLine(x)))); });
    body.appendChild(card);

    day.movedIn.forEach(function (m) {
      var b = el('button', 'tpmoved', 'Moved here: ' + DOW_LONG[m.weekday] + ' of week ' + m.week +
        ' · ' + S.esc(KIND[m.type] || m.type) + ' ›');
      S.tap(b, function () { openDay(m.week, m.weekday); });
      body.appendChild(b);
    });

    $('tpNext').textContent = 'START';
    $('tpNext').style.display = built && built.workout ? 'block' : 'none';
    var acts = el('div', 'tpacts');
    function act(label, fn) { var b = el('button', 'tpact', label); S.tap(b, fn); acts.appendChild(b); return b; }
    if (built && built.workout) {
      act('EDIT WORKOUT', function () {
        if (typeof global.hiitEditPlanDay !== 'function') return;
        close();
        global.hiitEditPlanDay(built.workout, { week: dayAt.week, weekday: dayAt.weekday });
      });
      act('USE ONE OF MY WORKOUTS', function () { show('swap'); });
    }
    if (onBelt(d)) {
      // A run can be logged on its own day or later, never ahead of it.
      if (today != null && date <= today) act('LOG OUTDOOR', function () { openOutdoor(); });
      var last = dayOf(st.enrollment.startDate) + week.weeks * 7 - 1;
      if (today != null && day.status !== 'done' && last >= today) {
        act('MOVE', function () { openMove(); });
      }
      if (lastMove && lastMove.week === dayAt.week && lastMove.weekday === dayAt.weekday && day.status === 'moved') {
        act('UNDO MOVE', function () { undoMove(); });
      }
    }
    if (checkable(d) && today != null && date <= today && day.status !== 'done') {
      act('CHECK OFF', function () { checkOff(); });
    }
    // Five across (UNDO MOVE showing) only fit 1280 a little narrower.
    if (acts.children.length >= 5) acts.className += ' many';
    if (acts.firstChild) body.appendChild(acts);
  }

  function checkOff() {
    var at = dayAt;
    var save = function (notes) {
      var r = call('planCheckOff', JSON.stringify({ week: at.week, weekday: at.weekday, notes: notes || '' }));
      if (!r || !r.ok) { $('tpMsg').textContent = (r && r.error) || 'not saved'; return; }
      week = null;
      openDay(at.week, at.weekday);
    };
    // A note is optional: the keyboard, where there is one, can be closed empty.
    if (typeof global.openKb === 'function') global.openKb('A note (optional)', '', 200, save);
    else save('');
  }

  // --- moving a day ---------------------------------------------------------------

  /* Moving a run to another day: a week of days to tap, paged by week, the
     destination previewed before MOVE. It still counts as the day it was
     planned for. A day that already has a run to do is refused, not
     swapped (Kotlin says so too: PlanSchedule.occupant), and the run's
     own day is always free to go back to. */
  var moveTo = null;       // the day picked, an epoch day, or null
  var moveWeek = 0;        // the week the grid is on
  var lastMove = null;     // { id, week, weekday } of the move just saved, for UNDO

  function openMove() {
    var today = dayOf(st.today), start = dayOf(st.enrollment.startDate);
    moveTo = null;
    moveWeek = Math.max(dayAt.week, Math.floor((today - start) / 7) + 1);
    show('move');
  }
  /* Why a day can't take the run, or '' when it can. [week] is the run's
     own week (the day view's), so its own day and where it is now are known. */
  function moveBlock(cd, at, today, last) {
    var date = dayOf(cd.date), mine = week.days[at.weekday];
    var own = cd.date === mine.date;
    if (date < today) return 'gone';
    if (date > last) return 'after the plan';
    if (mine.movedTo ? mine.movedTo === cd.date : own) return 'it is here';
    if (own) return '';                  // back to its own day
    if (cd.movedIn.length) return 'has a run';
    if (onBelt(cd.entry) && ['done', 'moved'].indexOf(cd.status) < 0) return 'has a run';
    return '';
  }
  function renderMove(body) {
    var day = week.days[dayAt.weekday], at = dayAt;
    var start = dayOf(st.enrollment.startDate), last = start + week.weeks * 7 - 1, today = dayOf(st.today);
    var first = Math.floor((today - start) / 7) + 1;
    var what = DOW_LONG[at.weekday] + '\'s ' + kindLow(day.entry);
    $('tpSteps').textContent = 'Move ' + what + ' to';
    var c = call('planCalendar', moveWeek);
    if (!c || !c.ok) { body.appendChild(el('div', 'tpnone', 'That week could not be read.')); return; }
    var head = el('div', 'tpwhead');
    var prev = el('button', 'tpsm', '‹'), nextB = el('button', 'tpsm', '›');
    if (moveWeek <= Math.max(1, first)) prev.className += ' off';
    if (moveWeek >= c.weeks) nextB.className += ' off';
    S.tap(prev, function () { if (moveWeek > Math.max(1, first)) { moveWeek--; render(); } });
    S.tap(nextB, function () { if (moveWeek < c.weeks) { moveWeek++; render(); } });
    head.appendChild(prev);
    head.appendChild(el('div', 'l', 'Week ' + moveWeek + ' of ' + c.weeks));
    head.appendChild(nextB);
    body.appendChild(head);
    var box = el('div', 'tpweek tpmove');
    c.days.forEach(function (cd, i) {
      var date = dayOf(cd.date), why = moveBlock(cd, at, today, last), d = cd.entry;
      var b = el('button', 'tpday' + (why ? ' off' : '') + (moveTo === date ? ' on' : ''));
      b.innerHTML = '<span class="d">' + DOW[i] + ' ' + new Date(date * DAY).getUTCDate() + '</span>' +
        '<span class="t">' + S.esc(d.type ? (hilly(d) ? 'Hills' : (SHORT[d.type] || KIND[d.type] || d.type)) : '') + '</span>' +
        '<span class="a">' + S.esc(d.type ? brief(d) : '') + '</span>' +
        '<span class="s">' + S.esc(why) + '</span>';
      if (!why) S.tap(b, function () { moveTo = date; render(); });
      box.appendChild(b);
    });
    body.appendChild(box);
    var note = el('div', 'tpnote');
    if (moveTo == null) note.textContent = 'Pick a day. A day that already has a run to do can\'t take this one.';
    else if (moveTo === dayOf(day.date)) note.textContent = dateLabel(moveTo, true) + ': back on its own day.';
    else note.textContent = dateLabel(moveTo, true) + ' · week ' + (Math.floor((moveTo - start) / 7) + 1) +
      '. It still counts as ' + what + ' (week ' + at.week + ').';
    body.appendChild(note);
    $('tpNext').textContent = 'MOVE';
    $('tpNext').style.display = moveTo == null ? 'none' : 'block';
  }
  function saveMove() {
    var at = dayAt;
    if (moveTo == null) return;
    var r = call('planMove', JSON.stringify({ week: at.week, weekday: at.weekday, date: isoOf(moveTo) }));
    if (!r || !r.ok) { $('tpMsg').textContent = (r && r.error) || 'not moved'; return; }
    lastMove = r.moveId ? { id: r.moveId, week: at.week, weekday: at.weekday } : null;
    week = null;
    openDay(at.week, at.weekday);
  }
  /* Undo the move just made, while it is still the last thing logged for
     the day (Kotlin checks: PlanSchedule.canUndo). */
  function undoMove() {
    var at = dayAt, m = lastMove;
    if (!m) return;
    var r = call('planMoveUndo', JSON.stringify({ week: m.week, weekday: m.weekday, moveId: m.id }));
    lastMove = null;
    week = null;
    openDay(at.week, at.weekday);
    if (!r || !r.ok) $('tpMsg').textContent = (r && r.error) || 'not undone';
  }

  // --- an outdoor run -------------------------------------------------------------

  var od = null;   // the form: { date, m, sec, hr, effort, reps[], tempo, notes, rep }
  function openOutdoor() {
    var d = week.days[dayAt.weekday].entry;
    var pl = built && built.planned;
    od = {
      // The plan day, unless that is still ahead: a run is logged once run.
      // (where it falls now: a moved run's new day, not its old one).
      date: Math.min(dayOf(st.today), dayOf(week.days[dayAt.weekday].movedTo || week.days[dayAt.weekday].date)),
      // Prefilled with the day's targets, which are the likeliest answers.
      m: pl && pl.m > 0 ? pl.m : 5000, sec: pl && pl.sec > 0 ? Math.round(pl.sec) : 1800,
      hr: null, effort: null, tempo: d.type === 'tempo' ? d.fast_s : null, tempoSet: false,
      reps: [],
      rep: 0, notes: '', type: d.type, repWork: d.type === 'interval' ? (d.work_s || null) : null
    };
    if (d.type === 'interval') for (var i = 0; i < d.reps; i++) od.reps[i] = null;
    show('outdoor');
  }

  function renderOutdoor(body) {
    var left = el('div', 'tpodl'), right = el('div', 'tpodr');
    body.appendChild(left); body.appendChild(right);
    var start = dayOf(st.enrollment.startDate), today = dayOf(st.today);
    $('tpSteps').textContent = 'An outdoor run for ' + DOW_LONG[dayAt.weekday] + ' of week ' + dayAt.week;
    var u = imperial ? MI : 1000;
    var paints = [];
    function row(parent, label, hint, paint, fine, coarse, move) {
      var r = el('div', 'tpprow');
      var dn = el('button', 'tpsm', '&minus;'), up = el('button', 'tpsm', '+');
      var v = el('div', 'v');
      r.appendChild(el('div', 'k', label + (hint ? '<small>' + hint + '</small>' : '')));
      r.appendChild(dn); r.appendChild(v); r.appendChild(up);
      S.stepper(dn, function (n) { move(n); paintAll(); }, -fine, -coarse);
      S.stepper(up, function (n) { move(n); paintAll(); }, fine, coarse);
      paints.push(function () { v.innerHTML = paint(); });
      parent.appendChild(r);
    }
    row(left, 'Date', '', function () { return dateLabel(od.date); }, 1, 7, function (n) {
      od.date = Math.max(start, Math.min(today, od.date + n));
    });
    row(left, 'Distance', 'required', function () { return (od.m / u).toFixed(2) + '<small>' + (imperial ? 'mi' : 'km') + '</small>'; },
      0.01, 0.1, function (n) {
        od.m = Math.max(100, Math.min(100000, Math.round((od.m / u + n) * 100) / 100 * u));
      });
    row(left, 'Time', 'required · a minute when held', function () {
      var p = od.sec > 0 && od.m > 0 ? od.sec / (od.m / u) : 0;
      return S.mmss(od.sec) + '<small>' + (p ? S.mmss(p) + (imperial ? ' /mi' : ' /km') : '') + '</small>';
    }, 1, 60, function (n) { od.sec = Math.max(60, Math.min(12 * 3600, od.sec + n)); });
    row(left, 'Avg heart rate', 'blank if not known', function () {
      return od.hr == null ? '—' : od.hr + '<small>bpm</small>';
    }, 1, 5, function (n) { od.hr = od.hr == null ? 140 : Math.max(40, Math.min(230, od.hr + n)); });

    // Effort, 1 to 10; tapping the chosen one again clears it.
    right.appendChild(el('div', 'k', 'Effort'));
    var chips = el('div', 'tpeff');
    for (var e = 1; e <= 10; e++) (function (e) {
      var c = el('button', 'tprchip' + (od.effort === e ? ' on' : ''), String(e));
      S.tap(c, function () { od.effort = od.effort === e ? null : e; render(); });
      chips.appendChild(c);
    })(e);
    right.appendChild(chips);

    if (od.type === 'interval') {
      right.appendChild(el('div', 'k', 'Rep times · tap one, then − +'));
      var reps = el('div', 'tpreps');
      od.reps.forEach(function (t, i) {
        var c = el('button', 'tprep' + (od.rep === i ? ' on' : ''), (i + 1) + '<small>' + (t == null ? '—' : S.mmss(t)) + '</small>');
        S.tap(c, function () { od.rep = i; render(); });
        reps.appendChild(c);
      });
      right.appendChild(reps);
      var rr = el('div', 'tprepset');
      var dn = el('button', 'tpsm', '&minus;'), up = el('button', 'tpsm', '+'), clr = el('button', 'tpsm wide', 'CLEAR');
      function moveRep(n) {
        var t = od.reps[od.rep];
        // A first touch starts near the previous rep's time, or the plan's.
        if (t == null) t = (od.rep > 0 && od.reps[od.rep - 1] != null) ? od.reps[od.rep - 1] : (od.repWork || 90);
        else t = Math.max(10, Math.min(3600, t + n));
        od.reps[od.rep] = t;
        render();
      }
      S.stepper(dn, moveRep, -1, -5);
      S.stepper(up, moveRep, 1, 5);
      S.tap(clr, function () { od.reps[od.rep] = null; render(); });
      rr.appendChild(dn); rr.appendChild(up); rr.appendChild(clr);
      right.appendChild(rr);
    } else if (od.type === 'tempo') {
      row(right, 'Tempo part', 'its time · blank if not timed', function () {
        return od.tempoSet ? S.mmss(od.tempo) : '—';
      }, 5, 30, function (n) {
        if (!od.tempoSet) { od.tempoSet = true; return; }
        od.tempo = Math.max(60, Math.min(4 * 3600, od.tempo + n));
      });
    }
    var nb = el('button', 'tpact tpnotes', od.notes ? S.esc(od.notes) : 'ADD A NOTE');
    S.tap(nb, function () {
      if (typeof global.openKb === 'function') global.openKb('A note', od.notes, 200, function (v) { od.notes = v || ''; render(); });
    });
    right.appendChild(nb);
    function paintAll() { paints.forEach(function (f) { f(); }); }
    paintAll();
    $('tpNext').textContent = 'SAVE RUN';
  }

  function saveOutdoor() {
    var at = dayAt;
    var o = { week: at.week, weekday: at.weekday, date: isoOf(od.date), distanceM: od.m, sec: od.sec,
              avgHr: od.hr, effort: od.effort, repSecs: od.reps, tempoSec: od.tempoSet ? od.tempo : null,
              notes: od.notes };
    var r = call('planOutdoor', JSON.stringify(o));
    if (!r || !r.ok) { $('tpMsg').textContent = (r && r.error) || 'not saved'; return; }
    week = null;
    openDay(at.week, at.weekday);
  }

  // --- the walker's own workout in a day's place ----------------------------------

  function renderSwap(body) {
    var list = call('hiitList') || [];
    var date = dayOf(week.days[dayAt.weekday].date);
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
    if (at) { week = null; openDay(at.week, at.weekday); }
    else show('home');
  }

  // --- Up Next on the welcome screen -------------------------------------------------

  /* What to run next, under the walker's name on step 2. Kotlin decides it
     (PlanSchedule, via planUpNext), and the card, the day view, START and
     the outdoor form all take the slot from that one answer.

     START goes straight to the run through runDay → armWalk → choosePlanDay:
     the same safety-key, age and warm-up checks as the day view, with no
     editor on the way. The card's text opens the day's details, which never
     move the belt. */
  var upn = null;          // planUpNext, as last read for the card
  var cardWalker = '';     // the walker the card is showing, '' when hidden
  var dayBack = 'home';    // where BACK goes from the day view: home, chooseGo or close
  var picked = null;       // the slot picked in Choose another run

  function units() {
    try { imperial = JSON.parse(bridge().settingsJson() || '{}').units === 'mi'; } catch (e) { imperial = false; }
  }
  function kindLow(d) { return (hilly(d) ? 'Hill reps' : (KIND[d.type] || d.type)).toLowerCase(); }
  /* The speeds a slot asks for: one with its pace for a steady run, else each once. */
  /* "~18 min": a distance day's time at its one speed, for the Up Next card. */
  function slotMinutes(x) {
    var k = x.kph || [], p = x.planned;
    if (k.length !== 1 || !(k[0] > 0) || !p || !p.byDistance || !(p.m > 0)) return '';
    return '~' + Math.round(p.m / 1000 / k[0] * 60) + ' min';
  }
  function slotSpeed(x) {
    var k = x.kph || [];
    if (!k.length) return '';
    if (k.length === 1) return speedLabel(k[0]) + ' · ' + paceLabel(k[0]);
    return k.map(speedLabel).join(' / ');
  }
  /* When a slot falls, as a choice list or the card says it. */
  function slotWhen(x, today) {
    var eff = dayOf(x.effective), bits = [eff === today ? 'Today' : dateLabel(eff)];
    if (x.standing === 'missed') bits.push('missed');
    if (x.moved) bits.push('moved from ' + DOW[weekday(dayOf(x.date))]);
    if (x.partial != null) bits.push('partial ' + pct(x.partial) + ' so far');
    bits.push('week ' + x.week);
    return bits.join(' · ');
  }
  /* Which slot a run started now is credited to, said before START. A run
     due today needs no saying; anything else is that day's run, done today,
     and the calendar is left as it is. */
  function creditLine(x, today) {
    var own = dayOf(x.date), eff = dayOf(x.effective);
    var whose = DOW_LONG[weekday(own)] + '\'s ' + kindLow(x.entry) + ' (week ' + x.week + ')';
    if (eff === today) return x.moved ? 'Moved to today; it counts as ' + whose + '.' : '';
    return 'Counts as ' + whose + '. Your calendar won\'t change.';
  }

  function upNextCard(walker) {
    var card = $('tpToday');
    if (!card) return;
    card.style.display = 'none';
    if ($('tpTodayLog')) $('tpTodayLog').style.display = 'none';
    if ($('step2')) $('step2').classList.add('noplan');
    cardWalker = '';
    if (!walker) return;
    var s = call('planState');
    if (!s || s.guest || !s.enrollment) return;
    var u = call('planUpNext');
    if (!u || !u.ok) return;
    st = s; upn = u; cardWalker = walker;
    units();
    var today = dayOf(u.today), first = u.due[0] || null, nx = u.next;
    var k = 'UP NEXT', w = '', sub = '', btns = { run: '', alt: 'CHOOSE ANOTHER RUN', log: '' };
    if (u.state === 'due') {
      k = 'UP NEXT · TODAY · WEEK ' + first.week;
      w = describe(first.entry);
      sub = [slotMinutes(first), slotSpeed(first), first.moved ? 'moved from ' + DOW_LONG[weekday(dayOf(first.date))] : '',
             first.partial != null ? 'partial ' + pct(first.partial) + ' so far · START begins a new attempt' : '']
        .filter(Boolean).join(' · ');
      btns.run = 'START RUN'; btns.log = 'Log outdoor run';
    } else if (u.state === 'chooseToday') {
      k = u.due.length + ' RUNS TODAY';
      w = u.due.map(function (x) { return (hilly(x.entry) ? 'Hill reps' : KIND[x.entry.type] || x.entry.type); }).join(' · ');
      sub = 'Pick the one to run';
      btns.run = 'PICK A RUN'; btns.alt = '';
    } else if (u.state === 'restToday' || u.state === 'doneToday' || u.state === 'notStarted') {
      k = u.state === 'doneToday' ? 'TODAY\'S RUN DONE' :
          u.state === 'notStarted' ? 'PLAN STARTS ' + dateLabel(dayOf(st.enrollment.startDate)).toUpperCase() : 'REST DAY';
      w = nx ? 'Next: ' + describe(nx.entry) : 'Nothing else scheduled';
      sub = nx ? dateLabel(dayOf(nx.effective), true) + ' · week ' + nx.week : '';
      // The next run can be run early from here, or logged as run outdoors
      // (owner, 22 Dec 2026: the card always offers START RUN and the log
      // when there is a run to offer). It counts for its own day, as it
      // does from Choose another run. Not before the plan has begun.
      if (earlySlot(u)) { btns.run = 'START RUN'; btns.log = 'Log outdoor run'; sub += ' · run it early'; }
    } else if (u.state === 'finished') {
      k = 'PLAN COMPLETE'; w = 'See how it went'; sub = 'Progress and the report are on the plan'; btns.alt = '';
    } else {   // clockUnset
      k = 'CLOCK NOT SET'; w = 'Today is not known yet'; sub = 'Set the console\'s clock to follow the plan'; btns.alt = '';
    }
    $('tpTodayK').textContent = k;
    $('tpTodayW').textContent = w;
    $('tpTodayS').textContent = sub;
    // The buttons that apply, placed from the right edge, START outermost
    // left, with no holes between them.
    var shown = [['tpTodayRun', btns.run, 200], ['tpTodayAlt', btns.alt, 260]].filter(function (b) {
      var e = $(b[0]);
      if (e) e.style.display = b[1] ? 'block' : 'none';
      return e && b[1];
    });
    var x = 1116 - 28;
    for (var i = shown.length - 1; i >= 0; i--) {
      var e = $(shown[i][0]);
      x -= shown[i][2];
      e.textContent = shown[i][1];
      e.classList.toggle('play', shown[i][1] === 'START RUN');
      e.style.left = x + 'px';
      e.style.width = shown[i][2] + 'px';
      x -= 18;
    }
    // The outdoor log lives along the bottom of step 2 (owner's mockup).
    var lg = $('tpTodayLog');
    if (lg) lg.style.display = btns.log ? 'block' : 'none';
    // No buttons (clock unset, plan over): a shorter card.
    card.className = 'tptoday' + (shown.length ? '' : ' slim');
    card.style.display = 'block';
    if ($('step2')) $('step2').classList.remove('noplan');
  }

  /* The next run, when the card offers it early: a rest day or today's run
     done, and a run on the belt to offer (not strength or cross-training). */
  function earlySlot(u) {
    var nx = u && u.next;
    return (u && (u.state === 'restToday' || u.state === 'doneToday') && nx && nx.kph && nx.kph.length) ? nx : null;
  }
  /* What START RUN and Log outdoor run act on: the run due, else the next one early. */
  function cardRunSlot() {
    return upn ? (upn.due[0] || earlySlot(upn)) : null;
  }
  /* The slot the card's text opens: the run due, else the next one. */
  function cardSlot() {
    if (!upn) return null;
    return upn.due[0] || upn.next || null;
  }
  /* The card is near the top of step 2, where the plan screens put their
     own buttons and lists: a touch that bounces on the console's panel would
     land on the screen just opened (owner, 22 Dec 2026: CHOOSE ANOTHER RUN
     went straight on into Long run). Touches are ignored for a moment. */
  function overFromCard() {
    S.settleTouch(600);
    wire(); openFor(cardWalker);
  }
  function cardDetails() {
    if (!cardWalker) return;
    var x = cardSlot();
    overFromCard();
    if (!x) return;            // clock unset or finished: the plan home says why
    dayBack = 'close';
    openDay(x.week, x.weekday);
  }
  function cardRun() {
    if (!cardWalker || !upn) return;
    if (upn.state === 'chooseToday') { cardChoose(); return; }
    var x = cardRunSlot();
    if (!x) return;
    dayAt = { week: x.week, weekday: x.weekday };
    runDay(null, false);
  }
  function cardChoose() {
    if (!cardWalker) return;
    overFromCard();
    show('choose');
  }
  function cardLog() {
    var x = cardRunSlot();
    if (!cardWalker || !x) return;
    overFromCard();
    dayBack = 'close';
    openDay(x.week, x.weekday);
    openOutdoor();
  }

  // --- Choose another run -----------------------------------------------------------

  /* A one-time choice: today's runs, the week ahead and this week's missed
     ones (PlanSchedule.choices). Looking, picking and backing out write
     nothing; only START logs a run, to the slot picked, on today's date. */
  function renderChoose(body) {
    var c = call('planChoices'), today = c && c.ok ? dayOf(c.today) : null;
    $('tpSteps').textContent = 'Choose a run · it counts for the day it was planned';
    var box = el('div', 'tpswap tpchoose');
    ((c && c.slots) || []).forEach(function (x) {
      var b = el('button', 'tpplan' + (x.standing === 'missed' ? ' missed' : ''));
      b.innerHTML = '<div class="n">' + S.esc(describe(x.entry)) + '</div><div class="f">' +
        S.esc(slotWhen(x, today)) + '</div>';
      S.tap(b, function () { picked = x; show('chooseGo'); });
      box.appendChild(b);
    });
    if (!box.firstChild) box.appendChild(el('div', 'tpnone', today == null ?
      'The console\'s clock is not set, so the plan\'s days are not known yet.' : 'Nothing to run in the week ahead.'));
    body.appendChild(box);
    $('tpNext').style.display = 'none';
  }

  function renderChooseGo(body) {
    var x = picked, today = dayOf(st.today);
    var card = el('div', 'tpdaycard');
    card.appendChild(el('div', 'w', S.esc(slotWhen(x, today))));
    card.appendChild(el('div', 'n', S.esc(describe(x.entry))));
    var sp = slotSpeed(x);
    if (sp) card.appendChild(el('div', 'f', S.esc(sp)));
    var cr = creditLine(x, today);
    if (cr) card.appendChild(el('div', 's', S.esc(cr)));
    body.appendChild(card);
    var acts = el('div', 'tpacts');
    var d = el('button', 'tpact', 'DETAILS');
    S.tap(d, function () { dayBack = 'chooseGo'; openDay(x.week, x.weekday); });
    acts.appendChild(d);
    var o = el('button', 'tpact', 'LOG OUTDOOR');
    S.tap(o, function () { dayBack = 'chooseGo'; openDay(x.week, x.weekday); openOutdoor(); });
    acts.appendChild(o);
    body.appendChild(acts);
    $('tpNext').textContent = 'START';
    $('tpNext').style.display = x.planned ? 'block' : 'none';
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

  // --- progress -------------------------------------------------------------------
  /* Each week's share done, then one chart per kind of run (PlanProgress in
     Kotlin decides what is on them). Every chart reads the same way: up is
     the better run, so pace and time are drawn with faster at the top. One
     series a chart, so no legend: the title names it. Outdoor runs are
     hollow, so they never depend on colour alone; a test or race is a
     labelled tick on the other charts. */

  function benchName(b) { return (b.type === 'race' ? 'race' : 'test'); }
  function keyTitle(key) {
    var m;
    // A hill rep's key ends in its grade ("interval:400m@5%"): its own series.
    var reps = /@[0-9.]+%$/.test(key) ? ' hill reps' : ' reps';
    if ((m = /^interval:(\d+)m(@[0-9.]+%)?$/.exec(key))) return bare(+m[1]) + reps;
    if ((m = /^interval:(\d+)s(@[0-9.]+%)?$/.exec(key))) return S.mmss(+m[1]) + reps;
    if ((m = /^benchmark:(\d+)m$/.exec(key))) return bare(+m[1]) + ' tests and races';
    // Pace at a zone (HR targets): runs steered by a zone the whole way.
    if ((m = /^(easy|long|fast|walk):z(\d)$/.exec(key)))
      return 'Pace at Zone ' + m[2] + ' · ' + { easy: 'easy runs', long: 'long runs', fast: 'fast runs', walk: 'walks' }[m[1]];
    return { easy: 'Easy and long runs', tempo: 'Tempo runs', fast: 'Fast runs', walk: 'Walks' }[key] || key;
  }
  var MEASURE = { eff: 'metres per heartbeat', pace: 'pace', time: 'time' };
  function valueText(measure, v) {
    if (measure === 'eff') return v.toFixed(2) + ' m';
    if (measure === 'time') return S.mmss(v);
    return paceLabel(v);
  }
  /* Up is better: a larger value for metres a beat and pace (km/h), a
     smaller one for time. */
  function upValue(measure, v) { return measure === 'time' ? -v : v; }

  function pal() {
    /* hud.html's canvas palette (PAL), with the inks charts need; a page
       without it (a bare test rig) gets the Dark values. */
    var P = typeof PAL !== 'undefined' ? PAL : {};
    return { accent: P.accent || '#39e0ff', ink: P.ink || '#eaf0ff', dim: P.inkDim || '#7f92c4',
             faint: P.inkFaint || '#44548a', grid: P.grid || '#1e3068', surface: P.surface || '#0a1230' };
  }
  function canvas(w, h) {
    var cv = document.createElement('canvas');
    var r = global.devicePixelRatio || 1;
    cv.width = Math.round(w * r); cv.height = Math.round(h * r);
    cv.style.width = w + 'px'; cv.style.height = h + 'px';
    var c = cv.getContext && cv.getContext('2d');
    if (c && c.setTransform) c.setTransform(r, 0, 0, r, 0, 0);
    cv._w = w; cv._h = h;
    return cv;
  }
  /* A bar with a 4 px rounded top on the baseline. */
  function bar(c, x, y, w, h) {
    var r = Math.min(4, w / 2, h);
    c.beginPath();
    c.moveTo(x, y + h); c.lineTo(x, y + r);
    c.quadraticCurveTo(x, y, x + r, y); c.lineTo(x + w - r, y);
    c.quadraticCurveTo(x + w, y, x + w, y + r); c.lineTo(x + w, y + h);
    c.closePath();
  }

  /* The weeks: a bar each, as tall as the share done. Weeks not begun are an
     outline; the week the walker is in is named. Tests and races sit over
     their week's bar. Returns the geometry, for tools/uitest. */
  function drawWeeks(cv, weeks, benches, nowWeek) {
    var c = cv.getContext && cv.getContext('2d'), P = pal();
    // A row for test and race labels, then one for each week's share, then the bars.
    var W = cv._w, H = cv._h, top = 50, base = H - 28, n = weeks.length;
    var slot = W / Math.max(n, 1), bw = Math.min(70, slot - 2);
    var out = [];
    weeks.forEach(function (wk, i) {
      var x = i * slot + (slot - bw) / 2, h = wk.share == null ? 0 : Math.max(2, wk.share * (base - top));
      out.push({ week: wk.week, x: x, h: h });
      if (!c) return;
      if (wk.ahead) {
        c.strokeStyle = P.grid; c.lineWidth = 2;
        bar(c, x + 1, top + 1, bw - 2, base - top - 1); c.stroke();
      } else {
        c.fillStyle = P.grid;
        bar(c, x, top, bw, base - top); c.fill();
        if (h > 0) { c.fillStyle = P.accent; bar(c, x, base - h, bw, h); c.fill(); }
        c.fillStyle = P.dim; c.font = '15px sans-serif'; c.textAlign = 'center';
        c.fillText(wk.share == null ? '—' : Math.round(wk.share * 100) + '%', x + bw / 2, top - 8);
      }
      c.fillStyle = wk.week === nowWeek ? P.ink : P.faint;
      c.font = (wk.week === nowWeek ? '600 ' : '') + '14px sans-serif'; c.textAlign = 'center';
      c.fillText((wk.week === nowWeek ? 'Week ' : '') + wk.week, x + bw / 2, H - 8);
    });
    benches.forEach(function (b) {
      var o = out[b.week - 1];
      if (!o || !c) return;
      c.fillStyle = P.ink; c.font = '13px sans-serif'; c.textAlign = 'center';
      c.fillText((b.type === 'race' ? 'RACE ' : 'TEST ') + S.mmss(b.sec), o.x + bw / 2, 14);
    });
    return out;
  }

  /* One kind of run against the plan's days, start to finish, so where a
     point sits says when in the plan it was. Returns the points' positions,
     which a tap is matched against. */
  function drawSeries(cv, ser, benches, span) {
    var c = cv.getContext && cv.getContext('2d'), P = pal();
    // R leaves room for the last value's label to the right of its point.
    var W = cv._w, H = cv._h, L = 92, R = 78, T = 16, B = H - 26;
    var ups = ser.points.map(function (p) { return upValue(ser.measure, p.v); });
    var lo = Math.min.apply(null, ups), hi = Math.max.apply(null, ups);
    // A flat or single line sits in the middle, not on an edge.
    var pad = (hi - lo) * 0.15 || Math.abs(hi) * 0.05 || 1;
    lo -= pad; hi += pad;
    var X = function (iso) { return L + (W - L - R) * (dayOf(iso) - span.from) / Math.max(1, span.to - span.from); };
    var Y = function (u) { return B - (B - T) * (u - lo) / (hi - lo); };
    var pts = ser.points.map(function (p, i) { return { x: X(p.date), y: Y(ups[i]), p: p }; });
    if (!c) return pts;
    // Recessive frame: the baseline and the two extremes' values on the left.
    c.strokeStyle = P.grid; c.lineWidth = 1;
    c.beginPath(); c.moveTo(L, B + .5); c.lineTo(W - R, B + .5); c.stroke();
    c.fillStyle = P.faint; c.font = '13px sans-serif'; c.textAlign = 'left';
    for (var w = 1; w <= span.weeks; w++) {
      var wx = L + (W - L - R) * ((w - 1) * 7) / Math.max(1, span.to - span.from);
      c.fillText(w === 1 ? 'Wk 1' : String(w), wx, H - 6);
    }
    benches.forEach(function (b) {
      if (/^benchmark:/.test(ser.key)) return;
      var bx = Math.round(X(b.date)) + .5;
      c.strokeStyle = P.faint; c.setLineDash && c.setLineDash([3, 4]);
      c.beginPath(); c.moveTo(bx, T); c.lineTo(bx, B); c.stroke();
      c.setLineDash && c.setLineDash([]);
      c.fillStyle = P.faint; c.textAlign = 'center';
      c.fillText(b.type === 'race' ? 'Race' : 'Test', bx, T - 3 < 10 ? 11 : T - 3);
    });
    c.strokeStyle = P.accent; c.lineWidth = 2;
    c.beginPath();
    pts.forEach(function (q, i) { if (i) c.lineTo(q.x, q.y); else c.moveTo(q.x, q.y); });
    if (pts.length > 1) c.stroke();
    pts.forEach(function (q) {
      c.beginPath(); c.arc(q.x, q.y, 5, 0, Math.PI * 2);
      // A 2 px ring of the surface, so a point reads over the line.
      c.lineWidth = 2; c.strokeStyle = P.surface; c.stroke();
      if (q.p.outdoor) { c.fillStyle = P.surface; c.fill(); c.lineWidth = 2; c.strokeStyle = P.accent;
        c.beginPath(); c.arc(q.x, q.y, 4, 0, Math.PI * 2); c.stroke(); }
      else { c.fillStyle = P.accent; c.fill(); }
    });
    // Direct labels on the first and last only; the rest on a tap.
    c.fillStyle = P.ink; c.font = '15px sans-serif'; c.textAlign = 'right';
    var first = pts[0], last = pts[pts.length - 1];
    c.fillText(valueText(ser.measure, first.p.v), L - 10, first.y + 5);
    if (pts.length > 1) {
      c.textAlign = 'left';
      c.fillText(valueText(ser.measure, last.p.v), last.x + 10, last.y + 5);
    }
    return pts;
  }

  function pointLine(ser, p) {
    var bits = [DOW[weekday(dayOf(p.date))] + ' ' + dateLabel(dayOf(p.date)).slice(4), 'week ' + p.week,
                valueText(ser.measure, p.v)];
    if (p.outdoor) bits.push('outdoors');
    if (p.partial) bits.push('partial');
    if (p.edited) bits.push('edited');
    return bits.join(' · ');
  }

  function openProgress() {
    prog = call('planProgress', withOutdoor);
    show('progress');
  }

  function renderProgress(body) {
    $('tpNext').style.display = 'none';
    if (!prog || !prog.ok) { body.appendChild(el('div', 'tpnone', 'Nothing to show yet.')); return; }
    var start = dayOf(st.enrollment.startDate), n = prog.weeks.length;
    var span = { from: start, to: start + n * 7 - 1, weeks: n };
    var head = el('div', 'tpghead');
    head.appendChild(el('div', 't', 'Each week, the days done'));
    var tg = el('button', 'tpchip wide tpout' + (withOutdoor ? ' on' : ''),
                withOutdoor ? 'OUTDOOR RUNS: SHOWN' : 'OUTDOOR RUNS: HIDDEN');
    S.tap(tg, function () { withOutdoor = !withOutdoor; openProgress(); });
    head.appendChild(tg);
    body.appendChild(head);
    var wcv = canvas(1200, 146);
    wcv.className = 'tpweeks';
    body.appendChild(wcv);
    var geo = drawWeeks(wcv, prog.weeks, prog.benchmarks, st.day ? st.day.week : 0);
    wcv._geo = geo;

    var grid = el('div', 'tpgrid');
    if (!prog.series.length) {
      grid.appendChild(el('div', 'tpnone', 'No runs to chart yet. Each kind of run gets its own chart ' +
        'from its first flat run on: hills and swapped workouts are left out.'));
    }
    prog.series.forEach(function (ser) {
      var z = /:z\d$/.test(ser.key);
      var box = el('div', 'tpchart' + (z ? ' zone' : ''));
      box.appendChild(el('div', 't', S.esc(keyTitle(ser.key)) + ' <span>' + MEASURE[ser.measure] +
        ' · up is better</span>'));
      var cv = canvas(585, 170);
      box.appendChild(cv);
      // One run steered the whole way is where the trend starts.
      var cap = el('div', 'c', S.esc((z && ser.points.length === 1 ? 'Baseline set · ' : '') +
        pointLine(ser, ser.points[ser.points.length - 1])));
      box.appendChild(cap);
      var pts = drawSeries(cv, ser, prog.benchmarks, span);
      cv._pts = pts;
      /* A tap reads the nearest run out under the chart: the hit target is
         the whole width, so a finger need not find a 10 px dot. */
      S.tap(cv, function (e) {
        var t = e.touches ? e.touches[0] : e, r = cv.getBoundingClientRect();
        var x = t.clientX - r.left, best = null;
        pts.forEach(function (q) { if (!best || Math.abs(q.x - x) < Math.abs(best.x - x)) best = q; });
        if (best) cap.textContent = pointLine(ser, best.p);
      });
      grid.appendChild(box);
    });
    body.appendChild(grid);
  }

  // --- new paces from a test or race -----------------------------------------------

  function renderProposal(body) {
    if (!prop || !prop.from) { show('home'); return; }
    var f = prop.from;
    body.appendChild(el('div', 'tpnote', S.esc('Your ' + benchName(f) + ' on ' + dateLabel(dayOf(f.date), true) +
      ', week ' + f.week + ': ' + bare(f.m) + ' in ' + S.mmss(f.sec) + (f.outdoor ? ', outdoors' : '') + '.') +
      '<br>These are the paces it suggests. Nothing changes unless you take them.'));
    var t = '<table class="tpptab"><tr><th></th><th>Now</th><th>Suggested</th><th></th></tr>';
    PACES.forEach(function (d) {
      var a = prop.current[d.k], b = prop.proposed[d.k];
      var diff = Math.round(Math.abs(3600 / speedIn(b) - 3600 / speedIn(a)));
      var ch = Math.abs(a - b) < 0.05 ? 'same' : (b > a ? diff + ' s faster' : diff + ' s slower');
      t += '<tr><td class="k">' + d.name + '</td><td>' + paceLabel(a) + '</td><td><b>' + paceLabel(b) +
           '</b></td><td class="d">' + ch + '</td></tr>';
    });
    body.appendChild(el('div', 'tppwrap', t + '</table>'));
    var keep = el('button', 'tpkeep', 'KEEP MINE');
    S.tap(keep, function () { answerProposal(false); });
    body.appendChild(keep);
    $('tpNext').textContent = 'USE THESE';
  }

  function answerProposal(apply) {
    var r = call('planProposalAnswer', JSON.stringify({ id: prop.from.id, apply: apply }));
    if (!r || !r.ok) { $('tpMsg').textContent = (r && r.error) || 'not saved'; return; }
    st = r;
    prop = null;
    show('home');
  }

  // --- the report ------------------------------------------------------------------

  function renderReport(body) {
    $('tpNext').style.display = 'none';
    var r = call('planReport');
    if (!r || !r.ok) { body.appendChild(el('div', 'tpnone', S.esc((r && r.error) || 'No report yet.'))); return; }
    var p = st.plan, start = dayOf(st.enrollment.startDate);
    body.appendChild(el('div', 'tprhead', S.esc(planName(p)) + ' <span>' + S.esc(dateLabel(start, true) +
      ' to ' + dateLabel(start + p.weeks * 7 - 1, true)) + '</span>'));
    var tiles = el('div', 'tprtiles');
    function tile(k, v, u) { tiles.appendChild(el('div', 'tprtile', '<div class="k">' + k + '</div><div class="v">' +
      v + (u ? '<small>' + u + '</small>' : '') + '</div>')); }
    tile('Days done', r.asked ? Math.round(r.done / r.asked * 100) + '%' : '—', r.done + ' of ' + r.asked);
    tile('Partial', String(r.partial));
    tile('Missed', String(r.missed));
    tile('Runs', String(r.runs));
    var dm = bare(r.m), sp = dm.lastIndexOf(' ');
    tile('Distance', dm.slice(0, sp), dm.slice(sp + 1));
    tile('Time running', S.mmss(r.sec));
    body.appendChild(tiles);
    var wcv = canvas(1200, 130);
    wcv.className = 'tpweeks';
    body.appendChild(wcv);
    drawWeeks(wcv, r.weeks, r.benchmarks, 0);

    var cols = el('div', 'tprcols');
    var bl = '<div class="k">Tests and races</div>';
    if (!r.benchmarks.length) bl += '<div class="x">None run whole.</div>';
    r.benchmarks.forEach(function (b) {
      bl += '<div class="r">' + S.esc('Week ' + b.week + ' ' + benchName(b) + ' · ' + bare(b.m) + ' in ' +
        S.mmss(b.sec) + ' · ' + paceLabel(b.m / b.sec * 3.6) + (b.outdoor ? ' · outdoors' : '')) + '</div>';
    });
    cols.appendChild(el('div', 'tprcol', bl));
    var gl = '<div class="k">Biggest gains, first run to last</div>';
    var up = r.gains.filter(function (g) { return g.gain > 0.0005; }).slice(0, 3);
    if (!up.length) gl += '<div class="x">Nothing to set against: a gain needs two flat runs of a kind.</div>';
    up.forEach(function (g) {
      gl += '<div class="r">' + S.esc(keyTitle(g.key) + ': ' + valueText(g.measure, g.first.v) + ' → ' +
        valueText(g.measure, g.last.v)) + ' <b>' + (g.gain * 100).toFixed(1) + '% better</b></div>';
    });
    cols.appendChild(el('div', 'tprcol', gl));
    body.appendChild(cols);
  }

  // --- actions --------------------------------------------------------------------

  function next() {
    if (view === 'day') { if (built && built.workout) runDay(null, false); return; }
    if (view === 'chooseGo') { dayAt = { week: picked.week, weekday: picked.weekday }; runDay(null, false); return; }
    if (view === 'move') { saveMove(); return; }
    if (view === 'outdoor') { saveOutdoor(); return; }
    if (view === 'proposal') { answerProposal(true); return; }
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
    if (view === 'day') {
      var to = dayBack;
      dayBack = 'home';
      if (to === 'close') close(); else show(to);
      return;
    }
    if (view === 'choose') { if (cardWalker) close(); else show('home'); return; }
    if (view === 'chooseGo') { show('choose'); return; }
    if (view === 'progress' || view === 'proposal' || view === 'report') { show('home'); return; }
    if (view === 'swap' || view === 'move' || view === 'outdoor') { show('day'); return; }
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
    weekShown = 0;
    $('tpTitle').textContent = 'Training plan';
    $('tpSub').textContent = walker || '';
    open = true;
    $('screenPlan').classList.add('on');
    var want = opts && opts.view;
    // Somebody with no plan has nothing to see on home but a button to pick one.
    if (st.guest) show('home');
    else if (want === 'distance' || !(st.enrollment && st.plan)) show('distance');
    else if (want === 'progress') { show('home'); openProgress(); }
    else show('home');
  }

  function close() {
    open = false;
    dayBack = 'home';
    $('screenPlan').classList.remove('on');
    // The welcome card beneath, if it is showing, may have moved on.
    if (cardWalker) upNextCard(cardWalker);
  }

  var wired = false;
  function wire() {
    if (wired) return;
    wired = true;
    S.tap($('tpBack'), back);
    S.tap($('tpNext'), next);
    if ($('tpTodayRun')) S.tap($('tpTodayRun'), cardRun);
    if ($('tpTodayAlt')) S.tap($('tpTodayAlt'), cardChoose);
    if ($('tpTodayLog')) S.tap($('tpTodayLog'), cardLog);
    if ($('tpTodayT')) S.tap($('tpTodayT'), cardDetails);
    // Slow on purpose (owner, 22 Dec 2026): the fill crosses the button left
    // to right, and the plan stops as it reaches the right edge.
    S.hold($('tpAlt'), 3000, stopPlan, function (p) {
      $('tpAlt').style.backgroundSize = Math.round(p * 100) + '% 100%';
    });
  }

  global.STRIDE_PLANS = {
    open: function (walker, opts) { wire(); openFor(walker, opts); },
    close: close,
    isOpen: function () { return open; },
    reopen: function (at) { wire(); load(); reopen(at); },
    today: function (walker) { wire(); upNextCard(walker); },
    back: back,
    // For tools/uitest: the arithmetic the screens and Kotlin must agree on.
    _dayOf: dayOf, _isoOf: isoOf, _weekday: weekday
  };
})(this);
