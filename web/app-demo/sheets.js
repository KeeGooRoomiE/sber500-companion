const statFields = {
  screen: ['Экран', 'screenMinutes'],
  sleep: ['Сон', 'sleepMinutes'],
  unlocks: ['Разблок.', 'unlocks'],
};
const reviewQuestions = {
  day: [
    ['why', 'Почему ты так решил?'],
    ['context', 'С чем это связано?'],
    ['prev_days', 'Это из-за прошлых дней?'],
    ['similar', 'Как обычно проходят такие дни?'],
  ],
  week: [
    ['why', 'Почему ты так решил?'],
    ['context', 'С чем это связано?'],
    ['next_week', 'Что со следующей неделей?'],
  ],
};
const workLabels = {
  'com.slack': 'Slack',
  'com.microsoft.teams': 'Teams',
  'us.zoom.videomeetings': 'Zoom',
  'com.microsoft.office.outlook': 'Outlook',
  'com.bitrix24.android': 'Битрикс24',
  'com.atlassian.android.jira.core': 'Jira',
  'com.google.android.apps.meetings': 'Google Meet',
  'ru.yandex.telemost': 'Телемост',
  'ru.kontur.talk': 'Контур.Толк',
};
const appLabels = {
  ...workLabels,
  'org.telegram.messenger': 'Telegram',
  'com.google.android.youtube': 'YouTube',
  'com.instagram.android': 'Instagram',
};
const callApps = new Set([
  'com.android.dialer', 'com.android.incallui', 'com.google.android.dialer',
  'com.samsung.android.dialer', 'com.samsung.android.incallui',
]);
const feelLabels = { ok: 'хорошо', meh: 'так себе', hard: 'тяжело' };
const fastOutSlowIn = 'cubic-bezier(.4, 0, .2, 1)';
const noReview = 'Пока мало данных для разбора — загляни через день-другой.';
const noExplore = 'Пока мало данных для вопросов — загляни через пару дней, когда накопится история.';
const noQuestionData = 'На этот вопрос пока не хватает данных.';
let titleSequence = 0;

const escape = value => String(value ?? '').replace(/[&<>"']/g, char => ({
  '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
})[char]);
const textOf = value => typeof value === 'string' ? value : value?.text ?? value?.message;
const list = value => Array.isArray(value) ? value : [];
const known = values => values.filter(Number.isFinite);
const mean = values => values.length ? values.reduce((sum, value) => sum + value, 0) / values.length : null;
const intMean = values => Math.round(mean(values));
const number = value => Number.isFinite(value) ? value : null;
const minutes = value => value < 60 ? `${value} м`
  : `${Math.trunc(value / 60)} ч${value % 60 ? ` ${value % 60} м` : ''}`;
const tileMinutes = value => `${Math.trunc(value / 60)}ч ${value % 60}м`;
const count = new Intl.NumberFormat('ru-RU');
const upperFirst = value => value.charAt(0).toLocaleUpperCase('ru') + value.slice(1);
const localDate = () => {
  const now = new Date();
  return new Date(now.getTime() - now.getTimezoneOffset() * 60000).toISOString().slice(0, 10);
};
const dateValue = date => new Date(`${date}T12:00:00Z`);
const dateText = (date, options) => upperFirst(dateValue(date).toLocaleDateString('ru-RU', {
  ...options, timeZone: 'UTC',
}));
const offsetDate = (date, offset) => {
  const changed = dateValue(date);
  changed.setUTCDate(changed.getUTCDate() + offset);
  return changed.toISOString().slice(0, 10);
};
const weekday = date => dateText(date, { weekday: 'short' });
const shortDate = date => dateText(date, { day: 'numeric', month: 'long' });
const rawOf = day => day?.raw ?? {};
const hourSum = (values, start, end) => values?.length === 24 ? values.slice(start, end).reduce((a, b) => a + b, 0) : null;
const clock = value => {
  if (!/^\d{1,2}:\d{2}$/.test(value ?? '')) return null;
  const [hours, mins] = value.split(':').map(Number);
  return (hours < 5 ? hours + 24 : hours) * 60 + mins;
};
const clockText = value => `${String(Math.floor(value / 60) % 24).padStart(2, '0')}:${String(value % 60).padStart(2, '0')}`;
const stepsOf = day => rawOf(day).steps > 0 ? rawOf(day).steps : null;
const lastUnlock = day => clock(rawOf(day).last_unlock);
const firstUnlock = day => clock(rawOf(day).first_unlock);
const screenByHour = day => day.hourly ?? rawOf(day).hourly_screen;
const plural = (value, one, few, many) => {
  const last = value % 10, lastTwo = value % 100;
  if (lastTwo >= 11 && lastTwo <= 14) return many;
  return last === 1 ? one : last >= 2 && last <= 4 ? few : many;
};
const hours = value => `${value} ${plural(value, 'час', 'часа', 'часов')}`;

function header(title, titleId, { caption = '', close = true, stat = false } = {}) {
  const heading = stat ? 'sheet-stat-title' : 'sheet-title';
  return `<header class="sheet-header">
    <div><h2 class="${heading}" id="${titleId}">${escape(title)}</h2>${caption ? `<p class="sheet-label muted">${escape(caption)}</p>` : ''}</div>
    ${close ? '<button class="icon-button sheet-close" type="button" aria-label="Закрыть" data-action="close">×</button>' : ''}
  </header>`;
}

function writing(full = true) {
  return `<div class="sheet-writing${full ? '' : ' sheet-writing-compact'}" role="status"${full ? '' : ' aria-label="Смотрю на данные…"'}>${full ? '<p class="sheet-body muted">Смотрю на данные…</p>' : ''}
    <div class="sheet-shimmer" aria-hidden="true"></div>
    <div class="sheet-shimmer" aria-hidden="true"></div>
    ${full ? '<div class="sheet-shimmer" aria-hidden="true"></div>' : ''}
  </div>`;
}

function insightLine(insight, label) {
  if (!insight || insight.failed || insight.error) return '';
  const text = textOf(insight);
  return `<div class="sheet-insight">
    <p class="sheet-insight-label">${escape(label)}</p>
    ${text == null ? writing(false) : `<p class="sheet-body">${escape(text)}</p>`}
  </div>`;
}

function weekChart(week, ending, format) {
  const values = known(week);
  const average = mean(known(week.slice(0, -1))) ?? mean(values);
  const ceiling = Math.max(1, ...values) * 1.12;
  const dates = week.map((_, index) => weekday(offsetDate(ending, index - 6)));
  const description = week.map((value, index) => `${index === 6 ? 'Сегодня' : dates[index]} — ${value == null ? 'нет данных' : format(value)}`);
  return `<div class="sheet-week" role="img" aria-label="${escape(description.join(', '))}. В среднем ${escape(format(Math.trunc(average)))}">
    <p class="sheet-week-average sheet-label muted" aria-hidden="true">в среднем ${format(Math.trunc(average))}</p>
    <div class="sheet-week-chart" aria-hidden="true">
      ${week.map((value, index) => value == null
        ? `<div class="sheet-week-slot"><div class="sheet-week-missing"></div></div>`
        : `<div class="sheet-week-slot"><div class="sheet-week-bar${index === 6 ? ' sheet-week-today' : ''}" style="height:${value / ceiling * 100}%;--bar-index:${index}"></div></div>`).join('')}
      <div class="sheet-week-line" style="bottom:${average / ceiling * 100}%"></div>
    </div>
    <div class="sheet-week-days sheet-small-label muted" aria-hidden="true">
      ${dates.map((day, index) => `<span>${index === 6 ? 'Сег.' : escape(day)}</span>`).join('')}
    </div>
  </div>`;
}

