import { animateSpring } from './animation.js';
import { mountHome } from './home.js';
import { mountProfile } from './profile.js';
import { mountChat } from './chat.js';
import { mountSheet } from './sheets.js';
import { createBackdrop, createOrb, animateSharedOrb } from './motion.js';
import { days, nowHour, persona, today } from './model.js';

const route = document.querySelector('#route');
const layer = document.querySelector('#sheet-layer');
const sheet = document.querySelector('#sheet');
const scrim = layer.querySelector('.sheet-scrim');
const backdrop = createBackdrop(document.querySelector('#backdrop'));
const orbHandles = new WeakMap();
const prefersDark = matchMedia('(prefers-color-scheme: dark)');
const storageKey = 'companion.demo.1.1.3';
let store = {};
let feel = null;

try {
  const saved = JSON.parse(localStorage.getItem(storageKey) || '{}');
  if (saved && !Array.isArray(saved) && typeof saved === 'object') store = saved;
} catch {
  // Private or sandboxed browsing may block storage.
}

function save() {
  try {
    localStorage.setItem(storageKey, JSON.stringify(store));
  } catch {
    // The active demo keeps working in memory.
  }
}

function applyTheme() {
  document.documentElement.dataset.theme = prefersDark.matches ? 'dark' : 'light';
}

applyTheme();
prefersDark.addEventListener('change', applyTheme);

const context = {
  store, save, persona, days, today, nowHour,
  back: () => goBack(),
  openProfile: origin => push('profile', { origin }),
  openChat: (options = {}) => push('chat', options),
  openSheet: (kind, options = {}) => push('sheet', { ...options, kind }),
  closeSheet: () => goBack(),
  applyOrb(canvas, mode) {
    const handle = createOrb(canvas, mode);
    orbHandles.set(canvas, handle);
    handle.setOptions({ feel });
    return handle;
  },
  setFeel(next) {
    feel = next;
    backdrop.setFeel(next);
    route.querySelectorAll('canvas[data-shared-orb]').forEach(canvas =>
      orbHandles.get(canvas)?.setOptions({ feel }));
  },
  kickBackdrop: delta => backdrop.kick?.(delta),
};

let visibleRoute = null;
let visibleSheet = null;
let sheetCleanup;
let sheetAnimation = 0;
let sequence = 0;
const nav = new Map();
const session = globalThis.crypto?.randomUUID?.() || String(Date.now());
const rootEntry = { id: sequence, name: 'home', options: {}, parent: null };
let current = rootEntry;
nav.set(rootEntry.id, rootEntry);
history.replaceState({ companionDemo: session, id: rootEntry.id }, '');

function push(name, options) {
  visibleRoute?.root.querySelector('dialog[open]')?.close();
  const entry = { id: ++sequence, name, options, parent: current };
  nav.set(entry.id, entry);
  history.pushState({ companionDemo: session, id: entry.id }, '');
  render(entry);
}

function goBack() {
  const modal = visibleRoute?.root.querySelector('dialog[open]');
  if (modal) {
    modal.close();
    return;
  }
  if (current.parent) history.back();
}

window.addEventListener('popstate', event => {
  if (event.state?.companionDemo !== session) return;
  const entry = nav.get(event.state.id);
  if (!entry || entry === current) return;
  visibleRoute?.root.querySelector('dialog[open]')?.close();
  render(entry);
});

document.addEventListener('keydown', event => {
  if (event.key !== 'Escape' || event.defaultPrevented || document.querySelector('dialog[open]') || !current.parent) return;
  event.preventDefault();
  goBack();
});

scrim.addEventListener('click', goBack);

function nearestScreen(entry) {
  return entry.name === 'sheet' ? nearestScreen(entry.parent) : entry;
}

function render(entry, first = false) {
  const previous = current;
  current = entry;
  const screen = nearestScreen(entry);
  if (visibleRoute !== screen) showRoute(screen, first, previous);
  if (screen.name === 'home') syncDailyQuestion(screen.root);
  if (entry.name === 'sheet') {
    if (entry !== visibleSheet) openSheet(entry);
  } else if (visibleSheet) {
    hideSheet();
  }
}

function syncDailyQuestion(root) {
  const items = store.chat?.items ?? [];
  const prompt = items.find(item => item.kind === 'daily');
  const answered = prompt && items.some(item => item.question === prompt.id && item.state === 'done');
  root.querySelector('.home-daily').hidden = Boolean(answered);
}

function mountRoute(entry) {
  const root = document.createElement('div');
  root.className = `route-screen route-${entry.name}`;
  root.dataset.screen = entry.name;
  root.tabIndex = -1;
  route.append(root);
  entry.root = root;
  if (entry.name === 'home') {
    entry.cleanup = mountHome(root, context);
  } else if (entry.name === 'profile') {
    entry.cleanup = mountProfile(root, context);
  } else {
    entry.cleanup = mountChat(root, Object.assign(Object.create(context), { chatEntry: entry.options }));
  }
  return root;
}

