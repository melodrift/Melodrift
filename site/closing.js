// Closing Melodrift signature band: WebGL2 obsidian/crimson mesh glow,
// edge-to-edge measured wordmark with hover glyph inspector, and one-tap SHA-256 verification.

import { clamp, fitText, isCoarse, isReduced, smoothstep } from './scroll-engine.js';

const VERT = `#version 300 es
in vec2 aPos;
void main() { gl_Position = vec4(aPos, 0.0, 1.0); }
`;

const FRAG = `#version 300 es
precision highp float;
uniform vec2 uRes;
uniform float uTime;
uniform vec2 uMouse;
uniform vec2 uDrag;
uniform float uHover;
uniform float uIntro;
out vec4 outColor;

float hash(vec2 p) {
  vec3 p3 = fract(vec3(p.xyx) * 0.1031);
  p3 += dot(p3, p3.yzx + 33.33);
  return fract((p3.x + p3.y) * p3.z);
}
float noise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  vec2 u = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), u.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), u.x), u.y);
}
vec2 toP(vec2 q, float asp) { return (q - 0.5) * vec2(asp, 1.0); }

void pool(vec2 p, float asp, float t, vec2 c, vec2 a, vec2 f, float ph, float r, vec3 col, float gain, inout vec3 acc, inout float wsum) {
  vec2 ctr = toP(c + a * vec2(sin(t * f.x + ph), cos(t * f.y + ph * 1.3)), asp);
  vec2 d = p - ctr;
  float w = exp(-dot(d, d) / (r * r)) * gain;
  acc += col * w;
  wsum += w;
}

void main() {
  vec2 uv = gl_FragCoord.xy / uRes;
  float asp = uRes.x / uRes.y;
  vec2 p = toP(uv, asp);
  vec2 m = toP(uMouse, asp);
  float t = uTime * 0.14;

  vec2 warp = vec2(noise(p * 0.9 + vec2(t * 0.25, 0.0)), noise(p * 0.9 + vec2(4.3, -t * 0.22))) - 0.5;
  vec2 dm = p - m;
  p += warp * 0.44;
  p -= uDrag * vec2(asp, 1.0) * exp(-dot(dm, dm) * 3.0) * 0.55;

  // Obsidian ground with drifting silver-slate and subtle single signal-red (#ff3b30) pools.
  vec3 acc = vec3(0.015, 0.015, 0.022) * 1.1;
  float wsum = 1.1;
  pool(p, asp, t, vec2(0.84, 0.78), vec2(0.08, 0.06), vec2(0.50, 0.40), 1.4, 0.34, vec3(0.46, 0.08, 0.06), 0.95, acc, wsum); // crimson ember
  pool(p, asp, t, vec2(0.24, 0.74), vec2(0.09, 0.05), vec2(0.42, 0.62), 0.2, 0.38, vec3(0.16, 0.17, 0.20), 0.90, acc, wsum); // brushed graphite
  pool(p, asp, t, vec2(0.68, 0.28), vec2(0.10, 0.06), vec2(0.38, 0.52), 3.1, 0.36, vec3(0.22, 0.23, 0.26), 0.75, acc, wsum); // silver rim
  pool(p, asp, t, vec2(0.10, 0.12), vec2(0.06, 0.05), vec2(0.35, 0.28), 2.4, 0.42, vec3(0.008, 0.008, 0.012), 2.6, acc, wsum); // deep black corner
  pool(p, asp, t, vec2(0.48, 0.52), vec2(0.07, 0.06), vec2(0.55, 0.45), 4.2, 0.30, vec3(0.28, 0.06, 0.05), 0.45, acc, wsum); // warm inner sheen
  vec3 col = acc / wsum;

  // Elongated anodised aluminum specular streak drifting gently across the panel.
  vec2 hs = toP(vec2(0.70, 0.46) + 0.05 * vec2(sin(t * 0.7), cos(t * 0.55)), asp);
  vec2 dh = (p - hs) * vec2(0.7, 1.55);
  col = mix(col, vec3(0.82, 0.78, 0.76), exp(-dot(dh, dh) / 0.022) * 0.22);

  // Pointer brings a quiet pale pool under Hover.
  vec2 dp = p - m;
  col = mix(col, vec3(0.92, 0.92, 0.95), exp(-dot(dp, dp) / 0.045) * uHover * 0.24);
  col *= mix(0.55, 1.0, 1.0 - smoothstep(0.35, 1.08, length((uv - vec2(0.54, 0.5)) * vec2(1.0, 1.2))));

  col = mix(vec3(0.01, 0.01, 0.014), col, uIntro);
  col += (hash(gl_FragCoord.xy + floor(uTime * 24.0) * 7.0) - 0.5) * (3.0 / 255.0);
  outColor = vec4(col, 1.0);
}
`;