function statContent(kind, day, days, today, titleId, waiting, ctx) {
  const [name, field] = statFields[kind];
  const raw = rawOf(day);
  const date = day?.date ?? today;
  const byDate = new Map(days.map(entry => [entry.date, entry]));
  const detail = raw.details?.[kind] ?? day?.details?.[kind];
  const week = list(detail?.week).length === 7 ? detail.week.map(number) : Array.from({ length: 7 }, (_, index) =>
    number(byDate.get(offsetDate(date, index - 6))?.[field]));
  if (day && !byDate.has(date) && list(detail?.week).length !== 7) week[6] = number(day[field]);
  const previous = known(week.slice(0, -1));
  const value = number(day?.[field]);
  const format = kind === 'unlocks' ? String : tileMinutes;
  const phoneFree = /phone[-_]?free/i.test(raw.sleep_source ?? raw.sleepSource ?? '');
  let note = detail?.note;
  if (note == null && kind === 'screen' && previous.length) {
    note = `Сегодня — пока что, день ещё идёт. В среднем за день у тебя ${minutes(Math.trunc(mean(previous)))}.`;
  }
  if (note == null && kind === 'sleep') {
    note = phoneFree
      ? 'Это самая длинная пауза без экрана ночью. Если носишь часы или браслет, подключи Health Connect — сон будет точнее.'
      : 'Сон из Health Connect: с часов, браслета или приложения, которое его записывает.';
  }
  const last = clock(raw.last_unlock);
  const hour = ctx.nowHour ?? (last == null ? null : Math.floor(last / 60) % 24);
  if (note == null && kind === 'unlocks') {
    const totals = hour == null ? [] : Array.from({ length: 6 }, (_, index) => {
      const hourly = rawOf(byDate.get(offsetDate(date, index - 6))).hourly_unlocks;
      return hourSum(hourly, 0, hour + 1);
    });
    const usual = number(raw.usual_unlocks_so_far ?? raw.usualUnlocksSoFar) ?? mean(known(totals));
    if (usual != null) note = `К этому часу ты обычно разблокируешь телефон ${Math.round(usual)} раз.`;
  }
  const savedInsight = detail?.insight ?? raw.insights?.[`stat:${kind}`];
  const prior = mean(previous);
  let insight = savedInsight;
  if (insight == null && value != null && previous.length >= 2 && prior > 0) {
    if (kind === 'sleep') {
      insight = `Прошлой ночью — ${minutes(value)}. За предыдущие ночи в среднем — ${minutes(Math.trunc(prior))}.`;
    } else {
      const bins = kind === 'screen' ? day.hourly : raw.hourly_unlocks;
      const through = raw.offset === 0 && hour != null ? hour + 1 : 24;
      const peak = list(bins).slice(0, through).reduce((best, amount, index) =>
        amount > best.amount ? { amount, index } : best, { amount: 0, index: 0 });
      if (peak.amount > 0) {
        const label = kind === 'screen' ? minutes(peak.amount) : `${peak.amount} разблокировок`;
        insight = `Больше всего ${kind === 'screen' ? 'экранного времени' : 'разблокировок'} пришлось на ${clockText(peak.index * 60)}–${clockText((peak.index + 1) * 60)} — ${label}.`;
      }
    }
  }
  return `${header(phoneFree && kind === 'sleep' ? 'Без телефона' : name, titleId, { stat: true })}
    <div class="sheet-stat-amount"><strong>${value == null ? '—' : format(value)}</strong><span class="sheet-body muted">${kind === 'sleep' ? 'прошлой ночью' : 'сегодня'}</span></div>
    ${known(week).length >= 2 ? weekChart(week, date, format) : '<p class="sheet-body muted">История по дням появится через пару дней.</p>'}
    ${note ? `<p class="sheet-body muted">${escape(note)}</p>` : ''}
    ${insightLine(waiting && insight && !insight.failed ? { loading: true } : insight, 'Что это значит')}`;
}

function chartAnimation(panel) {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  panel.querySelectorAll('.sheet-week-bar').forEach(bar => {
    const index = Number(bar.style.getPropertyValue('--bar-index'));
    const frames = Array.from({ length: 71 }, (_, frame) => ({
      offset: frame / 70,
      transform: `scaleY(${Math.min(1, Math.max(0, (frame / 70 - index * .05) / .7))})`,
    }));
    bar.animate(frames, { duration: 700, delay: 150, easing: fastOutSlowIn, fill: 'backwards' });
  });
}

function workAppsFor(persona) {
  const picked = persona?.profile?.work_apps ?? '';
  return new Set([...Object.keys(workLabels), ...(Array.isArray(picked) ? picked : picked.split(',').map(value => value.trim()))]);
}

function appsOf(day) {
  return list(rawOf(day).top_apps);
}

function appName(app) {
  return app.label ?? appLabels[app.package] ?? app.package;
}

function nightRun(days) {
  let best = [], run = [];
  for (const day of days) {
    if (lastUnlock(day) >= 1470) {
      run.push(day);
      if (run.length > best.length) best = [...run];
    } else {
      run = [];
    }
  }
  return best;
}

function longestHours(values, from, to, matches) {
  if (values?.length !== 24) return { length: null, start: 0 };
  let length = 0, start = 0, run = 0;
  for (let hour = from; hour < to; hour++) {
    run = matches(values[hour % 24]) ? run + 1 : 0;
    if (run > length && run <= 24) {
      length = run;
      start = (hour - run + 1) % 24;
    }
  }
  return { length, start };
}

function nightWakings(day) {
  const hourly = rawOf(day).hourly_unlocks;
  if (hourly?.length !== 24) return null;
  return hourly.slice(1, 5).reduce((sum, value, index) => sum + (hourly[index] === 0 ? value : 0), 0);
}

function wakingUnlock(day) {
  const start = firstUnlock(day);
  return start != null && start < 1440 ? start : null;
}

function screenCenter(day) {
  const hourly = screenByHour(day);
  const screen = hourSum(hourly, 0, 24);
  if (screen == null || screen < 30) return null;
  return hourly.reduce((sum, value, hour) => sum + value * (hour < 5 ? hour + 24 : hour), 0) / screen;
}

