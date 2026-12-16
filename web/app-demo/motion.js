// Android v1.1.3, ui/motion. Canvas coordinates are CSS pixels (Compose dp).
const TAU = 2 * Math.PI;
const ORB_MODES = ["calm", "data", "ping", "thinking"];
const WAVE_RING_DURATION = .28;
const WAVE_FILL_DELAY = .12;
const WAVE_FILL_DURATION = .7;
const WAVE_MAX_AGE = WAVE_FILL_DELAY + WAVE_FILL_DURATION;
const SATELLITES = [
  { period: 5, orbit: 1.30, color: "#b3a6ff" },
  { period: -7, orbit: 1.40, color: "#6fa8ff" },
  { period: 6, orbit: 1.22, color: "#4cc9b0" },
];

export const SharedKeys = Object.freeze({
  ORB: "companion-orb",
  HERO_CARD: "hero-card",
  stat: name => `stat-${name}`,
});

const clamp = (value, min = 0, max = 1) => Math.min(max, Math.max(min, value));
const lerp = (a, b, t) => a + (b - a) * t;
const darkTheme = () => document.documentElement.dataset.theme === "dark";
const reducedMotion = () => window.matchMedia("(prefers-reduced-motion: reduce)").matches;

function fastOutSlowIn(progress) {
  // Compose's default tween easing, cubic-bezier(.4, 0, .2, 1).
  if (progress === 0 || progress === 1) return progress;
  let low = 0;
  let high = 1;
  for (let i = 0; i < 16; i++) {
    const t = (low + high) / 2;
    const u = 1 - t;
    const x = 1.2 * u * u * t + .6 * u * t * t + t ** 3;
    if (x < progress) low = t;
    else high = t;
  }
  const t = (low + high) / 2;
  return t * t * (3 - 2 * t);
}

function tween(initial, duration, mix = lerp) {
  let from = initial;
  let to = initial;
  let start = 0;

  function value(now, still) {
    if (still || from === to || now >= start + duration) return to;
    return mix(from, to, fastOutSlowIn(clamp((now - start) / duration)));
  }

  return {
    value,
    set(next, now, still) {
      if (next === to) return;
      from = value(now, still);
      to = next;
      start = now;
    },
  };
}

function hexToOklab(hex) {
  const [r, g, b] = hex.match(/../g).map(pair => {
    const channel = parseInt(pair, 16) / 255;
    return channel <= .04045 ? channel / 12.92 : ((channel + .055) / 1.055) ** 2.4;
  });
  const l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b);
  const m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b);
  const s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b);
  return [
    .2104542553 * l + .793617785 * m - .0040720468 * s,
    1.9779984951 * l - 2.428592205 * m + .4505937099 * s,
    .0259040371 * l + .7827717662 * m - .808675766 * s,
  ];
}

const FEELS = {
  default: ["9b8aff", "6b5ce7", "3a2f8a", "6b5ce7"].map(hexToOklab),
  ok: ["7fe0b8", "2e9e6b", "1b5e44", "2eaa6e"].map(hexToOklab),
  meh: ["ffd08a", "e0922a", "8a4b0b", "e89628"].map(hexToOklab),
  hard: ["f4b3c2", "c9607a", "6e2a3e", "d6607a"].map(hexToOklab),
};
let sharedFeel = "default";
const orbPalettes = new Set();
const feelKey = feel => {
  const key = String(feel).toLowerCase();
  return Object.hasOwn(FEELS, key) ? key : "default";
};
const mixLab = (a, b, t) => a.map((channel, i) => lerp(channel, b[i], t));
const mixPalette = (a, b, t) => a.map((lab, i) => mixLab(lab, b[i], t));
const labColor = (lab, alpha = 1, blackout = 0) =>
  `oklab(${lab.map(channel => channel * (1 - blackout)).join(" ")} / ${alpha})`;

function startFrames(draw) {
  let frame;
  let previous;
  let wasStill = false;
  const preference = window.matchMedia("(prefers-reduced-motion: reduce)");

  function tick(now) {
    const still = preference.matches;
    const dt = previous === undefined || still || wasStill ? 0 : (now - previous) / 1000;
    previous = now;
    wasStill = still;
    draw(now, dt, still);
    frame = requestAnimationFrame(tick);
  }

  frame = requestAnimationFrame(tick);
  return () => cancelAnimationFrame(frame);
}