class MistGlow {
  constructor(canvas) {
    this.canvas = canvas;
    this.gl = canvas.getContext('webgl2', {
      antialias: false,
      alpha: false,
      depth: false,
      stencil: false,
      powerPreference: 'low-power',
    });
    this.program = null;
    this.uni = {};
    this.raf = 0;
    this.visible = false;
    this.started = -1;
    this.last = 0;
    this.time = Math.random() * 40;
    this.mouse = { x: 0.5, y: 0.5, tx: 0.5, ty: 0.5, hover: 0, thover: 0, tracking: false };
    this.drag = { x: 0, y: 0, tx: 0, ty: 0 };

    if (this.gl) this.setup(this.gl);
    this.io = new IntersectionObserver(([e]) => {
      this.visible = e.isIntersecting;
      if (this.visible && !this.raf) this.loop();
    });
    this.io.observe(canvas);
    this.ro = new ResizeObserver(() => this.resize());
    this.ro.observe(canvas);
  }

  get ok() {
    return !!this.program;
  }

  setPointer(clientX, clientY, inside) {
    const r = this.canvas.getBoundingClientRect();
    const x = r.width ? (clientX - r.left) / r.width : 0.5;
    const y = r.height ? 1 - (clientY - r.top) / r.height : 0.5;
    const m = this.mouse;
    if (inside && m.tracking) {
      this.drag.tx += (x - m.tx) * 1.4;
      this.drag.ty += (y - m.ty) * 1.4;
      const len = Math.hypot(this.drag.tx, this.drag.ty);
      if (len > 0.22) {
        this.drag.tx *= 0.22 / len;
        this.drag.ty *= 0.22 / len;
      }
    }
    m.tracking = inside;
    m.tx = x;
    m.ty = y;
    m.thover = inside ? 1 : 0;
    if (this.visible && !this.raf) this.loop();
  }

  setup(gl) {
    const compile = (type, src) => {
      const s = gl.createShader(type);
      gl.shaderSource(s, src);
      gl.compileShader(s);
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) return null;
      return s;
    };
    const vs = compile(gl.VERTEX_SHADER, VERT);
    const fs = compile(gl.FRAGMENT_SHADER, FRAG);
    if (!vs || !fs) return;
    const prog = gl.createProgram();
    gl.attachShader(prog, vs);
    gl.attachShader(prog, fs);
    gl.bindAttribLocation(prog, 0, 'aPos');
    gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) return;
    this.program = prog;
    for (const n of ['uRes', 'uTime', 'uMouse', 'uDrag', 'uHover', 'uIntro']) {
      this.uni[n] = gl.getUniformLocation(prog, n);
    }
    const vao = gl.createVertexArray();
    gl.bindVertexArray(vao);
    const buf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, buf);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
    gl.enableVertexAttribArray(0);
    gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
  }

  resize() {
    const scale = Math.min(window.devicePixelRatio || 1, 2) * 0.4;
    const w = Math.max(1, Math.round(this.canvas.clientWidth * scale));
    const h = Math.max(1, Math.round(this.canvas.clientHeight * scale));
    if (this.canvas.width !== w || this.canvas.height !== h) {
      this.canvas.width = w;
      this.canvas.height = h;
    }
    if (this.visible && !this.raf) this.loop();
  }

  intro() {
    if (this.started < 0) return 0;
    const k = Math.min(1, (performance.now() - this.started) / 1600);
    return 1 - (1 - k) ** 3;
  }

  loop = () => {
    this.raf = 0;
    if (!this.visible || !this.program) return;
    this.draw();
    const settling = this.mouse.hover > 0.001 || Math.abs(this.drag.x) + Math.abs(this.drag.y) > 1e-4;
    if (!isReduced() || settling || this.intro() < 1) {
      this.raf = requestAnimationFrame(this.loop);
    }
  };

  draw() {
    const gl = this.gl;
    if (!gl || !this.program) return;
    const now = performance.now();
    if (this.started < 0) this.started = now;
    const dt = this.last ? Math.min(0.05, (now - this.last) / 1000) : 0.016;
    this.last = now;
    if (!isReduced()) this.time += dt;

    const m = this.mouse;
    const ease = 1 - Math.exp(-dt * 4);
    m.x += (m.tx - m.x) * ease;
    m.y += (m.ty - m.y) * ease;
    m.hover += (m.thover - m.hover) * (1 - Math.exp(-dt * 2.5));

    const g = this.drag;
    const follow = 1 - Math.exp(-dt * 6);
    g.x += (g.tx - g.x) * follow;
    g.y += (g.ty - g.y) * follow;
    const decay = Math.exp(-dt * 1.8);
    g.tx *= decay;
    g.ty *= decay;

    gl.viewport(0, 0, this.canvas.width, this.canvas.height);
    gl.useProgram(this.program);
    const u = this.uni;
    gl.uniform2f(u.uRes, this.canvas.width, this.canvas.height);
    gl.uniform1f(u.uTime, this.time);
    gl.uniform2f(u.uMouse, m.x, m.y);
    gl.uniform2f(u.uDrag, g.x, g.y);
    gl.uniform1f(u.uHover, m.hover);
    gl.uniform1f(u.uIntro, this.intro());
    gl.drawArrays(gl.TRIANGLES, 0, 3);
  }
}