function shapeSignals(day, earlier, baseline, workApps, out, add) {
  const raw = rawOf(day);
  const has = key => out.some(signal => signal.key === key);
  const session = entry => entry.screenMinutes > 0 && entry.unlocks > 0 ? entry.screenMinutes / entry.unlocks : null;
  const currentSession = session(day);
  const usualSession = baseline(session);
  const ratio = currentSession / usualSession;
  if (currentSession != null && usualSession > 0) {
    const format = value => value < 10 ? `${Number(value.toFixed(1))} м` : minutes(Math.round(value));
    const detail = `в среднем ${format(currentSession)} за раз — обычно ${format(usualSession)}`;
    if (ratio <= .6 && day.unlocks >= 30) add('checking_day', 'День заглядываний', `${detail}, а разблокировок ${day.unlocks}`, usualSession / Math.max(currentSession, .1));
    if (ratio >= 1.8 && currentSession >= 8) add('immersed_day', 'Долгие посадки', detail, ratio);
  }
  const screen = screenByHour(day);
  if (screen?.length === 24) {
    const falseStart = screen.findIndex((value, hour) =>
      hour >= 4 && hour <= 9 && value >= 1 && value <= 10 && screen[hour + 1] === 0 &&
      hourSum(screen, hour - 3, hour) === 0 && hourSum(screen, hour + 2, 24) >= 60);
    if (falseStart >= 0) add('false_start', 'Проснулся и уснул снова',
      `в ${clockText(falseStart * 60)} несколько минут в телефоне, потом час тишины — день начался позже`, 2.2);
  }
  const nightChecks = nightWakings(day);
  const usualNight = baseline(nightWakings);
  if (usualNight != null && nightChecks >= Math.max(2, usualNight * 2)) {
    const suffix = usualNight < .5 ? ' — обычно ночью телефон не трогаешь' : '';
    add('night_checks', 'Ночные проверки телефона',
      `${nightChecks} ${plural(nightChecks, 'разблокировка', 'разблокировки', 'разблокировок')} между часом и шестью утра${suffix}`, 1.8 + nightChecks / 3);
  }
  const span = entry => {
    const first = firstUnlock(entry), last = lastUnlock(entry);
    return first != null && last != null && last > first ? last - first : null;
  };
  const spanToday = span(day);
  const usualSpan = baseline(span);
  const spanDiff = spanToday - usualSpan;
  if (spanToday != null && usualSpan != null && Math.abs(spanDiff) >= 90) {
    const longer = spanDiff > 0;
    add(longer ? 'long_day' : 'short_day', longer ? 'Длинный день' : 'Короткий день',
      `между первым и последним разблокированием ${minutes(spanToday)} — на ${minutes(Math.round(Math.abs(spanDiff)))} ${longer ? 'больше' : 'меньше'} обычного`,
      Math.abs(spanDiff) / 90, !longer);
  }
  const usualScreen = baseline(entry => entry.screenMinutes);
  const usualSteps = baseline(stepsOf);
  const steps = stepsOf(day);
  if (has('calm_screen') && usualSteps >= 2000 && steps != null) {
    if (steps >= usualSteps * 1.5) add('away_day', 'День на ногах',
      `экран ${minutes(day.screenMinutes)} вместо обычных ${minutes(Math.round(usualScreen))}, зато ${count.format(steps)} шагов`, 1.6 + steps / usualSteps, true);
    if (steps <= usualSteps * .6) add('desk_day', 'День на месте',
      `и экран ниже обычного (${minutes(day.screenMinutes)}), и шагов мало — ${count.format(steps)}`, 1.6 + usualSteps / steps);
  }
  const run = entry => longestHours(screenByHour(entry), 0, 48, value => value >= 20);
  const gap = (entry, start, end) => longestHours(screenByHour(entry), start, end, value => value === 0);
  const stretch = run(day);
  const usualStretch = baseline(entry => run(entry).length);
  if (usualStretch != null && stretch.length >= 3 && stretch.length >= usualStretch * 1.5) {
    add('long_stretch', 'Долгий отрезок без пауз',
      `с ${clockText(stretch.start * 60)} примерно ${hours(stretch.length)} подряд в телефоне`, 1.4 + stretch.length / 3);
  }
  const quiet = gap(day, 9, 22);
  const usualQuiet = baseline(entry => gap(entry, 9, 22).length);
  if (usualQuiet != null && quiet.length >= Math.max(4, usualQuiet * 1.6)) {
    add('quiet_block', 'Долгая пауза без телефона',
      `с ${clockText(quiet.start * 60)} примерно ${hours(quiet.length)} не брал телефон`, 1.3 + quiet.length / 4, true);
  }
  const busyHours = entry => {
    const series = screenByHour(entry);
    return series?.length === 24 ? series.slice(9, 19).filter(value => value > 0).length : null;
  };
  const usualBusy = baseline(busyHours);
  if (busyHours(day) === 10 && usualBusy != null && usualBusy <= 9.3) {
    add('no_break', 'Рабочий день без пауз', 'с девяти до семи не было ни одного часа без телефона', 1.5);
  }
  const evening = gap(day, 18, 24);
  if (evening.length >= 3) add('evening_gap', 'Вечер без телефона',
    `с ${clockText(evening.start * 60)} примерно ${hours(evening.length)} без экрана`, 1.5 + evening.length / 3, true);
  const center = screenCenter(day);
  const usualCenter = baseline(screenCenter);
  const shift = center - usualCenter;
  if (center != null && usualCenter != null && Math.abs(shift) >= 2) {
    const length = Math.abs(shift);
    add('day_shift', shift > 0 ? 'День сместился на вечер' : 'День сместился на утро',
      `основное время в телефоне примерно на ${Math.round(length)} ${plural(Math.trunc(length), 'час', 'часа', 'часов')} ${shift > 0 ? 'позже' : 'раньше'} обычного`, 1.3 + length / 2);
  }
  const wake = wakingUnlock(day);
  const usualWake = baseline(wakingUnlock);
  if (wake != null && usualWake != null && wake - usualWake >= 75 && !has('false_start') && !has('night_checks')) {
    add('late_start', 'Позднее начало дня',
      `первая разблокировка в ${raw.first_unlock} — обычно около ${clockText(Math.round(usualWake))}`, (wake - usualWake) / 75);
  }
  const wakes = known([...earlier, day].map(wakingUnlock));
  if (wakes.length >= 5) {
    const average = mean(wakes);
    const spread = mean(wakes.map(value => Math.abs(value - average)));
    if (spread >= 75) add('start_jitter', 'Режим гуляет', `за неделю подъём разъезжается примерно на ${minutes(Math.round(spread))}`, 1.2 + spread / 90);
    if (spread <= 12) add('steady_rhythm', 'Ровный ритм недели', `всю неделю встаёшь почти в одно время, разброс около ${minutes(Math.round(spread))}`, 1.05, true);
  }
  let driftCount = 0, driftTime = 0, last = lastUnlock(day);
  for (const previous of [...earlier].reverse()) {
    const time = lastUnlock(previous);
    if (last == null || time == null || last - time < 5) break;
    driftCount++;
    driftTime += last - time;
    last = time;
  }
  if (driftCount >= 4 && !has('late_night_run')) add('bedtime_drift', 'Отбой сползает',
    `${driftCount} ${plural(driftCount, 'вечер', 'вечера', 'вечеров')} подряд ложишься позже предыдущего — всего на ${minutes(driftTime)}`,
    1.6 + driftCount / 4);
  const apps = appsOf(day);
  if (earlier.length >= 3) {
    const seen = new Set(earlier.flatMap(entry => appsOf(entry).map(app => app.package)));
    const newcomer = apps.filter(app => !seen.has(app.package)).reduce((best, app) => !best || app.minutes > best.minutes ? app : best, null);
    if (newcomer?.minutes >= 60 && apps.slice(0, 2).includes(newcomer) && !workApps.has(newcomer.package) && !callApps.has(newcomer.package)) {
      add('new_app', 'Новое в топе', `${appName(newcomer)} — ${minutes(newcomer.minutes)}, обычно этого приложения в топе нет`, 1.3 + newcomer.minutes / 90);
    }
  }
  const top = apps[0];
  if (day.screenMinutes >= 90 && top?.minutes >= .55 * day.screenMinutes) {
    add('one_app_day', 'День одного приложения', `${appName(top)} — ${minutes(top.minutes)}, больше половины всего экрана`, 1.2 + top.minutes / day.screenMinutes);
  }
  if (usualScreen != null && usualSteps >= 2000 && day.screenMinutes >= usualScreen * 1.3 && steps >= usualSteps * 1.6) {
    add('commute_screen', 'Телефон в движении',
      `экран выше обычного (${minutes(day.screenMinutes)}), но и ${count.format(steps)} шагов — это не диван`, 1.5);
  }
  const sedentary = longestHours(raw.hourly_steps, 9, 22, value => value < 100);
  if (sedentary.length >= 4) add('sedentary_streak', 'Долго на одном месте',
    `с ${clockText(sedentary.start * 60)} примерно ${hours(sedentary.length)} почти без шагов`, 1.3 + sedentary.length / 5);
  const usualBattery = baseline(entry => rawOf(entry).battery_morning);
  if (raw.battery_morning != null && usualBattery >= 60 && raw.battery_morning <= usualBattery * .4) {
    add('not_charged', 'Телефон не ставил на зарядку', `утром ${raw.battery_morning}% — обычно около ${Math.round(usualBattery)}%`, 1.4);
  }
}

