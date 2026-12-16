const PILLS = {
  more_data: ['Что ещё видно?', 'Что ещё видно в моих данных?'],
  memory: ['Что ты помнишь?', 'Что ты обо мне помнишь?'],
  data_access: ['Доступные данные', 'Какие данные ты видишь?'],
  past_days: ['Прошлые дни', 'Что известно о прошлых днях?'],
  more_memory: ['Показать ещё', 'Показать ещё'],
  today: ['Мой день', 'Что известно о моём дне?'],
};

const STARTER = 'Расскажи подробнее про сегодняшний день';
const MAX_INPUT = 1000;
const number = new Intl.NumberFormat('ru-RU');

function duration(minutes) {
  const hours = Math.floor(minutes / 60);
  const rest = minutes % 60;
  return hours ? `${hours} ч${rest ? ` ${rest} мин` : ''}` : `${rest} мин`;
}

function facts(day) {
  if (!day) return '';
  return [
    day.sleep_min != null && `сон — ${duration(day.sleep_min)}`,
    day.steps != null && `шаги — ${number.format(day.steps)}`,
    day.screen_min != null && `экранное время — ${duration(day.screen_min)}`,
    day.unlocks != null && `разблокировки — ${number.format(day.unlocks)}`,
  ].filter(Boolean).join(', ');
}

function mockReply(persona, request, items) {
  const days = persona?.days ?? [];
  const today = days.find(day => day.offset === 0);
  const recent = days.filter(day => day.offset < 0).sort((a, b) => b.offset - a.offset);
  const last = recent[0];
  const lastDay = last?.offset === -1 ? 'Вчера' : 'За последний день с данными';
  const query = request.text.toLowerCase();
  const answer = (text, pills = ['more_data', 'memory']) => ({ text, pills });

  if (request.question != null) {
    return answer('Спасибо, учту твой ответ, когда будем обсуждать твой день.', ['today', 'memory']);
  }
  if (request.pill === 'more_memory' || query === PILLS.more_memory[1].toLowerCase()) {
    const profile = persona?.profile ?? {};
    const details = [profile.triggers && `Что влияет на самочувствие: ${profile.triggers}.`,
      profile.tone && `Как тебе удобнее общаться: ${profile.tone.toLowerCase()}.`].filter(Boolean);
    return answer(details.join(' ') || 'Пока в профиле больше ничего не записано.', ['today', 'data_access']);
  }
  if (query.includes('помнишь') || query.includes('знаешь обо мне')) {
    const profile = persona?.profile ?? {};
    const latestAnswer = items.findLast(item => item.question != null && item.state === 'done');
    const workplace = profile.work_place && `В профиле указано, что ты работаешь ${profile.work_place.toLowerCase()}.`;
    const excerpt = latestAnswer ? [...latestAnswer.text] : [];
    const daily = excerpt.length && `Твой последний ответ на вопрос дня: «${excerpt.slice(0, 100).join('')}${excerpt.length > 100 ? '…' : ''}».`;
    return answer([workplace, daily].filter(Boolean).join(' ') || 'Пока ты мало рассказал о себе.', ['more_memory', 'today']);
  }
  if (request.pill === 'data_access' || /данные ты видишь|какие.*данные|доступ.*данн/.test(query)) {
    return answer('Вижу данные о сне, шагах, экранном времени, разблокировках и времени в приложениях, если они есть в истории. Ещё могу опираться на отметки самочувствия и твои ответы.', ['past_days', 'memory']);
  }
  const todayRequested = request.source === 'starter' || request.pill === 'today' || /сегодня|о моём дне/.test(query);
  if (todayRequested && !facts(today)) {
    return answer(
      'За сегодня у меня пока мало данных для разбора. Когда появятся наблюдения, сможем обсудить, как идёт день.',
      [last ? 'past_days' : 'data_access', 'memory'],
    );
  }
  const pastRequested = request.pill === 'past_days' || /прошлых днях|прошлые дни|вчера/.test(query);
  const day = pastRequested ? last : today ?? last;
  const when = day === today ? 'Сегодня' : lastDay;
  if (/сон|сне|спал|недосып/.test(query) && day?.sleep_min != null) {
    return answer(`${when} сон длился ${duration(day.sleep_min)}.${day.bedtime ? ` Время отхода ко сну — ${day.bedtime}.` : ''}`);
  }
  if (/экран|телефон|telegram|телеграм/.test(query) && day?.screen_min != null) {
    const telegram = day.top_apps?.find(app => app.package === 'org.telegram.messenger');
    return answer(`${when} экранное время составило ${duration(day.screen_min)}.${telegram?.minutes != null ? ` Из них ${duration(telegram.minutes)} в Telegram.` : ''}`);
  }
  if (/шаг|активност|движен/.test(query) && day?.steps != null) {
    return answer(`${when} трекер записал ${number.format(day.steps)} шагов.`);
  }
  if (todayRequested || pastRequested) {
    return answer(facts(day) ? `${when}: ${facts(day)}.` : 'За прошлые дни пока нет наблюдений.');
  }
  if (request.pill === 'more_data' || query === PILLS.more_data[1].toLowerCase()) {
    return answer(facts(day) ? `${when}: ${facts(day)}.` : 'Пока мало наблюдений для разбора.', ['data_access', 'past_days']);
  }
  return answer('Давай поговорим о тебе. Что хочешь узнать про свой день — про сон, активность или экранное время?', ['data_access', 'today']);
}