function prepareCanvas(canvas, ctx, width, height, density) {
  const w = Math.max(1, Math.round(width * density));
  const h = Math.max(1, Math.round(height * density));
  if (canvas.width !== w) canvas.width = w;
  if (canvas.height !== h) canvas.height = h;
  ctx.setTransform(w / width, 0, 0, h / height, 0, 0);
  ctx.clearRect(0, 0, width, height);
}

function circle(ctx, x, y, radius, fill) {
  ctx.beginPath();
  ctx.arc(x, y, radius, 0, TAU);
  ctx.fillStyle = fill;
  ctx.fill();
}

function arc(ctx, x, y, radius, start, span, color, width, cap = "butt") {
  ctx.beginPath();
  ctx.arc(x, y, radius, start, start + span);
  ctx.strokeStyle = color;
  ctx.lineWidth = width;
  ctx.lineCap = cap;
  ctx.stroke();
}

function radial(ctx, x, y, radius, stops) {
  const gradient = ctx.createRadialGradient(x, y, 0, x, y, radius);
  for (const [offset, color] of stops) gradient.addColorStop(offset, color);
  return gradient;
}

function drawOrb(ctx, x, y, size, state) {
  if (size <= 0) return;
  const { time: t, weights, palette, settings, waves, badgeColor } = state;
  const { blackout, wobbleBoost, sizeFraction, badge } = settings;
  const [light, mid, deep] = palette;
  const r = size / 2 * (1 + .02 * (1 + Math.sin(t * 1.5)));

  const glowY = y + r * .25;
  const glowRadius = r * 1.4 * (1 + .06 * Math.sin(t * .9 + 1));
  circle(ctx, x, glowY, glowRadius, radial(ctx, x, glowY, glowRadius, [
    [0, labColor(mid, .35, blackout)], [1, labColor(mid, 0, blackout)],
  ]));

  const blob = new Path2D();
  for (let i = 0; i <= 72; i++) {
    const a = i / 72 * TAU;
    const wobble = 1 + wobbleBoost * (
      .028 * Math.sin(3 * a + t * .8) +
      .018 * Math.sin(5 * a - t * 1.1 + 1.7) +
      .010 * Math.sin(2 * a + t * .5)
    );
    const px = x + Math.cos(a) * r * wobble;
    const py = y + Math.sin(a) * r * wobble;
    if (i === 0) blob.moveTo(px, py);
    else blob.lineTo(px, py);
  }
  blob.closePath();

  const hl = -2.25 + .35 * Math.sin(t * .45);
  const hlX = x + Math.cos(hl) * r * .5;
  const hlY = y + Math.sin(hl) * r * .5;
  ctx.fillStyle = radial(ctx, hlX, hlY, r * 1.75, [
    [0, labColor([1, 0, 0], .95, blackout)],
    [.08, labColor([1, 0, 0], .85, blackout)],
    [.30, labColor(light, 1, blackout)],
    [.62, labColor(mid, 1, blackout)],
    [1, labColor(deep, 1, blackout)],
  ]);
  ctx.fill(blob);

  const sweep = t * .6;
  ctx.fillStyle = radial(ctx, x + Math.cos(sweep) * r * .35, y + Math.sin(sweep) * r * .35, r * .7, [
    [0, labColor(light, .28, blackout)], [1, labColor(light, 0, blackout)],
  ]);
  ctx.fill(blob);

  if (sizeFraction >= .7) {
    for (const time of waves) {
      const age = t - time;
      if (age < 0 || age > WAVE_MAX_AGE) continue;
      if (age <= WAVE_RING_DURATION) {
        const p = age / WAVE_RING_DURATION;
        arc(ctx, x, y, r * (1 + .35 * p), 0, TAU, labColor(mid, (1 - p) * .55, blackout), 1.5);
      }
      const fillAge = age - WAVE_FILL_DELAY;
      if (fillAge >= 0 && fillAge <= WAVE_FILL_DURATION) {
        const p = fillAge / WAVE_FILL_DURATION;
        circle(ctx, x, y, r * (1 + p), labColor(mid, .06 * (1 - p) ** 2, blackout));
      }
    }
  }

  if (badge) {
    const br = r * .22;
    const bx = x + r * .72;
    const by = y - r * .72;
    circle(ctx, bx, by, br * 1.25, "white");
    circle(ctx, bx, by, br, badgeColor);
  }

  const [, data, ping, thinking] = weights;
  if (data > 0) {
    ctx.globalAlpha = data;
    SATELLITES.forEach(({ orbit, period, color }, i) => {
      const a = t / period * TAU + i * 2.1;
      circle(ctx, x + Math.cos(a) * r * orbit, y + Math.sin(a) * r * orbit, r * .08, color);
    });
    ctx.globalAlpha = 1;
  }
  if (ping > 0) {
    const p = (t % 1.8) / 1.8;
    arc(ctx, x, y, r * (1.05 + .35 * p), 0, TAU, labColor(mid, (1 - p) * .7 * ping, blackout), 2);
  }
  if (thinking > 0) {
    const degrees = TAU / 360;
    const start = (t * 330 % 360) * degrees;
    arc(ctx, x, y, r * 1.14, start - 70 * degrees, 70 * degrees, labColor(light, .3 * thinking, blackout), 3, "round");
    arc(ctx, x, y, r * 1.14, start, 60 * degrees, labColor(light, thinking, blackout), 3, "round");
  }
}