// Supplied release signals take precedence over the signals reproducible from demo data.
function signalsOf(day, earlier, workApps) {
  const supplied = day?.review?.signals ?? day?.signals ?? rawOf(day).review?.signals ?? rawOf(day).signals;
  if (Array.isArray(supplied)) return supplied;
  const raw = rawOf(day);
  const isWeekend = entry => [0, 6].includes(dateValue(entry.date).getUTCDay());
  const similar = earlier.filter(entry => isWeekend(entry) === isWeekend(day));
  const baseline = getter => {
    const same = known(similar.map(getter));
    const values = same.length >= 3 ? same : known(earlier.map(getter));
    return values.length >= 2 ? mean(values) : null;
  };
  const out = [];
  const add = (key, title, detail, strength, positive = false) => out.push({ key, title, detail, positive, strength });
  const work = appsOf(day).filter(app => workApps.has(app.package));
  const workMin = work.reduce((sum, app) => sum + app.minutes, 0);
  const workName = work.map(appName).join(', ');
  const weekdayUnlocks = entry => hourSum(rawOf(entry).hourly_unlocks, 9, 18);
  const busy = weekdayUnlocks(day);
  const usualWork = baseline(weekdayUnlocks);
  if (busy != null && usualWork != null && busy >= 20 && busy >= usualWork * 1.4) {
    const tail = workMin >= 30 ? `; ${workName} ${minutes(workMin)}` : '';
    add('work_load', 'Насыщенный рабочий день', `${busy} разблокировок с 9 до 18 — обычно ${Math.round(usualWork)}${tail}`, busy / Math.max(usualWork, 1));
  } else if (busy != null && workMin >= 90) {
    add('work_load', 'Много рабочих приложений', `${workName} — ${minutes(workMin)}`, workMin / 90);
  }
  const morningUnlocks = entry => hourSum(rawOf(entry).hourly_unlocks, 7, 12);
  const morning = morningUnlocks(day);
  const usualMorning = baseline(morningUnlocks);
  if (morning != null && usualMorning != null && morning >= 15 && morning >= 1.5 * usualMorning) {
    add('morning_storm', 'Плотное утро', `${morning} разблокировок до полудня — обычно ${Math.round(usualMorning)}`, morning / Math.max(usualMorning, 1));
  }
  const callMinutes = entry => appsOf(entry).filter(app => callApps.has(app.package)).reduce((sum, app) => sum + app.minutes, 0);
  const calls = callMinutes(day);
  const usualCalls = baseline(callMinutes);
  if (calls >= 30 && (usualCalls == null || calls >= usualCalls * 1.5)) {
    add('calls', 'День звонков', `в звонках ${minutes(calls)}`, calls / 30);
  }
  const late = lastUnlock(day);
  const usualLast = baseline(lastUnlock);
  if (late >= 1470 && (usualLast == null || late >= usualLast + 45)) {
    const usual = usualLast == null ? '' : `, обычно ${clockText(Math.round(usualLast))}`;
    add('late_phone', 'Телефон после полуночи', `последнее разблокирование в ${raw.last_unlock}${usual}`, 1 + (late - 1440) / 60);
  }
  const recent = [...earlier, day];
  const run = recent.length - (recent.findLastIndex(entry => !(lastUnlock(entry) >= 1470)) + 1);
  if (run >= 2) {
    const inRun = known(recent.slice(-run).map(entry => entry.sleepMinutes));
    const before = known(recent.slice(0, -run).map(entry => entry.sleepMinutes));
    const sleepDiff = mean(before) - mean(inRun);
    const suffix = inRun.length && before.length >= 2 && sleepDiff >= 20 ? ` — сон в эти ночи короче обычного на ${minutes(Math.round(sleepDiff))}` : '';
    add('late_night_run', `${run}-й вечер подряд за полночь`,
      `${run} ${plural(run, 'вечер', 'вечера', 'вечеров')} подряд экран гас после полуночи${suffix}`, 2 + run);
  }
  const typicalSleep = baseline(entry => entry.sleepMinutes);
  const sleepDiff = day.sleepMinutes - typicalSleep;
  if (day.sleepMinutes != null && typicalSleep != null && Math.abs(sleepDiff) >= 60) {
    const more = sleepDiff > 0;
    add(more ? 'long_sleep' : 'short_sleep', more ? 'Выспался' : 'Короткая ночь',
      `сон ${minutes(day.sleepMinutes)} — на ${minutes(Math.round(Math.abs(sleepDiff)))} ${more ? 'больше' : 'меньше'} обычного`,
      Math.abs(sleepDiff) / 60, more);
  }
  const typicalSteps = baseline(stepsOf);
  const steps = stepsOf(day);
  if (steps != null && typicalSteps != null) {
    const detail = `${count.format(steps)} шагов — обычно ${count.format(Math.round(typicalSteps))}`;
    if (typicalSteps >= 3000 && steps <= .5 * typicalSteps) add('low_move', 'Мало движения', detail, typicalSteps / steps);
    if (steps >= 8000 && steps >= 1.5 * typicalSteps) add('active_day', 'Много движения', detail, steps / Math.max(typicalSteps, 1), true);
  }
  const stepHours = list(raw.hourly_steps);
  if (stepHours.length === 24) {
    const peak = Math.max(...stepHours);
    const peakHour = stepHours.indexOf(peak);
    if (peak >= 2000) add('walk', 'Была прогулка',
      `${count.format(peak)} шагов с ${String(peakHour).padStart(2, '0')} до ${String((peakHour + 1) % 24).padStart(2, '0')}`, peak / 2000, true);
    const morningSteps = entry => hourSum(rawOf(entry).hourly_steps, 6, 12);
    const usual = baseline(morningSteps);
    const current = morningSteps(day);
    if (usual >= 1000 && current < 300) add('still_morning', 'Утро без движения',
      `до полудня ${current} шагов — обычно ${count.format(Math.round(usual))}`, usual / 1000);
  }
  const start = clock(raw.first_unlock);
  const wakeup = clock(raw.wakeup);
  if (start != null && wakeup != null && start >= wakeup) {
    const sinceWakeup = start - wakeup;
    if (sinceWakeup <= 5) add('morning_grab', 'Телефон сразу после подъёма', `проснулся в ${raw.wakeup}, разблокировал в ${raw.first_unlock}`, 1);
    if (sinceWakeup >= 40) add('calm_morning', 'Утро без телефона', `первые ${minutes(sinceWakeup)} после подъёма без телефона`, sinceWakeup / 40, true);
  }
  const typicalUnlocks = baseline(entry => entry.unlocks);
  if (typicalUnlocks != null && day.unlocks >= 40 && day.unlocks >= 1.5 * typicalUnlocks && !out.some(signal => signal.key === 'work_load')) {
    add('jumpy', 'Дёрганый день', `${day.unlocks} разблокировок — обычно ${Math.round(typicalUnlocks)}`, day.unlocks / Math.max(typicalUnlocks, 1));
  }
  const typicalScreen = baseline(entry => entry.screenMinutes);
  if (typicalScreen >= 60 && day.screenMinutes >= 15 && day.screenMinutes <= .7 * typicalScreen) {
    add('calm_screen', 'Спокойный по экрану день', `экран ${minutes(day.screenMinutes)} — обычно ${minutes(Math.round(typicalScreen))}`, typicalScreen / day.screenMinutes, true);
  }
  shapeSignals(day, earlier, baseline, workApps, out, add);
  return out.sort((first, second) => second.strength - first.strength).slice(0, 6);
}

export function retrospectiveSignals(day, days, persona) {
  const earlier = days.filter(entry => entry.date < day.date).slice(0, 7).reverse();
  return signalsOf(day, earlier, workAppsFor(persona));
}

function totalsOf(day) {
  const facts = [];
  if (Number.isFinite(day.screenMinutes)) facts.push(`Экран: ${minutes(day.screenMinutes)}`);
  if (Number.isFinite(day.unlocks)) facts.push(`Разблокировок: ${day.unlocks}`);
  if (Number.isFinite(day.sleepMinutes)) facts.push(`Сон: ${minutes(day.sleepMinutes)}`);
  if (Number.isFinite(rawOf(day).steps)) facts.push(`Шагов: ${rawOf(day).steps}`);
  return [...facts, ...contextOf(day)];
}

function contextOf(day) {
  const facts = [];
  const apps = appsOf(day).slice(0, 3).map(app => `${appName(app)} ${minutes(app.minutes)}`);
  if (apps.length) facts.push(`Больше всего времени: ${apps.join(', ')}`);
  if (feelLabels[day.mood]) facts.push(`Вечером ты отметил: ${feelLabels[day.mood]}`);
  return facts;
}

