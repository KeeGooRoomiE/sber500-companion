import { cubicProgress, springProgress } from './animation.js';

const QUESTIONS = [
  { id: 'name', title: 'Как к тебе обращаться?', hint: 'Имя остаётся на телефоне — только для приветствия', text: true },
  { id: 'work_apps', title: 'Какие из твоих приложений — рабочие?', hint: 'Так я отличу напряжённый рабочий день от обычного залипания', multi: true },
  { id: 'work_place', title: 'Где ты обычно работаешь или учишься?', options: ['Из дома', 'В офисе', 'По-разному', 'Сейчас не работаю'], once: true },
  { id: 'triggers', title: 'Что чаще всего выбивает из колеи?', hint: 'Можно несколько — на это я буду смотреть в первую очередь', options: ['Работа и звонки', 'Недосып', 'Погода', 'Люди', 'Нагрузка и спорт', 'Ничего особенного'], multi: true, once: true },
  { id: 'bedtime', title: 'Во сколько обычно ложишься?', options: ['До 23:00', '23:00–00:00', 'После полуночи', 'По-разному'], time: '23:30', once: true },
  { id: 'wake', title: 'Во сколько обычно встаёшь?', options: ['До 7:00', '7:00–8:00', '8:00–9:00', 'Позже'], time: '07:30', once: true },
  { id: 'wearable', title: 'Носишь часы или фитнес-браслет?', hint: 'С ними сон считается точнее', options: ['Да, каждый день', 'Иногда', 'Нет'], once: true },
  { id: 'goal', title: 'Что хочется понять или изменить?', hint: 'Можно несколько', options: ['Меньше телефона', 'Лучше спать', 'Меньше стресса', 'Больше движения', 'Понять, что влияет на настроение', 'Просто наблюдать'], multi: true, once: true },
  { id: 'morning_time', title: 'Когда присылать утренний прогноз?', hint: '«Когда возьму телефон» — сразу после первой разблокировки утром', options: ['Когда возьму телефон', '7:00', '7:40', '8:30', '9:30'], time: '07:40' },
  { id: 'evening_time', title: 'Когда спрашивать, как прошёл день?', options: ['19:30', '20:30', '21:30', '22:30'], time: '20:30' },
  { id: 'depth', title: 'Сколько показывать?', hint: 'Можно поменять в любой момент', options: ['Подробно — цифры и графики', 'Коротко — только прогноз'] },
  { id: 'tone', title: 'Как тебе удобнее, чтобы я говорил?', hint: 'Меняется только подача — факты и осторожность выводов одинаковые', options: ['Мягко, с поддержкой', 'Спокойно, без лишнего', 'Коротко и прямо'] },
];

const PERMISSIONS = [
  ['usage', 'Видеть экран и разблокировки?', 'Основа прогноза. Видим минуты и какие приложения открывались — не то, что на экране.'],
  ['steps', 'Считать шаги?', 'Только число шагов за день. Без них прогноз чуть грубее.'],
  ['sleep', 'Считать сон точнее?', 'Только длительность и время — без пульса и стадий. Сейчас считаем по паузе без экрана.'],
  ['notifications', 'Присылать прогноз?', 'Три уведомления в день: прогноз утром, вопрос вечером и разбор. Больше не будет.'],
  ['background', 'Работать в фоне?', 'Почти не тратит батарею. Без этого Android усыпляет приложение и уведомления не приходят.'],
];

const AUTHOR = 'spartan.dgs.121@icloud.com';

const APP_NAMES = {
  'org.telegram.messenger': 'Telegram',
  'com.bitrix24.android': 'Битрикс24',
  'com.google.android.youtube': 'YouTube',
  'com.instagram.android': 'Instagram',
};
const CLARIFY_PROMPT = 'Переписка поздно вечером чаще рабочая или личная?';
const CLARIFY_OPTIONS = ['Чаще рабочая', 'Чаще личная', 'По-разному'];
let mountCount = 0;

function element(tag, classes, text) {
  const node = document.createElement(tag);
  if (classes) node.className = classes;
  if (text !== undefined) node.textContent = text;
  return node;
}