const orbs = new WeakMap();

// The orb's glow and particles overdraw its layout box. A pointer-transparent
// sibling carries those pixels while the supplied canvas retains its CSS box.
function paintOrbSurface(canvas, render) {
  const ctx = canvas.getContext("2d");
  const anchor = document.createElement("span");
  anchor.setAttribute("aria-hidden", "true");
  anchor.style.cssText = "position:fixed;left:0;top:0;width:1px;height:1px;pointer-events:none";
  const bleed = document.createElement("canvas");
  bleed.style.cssText = "position:absolute;left:0;top:0;display:block;max-width:none;max-height:none;pointer-events:none";
  anchor.append(bleed);
  const bleedCtx = bleed.getContext("2d");

  return {
    draw() {
      const rect = canvas.getBoundingClientRect();
      const style = getComputedStyle(canvas);
      if (!rect.width || !rect.height || style.visibility !== "visible") {
        anchor.hidden = true;
        return;
      }
      if (canvas.nextSibling !== anchor) canvas.after(anchor);
      anchor.hidden = false;
      const reference = anchor.getBoundingClientRect();
      if (!reference.width || !reference.height) return;

      // Include resolution for CSS transforms applied to an ancestor.
      const width = canvas.clientWidth;
      const height = canvas.clientHeight;
      if (!width || !height) return;
      const density = window.devicePixelRatio || 1;
      prepareCanvas(canvas, ctx, width, height, density * Math.max(rect.width / width, rect.height / height));

      const padX = Math.ceil(canvas.width / 2 + 2 * density);
      const padY = Math.ceil(canvas.height / 2 + 2 * density);
      const sx = canvas.width / width;
      const sy = canvas.height / height;
      const fullWidth = canvas.width + padX * 2;
      const fullHeight = canvas.height + padY * 2;
      if (bleed.width !== fullWidth) bleed.width = fullWidth;
      if (bleed.height !== fullHeight) bleed.height = fullHeight;
      bleedCtx.setTransform(sx, 0, 0, sy, padX, padY);
      bleedCtx.clearRect(-padX / sx, -padY / sy, fullWidth / sx, fullHeight / sy);
      render(bleedCtx, width / 2, height / 2, Math.min(width, height));
      ctx.setTransform(1, 0, 0, 1, 0, 0);
      ctx.drawImage(bleed, padX, padY, canvas.width, canvas.height, 0, 0, canvas.width, canvas.height);
      bleedCtx.setTransform(1, 0, 0, 1, 0, 0);
      bleedCtx.clearRect(padX, padY, canvas.width, canvas.height);

      const px = rect.width / canvas.width / reference.width;
      const py = rect.height / canvas.height / reference.height;
      bleed.style.transform = `translate(${(rect.left - reference.left) / reference.width - padX * px}px, ${(rect.top - reference.top) / reference.height - padY * py}px)`;
      bleed.style.width = `${fullWidth * px}px`;
      bleed.style.height = `${fullHeight * py}px`;
      bleed.style.opacity = style.opacity;
      anchor.style.zIndex = style.zIndex;
    },
    hide() {
      anchor.hidden = true;
    },
    dispose() {
      anchor.remove();
      ctx.setTransform(1, 0, 0, 1, 0, 0);
      ctx.clearRect(0, 0, canvas.width, canvas.height);
    },
  };
}

