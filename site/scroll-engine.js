// Unified single-rAF scroll engine: smooth wheel damping, sticky stage driver, remap, and fitText.
// Zero third-party scripts or external network dependencies (strict script-src 'self' CSP safe).

export const clamp = (v, min = 0, max = 1) => Math.min(max, Math.max(min, v));
export const lerp = (a, b, t) => a + (b - a) * t;
/** Normalized progress of v within [a, b], clamped to 0..1. */
export const range = (v, a, b) => clamp((v - a) / (b - a));
export const smoothstep = (t) => t * t * (3 - 2 * t);
export const easeOutCubic = (t) => 1 - (1 - t) ** 3;

export const isReduced = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
export const isCoarse = () => matchMedia('(pointer: coarse)').matches;

/**
 * Monotone cubic interpolation (Fritsch-Carlson) for speed-ramped scroll mapping.
 * Ensures scroll forward never moves animation time backward.
 */
export function createRemap(beats) {
  const n = beats.length;
  const xs = beats.map((b) => b[0]);
  const ys = beats.map((b) => b[1]);
  const d = [];
  for (let i = 0; i < n - 1; i++) d.push((ys[i + 1] - ys[i]) / Math.max(1e-6, xs[i + 1] - xs[i]));
  const m = new Array(n);
  m[0] = d[0];
  m[n - 1] = d[n - 2];
  for (let i = 1; i < n - 1; i++) m[i] = d[i - 1] * d[i] <= 0 ? 0 : (d[i - 1] + d[i]) / 2;
  for (let i = 0; i < n - 1; i++) {
    if (d[i] === 0) {
      m[i] = m[i + 1] = 0;
      continue;
    }
    const a = m[i] / d[i];
    const b = m[i + 1] / d[i];
    const s = a * a + b * b;
    if (s > 9) {
      const t = 3 / Math.sqrt(s);
      m[i] = t * a * d[i];
      m[i + 1] = t * b * d[i];
    }
  }
  return (u) => {
    const x = clamp(u, xs[0], xs[n - 1]);
    let i = 0;
    while (i < n - 2 && x > xs[i + 1]) i++;
    const h = Math.max(1e-6, xs[i + 1] - xs[i]);
    const t = (x - xs[i]) / h;
    const t2 = t * t;
    const t3 = t2 * t;
    return (
      (2 * t3 - 3 * t2 + 1) * ys[i] +
      (t3 - 2 * t2 + t) * h * m[i] +
      (-2 * t3 + 3 * t2) * ys[i + 1] +
      (t3 - t2) * h * m[i + 1]
    );
  };
}

/** Progress through a sticky stage (0 at top meeting viewport, 1 at unpin). */
export function pinProgress(el) {
  const rect = el.getBoundingClientRect();
  const vh = window.innerHeight || 1;
  return { p: clamp(-rect.top / Math.max(1, rect.height - vh)), rect, vh };
}

const subscribers = new Set();
const drivers = new Set();
const invalidators = new Set();

let rafId = 0;
let lastTime = 0;
let wheelTarget = window.scrollY;
let wheelPos = window.scrollY;
let wheelActive = false;
let lastWrittenY = window.scrollY;

let travelHook = null;

function maxScrollY() {
  return Math.max(0, document.documentElement.scrollHeight - window.innerHeight);
}

function normalizeWheelDelta(e) {
  let dy = e.deltaY;
  if (e.deltaMode === 1) dy *= 32;
  else if (e.deltaMode === 2) dy *= window.innerHeight * 0.85;
  return dy * 0.9;
}