function button(label, classes, action) {
  const node = element('button', classes, label);
  node.type = 'button';
  node.addEventListener('click', action);
  return node;
}

function link(label, href, classes = 'pr-text-button') {
  const node = element('a', classes, label);
  node.href = href;
  if (href.startsWith('https:')) {
    node.target = '_blank';
    node.rel = 'noopener noreferrer';
  }
  return node;
}

function mail(subject, body) {
  const params = new URLSearchParams({ subject });
  if (body) params.set('body', body);
  return `mailto:${AUTHOR}?${params.toString().replaceAll('+', '%20')}`;
}

function chipsFor(label, selected, action) {
  const chip = button(label, 'chip', action);
  chip.setAttribute('aria-pressed', String(selected));
  return chip;
}

function appName(packageName) {
  return APP_NAMES[packageName] ?? packageName.split('.').at(-1);
}

function topApps(days) {
  const totals = new Map();
  for (const day of days.filter(({ offset }) => offset >= -7 && offset <= 0)) {
    for (const { package: name, minutes } of day.top_apps ?? []) {
      if (!name || name.includes('launcher') || name === 'com.miui.home' || name === 'ru.keegoo.companion') continue;
      totals.set(name, (totals.get(name) ?? 0) + minutes);
    }
  }
  return [...totals].sort((a, b) => b[1] - a[1]).slice(0, 10).map(([name]) => name);
}

function splitAnswer(value) {
  return (value ?? '').split(',').map(part => part.trim()).filter(Boolean);
}

function exactTime(value) {
  return /^(?:[01]?\d|2[0-3]):[0-5]\d$/.test(value ?? '');
}