function showRoute(entry, first, previous) {
  const last = visibleRoute;
  const oldRoot = last?.root;
  visibleRoute = entry;
  if (entry.name === 'home' && entry.root && entry.profileSnapshot !== homeProfileSnapshot()) {
    entry.scroll = entry.root.querySelector('.app-home').scrollTop;
    entry.cleanup?.();
    entry.root.remove();
    entry.root = null;
  }
  const root = entry.root || mountRoute(entry);
  if (entry.name === 'home') {
    entry.profileSnapshot = homeProfileSnapshot();
    if (entry.scroll != null) {
      root.querySelector('.app-home').scrollTop = entry.scroll;
      entry.scroll = null;
    }
  }
  root.hidden = false;
  delete root.dataset.exiting;
  root.inert = false;
  backdrop.setMode?.(entry.name);
  if (first) return;

  const oldOrb = oldRoot?.querySelector('[data-shared-orb]');
  const newOrb = root.querySelector('[data-shared-orb]');
  if (oldOrb && newOrb) animateSharedOrb(oldOrb, newOrb);

  // NavHost uses a 150 ms fade out and a 300 ms fade in delayed by 120 ms.
  if (oldRoot && oldRoot !== root) {
    oldRoot.dataset.exiting = '';
    oldRoot.inert = true;
    oldRoot.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 150, fill: 'forwards' }).finished
      .then(() => {
        if (visibleRoute === last) return;
        oldRoot.hidden = true;
        oldRoot.getAnimations().forEach(animation => animation.cancel());
        if (entry.id < last.id) {
          last.cleanup?.();
          oldRoot.remove();
          last.root = null;
        }
      });
  }
  root.animate([{ opacity: 0 }, { opacity: 1 }], {
    duration: 300, delay: 120, fill: 'backwards',
  });
  const button = entry.id < previous.id && previous.options.origin;
  const focusTarget = (button?.isConnected && button.closest('button')) || root;
  focusTarget.focus({ preventScroll: true });
}

function homeProfileSnapshot() {
  const { answers, depth, permissions } = store.profile || {};
  return JSON.stringify([answers?.name, depth, permissions?.usage, permissions?.sleep]);
}

function statBounds(from, to) {
  return p => ({
    transform: `translate(${(from.left - to.left) * (1 - p)}px,${(from.top - to.top) * (1 - p)}px)
      scale(${1 + (from.width / to.width - 1) * (1 - p)},${1 + (from.height / to.height - 1) * (1 - p)})`,
  });
}

function openSheet(entry) {
  ++sheetAnimation;
  visibleSheet = entry;
  sheetCleanup?.();
  sheet.getAnimations().forEach(animation => animation.cancel());
  scrim.getAnimations().forEach(animation => animation.cancel());
  const isStat = ['screen', 'unlocks', 'sleep'].includes(entry.options.kind);
  layer.hidden = false;
  route.inert = true;
  sheet.replaceChildren();
  sheet.scrollTop = 0;
  sheetCleanup = mountSheet(sheet, entry.options.kind, entry.options, context);
  sheet.setAttribute('aria-label', sheet.querySelector('h2, h3')?.textContent || 'Подробнее');
  sheet.scrollTop = 0;
  scrim.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 250 });
  const origin = entry.options.origin;
  if (isStat && origin?.isConnected) {
    animateSpring(sheet, statBounds(origin.getBoundingClientRect(), sheet.getBoundingClientRect()), 1, 380, 440);
    sheet.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 300 });
  } else {
    sheet.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 300 });
    sheet.animate([{ transform: 'translateY(33.33%)' }, { transform: 'none' }], {
      duration: 420, easing: 'cubic-bezier(.05,.7,.1,1)',
    });
  }
  sheet.focus({ preventScroll: true });
}

function hideSheet() {
  const revision = ++sheetAnimation;
  const { origin, kind } = visibleSheet.options;
  const isStat = ['screen', 'unlocks', 'sleep'].includes(kind);
  visibleSheet = null;
  route.inert = false;
  sheet.getAnimations().forEach(animation => animation.cancel());
  scrim.getAnimations().forEach(animation => animation.cancel());
  scrim.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 200, fill: 'forwards' });
  const fade = sheet.animate([{ opacity: 1 }, { opacity: 0 }], { duration: isStat ? 300 : 200, fill: 'forwards' });
  const reverseBounds = isStat && origin?.isConnected
    ? statBounds(origin.getBoundingClientRect(), sheet.getBoundingClientRect()) : null;
  const movement = reverseBounds
    ? animateSpring(sheet, p => reverseBounds(1 - p), 1, 380, 440, { fill: 'forwards' })
    : sheet.animate([{ transform: 'none' }, { transform: 'translateY(25%)' }], { duration: 260, fill: 'forwards' });
  Promise.allSettled([fade.finished, movement.finished]).then(() => {
    if (revision !== sheetAnimation) return;
    layer.hidden = true;
    sheetCleanup?.();
    sheetCleanup = null;
    sheet.replaceChildren();
    fade.cancel();
    movement.cancel();
    if (current.name !== 'chat') origin?.focus({ preventScroll: true });
  });
}

layer.addEventListener('keydown', event => {
  if (event.key !== 'Tab') return;
  const items = [...sheet.querySelectorAll('button:not(:disabled), input:not(:disabled), textarea:not(:disabled), a[href], select')].filter(item => item.getClientRects().length);
  if (!items.length) return;
  const target = document.activeElement;
  if (event.shiftKey && (target === items[0] || target === sheet)) {
    event.preventDefault();
    items.at(-1).focus();
  } else if (!event.shiftKey && target === items.at(-1)) {
    event.preventDefault();
    items[0].focus();
  }
});

render(rootEntry, true);