/**
 * CSS supplies both canvas dimensions (e.g. width/height or width/aspect-ratio).
 * setOptions accepts Compose's badge, speed, waveTrigger, wobbleBoost, blackout,
 * sizeFraction, and the backdrop's feel (OK, MEH, HARD or null). pulse() adds a wave.
 */
export function createOrb(canvas, initialMode = "Calm") {
  orbs.get(canvas)?.dispose();
  const mode = Math.max(0, ORB_MODES.indexOf(String(initialMode).toLowerCase()));
  const transitions = ORB_MODES.map((_, i) => tween(Number(i === mode), 300));
  const palette = tween(FEELS[sharedFeel], 900, mixPalette);
  orbPalettes.add(palette);
  const settings = { badge: false, speed: 1, waveTrigger: 0, wobbleBoost: 1, blackout: 0, sizeFraction: 1 };
  const state = {
    settings, time: 0, waves: [0], palette: FEELS[sharedFeel],
    weights: transitions.map(transition => transition.value(0, false)),
    badgeColor: "#6b5ce7",
  };
  const render = (ctx, x, y, size) => drawOrb(ctx, x, y, size, state);
  const surface = paintOrbSurface(canvas, render);
  function draw(now, dt, still) {
    state.time += dt * settings.speed;
    state.waves = state.waves.filter(time => state.time - time <= WAVE_MAX_AGE);
    state.palette = palette.value(now, still);
    state.weights = transitions.map(transition => transition.value(now, still));
    if (settings.badge) {
      state.badgeColor = getComputedStyle(canvas).getPropertyValue("--primary").trim()
        || (darkTheme() ? "#9b8aff" : "#6b5ce7");
    }
    surface.draw();
  }
  draw(performance.now(), 0, reducedMotion());
  const stop = startFrames(draw);

  function pulse() {
    if (!reducedMotion()) state.waves.push(state.time);
  }

  function dispose() {
    if (orbs.get(canvas)?.dispose !== dispose) return;
    stop();
    surface.dispose();
    orbPalettes.delete(palette);
    orbs.delete(canvas);
  }

  orbs.set(canvas, { render, dispose, hide: surface.hide });
  return {
    setMode(next) {
      const key = String(next).toLowerCase();
      if (!ORB_MODES.includes(key)) return;
      const now = performance.now();
      const still = reducedMotion();
      transitions.forEach((transition, i) => transition.set(Number(ORB_MODES[i] === key), now, still));
    },
    setOptions(options) {
      if (Object.hasOwn(options, "feel")) palette.set(FEELS[feelKey(options.feel)], performance.now(), reducedMotion());
      if (typeof options.badge === "boolean") settings.badge = options.badge;
      for (const key of ["speed", "wobbleBoost", "blackout", "sizeFraction"]) {
        if (Number.isFinite(options[key])) settings[key] = Math.max(0, options[key]);
      }
      settings.blackout = clamp(settings.blackout);
      if (Object.hasOwn(options, "waveTrigger") && options.waveTrigger !== settings.waveTrigger) {
        settings.waveTrigger = options.waveTrigger;
        pulse();
      }
    },
    pulse,
    dispose,
  };
}

function springEquation(displacement, velocity, damping, stiffness) {
  const frequency = Math.sqrt(stiffness);
  const decay = damping * frequency;
  if (damping === 1) {
    const slope = velocity + decay * displacement;
    return {
      at(t) {
        const envelope = Math.exp(-decay * t);
        const position = displacement + slope * t;
        return [position * envelope, (slope - decay * position) * envelope];
      },
      duration(threshold) {
        // After the last extremum the displacement falls monotonically to zero.
        const peak = slope === 0 ? 0 : Math.max(0, velocity / (decay * slope));
        const magnitude = t => Math.abs((displacement + slope * t) * Math.exp(-decay * t));
        if (magnitude(peak) <= threshold) return 0;
        let low = peak;
        let high = peak + 1;
        while (magnitude(high) > threshold) high += 1;
        for (let i = 0; i < 20; i++) {
          const mid = (low + high) / 2;
          if (magnitude(mid) > threshold) low = mid;
          else high = mid;
        }
        return high;
      },
    };
  }
  const angular = frequency * Math.sqrt(1 - damping ** 2);
  const sine = (velocity + decay * displacement) / angular;
  return {
    at(t) {
      const cos = Math.cos(angular * t);
      const sin = Math.sin(angular * t);
      const envelope = Math.exp(-decay * t);
      const position = displacement * cos + sine * sin;
      return [position * envelope, (angular * (sine * cos - displacement * sin) - decay * position) * envelope];
    },
    duration(threshold) {
      return Math.max(0, Math.log(Math.hypot(displacement, sine) / threshold) / decay);
    },
  };
}

