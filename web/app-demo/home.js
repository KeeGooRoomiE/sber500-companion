import {
  dailyQuestion, days, escapeHTML as html, formatMinutes, isEvening, midday,
  nowHour, persona, today, typical,
} from './model.js';
import { animateSpring, setExpanded, tweenNumbers } from './animation.js';
import { retrospectiveSignals } from './sheets.js';

const tagOptions = ['Работа', 'Люди', 'Спорт', 'Сон', 'Дорога', 'Телефон'];
const feels = [
  { id: 'ok', emoji: '😊', title: 'Отлично', color: '#2e8b57' },
  { id: 'meh', emoji: '😐', title: 'Нормально', color: '#d97706' },
  { id: 'hard', emoji: '😮‍💨', title: 'Тяжело', color: '#dc3545' },
];
const stats = [
  { kind: 'screen', title: 'Экран', key: 'screenMinutes', format: formatMinutes },
  { kind: 'sleep', title: 'Сон', key: 'sleepMinutes', format: formatMinutes },
  { kind: 'unlocks', title: 'Разблок.', key: 'unlocks', format: String },
];

function evidence() {
  const normalScreen = typical('screenMinutes', day =>
    day.hourly.slice(0, nowHour + 1).reduce((a, b) => a + b, 0));
  const normalUnlocks = typical('unlocks', day =>
    day.raw.hourly_unlocks.slice(0, nowHour + 1).reduce((a, b) => a + b, 0));
  const facts = [
    { ...stats[0], average: normalScreen },
    { ...stats[2], average: normalUnlocks },
  ];
  return `
    <div class="stack home-evidence" id="forecast-evidence" hidden>
      <p class="home-eyebrow">Что было заметно вчера</p>
      ${retrospectiveSignals(days[1], days, persona).map(signal => `
        <div class="home-signal"><b aria-hidden="true">${signal.positive ? '＋' : '•'}</b><div>
          <strong>${html(signal.title)}</strong><p>${html(signal.detail)}</p>
        </div></div>`).join('')}
      <p class="home-eyebrow">Сегодня к этому часу</p>
      ${facts.map(({ key, title, average, format }) => {
        const value = today[key];
        const max = Math.max(value, average) * 1.27;
        return `<div class="stack home-fact">
          <div class="row"><span>${title}</span> <strong>${format(value)}</strong><span>обычно ${format(average)}</span></div>
          <div class="home-fact-line" aria-hidden="true" style="--ratio:${100 * value / max}%;--normal:${100 * average / max}%"><b></b><i></i></div>
        </div>`;
      }).join('')}
    </div>`;
}

function morning(feedback) {
  return `<div class="stack home-morning">
    <button class="home-daily" data-action="daily">Можешь ответить на дополнительный вопрос про сегодня<span aria-hidden="true">→</span></button>
    <section class="card stack home-hero" data-shared-hero>
      <h2 class="home-eyebrow">Прогноз на сегодня</h2>
      <p class="home-copy">${today.forecast}</p>
      ${isEvening ? `<div class="stack home-midday">
        <h3 class="home-eyebrow">Как идёт день</h3><p class="home-copy">${midday}</p>
      </div>` : ''}
      <button class="home-why" data-action="why" aria-controls="forecast-evidence" aria-expanded="false">
        Почему такой прогноз <span class="home-chevron" aria-hidden="true">▾</span>
      </button>
      ${evidence()}
      <button class="pill home-chat" data-action="chat">Обсудим?</button>
      ${feedback ? `<p class="home-rating">${feedback === 'miss' ? 'Ответ сохранён · не совсем' : 'Ответ сохранён · совпало'}</p>` : ''}
    </section>
  </div>`;
}

function tiles(sleepLabel) {
  return `<div class="home-stats">${stats.map(entry => {
    const value = today[entry.key];
    const usual = typical(entry.key);
    const standout = Math.abs(value - usual) >= usual * .25;
    return `<button class="home-tile" data-action="stat" data-kind="${entry.kind}" ${standout ? 'data-standout' : ''}>
      <span class="home-tile-dot" aria-hidden="true"></span>
      <span class="home-tile-value">${entry.format(0)}</span>
      <span class="home-tile-label">${entry.kind === 'sleep' ? sleepLabel : entry.title}</span>
    </button>`;
  }).join('')}</div>`;
}