function feelCounts(days) {
  return Object.entries(feelLabels).flatMap(([key, label]) => {
    const total = days.filter(day => day.mood === key).length;
    return total ? [`${label} — ${total}`] : [];
  }).join(', ');
}

function groupComparison(days, first, second, firstLabel, secondLabel) {
  const fields = [
    ['Экран', index => days[index]?.screenMinutes, minutes],
    ['Разблокировок', index => days[index]?.unlocks, String],
    ['Последний раз телефон', index => lastUnlock(days[index]), clockText],
    ['Сон ночью после', index => days[index + 1]?.sleepMinutes, minutes],
    ['Шаги', index => stepsOf(days[index]), value => count.format(value)],
  ];
  return fields.flatMap(([label, getter, format]) => {
    const a = known(first.map(getter));
    const b = known(second.map(getter));
    return a.length && b.length ? [`${label}: ${firstLabel} ${format(intMean(a))}, ${secondLabel} ${format(intMean(b))}`] : [];
  });
}

function exploreCatalogue(days, workApps) {
  if (!days.length) return [];
  const result = [];
  const add = (id, text, facts) => result.push({ id, text, facts });
  const last = days.at(-1);
  const run = days.length >= 3 ? nightRun(days) : [];
  if (run.length >= 2) {
    const off = days.filter(day => !run.includes(day));
    const stamp = date => dateText(date, { day: '2-digit', month: '2-digit' });
    const facts = [`Самая длинная череда поздних вечеров: ${run.length} подряд, с ${stamp(run[0].date)} по ${stamp(run.at(-1).date)}`];
    for (const [field, label, comparison] of [
      ['sleepMinutes', 'Сон в эти ночи', 'в остальные'],
      ['screenMinutes', 'Экран в эти дни', 'в остальные'],
    ]) {
      const a = mean(known(run.map(day => day[field])));
      const b = mean(known(off.map(day => day[field])));
      if (a != null && b != null) facts.push(`${label}: ${minutes(Math.trunc(a))}, ${comparison}: ${minutes(Math.trunc(b))}`);
    }
    const after = days[days.indexOf(run.at(-1)) + 1]?.sleepMinutes;
    if (Number.isFinite(after)) facts.push(`Ночь после череды: ${minutes(after)}`);
    if (facts.length >= 2) add('carries_over', 'Что тянется у меня из дня в день?', facts);
  }
  const signals = days.map((day, index) => signalsOf(day, days.slice(Math.max(0, index - 7), index), workApps));
  const target = signals.at(-1);
  if (days.length >= 3 && target.length) {
    const keys = new Map(target.map(signal => [signal.key, signal.title]));
    const sharedCount = new Map();
    const matches = [];
    for (let index = days.length - 2; index >= 1 && matches.length < 5; index--) {
      const shared = signals[index].map(signal => signal.key).filter(key => keys.has(key));
      if (!shared.length || (!shared.includes(target[0].key) && shared.length * 2 < target.length)) continue;
      matches.push(index);
      shared.forEach(key => sharedCount.set(key, (sharedCount.get(key) ?? 0) + 1));
    }
    if (matches.length) {
      const titles = [...keys.keys()].filter(key => sharedCount.has(key))
        .sort((a, b) => sharedCount.get(b) - sharedCount.get(a)).slice(0, 3).map(key => keys.get(key));
      const facts = [
        `Вчера: ${target.map(signal => signal.title).join(', ')}`,
        `Похожие дни за месяц (${matches.length}): ${matches.map(i => shortDate(days[i].date)).join(', ')} — общее: ${titles.join(', ')}`,
      ];
      const next = matches.map(index => days[index + 1]);
      const feels = feelCounts(matches.map(index => days[index]));
      if (feels) facts.push(`В такие дни ты отмечал: ${feels}`);
      const sleep = known(next.map(day => day.sleepMinutes));
      const allSleep = known(days.map(day => day.sleepMinutes));
      if (sleep.length && allSleep.length >= 3) facts.push(`Ночь после таких дней: сон в среднем ${minutes(intMean(sleep))} — обычно ${minutes(intMean(allSleep))}`);
      const screen = known(next.map(day => day.screenMinutes));
      if (screen.length) facts.push(`На следующий день: экран ${minutes(intMean(screen))}, разблокировок ${intMean(known(next.map(day => day.unlocks)))} — обычно ${minutes(intMean(known(days.map(day => day.screenMinutes))))} и ${intMean(known(days.map(day => day.unlocks)))}`);
      const nextFeels = feelCounts(next);
      if (nextFeels) facts.push(`Следующий день ты отмечал: ${nextFeels}`);
      add('similar', 'Как у меня обычно проходят такие дни?', facts);
    }
  }
  if (target.length) add('why', 'Почему вчера было именно так?', [...target.map(s => `${s.title}: ${s.detail}`), ...contextOf(last)]);
  const good = [], hard = [], active = [], work = [], nights = [];
  days.forEach((day, index) => {
    if (day.mood === 'ok') good.push(index);
    if (['meh', 'hard'].includes(day.mood)) hard.push(index);
    if (stepsOf(day) != null) active.push([index, stepsOf(day)]);
    const apps = appsOf(day);
    if (apps.length) work.push([index, apps.reduce((sum, app) => sum + (workApps.has(app.package) ? app.minutes : 0), 0)]);
    const late = lastUnlock(day);
    const sleep = days[index + 1]?.sleepMinutes;
    if (late != null && Number.isFinite(sleep)) nights.push([late, sleep]);
  });
  const median = values => [...values].sort((a, b) => a - b)[Math.floor(values.length / 2)];
  if (good.length && hard.length) {
    add('best', 'Чем мои хорошие дни отличаются от тяжёлых?', [
      `Хороших дней: ${good.length}, так себе и тяжёлых: ${hard.length}`,
      ...groupComparison(days, good, hard, 'в хорошие дни', 'в остальные'),
    ]);
  }
  if (nights.length >= 3) {
    const cut = median(nights.map(([time]) => time));
    const late = nights.filter(([time]) => time > cut).map(([, sleep]) => sleep);
    const early = nights.filter(([time]) => time <= cut).map(([, sleep]) => sleep);
    if (late.length && early.length) {
      const facts = [
        `Вечера, когда телефон откладывался после ${clockText(cut)} (${late.length}): сон в среднем ${minutes(intMean(late))}`,
        `Вечера, когда до ${clockText(cut)} (${early.length}): сон в среднем ${minutes(intMean(early))}`,
      ];
      if (Math.abs(intMean(late) - intMean(early)) < 20) facts.push('Разница меньше 20 минут — заметной связи пока нет');
      add('phone_sleep', 'Как телефон вечером влияет на мой сон?', facts);
    }
  }
  if (active.length >= 3) {
    const cut = median(active.map(([, steps]) => steps));
    const more = active.filter(([, steps]) => steps > cut).map(([index]) => index);
    const less = active.filter(([, steps]) => steps <= cut).map(([index]) => index);
    if (more.length && less.length) add('movement', 'Что мне даёт движение?', [
      `Дни больше ${count.format(cut)} шагов: ${more.length}, меньше: ${less.length}`,
      ...groupComparison(days, more, less, 'в подвижные дни', 'в остальные'),
    ]);
  }
  const heavy = work.filter(([, time]) => time >= 90).map(([index]) => index);
  const light = work.filter(([, time]) => time < 90).map(([index]) => index);
  if (heavy.length && light.length) add('work', 'Как работа в телефоне влияет на мои дни?', [
    `Дней с рабочими приложениями от 1,5 ч: ${heavy.length}, остальных: ${light.length}`,
    ...groupComparison(days, heavy, light, 'в рабочие дни', 'в остальные'),
  ]);
  if (!result.length) {
    const facts = totalsOf(last);
    if (facts.length >= 2) add('yesterday_numbers', 'Что вообще было вчера?', facts);
  }
  return result;
}