function spring(initial, damping, stiffness, threshold) {
  let target = initial;
  let start = 0;
  let duration = 0;
  let equation;
  function sample(now, still) {
    const time = Math.max(0, (now - start) / 1000);
    if (still || time >= duration) return [target, 0];
    const [offset, velocity] = equation.at(time);
    return [target + offset, velocity];
  }
  return {
    value: (now, still) => sample(now, still)[0],
    done: now => now >= start + duration * 1000,
    set(next, now, still = false) {
      if (next === target) return;
      const [value, velocity] = sample(now, still);
      target = next;
      equation = springEquation(value - next, velocity, damping, stiffness);
      duration = Math.floor(equation.duration(threshold) * 1000) / 1000;
      start = now;
    },
  };
}

const RECT_EDGES = ["left", "top", "right", "bottom"];

/**
 * Compose Rect spring. Pass two DOMRects or {left, top, right, bottom} objects.
 * kind is "orb" or "card". Returns {sample(elapsedMs), duration} in milliseconds.
 * duration uses Compose's 0.5 physical pixel visibility threshold at the current DPR.
 */
export function createSharedBoundsSpring(from, to, kind = "orb") {
  const axes = boundsAxes(from, kind);
  axes.forEach((axis, i) => axis.set(to[RECT_EDGES[i]], 0));
  const settled = time => axes.every(axis => axis.done(time));
  let low = 0;
  let high = 1;
  while (!settled(high)) high *= 2;
  while (low < high) {
    const mid = Math.floor((low + high) / 2);
    if (settled(mid)) high = mid;
    else low = mid + 1;
  }
  return { sample: elapsedMs => sampleBounds(axes, elapsedMs), duration: low };
}

function boundsAxes(from, kind) {
  const [damping, stiffness] = kind === "card" ? [1, 380] : [.78, 320];
  const threshold = .5 / (window.devicePixelRatio || 1);
  return RECT_EDGES.map(edge => spring(from[edge], damping, stiffness, threshold));
}

function sampleBounds(axes, now) {
  return Object.fromEntries(RECT_EDGES.map((edge, i) => [edge, axes[i].value(now)]));
}

const backdropSpecs = [[.46, 1], [.42, 1], [.38, 1], [.34, 2.4]];

function backdropSpec(mode, explicitStep) {
  const name = String(mode).toLowerCase();
  if (["home", "profile", "chat"].includes(name)) return [.22, 1];
  const match = name.match(/^onboarding(?:[-_ : ]?(\d+))?$/);
  if (!match && !Number.isInteger(mode)) return null;
  const step = explicitStep ?? match?.[1] ?? (Number.isInteger(mode) ? mode : 0);
  return backdropSpecs[clamp(Math.trunc(Number(step) || 0), 0, 3)];
}

/**
 * setMode("home"), setMode("onboarding-2"), setMode(2) or
 * setMode({scene: "onboarding", step: 2, feel: "HARD"}).
 * setScene is an alias for setMode. setFeel(feel) sets the shared check-in
 * independently and retints the orb. kick(delta) accepts consumed
 * vertical scroll in CSS pixels. bindScroll(element) wires kick and returns cleanup.
 */