function timeline() {
  return `<section class="card stack home-timeline">
    <div class="row home-timeline-heading">
      <h2 class="home-card-heading">Сегодня по часам</h2><small>экран, минут в час</small>
    </div>
    <div class="home-timeline-bars" role="img" aria-label="Экранное время по часам">
      ${today.hourly.map((_, hour) => `<b class="home-hour${hour === nowHour ? ' current' : hour > nowHour ? ' future' : ''}"></b>`).join('')}
    </div>
    <div class="home-timeline-axis" aria-hidden="true"><span>0</span><span>6</span><span>12</span><span>18</span><span>24</span></div>
    <div class="row home-review-actions">
      <button class="pill" data-action="review" data-day="1">Разбор вчера</button>
      <button class="pill filled" data-action="review" data-day="0">Разбор сегодня</button>
    </div>
  </section>`;
}

function history() {
  return `<section class="stack home-history">
    <div class="row home-history-heading"><h2 class="home-card-heading">Прошлые прогнозы</h2>
      <button class="pill" data-action="week">Итоги недели</button>
    </div>
    ${days.slice(1).map((day, i) => `<article class="home-past">
      <button class="home-past-trigger" data-action="past" data-day="${i + 1}" aria-controls="history-detail-${i}" aria-expanded="false">
        <span class="row"><span class="home-past-date">${day.label}</span>
          ${day.feedback ? `<span class="home-verdict ${day.feedback}">${day.feedback === 'hit' ? 'совпало ✓' : 'не совсем'}</span>` : ''}
        </span>
        <span class="home-past-forecast">${day.forecast}</span>
      </button>
      <div class="home-past-detail" id="history-detail-${i}" hidden><h3>КАК ВЫШЛО</h3><p>${day.review}</p></div>
    </article>`).join('')}
  </section>`;
}

function checkinForm() {
  return `<div class="stack checkin-form">
    <h2 class="home-card-heading">Как прошёл день?</h2>
    <div class="checkin-options">
      ${feels.map(feel => `<button class="checkin-feel" data-action="feel" data-feel="${feel.id}"
        aria-label="${feel.title}" aria-pressed="false" style="--feel:${feel.color}">
        <span class="checkin-feel-emoji" aria-hidden="true">${feel.emoji}</span>
        <span class="checkin-feel-label">${feel.title}</span>
      </button>`).join('')}
    </div>
    <div class="stack checkin-tags" hidden>
      <p class="checkin-tag-title">Что повлияло?</p>
      <div class="chips">
        ${tagOptions.map(tag => `<button class="chip" data-action="tag" data-tag="${tag}" aria-pressed="false">${tag}</button>`).join('')}
      </div>
      <p class="checkin-saved" role="status"></p>
    </div>
  </div>`;
}