function reviewModel(kind, day, days, today, ctx, workApps) {
  const isWeek = kind === 'week';
  const date = isWeek ? today : day?.date;
  const recent = days.filter(entry => entry.date < today).slice(0, 7);
  const input = isWeek ? ctx.persona?.weekReview ?? ctx.persona?.week_review : day?.review ?? rawOf(day).review;
  const title = isWeek ? 'Итоги недели' : date === today ? 'Разбор сегодняшнего дня'
    : date === offsetDate(today, -1) ? 'Разбор вчерашнего дня' : 'Разбор дня';
  const canReview = isWeek ? recent.length >= 3 || textOf(input) != null
    : date && date <= today && date >= offsetDate(today, -30);
  let text = textOf(input);
  if (canReview && isWeek && text == null) {
    const screen = known(recent.map(entry => entry.screenMinutes));
    const unlocked = known(recent.map(entry => entry.unlocks));
    const sleep = known(recent.map(entry => entry.sleepMinutes));
    const means = [];
    if (screen.length) means.push(`экран — ${minutes(intMean(screen))}`);
    if (unlocked.length) means.push(`разблокировок — ${intMean(unlocked)}`);
    if (sleep.length) means.push(`сон — ${minutes(intMean(sleep))}`);
    if (means.length) text = `За последние ${recent.length} дн. в среднем за день: ${means.join(', ')}.`;
    const feels = Object.entries(feelLabels).flatMap(([key, label]) => {
      const total = recent.filter(entry => entry.mood === key).length;
      return total ? [`«${label}» — ${total}`] : [];
    });
    if (feels.length) text = [text, `Отметки о днях: ${feels.join(', ')}.`].filter(Boolean).join(' ');
  }
  if (canReview && !isWeek && text == null) {
    const facts = totalsOf(day);
    if (facts.length) text = facts.join('. ') + '.';
  }
  const earlier = days.filter(entry => entry.date < date).slice(0, 7).reverse();
  return {
    input, kind, title, date: input?.date ?? date,
    day, recent, earlier,
    text: canReview ? text : null,
    error: input?.error || (!canReview || text == null ? noReview : ''),
    signals: !isWeek && canReview ? signalsOf(day, earlier, workApps) : [],
    questions: list(input?.followups ?? reviewQuestions[kind]).map(item => Array.isArray(item)
      ? { id: item[0], text: item[1] } : { ...item, text: item.label ?? item.text }),
  };
}

function localReviewAnswer(review, question) {
  const { day, earlier, kind, recent, signals } = review;
  const compare = (entry, field, format) => {
    const values = known(earlier.map(item => item[field]));
    return values.length && Number.isFinite(entry?.[field])
      ? `${format(entry[field])}, в среднем за предыдущие дни — ${format(intMean(values))}` : null;
  };
  if (kind === 'week') {
    const longest = recent.reduce((max, entry) => entry.screenMinutes > max.screenMinutes ? entry : max, recent[0]);
    switch (question.id) {
      case 'why':
        return `Я сопоставил ${recent.length} завершённых дней: сон, экранное время, разблокировки и твои отметки. Самый длинный день по экрану — ${minutes(longest.screenMinutes)}.`;
      case 'context':
        return `В более насыщенные дни больше времени занимали рабочие приложения. Например, ${longest.label.toLowerCase()} у телефона было ${longest.unlocks} разблокировок.`;
      case 'next_week':
        return 'Если рабочие переписки снова затянутся до ночи, утром фокус может прийти позже. Связь между временем последней разблокировки и самочувствием пока видна лишь по нескольким дням.';
    }
  } else {
    const screen = compare(day, 'screenMinutes', minutes);
    const sleep = compare(day, 'sleepMinutes', minutes);
    const apps = appsOf(day).slice(0, 2).map(app => `${appName(app)} — ${minutes(app.minutes)}`).join(', ');
    switch (question.id) {
      case 'why':
        return signals.length ? signals.map(signal => `${signal.title}: ${signal.detail}`).join('. ') + '.'
          : `Я опирался на экранное время (${minutes(day.screenMinutes)}) и ${day.unlocks} разблокировок.`;
      case 'context':
        return apps ? `Больше всего времени ушло сюда: ${apps}. Это помогает понять, чем был занят день.` : day.review;
      case 'prev_days':
        return sleep ? `Я сравнил показатели с предыдущими днями. Сон: ${sleep}. Такая разница помогает разобраться в контексте дня.` : day.review;
      case 'similar':
        return screen ? `По экрану: ${screen}. Сравнение помогает увидеть, насколько этот день отличается от привычного.` : day.review;
    }
  }
  return review.text;
}

function feedbackMarkup(verdict, animate = false) {
  if (verdict) {
    return `<p class="sheet-feedback-thanks sheet-label-large muted${animate ? ' sheet-feedback-enter' : ''}" role="status">${verdict === 'hit'
      ? 'Спасибо — учту ✓' : 'Спасибо — разберусь, что было не так'}</p>`;
  }
  return `<div class="row sheet-feedback-row">
    <p class="sheet-label-large muted">Похоже на правду?</p>
    <button class="pill filled sheet-feedback-chip" type="button" data-action="rate" data-value="hit">Совпало</button>
    <button class="pill sheet-feedback-chip" type="button" data-action="rate" data-value="miss">Не совсем</button>
  </div>`;
}

function normalizeAnswers(value) {
  return list(value).map(answer => ({
    ...answer,
    id: answer.id ?? answer.question_id,
    label: answer.label ?? answer.question,
  }));
}

function fixtureAnswer(input, question) {
  const data = input?.answers ?? input?.followup_answers;
  const item = Array.isArray(data) ? data.find(entry => (entry.id ?? entry.question_id) === question.id) : data?.[question.id];
  return item ?? question.answer;
}

function readChatAnswer(ctx, request) {
  if (!request) return null;
  const items = list(ctx.store.chat?.items);
  const after = items.slice(request.from);
  const match = after.findLast(item => item.source === request.source && item.text === request.question && item.state === 'done');
  return textOf(match?.answer ?? match?.reply ?? match?.response);
}

function historyForecast(day) {
  return textOf(day.forecast ?? rawOf(day).forecast);
}

function historyMarkup(history, titleId) {
  const panels = history.map((day, index) => {
    const verdict = day.forecast?.feedback ?? day.feedback;
    const label = dateText(day.date, { weekday: 'short', day: 'numeric', month: 'long' });
    return `<div class="card sheet-history-card">
      <button class="sheet-history-toggle" type="button" data-action="history-toggle" data-index="${index}" aria-expanded="false" aria-controls="${titleId}-history-${index}">
        <span class="sheet-history-meta"><span class="sheet-label">${escape(label)}</span>
        ${verdict === 'hit' ? '<span class="sheet-small-label">совпало ✓</span>' : verdict === 'miss' ? '<span class="sheet-small-label muted">не совсем</span>' : ''}</span>
        <span class="sheet-story sheet-body">${escape(historyForecast(day))}</span>
      </button>
      <div id="${titleId}-history-${index}" class="sheet-reveal sheet-history-retro" aria-hidden="true" inert><div></div></div>
    </div>`;
  }).join('');
  return `<header class="sheet-header sheet-history-header">
    <h2 class="sheet-history-title" id="${titleId}">Прошлые прогнозы</h2>
    <button class="pill sheet-history-week" type="button" data-action="week">Итоги недели</button>
  </header>
  <div class="sheet-scroll sheet-history-body">${panels || '<p class="sheet-small muted">Здесь будут прогнозы прошлых дней — можно будет вернуться и сравнить.</p>'}</div>`;
}

function criticalSpring(stiffness) {
  const w = Math.sqrt(stiffness);
  const rest = 6.7;
  const samples = Array.from({ length: 25 }, (_, index) => {
    const t = rest * index / 24;
    return index === 24 ? 1 : 1 - (1 + t) * Math.exp(-t);
  });
  return { duration: Math.round(rest * 1000 / w), easing: `linear(${samples.join(',')})` };
}