export function createBackdrop(canvas) {
  const ctx = canvas.getContext("2d");
  let scene = backdropSpecs[0];
  let feel = sharedFeel;
  let boost = 0;
  const yStart = spring(scene[0], 1, 50, .01);
  const pace = tween(scene[1], 1200);
  const tint = tween(FEELS[feel][3], 900, mixLab);
  const tintAmount = tween(feel === "default" ? 0 : .35, 900);
  const phases = Array.from({ length: 8 }, (_, i) => i * 7.3);
  const listeners = new Set();

  const stop = startFrames((now, dt, still) => {
    const currentPace = pace.value(now, still);
    for (let i = 0; i < phases.length; i++) {
      const speed = .12 + i * .048;
      phases[i] += dt * speed * currentPace * (1 + boost * (.4 + i * .37));
    }
    boost *= Math.exp(-dt * 7);

    const width = canvas.clientWidth;
    const height = canvas.clientHeight;
    if (!width || !height) return;
    prepareCanvas(canvas, ctx, width, height, window.devicePixelRatio || 1);
    const dark = darkTheme();
    const start = yStart.value(now, still);
    const color = labColor(tint.value(now, still));
    const amount = tintAmount.value(now, still);
    ctx.globalAlpha = dark ? .10 : .065;
    for (let i = 0; i < phases.length; i++) {
      const amp = 10 + i * 9;
      const base = height * (start + i * .108);
      const phase = phases[i] + i * 1.2;
      ctx.beginPath();
      for (let x = 0; x <= width + 4; x += 4) {
        const y = base + Math.sin(x * .008 + phase) * amp + Math.sin(x * .004 + phase * .6) * amp * .45;
        if (x === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      }
      ctx.lineTo(width, height);
      ctx.lineTo(0, height);
      ctx.closePath();
      const hue = 339 - 12 * i;
      const saturation = 62 + 2.5 * i;
      const lightness = 68 - 2 * i - (dark ? 12 : 0);
      const waveColor = `hsl(${hue} ${saturation}% ${lightness}%)`;
      ctx.fillStyle = amount === 0 ? waveColor : `color-mix(in oklab, ${waveColor}, ${color} ${amount * 100}%)`;
      ctx.fill();
    }
    ctx.globalAlpha = 1;
  });

  function update() {
    const now = performance.now();
    const still = reducedMotion();
    yStart.set(scene[0], now, still);
    pace.set(scene[1] * (feel === "hard" ? .45 : 1), now, still);
    tint.set(FEELS[feel][3], now, still);
    tintAmount.set(feel === "default" ? 0 : .35, now, still);
    if (sharedFeel !== feel) {
      sharedFeel = feel;
      orbPalettes.forEach(palette => palette.set(FEELS[feel], now, still));
    }
  }

  function kick(delta) {
    if (Number.isFinite(delta) && !reducedMotion()) boost = Math.min(12, boost + Math.abs(delta) * .02);
  }

  function setMode(mode) {
    if (mode && typeof mode === "object") {
      scene = backdropSpec(mode.scene ?? "onboarding", mode.step) ?? scene;
      if (Object.hasOwn(mode, "feel")) feel = feelKey(mode.feel);
    } else {
      scene = backdropSpec(mode) ?? scene;
    }
    update();
  }

  return {
    setMode,
    setScene: setMode,
    setFeel(value) {
      feel = feelKey(value);
      update();
    },
    kick,
    bindScroll(element) {
      let previous = element.scrollTop;
      function onScroll() {
        const next = element.scrollTop;
        kick(next - previous);
        previous = next;
      }
      element.addEventListener("scroll", onScroll, { passive: true });
      const cleanup = () => {
        element.removeEventListener("scroll", onScroll);
        listeners.delete(cleanup);
      };
      listeners.add(cleanup);
      return cleanup;
    },
    dispose() {
      stop();
      listeners.forEach(cleanup => cleanup());
      ctx.setTransform(1, 0, 0, 1, 0, 0);
      ctx.clearRect(0, 0, canvas.width, canvas.height);
    },
  };
}

const flights = new WeakMap();

/** Capture before a synchronous screen swap when the origin canvas will be detached. */
export function captureSharedOrb(canvas) {
  const bounds = canvas.getBoundingClientRect();
  const orb = orbs.get(canvas);
  if (orb) return { bounds, render: orb.render };
  const bitmap = document.createElement("canvas");
  bitmap.width = canvas.width;
  bitmap.height = canvas.height;
  if (bitmap.width && bitmap.height) bitmap.getContext("2d").drawImage(canvas, 0, 0);
  return {
    bounds,
    render(ctx, x, y, size) {
      if (!bitmap.width || !bitmap.height) return;
      const scale = size / Math.min(bitmap.width, bitmap.height);
      const width = scale * bitmap.width;
      const height = scale * bitmap.height;
      ctx.drawImage(bitmap, x - width / 2, y - height / 2, width, height);
    },
  };
}

/**
 * animateSharedOrb(originCanvasOrCapture, targetCanvas, {zIndex = 1000} = {})
 * starts the overlay flight after the target is mounted and sized. Use
 * captureSharedOrb(originCanvas) before replacing the outgoing DOM, or pass
 * the still-mounted origin canvas directly. Returns {finished, cancel()}.
 * finished resolves true on landing and false on cancel, including replacement
 * by an overlapping flight. A missing/offscreen origin or reduced motion snaps.
 */
export function animateSharedOrb(origin, targetCanvas, { zIndex = 1000 } = {}) {
  const noFlight = { finished: Promise.resolve(true), cancel() {} };
  if (!origin || !targetCanvas || origin === targetCanvas || reducedMotion()) return noFlight;
  const originCanvas = typeof origin.getBoundingClientRect === "function" ? origin : null;
  flights.get(targetCanvas)?.();
  if (originCanvas) flights.get(originCanvas)?.();
  const { bounds: from, render } = originCanvas ? captureSharedOrb(originCanvas) : origin;
  const to = targetCanvas.getBoundingClientRect();
  if (!from.width || !from.height || !to.width || !to.height ||
    from.bottom <= 0 || from.top >= window.innerHeight || from.right <= 0 || from.left >= window.innerWidth) return noFlight;

  const overlay = document.createElement("canvas");
  overlay.setAttribute("aria-hidden", "true");
  overlay.style.cssText = `position:fixed;display:block;max-width:none;max-height:none;pointer-events:none;z-index:${zIndex}`;
  document.body.append(overlay);
  const ctx = overlay.getContext("2d");

  const elements = [originCanvas, targetCanvas].filter(Boolean);
  const restore = elements.map(canvas => {
    const value = canvas.style.getPropertyValue("visibility");
    const priority = canvas.style.getPropertyPriority("visibility");
    canvas.style.setProperty("visibility", "hidden", "important");
    orbs.get(canvas)?.hide();
    return () => {
      if (value) canvas.style.setProperty("visibility", value, priority);
      else canvas.style.removeProperty("visibility");
    };
  });

  const axes = boundsAxes(from, "orb");
  let resolve;
  const finished = new Promise(done => { resolve = done; });
  let active = true;
  let frame;
  function finish(landed) {
    if (!active) return;
    active = false;
    cancelAnimationFrame(frame);
    overlay.remove();
    restore.forEach(restoreVisibility => restoreVisibility());
    elements.forEach(canvas => flights.delete(canvas));
    resolve(landed);
  }
  const cancel = () => finish(false);
  elements.forEach(canvas => flights.set(canvas, cancel));

  const paint = orbs.get(targetCanvas)?.render ?? render;
  const start = performance.now();
  axes.forEach((axis, i) => axis.set(to[RECT_EDGES[i]], start));
  function tick(now) {
    if (!targetCanvas.isConnected) return finish(false);
    if (reducedMotion()) return finish(true);
    const target = targetCanvas.getBoundingClientRect();
    if (!target.width || !target.height) return finish(false);
    axes.forEach((axis, i) => axis.set(target[RECT_EDGES[i]], now));
    if (axes.every(axis => axis.done(now))) return finish(true);

    const { left, top, right, bottom } = sampleBounds(axes, now);
    const size = Math.min(right - left, bottom - top);
    if (size > 0) {
      const span = size * 2.2 + 4;
      overlay.style.left = `${(left + right - span) / 2}px`;
      overlay.style.top = `${(top + bottom - span) / 2}px`;
      overlay.style.width = `${span}px`;
      overlay.style.height = `${span}px`;
      prepareCanvas(overlay, ctx, span, span, window.devicePixelRatio || 1);
      paint(ctx, span / 2, span / 2, size);
    }
    frame = requestAnimationFrame(tick);
  }
  tick(start);
  return { finished, cancel };
}

const FLURRY_WINDOW = 5000;
const SINGLE_TAP_DELAY = 280;

export const ORB_REACTION_MS = 2200;
export const ORB_INVITE_DELAY_MS = 9000;
export const OrbReactionPool = Object.freeze([
  "Тебе скучно?", "Хочешь поговорить?", "В хорошем настроении?", "Как день?",
  "Нравится антистресс?", "Что-то на уме?", "Все нормально?", "Задумался о чём-то?",
  "Ещё разок?", "Щекотно, да?",
]);
export const OrbInvitePool = Object.freeze(["Тапни на меня", "Можно потрогать", "Поиграй со мной"]);

export class OrbTapCounter {
  #taps = [];
  #lastFlurry = -Infinity;

  onTap(now = performance.now()) {
    this.#taps.push(now);
    this.#taps = this.#taps.filter(tap => now - tap <= FLURRY_WINDOW);
    if (this.#taps.length >= 3) {
      this.#taps = [];
      this.#lastFlurry = now;
      return "Flurry";
    }
    return now - this.#lastFlurry <= FLURRY_WINDOW ? "StillPoking" : "MaybeSingle";
  }
}

const randomLine = (pool, random) => pool[Math.floor(random() * pool.length)];
const reactionKey = "companion-app-demo.orb-tap-slot";
let reactionDay = "";
let nextReactionSlot = 1;

/** loadReaction(slot) is an optional caller-provided function returning a line or {text}. */
export async function resolveOrbReaction(loadReaction, random = Math.random) {
  if (typeof loadReaction === "function") {
    const date = new Date();
    const day = `${date.getFullYear()}-${date.getMonth() + 1}-${date.getDate()}`;
    if (day !== reactionDay) {
      reactionDay = day;
      nextReactionSlot = 1;
    }
    let storage;
    try {
      storage = window.localStorage;
      const saved = JSON.parse(storage.getItem(reactionKey));
      if (saved?.day === day && Number.isInteger(saved.next)) nextReactionSlot = Math.max(nextReactionSlot, saved.next);
    } catch {
      // The in-memory count also works when storage is unavailable.
    }
    if (nextReactionSlot <= 5) {
      const slot = nextReactionSlot++;
      try {
        storage?.setItem(reactionKey, JSON.stringify({ day, next: nextReactionSlot }));
      } catch {
        // The attempt has already been counted for this page.
      }
      try {
        const response = await loadReaction(slot);
        const line = typeof response === "string" ? response : response?.text;
        if (typeof line === "string" && line.trim()) return line.trim();
      } catch {
        // Fall through to the original local reaction pool.
      }
    }
  }
  return randomLine(OrbReactionPool, random);
}

/**
 * A native button supplies pointer and keyboard clicks. orb is the createOrb()
 * controller, onSingle navigates, and onTap/onFlurry receive the click event.
 * Optional showReaction(text, kind) renders a bubble, and receives "" to clear
 * it. invite schedules one idle invitation per binding. loadReaction is optional.
 * Returns {tap, dispose}; tap() also works with a null button for custom controls.
 */
export function bindOrbGesture(button, {
  orb, onTap, onSingle, onFlurry, showReaction, loadReaction, invite = false,
  label, random = Math.random,
} = {}) {
  const counter = new OrbTapCounter();
  let active = true;
  let invited = false;
  let navTimer;
  let inviteTimer;
  let bubbleTimer;
  let reactionId = 0;
  let hasBubble = false;

  if (button && label) button.setAttribute("aria-label", label);
  if (button && !button.hasAttribute("aria-label") && !button.hasAttribute("aria-labelledby") && !button.textContent.trim()) {
    button.setAttribute("aria-label", "Потрогать сферу");
  }

  function clearBubble() {
    clearTimeout(bubbleTimer);
    if (hasBubble) showReaction?.("");
    hasBubble = false;
  }

  function bubble(text, kind) {
    clearTimeout(bubbleTimer);
    hasBubble = true;
    showReaction(text, kind);
    bubbleTimer = setTimeout(clearBubble, ORB_REACTION_MS);
  }

  function scheduleInvite() {
    clearTimeout(inviteTimer);
    if (!invite || invited || !showReaction || !active) return;
    inviteTimer = setTimeout(() => {
      invited = true;
      bubble(randomLine(OrbInvitePool, random), "invite");
    }, ORB_INVITE_DELAY_MS);
  }

  function tap(event) {
    if (!active) return;
    orb?.pulse();
    onTap?.(event);
    if (!active) return;
    clearTimeout(navTimer);
    scheduleInvite();
    const result = counter.onTap();
    if (result === "MaybeSingle") {
      navTimer = setTimeout(() => onSingle?.(event), SINGLE_TAP_DELAY);
    } else if (result === "Flurry") {
      onFlurry?.(event);
      if (showReaction && active) {
        const id = ++reactionId;
        resolveOrbReaction(loadReaction, random).then(text => {
          if (active && id === reactionId) bubble(text, "reaction");
        });
      }
    }
    return result;
  }

  button?.addEventListener("click", tap);
  scheduleInvite();
  return {
    tap,
    dispose() {
      if (!active) return;
      active = false;
      button?.removeEventListener("click", tap);
      clearTimeout(navTimer);
      clearTimeout(inviteTimer);
      clearBubble();
    },
  };
}