export function mountHome(root, ctx) {
  const state = ctx.store.checkin?.date === today.date
    ? ctx.store.checkin
    : { date: today.date, feel: null, tags: [], folded: false };
  state.tags ??= [];
  const visible = isEvening || state.feel;
  const checkin = visible ? `<section class="card home-checkin${isEvening ? ' highlighted' : ''}"></section>` : '';
  const name = ctx.store.profile?.answers?.name ?? ctx.store.profile?.name;
  const greeting = isEvening ? 'Добрый вечер' : 'Доброе утро';
  const compact = ctx.store.profile?.depth === 'brief';
  const sleepLabel = ctx.store.profile?.permissions?.sleep === false ? 'Без телефона' : 'Сон';
  root.innerHTML = `<div class="app-home">
    <div class="stack home-column">
      <header class="home-top">
        <h1 class="home-greeting">${greeting}${name ? `,\n${html(name)}` : ''}</h1>
        <button class="home-orb" data-action="profile" aria-label="Расскажи о себе">
          <canvas data-shared-orb aria-hidden="true"></canvas>
        </button>
      </header>
      ${isEvening ? checkin : ''}
      ${morning(ctx.store.morningFeedback?.[today.date])}
      ${compact ? '' : tiles(sleepLabel) + timeline()}
      ${isEvening ? '' : checkin}
      ${history()}
    </div>
  </div>`;
  const scroller = root.querySelector('.app-home');
  const checkinCard = root.querySelector('.home-checkin');
  const orb = root.querySelector('[data-shared-orb]');
  const orbHandle = ctx.applyOrb(orb, 'Calm');
  orbHandle?.setOptions?.({ badge: true });
  let collapseTimer;
  let lastScroll = 0;

  scroller.addEventListener('scroll', () => {
    const offset = scroller.scrollTop;
    ctx.kickBackdrop(lastScroll - offset);
    lastScroll = offset;
  }, { passive: true });

  function renderCheckin(animate = false, focusAction) {
    if (!checkinCard) return;
    const previousHeight = checkinCard.offsetHeight;
    const picked = feels.find(feel => feel.id === state.feel);
    if (state.folded && picked) {
      checkinCard.innerHTML = `<button class="row checkin-summary" data-action="edit-feel">
        <span class="picked" aria-hidden="true">${picked.emoji}</span>
        <span class="status"><span>Сегодня — ${picked.title.toLowerCase()}</span><small class="muted">${state.tags.join(' · ')}</small></span>
        <span class="edit">Изменить</span>
      </button>`;
    } else {
      checkinCard.innerHTML = checkinForm();
      paintFeel();
    }
    const nextHeight = checkinCard.offsetHeight;
    if (animate && previousHeight && previousHeight !== nextHeight) {
      animateSpring(checkinCard, p => ({ height: `${previousHeight + (nextHeight - previousHeight) * p}px` }), 1, 260, 550);
      checkinCard.firstElementChild.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 260, delay: 120, fill: 'backwards' });
    }
    focusAction && checkinCard.querySelector(`[data-action="${focusAction}"]`)?.focus({ preventScroll: true });
  }

  function paintFeel(animate = false) {
    checkinCard.querySelectorAll('.checkin-feel').forEach(button => {
      const picked = state.feel === button.dataset.feel;
      const start = Number(getComputedStyle(button).flexGrow);
      const end = state.feel ? picked ? 2.4 : .55 : 1;
      const emoji = button.querySelector('.checkin-feel-emoji');
      const oldScale = Number(emoji.style.scale || 1);
      const newScale = state.feel ? picked ? 1.12 : .82 : 1;
      button.setAttribute('aria-pressed', String(picked));
      button.style.flexGrow = end;
      emoji.style.scale = newScale;
      const label = button.querySelector('.checkin-feel-label');
      label.style.opacity = !state.feel || picked ? 1 : 0;
      if (animate) {
        animateSpring(button, p => ({ flexGrow: start + (end - start) * p }), .7, 500, 400);
        animateSpring(emoji, p => ({ scale: oldScale + (newScale - oldScale) * p }), .5, 400, 500);
      }
    });
    const tags = checkinCard.querySelector('.checkin-tags');
    const wasHidden = tags.hidden;
    if (animate && wasHidden && state.feel) {
      setExpanded(tags, true);
      tags.querySelectorAll('.chip').forEach((chip, i) => {
        chip.animate([{ opacity: 0, transform: 'translateY(50%)' }, { opacity: 1, transform: 'none' }], {
          duration: 240, delay: 120 + i * 35, fill: 'backwards',
        });
      });
    } else tags.hidden = !state.feel;
    tags.querySelectorAll('[data-tag]').forEach(button =>
      button.setAttribute('aria-pressed', String(state.tags.includes(button.dataset.tag))));
    tags.querySelector('.checkin-saved').textContent = state.tags.length
      ? 'Сохранено ✓ · учту в завтрашнем прогнозе'
      : 'Сохранено ✓ · отметь, что повлияло, и карточка свернётся';
  }

  function commitCheckin() {
    ctx.store.checkin = state;
    ctx.save();
    ctx.setFeel(state.feel);
    clearTimeout(collapseTimer);
    if (state.feel && state.tags.length) {
      collapseTimer = setTimeout(() => {
        const active = checkinCard.contains(document.activeElement);
        state.folded = true;
        ctx.save();
        renderCheckin(true, active ? 'edit-feel' : null);
      }, 4000);
    }
  }

  function toggleWhy(button) {
    const open = button.getAttribute('aria-expanded') === 'false';
    const panel = root.querySelector('#forecast-evidence');
    button.setAttribute('aria-expanded', String(open));
    setExpanded(panel, open);
    if (!open) return;
    panel.querySelectorAll('.home-signal, .home-fact').forEach((item, index) => {
      item.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 260, delay: index * 60, fill: 'backwards' });
      item.animate([{ transform: 'translateY(50%)' }, { transform: 'none' }], {
        duration: 360, delay: index * 60, fill: 'backwards', easing: 'cubic-bezier(.05,.7,.1,1)',
      });
    });
    panel.querySelectorAll('.home-fact-line b').forEach((bar, index) =>
      animateSpring(bar, p => ({ scale: `${p} 1` }), .75, 120, 600, { delay: 150 + index * 90, fill: 'backwards' }));
  }

  root.addEventListener('click', event => {
    const button = event.target.closest('button[data-action]');
    if (!button || !root.contains(button)) return;
    const { action, feel, tag, day, kind } = button.dataset;
    switch (action) {
      case 'profile': ctx.openProfile(orb); break;
      case 'chat': ctx.openChat({ source: 'home', origin: orb, hero: root.querySelector('[data-shared-hero]') }); break;
      case 'daily': ctx.openChat({ source: 'daily', question: dailyQuestion, origin: orb, hero: root.querySelector('[data-shared-hero]') }); break;
      case 'why': toggleWhy(button); break;
      case 'stat': ctx.openSheet(kind, { origin: button, day: today }); break;
      case 'review': ctx.openSheet('day', { day: days[Number(day)], origin: button }); break;
      case 'week': ctx.openSheet('week', { origin: button }); break;
      case 'past': {
        const open = button.getAttribute('aria-expanded') === 'false';
        button.setAttribute('aria-expanded', String(open));
        setExpanded(button.nextElementSibling, open);
        break;
      }
      case 'feel':
        state.feel = feel;
        paintFeel(true);
        commitCheckin();
        break;
      case 'tag':
        state.tags = tagOptions.filter(value => value === tag ? !state.tags.includes(value) : state.tags.includes(value));
        paintFeel();
        commitCheckin();
        break;
      case 'edit-feel':
        state.folded = false;
        clearTimeout(collapseTimer);
        ctx.save();
        renderCheckin(true, 'feel');
        break;
    }
  });

  renderCheckin();
  ctx.setFeel(state.feel);
  if (!compact) {
    root.querySelectorAll('.home-tile-value').forEach((node, i) => {
      const stat = stats[i];
      setTimeout(() => tweenNumbers(node, 900, p => {
        node.textContent = stat.format(Math.floor(today[stat.key] * p));
      }), 350 + i * 90);
    });
    const bars = [...root.querySelectorAll('.home-hour')];
    tweenNumbers(bars[0], 900, p => {
      for (let hour = 0; hour <= nowHour; hour++) {
        const multiplier = Math.min(1, Math.max(0, (p - hour / 48) * 1.6));
        bars[hour].style.height = `${Math.max(2, 64 * today.hourly[hour] / 60 * multiplier)}px`;
      }
    });
  }

  // Stagger the release's home blocks independently of the shared orb and hero.
  const entrance = [
    ['.home-daily', 300], ['.home-checkin', 300], ['.home-stats', 220], ['.home-timeline', 260],
  ];
  for (const [selector, delay] of entrance) {
    const block = root.querySelector(selector);
    if (!block) continue;
    block.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 360, delay, fill: 'backwards' });
    block.animate([{ transform: 'translateY(25%)' }, { transform: 'none' }], {
      duration: 460, delay, easing: 'cubic-bezier(.05,.7,.1,1)', fill: 'backwards',
    });
  }
  return () => {
    clearTimeout(collapseTimer);
    orbHandle?.dispose?.();
  };
}
