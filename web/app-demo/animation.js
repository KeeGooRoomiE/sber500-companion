// Compose springs use unit mass. Sample their displacement for Web Animations.
export function springProgress(seconds, dampingRatio, stiffness) {
  const natural = Math.sqrt(stiffness);
  const position = natural * seconds;
  if (dampingRatio === 1) return 1 - (1 + position) * Math.exp(-position);
  const decay = dampingRatio * position;
  const frequency = Math.sqrt(1 - dampingRatio * dampingRatio);
  const theta = frequency * position;
  return 1 - Math.exp(-decay) * (Math.cos(theta) + dampingRatio / frequency * Math.sin(theta));
}

export function springFrames(map, dampingRatio, stiffness, duration) {
  const steps = Math.ceil(duration / 12);
  return Array.from({ length: steps + 1 }, (_, index) => {
    const t = index / steps;
    return map(t === 1 ? 1 : springProgress(t * duration / 1000, dampingRatio, stiffness));
  });
}

export function animateSpring(node, map, dampingRatio, stiffness, duration, options = {}) {
  return node.animate(springFrames(map, dampingRatio, stiffness, duration), { duration, ...options });
}

export function cubicProgress(progress, x1, y1, x2, y2) {
  if (progress <= 0 || progress >= 1) return Math.max(0, Math.min(1, progress));
  let lo = 0;
  let hi = 1;
  for (let i = 0; i < 13; i++) {
    const t = (lo + hi) / 2;
    const s = 1 - t;
    const x = 3 * x1 * s * s * t + 3 * x2 * s * t * t + t ** 3;
    if (x < progress) lo = t;
    else hi = t;
  }
  const t = (lo + hi) / 2;
  const s = 1 - t;
  return 3 * y1 * s * s * t + 3 * y2 * s * t * t + t ** 3;
}

export function tweenNumbers(node, duration, draw) {
  const start = performance.now();
  function frame(time) {
    if (!node.isConnected) return;
    const fraction = Math.min(1, (time - start) / duration);
    draw(cubicProgress(fraction, .4, 0, .2, 1));
    if (fraction < 1) requestAnimationFrame(frame);
  }
  requestAnimationFrame(frame);
}

const folds = new WeakMap();

export function setExpanded(region, open) {
  const current = region.hidden ? 0 : region.getBoundingClientRect().height;
  const previous = folds.get(region);
  previous?.forEach(animation => animation.cancel());
  region.hidden = false;
  const natural = region.getBoundingClientRect().height;
  const styleHeight = height => `${Math.max(0, height)}px`;
  const size = open
    ? animateSpring(region, p => ({ height: styleHeight(current + (natural - current) * p) }), 1, 400, 440)
    : region.animate([{ height: styleHeight(current) }, { height: '0px' }], {
      duration: 220, fill: 'forwards', easing: 'cubic-bezier(.4, 0, .2, 1)',
    });
  const fade = region.animate([{ opacity: open ? 0 : 1 }, { opacity: open ? 1 : 0 }], {
    duration: open ? 220 : 150, fill: 'forwards',
  });
  const next = [size, fade];
  folds.set(region, next);
  size.finished.then(() => {
    if (folds.get(region) !== next) return;
    folds.delete(region);
    region.hidden = !open;
    next.forEach(animation => animation.cancel());
  }).catch(() => {});
}
