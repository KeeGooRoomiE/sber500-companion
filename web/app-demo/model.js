import { persona } from './persona.js';

export { persona };

export const nowHour = new URLSearchParams(location.search).get('time') === 'morning' ? 10 : 18;
export const isEvening = nowHour >= 18;
export const formatMinutes = minutes => `${Math.floor(minutes / 60)}ч ${minutes % 60}м`;

export function escapeHTML(value) {
  return String(value ?? '').replace(/[&<>"']/g, char => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  })[char]);
}

const dateFormat = new Intl.DateTimeFormat('ru-RU', {
  weekday: 'short', day: 'numeric', month: 'long',
});
const dateStamp = date => [
  date.getFullYear(),
  String(date.getMonth() + 1).padStart(2, '0'),
  String(date.getDate()).padStart(2, '0'),
].join('-');
const sum = list => list.reduce((total, val) => total + val, 0);

const forecasts = [
  'Много работы в чатах, но вечером телефон удалось отложить. Сегодня фокус может прийти уже в первой половине дня.',
  'Вчера вечером переписок было меньше. После таких вечеров утро может пройти ровнее, даже если к обеду рабочие чаты снова оживут.',
  'Сон в привычном диапазоне, и поздних открытий телефона было мало. Похоже, начать день получится без спешки.',
  'Вчера к обеду ты чаще заглядывал в телефон. Если сегодня будет так же, на переключения между делами может уйти больше времени.',
  'Вчера получилось вовремя закончить рабочий день. Сегодня окно для фокуса скорее откроется до обеда.',
  'Утро может пройти ровно. Если переписок будет больше обычного, к вечеру переключаться между делами может быть сложнее.',
  'Вчера рабочие чаты продолжались вечером. Сегодня фокус может прийти позже, особенно если утро снова будет плотным.',
];

function normalize(raw, forecast, isToday = false) {
  const localDate = new Date();
  localDate.setDate(localDate.getDate() + raw.offset);
  const label = dateFormat.format(localDate);
  const mood = raw.feel || null;
  const tags = ({ ok: ['Работа'], meh: ['Работа', 'Телефон'], hard: ['Работа', 'Сон', 'Телефон'] })[mood] ?? [];
  const short = `Экран — ${formatMinutes(raw.screen_min)}, разблокировок — ${raw.unlocks}.`;
  const review = isToday
    ? `К этому часу ${short.charAt(0).toLowerCase() + short.slice(1)} Чаты по-прежнему занимают заметную часть дня, но после вчерашнего вечера ритм спокойнее.`
    : mood === 'hard'
      ? `${short} Telegram занял ${formatMinutes(raw.top_apps[0].minutes)}, часть переписки осталась на поздний вечер. Перед этим ты спал ${formatMinutes(raw.sleep_min)} и отметил, что день был тяжёлым.`
      : `${short} Сон — ${formatMinutes(raw.sleep_min)}. Большая часть экранного времени пришлась на рабочие чаты и дневные дела.`;
  return {
    date: dateStamp(localDate), label: label[0].toLocaleUpperCase('ru') + label.slice(1),
    screenMinutes: raw.screen_min, sleepMinutes: raw.sleep_min, unlocks: raw.unlocks,
    hourly: raw.hourly_screen, mood, tags, forecast, review, raw,
    feedback: mood === 'hard' ? 'miss' : mood === 'ok' ? 'hit' : null,
  };
}

const sample = persona.days.at(-2);
const yesterday = persona.days.at(-1);
const capAtHour = values => values.map((value, hour) => hour <= nowHour ? value : 0);
const screen = capAtHour(sample.hourly_screen);
const unlocks = capAtHour(sample.hourly_unlocks);
const todayRaw = {
  ...sample,
  offset: 0,
  feel: null,
  screen_min: sum(screen),
  unlocks: sum(unlocks),
  sleep_min: yesterday.sleep_min,
  bedtime: yesterday.bedtime,
  wakeup: yesterday.wakeup,
  hourly_screen: screen,
  hourly_unlocks: unlocks,
  hourly_steps: capAtHour(sample.hourly_steps),
  steps: sum(capAtHour(sample.hourly_steps)),
  last_unlock: `${nowHour}:24`,
  top_apps: sample.top_apps.map(app => ({
    ...app, minutes: Math.round(app.minutes * sum(screen) / sample.screen_min),
  })),
};
const forecast = `Вчера в Telegram ушло ${formatMinutes(yesterday.top_apps[0].minutes)}, а последний раз ты разблокировал телефон в ${yesterday.last_unlock}. Ночью ты спал ${formatMinutes(yesterday.sleep_min)}. После такого вечера и короткого сна фокус сегодня может прийти позже обычного.`;

export const today = normalize(todayRaw, forecast, true);
export const days = [
  today,
  ...persona.days.map((row, i) => normalize(row, forecasts[i])).reverse(),
];

export const dailyQuestion = 'Вчера рабочие чаты заняли больше времени обычного. Ты заходил по делу или телефон сам отвлекал?';
export const midday = 'Сегодня рабочие чаты снова заметны, но к этому часу телефон отнимает меньше внимания, чем вчера. Есть шанс закончить день спокойнее.';

export function typical(target, getter = day => day[target]) {
  const values = days.slice(1).map(getter).filter(Number.isFinite);
  return values.length ? Math.round(sum(values) / values.length) : 0;
}