export function initClosingBand() {
  const section = document.querySelector('#closing');
  if (!section) return;

  const panel = section.querySelector('.closing__panel');
  const mistCanvas = section.querySelector('#closing-mist');
  const overlayCanvas = section.querySelector('#closing-overlay');
  const chip = section.querySelector('.closing__chip');
  const svg = section.querySelector('.closing__svg');
  const measureText = section.querySelector('#closing-measure');
  const wordWrap = section.querySelector('.closing__wordwrap');
  const solidGroup = section.querySelector('#closing-solid');
  const outlineGroup = section.querySelector('#closing-outline');
  const hideDot = section.querySelector('#closing-hide-dot');
  const showDot = section.querySelector('#closing-show-dot');
  const copyBtn = section.querySelector('[data-copy-sha]');
  const copyLabel = copyBtn?.querySelector('[data-copy-label]');
  const clockEl = section.querySelector('[data-closing-clock]');

  // One-click SHA-256 copy chip with live aria confirmation.
  if (copyBtn && copyLabel) {
    let copyTimer = 0;
    copyBtn.addEventListener('click', async () => {
      const sha = copyBtn.dataset.copySha || '';
      try {
        await navigator.clipboard.writeText(sha);
        copyLabel.textContent = 'Copied';
        copyBtn.dataset.copied = 'true';
        clearTimeout(copyTimer);
        copyTimer = window.setTimeout(() => {
          copyLabel.textContent = 'Copy SHA-256';
          delete copyBtn.dataset.copied;
        }, 1800);
      } catch {
        copyLabel.textContent = 'cd330efc…';
      }
    });
  }

  // Live UTC studio telemetry readout (ticks once a minute).
  if (clockEl) {
    const tickClock = () => {
      clockEl.textContent = `${new Date().toISOString().slice(11, 16)} UTC · EDITION 3.15.10`;
    };
    tickClock();
    window.setInterval(tickClock, 30000);
  }

  // Mist WebGL2 shader.
  const mist = mistCanvas ? new MistGlow(mistCanvas) : null;
  if (mist?.ok && panel) panel.dataset.mist = 'true';

  // Build SVG per-glyph layout once EB Garamond has loaded.
  const WORD = 'Melodrift';
  const FS = 200;
  let layout = null;
  let svgUnit = 1;

  const updateScale = () => {
    if (!svg || !layout) return;
    const rect = svg.getBoundingClientRect();
    if (!rect.width || !rect.height) return;
    const scale = Math.min(rect.width / layout.box.w, rect.height / layout.box.h);
    svgUnit = Math.max(0.01, scale);
    if (outlineGroup) {
      outlineGroup.style.strokeWidth = `${(1.15 / svgUnit).toFixed(2)}`;
      outlineGroup.style.strokeDasharray = `${(3 / svgUnit).toFixed(2)} ${(4 / svgUnit).toFixed(2)}`;
      outlineGroup.style.setProperty('--dash', `${(7 / svgUnit).toFixed(2)}`);
    }
  };

  const buildWordSvg = async () => {
    if (!svg || !measureText || !solidGroup || !outlineGroup) return;
    try {
      await document.fonts.load(`400 ${FS}px "EB Garamond"`);
      await document.fonts.ready;
    } catch {
      /* fallback cleanly */
    }
    const glyphs = [];
    let box = null;
    try {
      for (let i = 0; i < WORD.length; i++) {
        const start = measureText.getStartPositionOfChar(i);
        const end = measureText.getEndPositionOfChar(i);
        glyphs.push({ ch: WORD[i], i, x: start.x, x1: end.x, y: 0 });
      }
      const b = measureText.getBBox();
      if (b.width > 0) {
        const pad = FS * 0.04;
        box = { x: b.x - pad, y: b.y - pad, w: b.width + pad * 2, h: b.height + pad * 2 };
      }
    } catch {
      box = null;
    }
    if (!box || !glyphs.length) {
      wordWrap?.classList.add('is-fallback');
      const fb = wordWrap?.querySelector('.closing__fallback');
      if (fb) fitText(fb);
      return;
    }
    layout = { glyphs, box, fontSize: FS };
    svg.setAttribute('viewBox', `${box.x.toFixed(1)} ${box.y.toFixed(1)} ${box.w.toFixed(1)} ${box.h.toFixed(1)}`);

    const ns = 'http://www.w3.org/2000/svg';
    solidGroup.innerHTML = '';
    outlineGroup.innerHTML = '';
    for (const g of glyphs) {
      const makeText = (parent) => {
        const t = document.createElementNS(ns, 'text');
        t.setAttribute('x', g.x.toFixed(2));
        t.setAttribute('y', '0');
        t.setAttribute('font-size', String(FS));
        t.setAttribute('class', 'closing__glyph');
        t.style.setProperty('--d', `${g.i * 42}ms`);
        t.textContent = g.ch;
        parent.appendChild(t);
      };
      makeText(solidGroup);
      makeText(outlineGroup);
    }
    wordWrap?.classList.add('is-ready');
    updateScale();
  };

  buildWordSvg();

  const ro = new ResizeObserver(updateScale);
  if (svg) ro.observe(svg);

  // Reveal panel when intersecting.
  const io = new IntersectionObserver(
    ([e]) => {
      if (e.isIntersecting) {
        section.dataset.in = 'true';
        io.disconnect();
      }
    },
    { threshold: 0.14 },
  );
  io.observe(section);

  // Pointer hover inspect mode (skipped on coarse touch screens and reduced motion).
  if (!panel || !overlayCanvas || isCoarse()) return;
  const ctx = overlayCanvas.getContext('2d');
  if (!ctx) return;

  let w = 0;
  let h = 0;
  let dpr = 1;
  let inside = false;
  let clientX = 0;
  let clientY = 0;
  let localX = 0;
  let localY = 0;
  let lastFramePos = { x: -999, y: -999 };
  const dot = { x: 0, y: 0, r: 0, init: false };
  const frames = [];
  const LIFE = 1.4;
  let raf = 0;
  let lastChip = '';
  let chipVisible = false;

  const resizeOverlay = () => {
    const r = panel.getBoundingClientRect();
    w = r.width;
    h = r.height;
    dpr = Math.min(window.devicePixelRatio || 1, 2);
    overlayCanvas.width = Math.max(1, Math.round(w * dpr));
    overlayCanvas.height = Math.max(1, Math.round(h * dpr));
  };
  new ResizeObserver(resizeOverlay).observe(panel);
  resizeOverlay();

  const clientToSvg = () => {
    if (!svg || !layout) return { x: -999, y: -999 };
    const r = svg.getBoundingClientRect();
    if (!r.width || !r.height) return { x: -999, y: -999 };
    const { box } = layout;
    const scale = Math.min(r.width / box.w, r.height / box.h);
    const ox = r.left + (r.width - box.w * scale) / 2;
    const oy = r.top + (r.height - box.h * scale);
    return { x: box.x + (clientX - ox) / scale, y: box.y + (clientY - oy) / scale };
  };

  const kick = () => {
    if (!raf) raf = requestAnimationFrame(tick);
  };

  const tick = (now) => {
    raf = 0;
    const r = panel.getBoundingClientRect();
    localX = clientX - r.left;
    localY = clientY - r.top;

    const pt = clientToSvg();
    if (!dot.init) {
      dot.x = pt.x;
      dot.y = pt.y;
      dot.init = true;
    }
    dot.x += (pt.x - dot.x) * 0.34;
    dot.y += (pt.y - dot.y) * 0.34;
    const targetR = inside && layout ? layout.fontSize * 0.56 : 0;
    dot.r += (targetR - dot.r) * 0.16;

    if (hideDot && showDot) {
      for (const c of [hideDot, showDot]) {
        c.setAttribute('cx', dot.x.toFixed(1));
        c.setAttribute('cy', dot.y.toFixed(1));
        c.setAttribute('r', Math.max(0, dot.r).toFixed(1));
      }
    }

    // Update glyph inspector chip.
    if (chip && layout) {
      let text = '';
      if (inside) {
        const fs = layout.fontSize;
        const g = layout.glyphs.find(
          (gl) => pt.x >= gl.x && pt.x <= gl.x1 && pt.y >= -fs * 0.85 && pt.y <= fs * 0.25,
        );
        if (g) {
          const code = g.ch.codePointAt(0).toString(16).toUpperCase().padStart(4, '0');
          text = `${g.ch} · U+${code} · ${Math.round(pt.x - g.x)}, ${Math.round(-pt.y)}`;
        }
      }
      if (text && text !== lastChip) {
        chip.textContent = text;
        lastChip = text;
      }
      const show = !!text;
      if (show !== chipVisible) {
        chip.style.opacity = show ? '1' : '0';
        chipVisible = show;
      }
      if (show) {
        const cw = chip.offsetWidth || 120;
        const cx = clamp(localX + 18, 10, Math.max(10, w - cw - 10));
        const cy = clamp(localY - 36, 10, Math.max(10, h - 36));
        chip.style.transform = `translate3d(${cx.toFixed(0)}px, ${cy.toFixed(0)}px, 0)`;
      }
    }

    if (mist) mist.setPointer(clientX, clientY, inside);

    // Draw HUD measurement frames & crosshair.
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);
    while (frames.length && (now - frames[0].born) / 1000 > LIFE) frames.shift();

    const lx = Math.round(localX) + 0.5;
    const ly = Math.round(localY) + 0.5;
    if (inside && !isReduced()) {
      ctx.setLineDash([]);
      ctx.lineWidth = 1;
      ctx.strokeStyle = 'rgba(255, 255, 255, 0.065)';
      ctx.beginPath();
      ctx.moveTo(0, ly);
      ctx.lineTo(w, ly);
      ctx.moveTo(lx, 0);
      ctx.lineTo(lx, h);
      ctx.stroke();

      for (let k = -6; k <= 6; k++) {
        if (!k) continue;
        const len = k % 3 === 0 ? 5 : 2.5;
        const fade = 1 - Math.abs(k) / 7;
        ctx.strokeStyle = `rgba(255, 59, 48, ${(0.42 * fade).toFixed(3)})`;
        ctx.beginPath();
        ctx.moveTo(lx + k * 10, ly - len);
        ctx.lineTo(lx + k * 10, ly + len);
        ctx.moveTo(lx - len, ly + k * 10);
        ctx.lineTo(lx + len, ly + k * 10);
        ctx.stroke();
      }
    }

    ctx.font = '500 10px Montserrat, monospace';
    ctx.textBaseline = 'alphabetic';
    for (const f of frames) {
      const age = (now - f.born) / 1000;
      const a = Math.min(1, age / 0.14) * (1 - smoothstep(clamp((age - (LIFE - 0.5)) / 0.5)));
      if (a <= 0.004) continue;
      const grow = 1 - (1 - Math.min(1, age / 0.28)) ** 3;
      const fw = f.w * grow;
      const fh = f.h * grow;
      const x = f.x + 0.5;
      const y = f.y + 0.5;
      ctx.strokeStyle = `rgba(255, 255, 255, ${(0.34 * a).toFixed(3)})`;
      ctx.lineWidth = 1;
      ctx.strokeRect(x, y, fw, fh);
      ctx.fillStyle = `rgba(255, 255, 255, ${(0.72 * a).toFixed(3)})`;
      ctx.fillText(f.label, x + 5, y + 13);
    }

    if (inside || dot.r > 0.5 || frames.length) kick();
  };

  panel.addEventListener('pointermove', (e) => {
    inside = true;
    clientX = e.clientX;
    clientY = e.clientY;
    const r = panel.getBoundingClientRect();
    const x = e.clientX - r.left;
    const y = e.clientY - r.top;
    if (!isReduced() && Math.hypot(x - lastFramePos.x, y - lastFramePos.y) > 96) {
      lastFramePos = { x, y };
      const fw = 68 + Math.round(Math.random() * 48);
      const fh = 32 + Math.round(Math.random() * 28);
      frames.push({
        x: clamp(x - fw / 2, 12, Math.max(12, w - fw - 12)),
        y: clamp(y - fh / 2, 12, Math.max(12, h - fh - 12)),
        w: fw,
        h: fh,
        label: `${Math.round(x)}, ${Math.round(y)}`,
        born: performance.now(),
      });
      if (frames.length > 6) frames.shift();
    }
    kick();
  });

  panel.addEventListener('pointerleave', () => {
    inside = false;
    kick();
  });
}