function localDay() {
  const now = new Date();
  return `${now.getFullYear()}-${now.getMonth() + 1}-${now.getDate()}`;
}

export function mountChat(root, ctx) {
  const history = ctx.store.chat ??= { items: [] };
  const items = history.items;
  const entry = ctx.chatEntry ?? { source: 'explore' };
  const question = entry.question?.trim();
  const demoError = new URLSearchParams(location.search).get('chat') === 'retry';
  const events = new AbortController();
  const { signal } = events;
  let active = null;
  let activeAttempt;
  let timer;
  let frame;
  let orbMode;
  let orbHandle;
  let pinned = true;

  const screen = document.createElement('section');
  screen.className = 'demo-chat';
  screen.setAttribute('aria-label', 'Чат с Companion');
  screen.innerHTML = `
    <header class="demo-chat__header">
      <button type="button" class="icon-button demo-chat__back" aria-label="Назад">←</button>
    </header>
    <div class="demo-chat__area">
      <div class="demo-chat__scroll" tabindex="0" aria-label="Переписка">
        <div class="demo-chat__messages" role="log" aria-label="Сообщения"></div>
      </div>
      <canvas class="demo-chat__orb" data-shared-orb aria-hidden="true"></canvas>
    </div>
    <div class="chips demo-chat__chips" role="group" aria-label="Варианты вопросов" hidden></div>
    <form class="row demo-chat__compose">
      <textarea rows="1" aria-label="Сообщение" placeholder="Сообщение"></textarea>
      <button type="submit" class="icon-button demo-chat__send" aria-label="Отправить сообщение" disabled>
        <svg aria-hidden="true" viewBox="0 0 24 24" width="24" height="24" fill="currentColor">
          <path d="M2,21L23,12L2,3v7l15,2l-15,2z"/>
        </svg>
      </button>
    </form>`;
  root.append(screen);

  const back = screen.querySelector('.demo-chat__back');
  const area = screen.querySelector('.demo-chat__area');
  const scroll = screen.querySelector('.demo-chat__scroll');
  const messages = screen.querySelector('.demo-chat__messages');
  const orb = screen.querySelector('[data-shared-orb]');
  const chips = screen.querySelector('.demo-chat__chips');
  const form = screen.querySelector('form');
  const input = form.querySelector('textarea');
  const send = form.querySelector('button');
  const viewport = window.visualViewport;
  const replies = new Map();

  function bubble(role, text = '') {
    const node = document.createElement('div');
    node.className = `demo-chat__bubble demo-chat__bubble--${role}`;
    node.setAttribute('aria-label', role === 'user' ? 'Ты' : 'Companion');
    node.textContent = text;
    messages.append(node);
    return node;
  }

  function renderReply(item) {
    const node = replies.get(item);
    if (item.state === 'done') {
      node.textContent = item.reply;
      node.classList.remove('demo-chat__bubble--status');
      return;
    }
    node.classList.add('demo-chat__bubble--status');
    if (item === active) {
      const progress = document.createElement('span');
      progress.className = 'demo-chat__progress';
      progress.setAttribute('role', 'status');
      progress.setAttribute('aria-label', 'Companion готовит ответ');
      node.replaceChildren(progress);
    } else {
      const retry = document.createElement('button');
      retry.type = 'button';
      retry.className = 'demo-chat__retry';
      retry.textContent = 'Повторить';
      retry.setAttribute('aria-label', 'Повторить отправку сообщения');
      retry.addEventListener('click', () => deliver(item), { signal });
      node.replaceChildren('Ответ не получен', retry);
    }
  }

  let daily = null;
  const latest = items.at(-1);
  if (latest?.kind === 'daily') daily = latest.id;

  function updateControls() {
    send.disabled = Boolean(active) || !input.value.trim();
    for (const retry of messages.querySelectorAll('.demo-chat__retry')) retry.disabled = Boolean(active);
  }

  function renderSuggestions() {
    const last = items.at(-1);
    const suggestions = !active && daily == null && last?.state === 'done' ? last.pills : [];
    const buttons = suggestions.slice(0, 2).map(pill => {
      const [label, prompt] = PILLS[pill];
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'chip';
      button.textContent = label;
      button.addEventListener('click', () => submit(prompt, 'pill', pill), { signal });
      return button;
    });
    chips.replaceChildren(...buttons);
    chips.hidden = !buttons.length;
  }

  function dockOrb() {
    frame = undefined;
    const bounds = area.getBoundingClientRect();
    if (!bounds.width || !bounds.height) return;
    const middle = bounds.left + bounds.width / 2;
    let free = 72;
    for (const bubble of messages.children) {
      const rect = bubble.getBoundingClientRect();
      if (rect.top >= bounds.top + free) break;
      if (rect.bottom > bounds.top && rect.left < middle + 36 && rect.right > middle - 36) {
        free = Math.max(0, rect.top - bounds.top);
        break;
      }
    }
    const progress = (free + 12) / 84;
    orb.style.setProperty('--chat-orb-size', `${28 + 44 * progress}px`);
    orb.style.setProperty('--chat-orb-top', `${-40 + 40 * progress}px`);
  }

  function scheduleDock() {
    frame ??= requestAnimationFrame(dockOrb);
  }

  function scrollBottom() {
    scroll.scrollTop = scroll.scrollHeight;
    pinned = true;
    scheduleDock();
  }

  function refresh(goToBottom = pinned) {
    updateControls();
    renderSuggestions();
    const nextMode = active ? 'Thinking' : 'Calm';
    if (nextMode !== orbMode) {
      if (!orbMode) orbHandle = ctx.applyOrb(orb, nextMode);
      else orbHandle?.setMode?.(nextMode);
      orbMode = nextMode;
    }
    if (goToBottom) scrollBottom();
    else scheduleDock();
  }

  function deliver(item, goToBottom = pinned) {
    if (active) return;
    active = item;
    item.state = 'pending';
    item.attempts += 1;
    activeAttempt = item.attempts;
    renderReply(item);
    ctx.save();
    refresh(goToBottom);
    timer = setTimeout(() => {
      if (item.state !== 'pending' || item.attempts !== activeAttempt) {
        active = null;
        renderReply(item);
        refresh();
        return;
      }
      if (item.failFirst && item.attempts === 1) {
        item.state = 'failed';
      } else {
        const fixture = ctx.persona ?? {};
        const profile = { ...fixture.profile, ...ctx.store.profile?.answers };
        const days = [...(fixture.days ?? [])];
        if (ctx.today?.raw && !days.some(day => day.offset === 0)) days.push(ctx.today.raw);
        const reply = mockReply({ profile, days }, item, items);
        item.state = 'done';
        item.reply = reply.text;
        item.pills = reply.pills;
      }
      active = null;
      renderReply(item);
      ctx.save();
      refresh();
    }, item.source === 'starter' ? 1000 : 800);
  }

  function resizeInput() {
    input.style.height = 'auto';
    input.style.height = `${input.scrollHeight + 2}px`;
    if (pinned) scrollBottom();
    else scheduleDock();
    updateControls();
  }

  function submit(raw, source, pill, starterKey) {
    const text = raw.trim();
    if (active || !text || [...text].length > MAX_INPUT) return;
    const item = { kind: 'turn', text, source, pill, starterKey, question: daily, attempts: 0 };
    if (source === 'typed' && demoError && !history.typedFailureUsed) {
      history.typedFailureUsed = true;
      item.failFirst = true;
    }
    daily = null;
    items.push(item);
    bubble('user', text);
    replies.set(item, bubble('assistant'));
    if (source === 'typed') {
      input.value = '';
      resizeInput();
    }
    deliver(item, true);
  }

  function fitKeyboard() {
    // Safari can keep the layout viewport tall while panning the visual viewport.
    const editing = document.activeElement === input && viewport?.scale === 1;
    const inset = editing ? Math.max(0, screen.getBoundingClientRect().bottom - viewport.offsetTop - viewport.height) : 0;
    screen.style.setProperty('--chat-keyboard', `${inset}px`);
    if (pinned) scrollBottom();
    else scheduleDock();
  }

  back.addEventListener('click', () => {
    input.blur();
    ctx.back();
  }, { signal });
  scroll.addEventListener('scroll', () => {
    pinned = scroll.scrollHeight - scroll.clientHeight - scroll.scrollTop < 24;
    scheduleDock();
  }, { signal, passive: true });
  send.addEventListener('pointerdown', event => {
    // Keep the keyboard in place until the send tap has reached the button.
    if (document.activeElement === input) event.preventDefault();
  }, { signal });
  form.addEventListener('submit', event => {
    event.preventDefault();
    submit(input.value, 'typed');
  }, { signal });
  input.addEventListener('input', () => {
    const characters = [...input.value];
    if (characters.length > MAX_INPUT) input.value = characters.slice(0, MAX_INPUT).join('');
    resizeInput();
  }, { signal });
  input.addEventListener('focus', fitKeyboard, { signal });
  input.addEventListener('blur', fitKeyboard, { signal });
  window.addEventListener('resize', fitKeyboard, { signal });
  viewport?.addEventListener('resize', fitKeyboard, { signal });
  viewport?.addEventListener('scroll', fitKeyboard, { signal });
  const resize = new ResizeObserver(() => pinned ? scrollBottom() : scheduleDock());
  resize.observe(area);

  let interrupted = false;
  for (const item of items) {
    if (item.kind === 'daily') {
      bubble('assistant', item.text);
      continue;
    }
    if (item.state === 'pending') {
      item.state = 'failed';
      interrupted = true;
    }
    bubble('user', item.text);
    replies.set(item, bubble('assistant'));
    renderReply(item);
  }
  if (entry.source === 'daily' && question) {
    let prompt = items.find(item => item.kind === 'daily' && item.text === question);
    if (!prompt) {
      prompt = { kind: 'daily', id: items.length, text: question };
      items.push(prompt);
      bubble('assistant', question);
      ctx.save();
    }
    daily = items.some(item => item.question === prompt.id && item.state === 'done') ? null : prompt.id;
  }
  if (interrupted) ctx.save();
  const starterKey = `starter:${localDay()}`;
  if (['home', 'profile'].includes(entry.source) && !items.some(item => item.starterKey === starterKey)) {
    submit(STARTER, 'starter', undefined, starterKey);
  } else if (entry.source === 'review' || entry.source === 'explore' && question) {
    submit(question || PILLS.past_days[1], entry.source);
  } else {
    refresh(true);
  }

  return () => {
    events.abort();
    resize.disconnect();
    clearTimeout(timer);
    cancelAnimationFrame(frame);
    if (active?.state === 'pending' && active.attempts === activeAttempt) {
      active.state = 'failed';
      ctx.save();
    }
    if (typeof orbHandle === 'function') orbHandle();
    else orbHandle?.dispose?.();
    screen.remove();
  };
}