/** Start the single rAF loop + Lenis-grade desktop wheel smoothing (lerp 0.09). */
export function startScroll(opts = {}) {
  if (opts.onTravel) travelHook = opts.onTravel;
  const reduced = isReduced();
  const coarse = isCoarse();

  const stopWheel = () => {
    wheelActive = false;
    wheelTarget = wheelPos = window.scrollY;
    lastWrittenY = window.scrollY;
  };

  const onWheel = (e) => {
    if (isReduced() || isCoarse()) return;
    if (e.ctrlKey || e.metaKey || e.shiftKey || e.defaultPrevented) return;
    if (Math.abs(e.deltaX) > Math.abs(e.deltaY)) return;
    const scroller = e.target?.closest?.('textarea, select, [data-native-scroll]');
    if (scroller && scroller.scrollHeight > scroller.clientHeight) return;
    e.preventDefault();
    if (!wheelActive) {
      wheelPos = wheelTarget = window.scrollY;
      lastWrittenY = window.scrollY;
      wheelActive = true;
    }
    wheelTarget = clamp(wheelTarget + normalizeWheelDelta(e), 0, maxScrollY());
  };

  if (!reduced && !coarse) {
    window.addEventListener('wheel', onWheel, { passive: false });
  }
  window.addEventListener('pointerdown', stopWheel, { passive: true });
  window.addEventListener('touchstart', stopWheel, { passive: true });
  window.addEventListener('keydown', (e) => {
    if (['ArrowUp', 'ArrowDown', 'PageUp', 'PageDown', 'Home', 'End', ' '].includes(e.key)) {
      stopWheel();
    }
  }, { passive: true });

  const loop = (now) => {
    const dt = lastTime ? Math.min((now - lastTime) / 1000, 0.05) : 0.016;
    lastTime = now;

    if (wheelActive) {
      if (Math.abs(window.scrollY - lastWrittenY) > 4) {
        // External scroll (scrollbar drag, programmatic scrollTo, find-in-page) takes priority.
        stopWheel();
      } else {
        const alpha = 1 - Math.pow(1 - 0.09, Math.max(0.5, dt * 60));
        wheelPos += (wheelTarget - wheelPos) * alpha;
        if (Math.abs(wheelTarget - wheelPos) < 0.4) {
          wheelPos = wheelTarget;
          wheelActive = false;
        }
        window.scrollTo({ top: wheelPos, behavior: 'instant' });
        lastWrittenY = window.scrollY;
      }
    }

    if (travelHook) travelHook(dt, now / 1000);
    for (const fn of subscribers) fn(dt, now / 1000);
    rafId = requestAnimationFrame(loop);
  };

  rafId = requestAnimationFrame((now) => {
    lastTime = now;
    loop(now);
  });

  window.addEventListener('resize', invalidateAll, { passive: true });
  window.addEventListener('scroll', () => {
    for (const step of drivers) step();
  }, { passive: true });

  return () => {
    cancelAnimationFrame(rafId);
    if (!reduced && !coarse) window.removeEventListener('wheel', onWheel);
  };
}

export function onFrame(fn) {
  subscribers.add(fn);
  return () => subscribers.delete(fn);
}

export function invalidateAll() {
  for (const reset of invalidators) reset();
  for (const step of drivers) step();
}

/**
 * Drive a sticky stage with render(p, rect, vh) only while visible and when progress moves.
 */
export function drive(section, render) {
  if (!section) return () => {};
  let last = -1;
  const reset = () => { last = -1; };
  const step = () => {
    const { p, rect, vh } = pinProgress(section);
    if (rect.bottom < -vh * 0.25 || rect.top > vh * 1.25) return;
    if (last >= 0 && Math.abs(p - last) < 0.00005) return;
    last = p;
    render(p, rect, vh);
  };
  invalidators.add(reset);
  drivers.add(step);
  const off = onFrame(step);
  return () => {
    off();
    drivers.delete(step);
    invalidators.delete(reset);
  };
}