export function mountProfile(root, ctx) {
  const fixture = ctx.persona ?? {};
  const days = fixture.days ?? [];
  const apps = topApps(days);
  const state = ctx.store.profile ??= {};
  const answers = state.answers ??= { ...fixture.profile };
  if (answers.depth) state.depth = /коротк/i.test(answers.depth) ? 'brief' : 'full';
  const permissions = state.permissions ??= {
    usage: apps.length > 0,
    steps: days.some(day => day.steps > 0),
    sleep: days.some(day => day.sleep_min > 0),
    notifications: false,
    background: false,
  };
  const id = `profile-${++mountCount}`;
  const screen = element('section', 'app-profile');
  const controls = new AbortController();
  const timers = new Map();
  const folded = new Set(QUESTIONS.filter(q => q.once && Object.hasOwn(answers, q.id)).map(q => q.id));
  const drafts = new Map();
  let questions = availableQuestions();
  let expanded = questions.find(q => !Object.hasOwn(answers, q.id))?.id;
  let showPast = false;
  let summaryOpen = false;
  let clarifyOpen = false;
  let titleTaps = 0;
  let dialogOrigin;
  let disposed = false;

  function availableQuestions() {
    return QUESTIONS.filter(q => q.id !== 'work_apps' || (permissions.usage && apps.length > 0));
  }

  const toolbar = element('div', 'row pr-toolbar');
  const back = button('←', 'icon-button', () => ctx.back());
  back.setAttribute('aria-label', 'Назад');
  toolbar.append(back);

  const intro = element('header', 'pr-intro');
  const orbSlot = element('div', 'pr-orb-slot');
  const canvas = element('canvas', 'pr-orb-canvas');
  canvas.width = canvas.height = 208;
  canvas.setAttribute('data-shared-orb', '');
  canvas.setAttribute('aria-hidden', 'true');
  const orb = button('', 'pr-orb', openChat);
  orb.setAttribute('aria-label', 'Поговорить с компаньоном');
  orb.append(canvas);
  const invitation = button('поговорим?', 'pr-bubble', openChat);
  orbSlot.append(orb, invitation);
  const title = element('h1', 'pr-title', 'Расскажи о себе');
  title.id = `${id}-title`;
  title.addEventListener('click', () => {
    titleTaps += 1;
    if (titleTaps === 25) {
      titleTaps = 0;
      openDiagnostics();
    }
  });
  screen.setAttribute('aria-labelledby', title.id);
  const progressRegion = element('div', 'pr-progress-region');
  intro.append(orbSlot, title, element('p', 'muted', 'Пара коротких вопросов — так я точнее разберу твои дни. Имя остаётся на телефоне.'), progressRegion);

  const permissionsRegion = element('section', 'stack pr-list');
  const questionsRegion = element('div', 'stack pr-list');
  const pastRegion = element('div', 'pr-past');
  const contact = element('footer', 'pr-contact');
  contact.append(
    element('p', 'muted', 'Это приложение делает один человек. Если что-то непонятно, мешает или не хватает, мне правда важно это услышать.'),
    button('Написать автору', 'pr-text-button', openAuthor),
  );
  const dialog = element('dialog', 'pr-dialog');
  dialog.setAttribute('aria-labelledby', `${id}-dialog-title`);
  dialog.addEventListener('keydown', event => {
    if (event.key === 'Escape') event.stopPropagation();
  });
  const routeVisibility = new MutationObserver(() => {
    if ((root.inert || root.hidden) && dialog.open) dialog.close();
  });
  routeVisibility.observe(root, { attributes: true, attributeFilter: ['inert', 'hidden'] });
  dialog.addEventListener('close', () => {
    if (dialog.open) return;
    if (!root.inert && !root.hidden && dialogOrigin?.isConnected) dialogOrigin.focus({ preventScroll: true });
    dialogOrigin = undefined;
  });
  dialog.addEventListener('click', event => {
    if (event.target !== dialog) return;
    const rect = dialog.getBoundingClientRect();
    if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) dialog.close();
  });
  const content = element('div', 'pr-content');
  content.append(intro, permissionsRegion, questionsRegion, pastRegion, contact);
  screen.append(toolbar, content, dialog);
  renderPermissions();
  renderQuestions();
  root.replaceChildren(screen);
  const stopOrb = ctx.applyOrb(canvas, 'Calm');
  const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
  let dockFrame = 0;
  let docked = false;
  let dockProgress = 0;
  let hideProgress = 0;
  let blackout = 0;
  screen.addEventListener('scroll', dockOrb, { passive: true, signal: controls.signal });
  window.addEventListener('resize', paintDock, { passive: true, signal: controls.signal });
  paintDock();

  function openChat(event) {
    ctx.openChat({ source: 'profile', origin: event.currentTarget });
  }

  function paintDock() {
    const safeTop = Number.parseFloat(getComputedStyle(toolbar).paddingTop) || 0;
    const size = 104 + (28 - 104) * Math.max(0, Math.min(1, dockProgress));
    const shown = size * (1 - hideProgress * .92);
    const center = 139 + safeTop + (safeTop / 2 - 139 - safeTop) * dockProgress;
    orb.style.top = `${center - shown / 2}px`;
    orb.style.width = orb.style.height = `${shown}px`;
    orb.style.opacity = String(1 - hideProgress);
    stopOrb?.setOptions?.({ blackout, sizeFraction: size / 104 });
    const bubbleHeight = invitation.offsetHeight;
    invitation.style.top = `${center - shown / 2 - 1.5 * bubbleHeight}px`;
    const disabled = dockProgress >= .6;
    invitation.toggleAttribute('data-docked', disabled);
    invitation.inert = disabled;
    orb.inert = hideProgress >= .99;
  }

  function dockOrb() {
    const next = docked ? screen.scrollTop >= 6 : screen.scrollTop > 24;
    if (next === docked) return;
    docked = next;
    cancelAnimationFrame(dockFrame);
    if (reducedMotion.matches) {
      dockProgress = hideProgress = blackout = Number(docked);
      paintDock();
      return;
    }

    const initial = { dock: dockProgress, hide: hideProgress, blackout };
    const start = performance.now();
    const ease = time => cubicProgress(time, .25, .1, .25, 1);
    const mix = (from, to, p) => from + (to - from) * p;
    function tick(now) {
      const time = now - start;
      if (docked) {
        dockProgress = mix(initial.dock, 1, ease(time / 320));
        blackout = mix(initial.blackout, 1, ease((time - 230) / 90));
        hideProgress = mix(initial.hide, 1, ease((time - 320) / 120));
      } else {
        const springTime = Math.max(0, time - 50);
        hideProgress = mix(initial.hide, 0, ease(time / 50));
        blackout = mix(initial.blackout, 0, ease(springTime / 160));
        dockProgress = mix(initial.dock, 0, springTime < 650 ? springProgress(springTime / 1000, .5, 260) : 1);
      }
      paintDock();
      if (time < (docked ? 440 : 700)) dockFrame = requestAnimationFrame(tick);
    }
    dockFrame = requestAnimationFrame(tick);
  }

  function showDialog(titleText, body) {
    const heading = element('h2', '', titleText);
    heading.id = `${id}-dialog-title`;
    const close = button('×', 'icon-button', () => dialog.close());
    close.setAttribute('aria-label', 'Закрыть');
    const header = element('div', 'row pr-dialog-header');
    header.append(heading, close);
    body.classList.add('pr-dialog-body');
    if (!dialog.open) dialogOrigin = document.activeElement;
    dialog.replaceChildren(header, body);
    if (!dialog.open) dialog.showModal();
    else close.focus();
  }

  function describeAnswer(q) {
    if (!Object.hasOwn(answers, q.id)) return 'Не отвечено';
    if (q.id === 'work_apps') return splitAnswer(answers[q.id]).map(appName).join(', ') || 'Нет рабочих';
    return answers[q.id];
  }

  function isVisible(q) {
    return showPast || !folded.has(q.id);
  }

  function updateProgress() {
    const answered = questions.filter(q => Object.hasOwn(answers, q.id)).length;
    progressRegion.replaceChildren();
    if (answered === questions.length) return;
    const row = element('div', 'row pr-progress');
    const progress = element('progress');
    progress.max = questions.length;
    progress.value = answered;
    progress.setAttribute('aria-label', 'Заполненность профиля');
    const count = element('span', 'muted', `${answered} из ${questions.length}`);
    count.setAttribute('aria-hidden', 'true');
    row.append(progress, count);
    progressRegion.append(row);
  }

  function updatePast() {
    const count = questions.filter(q => folded.has(q.id)).length;
    let toggle = pastRegion.firstElementChild;
    if (!count && !showPast) {
      pastRegion.replaceChildren();
      return;
    }
    if (!toggle) {
      toggle = button('', 'pr-text-button', () => {
        showPast = !showPast;
        if (!showPast && folded.has(expanded)) expanded = undefined;
        renderQuestions();
      });
      toggle.setAttribute('aria-controls', `${id}-questions`);
      pastRegion.append(toggle);
    }
    toggle.textContent = showPast ? 'Скрыть прошлые ответы' : `Изменить прошлые ответы (${count})`;
    toggle.setAttribute('aria-expanded', String(showPast));
  }

  function saveAnswer(q, value) {
    answers[q.id] = value;
    if (q.id === 'depth') state.depth = /коротк/i.test(value) ? 'brief' : 'full';
    drafts.delete(q.id);
    ctx.save();
    if (q.once && !showPast) {
      clearTimeout(timers.get(q.id));
      timers.set(q.id, setTimeout(() => {
        timers.delete(q.id);
        folded.add(q.id);
        updatePast();
        if (!showPast) {
          const card = document.getElementById(`${id}-${q.id}`);
          if (card?.contains(document.activeElement)) {
            const focusTarget = card.nextElementSibling?.querySelector('button') ?? pastRegion.querySelector('button');
            focusTarget?.focus({ preventScroll: true });
          }
          if (expanded === q.id) expanded = undefined;
          card?.remove();
        }
      }, 5000));
    }
    expanded = questions.slice(questions.indexOf(q) + 1).find(next => isVisible(next) && !Object.hasOwn(answers, next.id))?.id;
    renderQuestions(expanded ?? q.id);
  }

  function accordion(key, titleText, description, isOpen, toggle, active = false) {
    const card = element('section', `card pr-accordion${active ? ' pr-active' : ''}`);
    card.id = `${id}-${key}`;
    const trigger = button('', 'row pr-accordion-toggle', toggle);
    trigger.setAttribute('aria-expanded', String(isOpen));
    trigger.setAttribute('aria-controls', `${card.id}-body`);
    const labels = element('span', 'pr-question-labels');
    labels.append(element('strong', '', titleText), element('span', 'pr-answer muted', description));
    const chevron = element('span', 'pr-chevron', '▾');
    chevron.setAttribute('aria-hidden', 'true');
    trigger.append(labels, chevron);
    const body = element('div', 'stack pr-accordion-body');
    body.id = `${card.id}-body`;
    body.hidden = !isOpen;
    card.append(trigger, body);
    return { card, body };
  }

  function renderQuestions(focusKey) {
    const rows = [];
    questionsRegion.id = `${id}-questions`;
    const summaryAfter = questions.some(q => q.id === 'work_apps') ? 'work_apps' : 'name';
    for (const q of questions.filter(isVisible)) {
      const isOpen = expanded === q.id;
      const acknowledged = timers.has(q.id) && !showPast;
      const description = describeAnswer(q);
      const { card, body } = accordion(q.id, q.title, acknowledged ? `Учту ✓  ${description}` : description, isOpen, () => {
        expanded = isOpen ? undefined : q.id;
        renderQuestions(q.id);
      }, isOpen);
      if (acknowledged) card.querySelector('.pr-answer').classList.add('pr-ack');
      if (isOpen) renderAnswer(q, body);
      rows.push(card);
      if (q.id === summaryAfter) rows.push(summaryCard());
    }
    questionsRegion.replaceChildren(...rows);
    if (focusKey) document.getElementById(`${id}-${focusKey}`)?.querySelector('button').focus({ preventScroll: true });
    updateProgress();
    updatePast();
  }

  function renderAnswer(q, body) {
    if (q.hint) body.append(element('p', 'muted pr-hint', q.hint));
    if (q.text) {
      const form = element('form', 'stack pr-form');
      const input = element('input', 'pr-input');
      input.placeholder = 'Например, Саша';
      input.autocomplete = 'given-name';
      input.setAttribute('autocapitalize', 'words');
      input.setAttribute('aria-label', 'Имя');
      input.maxLength = 30;
      input.value = drafts.get(q.id) ?? answers[q.id] ?? '';
      const done = element('button', 'pill filled pr-done', 'Готово');
      done.type = 'submit';
      done.disabled = !input.value.trim();
      input.addEventListener('input', () => {
        drafts.set(q.id, input.value);
        done.disabled = !input.value.trim();
      });
      form.addEventListener('submit', event => {
        event.preventDefault();
        if (input.value.trim()) saveAnswer(q, input.value.trim().slice(0, 30));
      });
      form.append(input, done);
      body.append(form);
      return;
    }

    const chips = element('div', 'chips pr-chips');
    body.append(chips);
    if (q.multi) {
      const isApps = q.id === 'work_apps';
      const options = isApps ? apps : q.options;
      const selected = drafts.get(q.id) ?? new Set(splitAnswer(answers[q.id]));
      const done = button('Готово', 'pill filled pr-done', () => {
        saveAnswer(q, [...selected].join(isApps ? ',' : ', ') || ',');
      });
      function updateDone() {
        done.textContent = isApps && !selected.size ? 'Рабочих нет' : 'Готово';
        done.disabled = !isApps && !selected.size;
      }
      for (const option of options) {
        const chip = chipsFor(isApps ? appName(option) : option, selected.has(option), () => {
          if (selected.has(option)) selected.delete(option);
          else selected.add(option);
          chip.setAttribute('aria-pressed', String(selected.has(option)));
          drafts.set(q.id, selected);
          updateDone();
        });
        chips.append(chip);
      }
      updateDone();
      body.append(done);
      return;
    }

    const saved = answers[q.id];
    const options = [...q.options];
    if (saved && !options.includes(saved) && !(q.time && exactTime(saved))) options.unshift(saved);
    for (const option of options) chips.append(chipsFor(option, option === saved, () => saveAnswer(q, option)));
    if (q.time) {
      const custom = exactTime(saved) && !q.options.includes(saved);
      chips.append(chipsFor(custom ? `${saved} ✎` : 'Своё время…', custom, () => openTime(q)));
    }
  }

  function openTime(q) {
    const initial = exactTime(answers[q.id]) ? answers[q.id] : q.time;
    const [hour, minute] = initial.split(':');
    const body = element('form', 'stack pr-time-form');
    const fields = element('div', 'row pr-time-fields');
    const readouts = [
      ['Часы', hour.padStart(2, '0'), 23],
      ['Минуты', minute, 59],
    ].map(([label, value, max], index) => {
      const field = element('label', 'pr-time-field', label);
      const input = element('input', 'pr-input');
      input.type = 'number';
      input.inputMode = 'numeric';
      input.required = true;
      input.min = 0;
      input.max = max;
      input.value = value;
      input.addEventListener('focus', () => selectDial(index));
      input.addEventListener('input', () => selectDial(index));
      field.append(input);
      fields.append(field);
      return input;
    });
    const dial = element('div', 'pr-dial');
    dial.setAttribute('role', 'group');
    const actions = element('div', 'row pr-dialog-actions');
    const done = element('button', 'pill filled', 'Готово');
    done.type = 'submit';
    actions.append(button('Отмена', 'pr-text-button', () => dialog.close()), done);
    body.append(fields, dial, actions);
    body.addEventListener('submit', event => {
      event.preventDefault();
      const value = readouts.map(input => String(input.valueAsNumber).padStart(2, '0')).join(':');
      if (!exactTime(value)) return;
      dialog.close();
      saveAnswer(q, value);
    });

    function selectDial(index) {
      const minutes = index === 1;
      const count = minutes ? 12 : 24;
      const values = Array.from({ length: count }, (_, n) => minutes ? n * 5 : n);
      dial.setAttribute('aria-label', minutes ? 'Выбрать минуты' : 'Выбрать часы');
      dial.replaceChildren(...values.map(value => {
        const label = String(value).padStart(2, '0');
        const tick = chipsFor(label, readouts[index].valueAsNumber === value, () => {
          readouts[index].value = label;
          readouts[1].focus();
          selectDial(1);
        });
        tick.classList.add('pr-tick');
        const angle = value / (minutes ? 60 : 12) * 2 * Math.PI;
        const radius = !minutes && (value === 0 || value > 12) ? 27 : 41;
        tick.style.left = `${50 + Math.sin(angle) * radius}%`;
        tick.style.top = `${50 - Math.cos(angle) * radius}%`;
        return tick;
      }));
    }

    selectDial(0);
    showDialog(q.title, body);
    readouts[0].focus();
  }

  function summaryCard() {
    const { card, body } = accordion('summary', 'Твой профиль', 'То, как я тебя вижу на основе данных', summaryOpen, () => {
      summaryOpen = !summaryOpen;
      renderQuestions('summary');
    });
    if (!summaryOpen) return card;
    const working = permissions.usage ? splitAnswer(answers.work_apps).map(appName) : [];
    const turns = [];
    if (answers.work_place === 'Из дома') turns.push('Ты работаешь или учишься из дома.');
    if (working.length) turns.push(`Рабочие приложения — ${working.join(', ')}.`);
    if (answers.triggers) turns.push(`Вот что может выбить тебя из колеи: ${answers.triggers.toLowerCase()}.`);
    const clarify = state.clarification;
    if (clarify) {
      turns.push({
        'Чаще рабочая': 'Поздние переписки чаще связаны с работой.',
        'Чаще личная': 'Поздние переписки чаще личные.',
        'По-разному': 'Поздние переписки бывают и рабочими, и личными.',
      }[clarify.answer]);
    }
    body.append(element('p', '', turns.filter(Boolean).join(' ') || 'Ответь на несколько вопросов, чтобы здесь появилось описание профиля.'));
    const today = new Date().toDateString();
    if (clarify?.day === today) {
      body.append(element('p', 'pr-ack', 'Учту ✓'));
    } else if (working.includes('Telegram')) {
      if (clarifyOpen) {
        body.append(element('p', '', CLARIFY_PROMPT));
        const options = element('div', 'chips pr-chips');
        for (const option of CLARIFY_OPTIONS) {
          options.append(chipsFor(option, false, () => {
            state.clarification = { question: CLARIFY_PROMPT, answer: option, day: today };
            clarifyOpen = false;
            ctx.save();
            renderQuestions('summary');
          }));
        }
        body.append(options);
      } else {
        body.append(button('Уточнить', 'pr-text-button', () => {
          clarifyOpen = true;
          renderQuestions();
          document.getElementById(`${id}-summary-body`)?.querySelector('button').focus();
        }));
      }
    }
    return card;
  }

  function renderPermissions() {
    const missing = PERMISSIONS.filter(([key]) => !permissions[key]);
    permissionsRegion.replaceChildren();
    if (!missing.length) {
      permissionsRegion.hidden = true;
      return;
    }
    permissionsRegion.hidden = false;
    permissionsRegion.append(element('h2', 'muted pr-section-label', 'Что ещё можно включить'));
    for (const permission of missing) {
      const [, titleText, detail] = permission;
      const card = element('article', 'card pr-permission');
      const action = button('Разрешить', 'pill filled', () => openPermission(permission));
      action.setAttribute('aria-label', `Разрешить. ${titleText}`);
      card.append(element('h3', '', titleText), element('p', 'muted', detail), action);
      permissionsRegion.append(card);
    }
  }

  function openPermission(permission) {
    const [key, titleText, detail] = permission;
    const body = element('div', 'stack');
    const actions = element('div', 'row pr-dialog-actions');
    actions.append(
      button('Отмена', 'pr-text-button', () => dialog.close()),
      button('Разрешить', 'pill filled', () => {
        permissions[key] = true;
        ctx.save();
        renderPermissions();
        if (key === 'usage') {
          questions = availableQuestions();
          if (!questions.some(q => q.id === expanded)) {
            expanded = questions.find(q => isVisible(q) && !Object.hasOwn(answers, q.id))?.id;
          }
          renderQuestions();
        }
        dialog.close();
        const next = permissionsRegion.querySelector('button') ?? back;
        next.focus({ preventScroll: true });
      }),
    );
    body.append(element('p', '', detail), element('p', 'muted', 'Разрешение действует только в веб-демо.'), actions);
    showDialog(titleText, body);
  }

  function openAuthor() {
    const body = element('div', 'stack');
    body.append(element('p', '', AUTHOR), link('Открыть почту', mail('Компаньон: отзыв'), 'pill filled pr-done'));
    showDialog('Написать автору', body);
  }

  function openDiagnostics() {
    const status = (key) => permissions[key] ? 'разрешено в демо' : 'выключено в демо';
    const details = [
      'Версия: веб-демо, профиль Android 1.1.3',
      `Часовой пояс: ${Intl.DateTimeFormat().resolvedOptions().timeZone}`,
      `Доступ к статистике экрана: ${status('usage')}`,
      `Уведомления: ${status('notifications')}`,
      `Работа в фоне: ${status('background')}`,
      `Health Connect: шаги — ${status('steps')}, сон — ${status('sleep')}`,
      'Пуши RuStore: вне веб-демо',
    ].join('\n');
    const body = element('div', 'stack');
    const data = element('pre', 'pr-diagnostics', details);
    const feedback = element('p', 'muted');
    feedback.setAttribute('role', 'status');
    const actions = element('div', 'row pr-dialog-actions');
    actions.append(button('Скопировать', 'pr-text-button', async () => {
      try {
        await navigator.clipboard.writeText(details);
        feedback.textContent = 'Скопировано';
      } catch {
        const selection = window.getSelection();
        selection?.selectAllChildren(data);
        feedback.textContent = 'Текст выделен для копирования';
      }
    }), link('Отправить автору', mail('Компаньон: диагностика', details)));
    body.append(data, actions, feedback);
    showDialog('Диагностика', body);
  }

  return () => {
    if (disposed) return;
    disposed = true;
    cancelAnimationFrame(dockFrame);
    controls.abort();
    routeVisibility.disconnect();
    for (const timer of timers.values()) clearTimeout(timer);
    timers.clear();
    if (dialog.open) dialog.close();
    if (typeof stopOrb === 'function') stopOrb();
    else stopOrb?.dispose?.();
    screen.remove();
  };
}