export function mountSheet(root, kind, opts = {}, ctx) {
  const dayList = list(ctx.days);
  const today = ctx.today?.date ?? dayList.find(day => rawOf(day).offset === 0)?.date ?? localDate();
  const day = opts.day ?? (Object.hasOwn(statFields, kind)
    ? dayList.find(entry => entry.date === today) : dayList.find(entry => entry.date === offsetDate(today, -1)));
  const titleId = `sheet-title-${++titleSequence}`;
  const previousLabel = root.getAttribute('aria-labelledby');
  const addedClass = !root.classList.contains('app-sheet');
  root.classList.add('app-sheet');
  root.setAttribute('aria-labelledby', titleId);
  const panel = document.createElement('section');
  panel.className = 'sheet-local';
  root.replaceChildren(panel);

  const events = new AbortController();
  const timers = new Set();
  const workApps = workAppsFor(ctx.persona);
  const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const isStat = Object.hasOwn(statFields, kind);
  let feedbackStore;
  let reviewAnswers;
  let exploreDay;
  let exploreNextLimit = 3;
  let review;
  let loaded = false;
  let pending = null;
  let exploreItems = [];
  let catalogue = [];
  let exploreSeed;
  let history = [];
  let resizeAnimation;
  let disposed = false;
  const expandedFacts = new Set();

  function later(fn, milliseconds) {
    const timer = setTimeout(() => {
      timers.delete(timer);
      fn();
    }, milliseconds);
    timers.add(timer);
  }

  function scrollNewest() {
    const scroll = panel.querySelector('.sheet-scroll');
    scroll?.scrollTo({ top: scroll.scrollHeight, behavior: reduced ? 'instant' : 'smooth' });
  }

  function update(markup, { resize = false, focus, latest = false } = {}) {
    resizeAnimation?.cancel();
    const before = panel.offsetHeight;
    const scrollTop = panel.querySelector('.sheet-scroll')?.scrollTop ?? 0;
    panel.innerHTML = markup;
    const after = panel.offsetHeight;
    if (resize && !reduced && before && before !== after) {
      resizeAnimation = panel.animate([{ height: `${before}px` }, { height: `${after}px` }], criticalSpring(300));
    }
    const scroll = panel.querySelector('.sheet-scroll');
    if (scroll) scroll.scrollTop = scrollTop;
    if (focus) focus.map(selector => panel.querySelector(selector)).find(Boolean)?.focus({ preventScroll: true });
    if (latest) scrollNewest();
  }

  function reviewKey() {
    return `${review.kind}:${review.date}`;
  }

  function reviewContent(animateFeedback = false) {
    const verdict = feedbackStore[reviewKey()] ?? review.input?.feedback;
    const answered = normalizeAnswers(reviewAnswers[reviewKey()]);
    const thread = answered.filter(item => item.text);
    const questions = review.questions.filter(question => !answered.some(answer => answer.id === question.id && answer.text));
    const ready = loaded && !review.error && review.text != null;
    const evidence = ready && review.signals.length ? `<div class="sheet-evidence">
      <p class="sheet-label muted">На чём основано</p>
      ${review.signals.map(signal => `<div class="sheet-signal">
        <span class="${signal.positive ? 'sheet-accent' : 'muted'}" aria-hidden="true">${signal.positive ? '＋' : '•'}</span>
        <div><p class="sheet-body sheet-emphasis">${escape(signal.title)}</p><p class="sheet-small muted">${escape(signal.detail)}</p></div>
      </div>`).join('')}
    </div>` : '';
    return `${header(review.title, titleId)}<div class="sheet-scroll sheet-review-body">
      ${!loaded ? writing() : `<p class="sheet-prose${ready ? '' : ' muted'}">${escape(review.error || review.text)}</p>`}
      ${evidence}
      ${ready ? thread.map(answer => `<div class="sheet-review-answer">
        <p class="sheet-label sheet-accent sheet-emphasis">${escape(answer.label)}</p>
        <p class="sheet-body">${escape(answer.text)}</p>
      </div>`).join('') : ''}
      ${ready && questions.length ? `<div class="chips sheet-review-chips">
        ${questions.map((question, index) => `<button class="chip sheet-review-chip" type="button" data-action="followup" data-index="${index}"${pending ? ' disabled' : ''}${pending === question.id ? ' aria-busy="true"' : ''}>
          ${pending === question.id ? '<span class="sheet-spinner" aria-hidden="true"></span>' : ''}${escape(question.text)}
        </button>`).join('')}
      </div>` : ''}
      ${ready && review.date ? `<div class="sheet-feedback">${feedbackMarkup(verdict, animateFeedback)}</div>` : ''}
    </div>`;
  }

  function openReview(reviewKind, target, focus) {
    feedbackStore = ctx.store.reviewFeedback ??= {};
    reviewAnswers = ctx.store.sheetReviewAnswers ??= {};
    review = reviewModel(reviewKind, target, dayList, today, ctx, workApps);
    const key = reviewKey();
    const saved = reviewAnswers[key] ?? [];
    const preset = Array.isArray(review.input?.answers) ? normalizeAnswers(review.input.answers).filter(item => item.text) : [];
    reviewAnswers[key] = [...preset.filter(item => !saved.some(answer => answer.id === item.id)), ...saved];
    for (const answer of reviewAnswers[key]) {
      answer.text ??= readChatAnswer(ctx, answer.request) ?? undefined;
    }
    loaded = false;
    panel.dataset.sheet = 'review';
    update(reviewContent(), { resize: Boolean(focus), focus });
    later(() => {
      loaded = true;
      update(reviewContent(), { resize: true });
    }, 420);
  }

  function startReviewFollowup(index) {
    const key = reviewKey();
    const answers = reviewAnswers[key];
    const question = review.questions.filter(item => !answers.some(answer => answer.id === item.id && answer.text))[index];
    if (!question || pending) return;
    pending = question.id;
    update(reviewContent());
    later(() => {
      const fixture = fixtureAnswer(review.input, question);
      const text = textOf(fixture) ?? (!fixture?.error ? localReviewAnswer(review, question) : null);
      pending = null;
      if (text) {
        const previous = answers.find(answer => answer.id === question.id);
        if (previous) previous.text = text;
        else answers.push({ id: question.id, label: question.text, text });
        ctx.save();
      }
      if (!disposed) update(reviewContent(), { resize: true, focus: ['.sheet-review-chip:not(:disabled)', '.sheet-close'] });
    }, 300);
  }

  function exploreStatus() {
    const consumed = new Set(exploreItems.filter(item => item.text).map(item => item.id));
    const used = Math.max(0, consumed.size - list(exploreSeed?.answered).length);
    const left = Math.max(0, (exploreSeed?.left ?? (5 - list(exploreSeed?.answered).length)) - used);
    const candidates = left ? catalogue.filter(item => !consumed.has(item.id)).slice(0, exploreNextLimit) : [];
    return { left, candidates };
  }

  function exploreContent() {
    const { left, candidates } = exploreStatus();
    const error = exploreSeed?.error;
    const caption = loaded && !error ? (left ? `Осталось вопросов на сегодня: ${left}` : 'На сегодня всё — завтра будут новые') : '';
    const items = exploreItems.map((item, index) => {
      const open = expandedFacts.has(index);
      const facts = list(item.facts);
      const factsId = `${titleId}-facts-${index}`;
      const toggle = open ? 'Скрыть, на чём основано' : 'На чём основано';
      return `<article class="sheet-explore-item">
        <p class="sheet-label-large sheet-emphasis sheet-accent">${escape(item.label)}</p>
        ${item.loading ? writing() : item.error ? `<p class="sheet-body muted">${escape(item.error)}</p>` : `
          <p class="sheet-prose">${escape(item.text)}</p>
          ${facts.length ? `<button class="sheet-facts-toggle sheet-label muted" type="button" data-action="facts" data-index="${index}" aria-expanded="${open}" aria-controls="${factsId}">${toggle}</button>
          <div class="sheet-reveal${open ? ' sheet-reveal-open' : ''}" id="${factsId}" aria-hidden="${!open}"${open ? '' : ' inert'}><div>
            <ul class="sheet-facts sheet-small muted">${facts.map(fact => `<li>${escape(fact)}</li>`).join('')}</ul>
          </div></div>` : ''}`}
      </article>`;
    }).join('');
    return `${header('Спросить о себе', titleId, { caption })}
      <div class="sheet-scroll sheet-explore-body">
        ${!loaded ? writing() : error ? `<p class="sheet-prose muted">${escape(error)}</p>`
          : items || (!candidates.length ? `<p class="sheet-prose muted">${noExplore}</p>` : '')}
      </div>
      ${loaded && !error && !pending && candidates.length ? `<div class="sheet-explore-next">
        <div class="sheet-explore-next-inner">
          <p class="sheet-label muted">${items ? 'Ещё можно спросить' : 'О чём рассказать?'}</p>
          <div class="chips">${candidates.map((question, index) => `<button class="chip sheet-explore-chip" type="button" data-action="explore" data-index="${index}">${escape(question.text)}</button>`).join('')}</div>
        </div>
      </div>` : ''}`;
  }

  function openExplore() {
    const store = ctx.store.sheetExplore ??= {};
    exploreDay = store[today] ??= { answered: [] };
    exploreSeed = opts.explore ?? ctx.persona?.explore ?? ctx.explore;
    const completedDays = dayList.filter(entry => entry.date < today).slice(0, 31).reverse();
    const computed = exploreCatalogue(completedDays, workApps);
    catalogue = Array.isArray(exploreSeed?.next)
      ? exploreSeed.next.map(item => ({ ...computed.find(question => question.id === item.id), ...item }))
      : computed;
    exploreItems = normalizeAnswers(exploreSeed?.answered);
    for (const item of exploreDay.answered) {
      const text = item.text ?? readChatAnswer(ctx, item.request);
      if (text && !exploreItems.some(answer => answer.id === item.id)) exploreItems.push({ ...item, text });
    }
    panel.dataset.sheet = 'explore';
    update(exploreContent());
    later(() => {
      loaded = true;
      update(exploreContent(), { resize: true, latest: true });
    }, 420);
  }

  function askExplore(index) {
    const question = exploreStatus().candidates[index];
    if (pending || !question) return;
    pending = question.id;
    const item = { id: question.id, label: question.text, loading: true };
    exploreItems.push(item);
    const outgoing = panel.querySelector('.sheet-explore-next');
    update(exploreContent(), { resize: true, latest: true });
    if (outgoing && !reduced) {
      outgoing.inert = true;
      outgoing.setAttribute('aria-hidden', 'true');
      outgoing.classList.add('sheet-explore-next-leave');
      panel.append(outgoing);
      later(() => outgoing.remove(), 200);
      scrollNewest();
    }
    later(() => {
      const fixture = fixtureAnswer(exploreSeed, question);
      const facts = list(fixture?.facts ?? question.facts);
      const text = textOf(fixture);
      pending = null;
      item.loading = false;
      if (fixture?.error) item.error = fixture.error;
      else if (text) {
        exploreNextLimit = 2;
        Object.assign(item, { text, facts });
        exploreDay.answered.push({ id: item.id, label: item.label, text, facts });
        ctx.save();
      } else if (facts.length) {
        // With the demo fixture, the computed facts are the local answer.
        exploreNextLimit = 2;
        const first = facts[0];
        const second = facts[1];
        const data = [first, second].filter(Boolean).map(fact => /[.!?]$/.test(fact) ? fact : fact + '.').join(' ');
        Object.assign(item, { text: data, facts });
        exploreDay.answered.push({ id: item.id, label: item.label, text: data, facts });
        ctx.save();
      } else if (exploreSeed) {
        const request = { source: 'explore', question: question.text, from: list(ctx.store.chat?.items).length };
        exploreDay.answered.push({ id: item.id, label: item.label, request, facts });
        exploreItems.pop();
        ctx.save();
        ctx.openChat({ source: 'explore', question: question.text });
      } else {
        item.error = noQuestionData;
      }
      if (!disposed) update(exploreContent(), { resize: true, latest: true, focus: ['.sheet-explore-chip', '.sheet-facts-toggle', '.sheet-close'] });
    }, 420);
  }

  function toggleReveal(button, open) {
    const reveal = document.getElementById(button.getAttribute('aria-controls'));
    if (!reveal) return;
    button.setAttribute('aria-expanded', String(open));
    reveal.setAttribute('aria-hidden', String(!open));
    reveal.inert = !open;
    reveal.classList.toggle('sheet-reveal-open', open);
  }

  function toggleHistory(button, index, open) {
    const card = button.closest('.sheet-history-card');
    const target = history[index];
    const raw = rawOf(target);
    const insight = raw.insights?.[`retro:${target.date}`] ?? target.retro ?? raw.retro ?? target.review;
    const body = card.querySelector('.sheet-reveal > div');
    card.classList.toggle('sheet-history-open', open);
    toggleReveal(button, open);
    if (open && insight && !body.childElementCount) {
      body.innerHTML = insightLine({ loading: true }, 'Как вышло');
      later(() => { body.innerHTML = insightLine(insight, 'Как вышло'); }, 420);
    }
  }

  panel.addEventListener('click', event => {
    const button = event.target.closest('button[data-action]');
    if (!button) return;
    const index = Number(button.dataset.index);
    const open = button.getAttribute('aria-expanded') !== 'true';
    switch (button.dataset.action) {
      case 'close': ctx.closeSheet(); break;
      case 'week': openReview('week', undefined, ['.sheet-close']); break;
      case 'followup': startReviewFollowup(index); break;
      case 'explore': askExplore(index); break;
      case 'rate': {
        const key = reviewKey();
        if (feedbackStore[key] || review.input?.feedback) break;
        feedbackStore[key] = button.dataset.value;
        ctx.save();
        const feedback = button.closest('.sheet-feedback');
        const outgoing = button.closest('.sheet-feedback-row');
        outgoing.inert = true;
        outgoing.setAttribute('aria-hidden', 'true');
        outgoing.classList.add('sheet-feedback-leave');
        feedback.insertAdjacentHTML('beforeend', feedbackMarkup(button.dataset.value, true));
        later(() => outgoing.remove(), reduced ? 0 : 160);
        break;
      }
      case 'history-toggle': toggleHistory(button, index, open); break;
      case 'facts':
        if (open) expandedFacts.add(index);
        else expandedFacts.delete(index);
        toggleReveal(button, open);
        button.textContent = open ? 'Скрыть, на чём основано' : 'На чём основано';
        break;
    }
  }, { signal: events.signal });

  if (isStat) {
    panel.dataset.sheet = 'stat';
    update(statContent(kind, day, dayList, today, titleId, true, ctx));
    chartAnimation(panel);
    later(() => {
      const element = panel.querySelector('.sheet-insight');
      if (!element) return;
      const template = document.createElement('template');
      template.innerHTML = statContent(kind, day, dayList, today, titleId, false, ctx);
      const resolved = template.content.querySelector('.sheet-insight');
      if (resolved) element.replaceWith(resolved);
    }, 420);
  } else if (kind === 'explore') {
    openExplore();
  } else if (kind === 'history' && !opts.day) {
    history = dayList.filter(entry => entry.date <= today && historyForecast(entry)).slice(0, 14).filter(entry => entry.date !== today);
    panel.dataset.sheet = 'history';
    update(historyMarkup(history, titleId));
  } else {
    openReview(kind === 'week' ? 'week' : 'day', day);
  }

  return () => {
    disposed = true;
    events.abort();
    timers.forEach(clearTimeout);
    resizeAnimation?.cancel();
    if (panel.parentNode === root) {
      panel.remove();
      if (previousLabel == null) root.removeAttribute('aria-labelledby');
      else root.setAttribute('aria-labelledby', previousLabel);
      if (addedClass) root.classList.remove('app-sheet');
    }
  };
}