/** Smooth spring-driven scroll glide for anchor navigation & back-to-top. */
export function bindAnchorGlide({ Spring, travelEl, links = [], onChapterForce }) {
  const glide = new Spring(0, 1, 1);
  let going = false;
  let from = 0;
  let far = 0;

  const land = () => {
    if (!going) return;
    going = false;
    if (onChapterForce) onChapterForce(null);
    if (travelEl) {
      travelEl.style.opacity = '0';
      travelEl.style.visibility = 'hidden';
    }
  };

  for (const event of ['wheel', 'touchstart', 'keydown']) {
    window.addEventListener(event, land, { passive: true });
  }

  const go = (targetY, chapterIdx = null) => {
    const clampedY = clamp(Math.round(targetY), 0, maxScrollY());
    wheelActive = false;
    if (isReduced()) {
      window.scrollTo({ top: clampedY, behavior: 'instant' });
      lastWrittenY = wheelPos = wheelTarget = clampedY;
      return;
    }
    const distance = Math.abs(clampedY - window.scrollY);
    from = window.scrollY;
    far = clamp((distance - window.innerHeight * 1.1) / Math.max(1, window.innerHeight * 2.3));
    glide.x = window.scrollY;
    glide.v = 0;
    glide.target = clampedY;
    glide.omega = (2 * Math.PI) / (0.8 + 0.75 * clamp(distance / 9000));
    going = true;
    if (onChapterForce) onChapterForce(chapterIdx);
    if (far > 0 && travelEl) travelEl.style.visibility = 'visible';
  };

  document.querySelectorAll('a[href^="#"]').forEach((a) => {
    a.addEventListener('click', (e) => {
      const href = a.getAttribute('href');
      if (!href || href === '#') return;
      const place = document.querySelector(href);
      if (!place) return;
      e.preventDefault();
      const target = href === '#top' ? 0 : place.getBoundingClientRect().top + window.scrollY;
      const idx = links.indexOf(a);
      go(target, idx >= 0 ? idx : null);
    });
  });

  document.querySelectorAll('[data-scroll-top]').forEach((btn) => {
    btn.addEventListener('click', (e) => {
      e.preventDefault();
      go(0, 0);
    });
  });

  onFrame((dt) => {
    if (!going) return;
    glide.step(dt);
    window.scrollTo({ top: glide.x, behavior: 'instant' });
    lastWrittenY = wheelPos = wheelTarget = window.scrollY;
    const moved = clamp((glide.x - from) / (glide.target - from || 1));
    if (travelEl) {
      travelEl.style.opacity = (far * Math.min(1, Math.sin(Math.PI * moved) * 1.7)).toFixed(3);
    }
    if (Math.abs(glide.x - glide.target) < 0.6) {
      window.scrollTo({ top: glide.target, behavior: 'instant' });
      lastWrittenY = wheelPos = wheelTarget = window.scrollY;
      land();
    }
  });

  return { go, land };
}

/** Progressive scroll reveals with MutationObserver support; zero invisible lock-in without JS. */
export function watchReveals(root = document) {
  const showAll = () => root.querySelectorAll('[data-reveal]').forEach((el) => el.classList.add('in', 'is-in'));
  if (!('IntersectionObserver' in window)) {
    showAll();
    return () => {};
  }
  const io = new IntersectionObserver(
    (entries) => {
      for (const e of entries) {
        if (!e.isIntersecting) continue;
        e.target.classList.add('in', 'is-in');
        io.unobserve(e.target);
      }
    },
    { threshold: 0.14, rootMargin: '0px 0px -8% 0px' },
  );
  const observe = () => root.querySelectorAll('[data-reveal]:not(.in)').forEach((el) => io.observe(el));
  observe();
  const mo = new MutationObserver(observe);
  mo.observe(root === document ? document.body : root, { childList: true, subtree: true });
  return () => {
    mo.disconnect();
    io.disconnect();
  };
}

/** Measure and fit a single-line wordmark cleanly to its container width at any viewport. */
export function fitText(el) {
  if (!el || !el.parentElement) return () => {};
  const parent = el.parentElement;
  const PROBE = 100;
  const fit = () => {
    el.style.fontSize = `${PROBE}px`;
    const cs = getComputedStyle(parent);
    const available = parent.clientWidth - parseFloat(cs.paddingLeft || '0') - parseFloat(cs.paddingRight || '0');
    const natural = el.offsetWidth;
    if (natural > 0 && available > 0) {
      el.style.fontSize = `${(PROBE * available) / natural}px`;
    }
  };
  fit();
  document.fonts?.ready.then(fit);
  const ro = new ResizeObserver(fit);
  ro.observe(parent);
  return () => ro.disconnect();
}
