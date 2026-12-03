/* ==========================================================================
   BADSHAH AI v9.0 — Earth-globe orb (EARTH-ORB-DESIGN.md, 2026-12-03)
   Procedural particle globe for the website: dotted gold-white continent
   outlines, amber land fill, dim ocean speckle, molten ember rim —
   rotating eastward once per 32 s, Africa centred at rest (poster frame).
   Reference: Pinterest pin 794252084316690804. The pin's 10 s video is
   NOT used (it does not loop and cannot do live feeling colours).

   Same point cloud as the native app (assets/earth-orb-points.json =
   ui/orb/EarthGlobeData.kt, Natural Earth 110m, public domain) and the
   same constants as ui/orb/EarthGlobe.kt, so the site and the app can
   never disagree about what Earth looks like or how it turns.

   Usage: the module auto-enhances every `.orb` on the page (landing,
   call, chat, …). Fallbacks (spec §1.5): no Canvas, prefers-reduced-
   motion, or points failing to load → the CSS poster background
   (earth-orb-poster.jpg) stays visible and no canvas is added.
   No blur anywhere: glow is layered solid dots + alpha only.

   API (mirrors the native VoiceOrb / setOrbState parameters):
     new EarthOrb(canvas, { pointsUrl, posterUrl })
     orb.setFeeling(argb, energy, pulseMs)   // argb 0xAARRGGBB, energy 0..1
     orb.setLevel(level)                     // mic level 0..1
     orb.setLowPower(bool)                   // frozen poster globe
     orb.setState(state)                     // idle|listening|speaking|thinking
     window.bhEarthOrbs                      // all live instances on the page
   ========================================================================== */
(function () {
  'use strict';
  if (window.__earthOrbInit) return;
  window.__earthOrbInit = true;

  /* ---- Spec constants (mirror ui/orb/EarthGlobe.kt) ---- */
  var ROTATION_PERIOD_MS = 32000;      // 32 s/rev ≈ 11.25°/s (spec: 11°/s)
  var REST_CENTRE_LON = 20;            // Africa centred at rest (poster)
  var TILT = 0.42;                     // globe axis tilt, radians
  var RIM_INNER = 0.88, RIM_OUTER = 0.95, RIM_RING_R = 0.935, RIM_RING_W = 0.012;
  var HALO_R = 1.12, ARC_R = 1.25, ARC_PRECESSION_MS = 60000;
  var EMBER = [238, 149, 55];          // #EE9537 mean bright rim
  var RIM_HOT = [255, 234, 154];       // #FFEA9A hottest dots
  var OUTLINE_C = [255, 233, 196];     // #FFE9C4 gold-white outlines
  var FILL_C = [255, 179, 92];         // #FFB35C amber fill
  var OCEAN_C = [255, 158, 79];        // #FF9E4F dim ocean speckle
  var GOLD = [246, 196, 69];           // #F6C445 thinking arc
  var STATE_COLORS = {
    idle: [255, 46, 69], listening: [255, 158, 79],
    speaking: [255, 46, 69], thinking: [246, 196, 69],
  };

  function clamp(v, lo, hi) { return v < lo ? lo : (v > hi ? hi : v); }
  function mix(a, b, t) {
    return [Math.round(a[0] + (b[0] - a[0]) * t),
            Math.round(a[1] + (b[1] - a[1]) * t),
            Math.round(a[2] + (b[2] - a[2]) * t)];
  }
  function rgba(c, a) { return 'rgba(' + c[0] + ',' + c[1] + ',' + c[2] + ',' + a + ')'; }
  function argbToRgb(argb) {
    return [(argb >> 16) & 255, (argb >> 8) & 255, argb & 255];
  }
  /* Deterministic PRNG (seed 222, like the native globe). */
  function mulberry32(seed) {
    var s = seed >>> 0;
    return function () {
      s = (s + 0x6D2B79F5) >>> 0;
      var t = s;
      t = Math.imul(t ^ (t >>> 15), t | 1);
      t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
  }
  /* Deterministic 8%/s flicker re-roll (spec §2.4). */
  function flicker(i, second) {
    var h = (Math.imul(i, 2654435761) ^ Math.imul(second, 40503)) >>> 0;
    h ^= h >>> 13; h = Math.imul(h, 1274126177) >>> 0; h ^= h >>> 16;
    if ((h % 100) >= 8) return 1;
    return 0.7 + 0.6 * (((h >>> 8) % 100) / 100);
  }
  function rimLight(dx, dy) {
    var len = Math.sqrt(dx * dx + dy * dy) || 1e-6;
    var dot = (dx / len) * 0.38 + (dy / len) * -0.92;
    return 0.45 + 0.55 * ((dot + 1) / 2);
  }

  /* ---- Shared point-cloud load (one fetch per page) ---- */
  var pointsPromise = null;
  function loadPoints(url) {
    if (!pointsPromise) {
      pointsPromise = fetch(url).then(function (r) {
        if (!r.ok) throw new Error('points HTTP ' + r.status);
        return r.json();
      }).then(function (data) {
        var n = data.lat.length;
        var pts = { n: n, ux: new Float32Array(n), uy: new Float32Array(n),
                    uz: new Float32Array(n), layer: new Uint8Array(n),
                    phase: new Float32Array(n) };
        var rnd = mulberry32(222);
        for (var i = 0; i < n; i++) {
          var la = data.lat[i] * Math.PI / 180, lo = data.lon[i] * Math.PI / 180;
          pts.ux[i] = Math.cos(la) * Math.sin(lo);   // x = east
          pts.uy[i] = Math.sin(la);                  // y = north
          pts.uz[i] = Math.cos(la) * Math.cos(lo);   // z = toward viewer
          pts.layer[i] = data.layer[i];
          pts.phase[i] = rnd() * 2 * Math.PI;
        }
        return pts;
      });
    }
    return pointsPromise;
  }

  /* ---- Bucket ids: layer (0 outline, 1 fill, 2 ocean, 3 rim)
         × depth band (0 back, 1 mid, 2 front) × brightness bin (0..2) ---- */
  function EarthOrb(canvas, opts) {
    this.canvas = canvas;
    this.ctx = canvas.getContext('2d');
    this.pointsUrl = opts.pointsUrl;
    this.feeling = null;      // [r,g,b] or null = ember default
    this.energy = 0.5;
    this.pulseMs = 2200;
    this.level = 0;
    this.lowPower = false;
    this.state = 'idle';
    this.startedAt = performance.now();
    this.size = 0;            // CSS px (square)
    this.dpr = 1;
    this.dead = false;
    this.pts = null;
    this.avatarIdx = null;
    this.sparks = [];
    var rnd = mulberry32(222);
    for (var s = 0; s < 12; s++) {
      this.sparks.push({
        base: rnd() * 2 * Math.PI, rad: 1.05 + rnd() * 0.5,
        drift: (rnd() - 0.5) * 0.10, life: 3000 + rnd() * 3000,
        off: rnd() * 6000, peak: 0.3 + rnd() * 0.4,
      });
    }
    var self = this;
    this.resize = function () { self._resize(); };
    if ('ResizeObserver' in window) {
      this.ro = new ResizeObserver(this.resize);
      this.ro.observe(canvas.parentElement);
    }
    window.addEventListener('resize', this.resize);
    this._resize();
    loadPoints(this.pointsUrl).then(function (pts) {
      if (self.dead) return;
      self.pts = pts;
      // Avatar LOD subset: 240 strided outline points (outline is first).
      var outlineN = 0;
      while (outlineN < pts.n && pts.layer[outlineN] === 0) outlineN++;
      self.avatarIdx = [];
      for (var k = 0; k < 240; k++) {
        self.avatarIdx.push(Math.min(outlineN - 1, Math.floor(k * outlineN / 240)));
      }
      self._loop();
    }).catch(function () {
      // Points failed to load: drop the canvas, the CSS poster shows.
      self.destroy();
      if (canvas.parentNode) canvas.parentNode.removeChild(canvas);
    });
  }

  EarthOrb.prototype.setFeeling = function (argb, energy, pulseMs) {
    this.feeling = argb == null ? null : argbToRgb(argb);
    this.energy = clamp(energy == null ? 0.5 : energy, 0, 1);
    this.pulseMs = clamp(pulseMs || 2200, 1200, 2600);
  };
  EarthOrb.prototype.setLevel = function (level) {
    this.level = clamp(level || 0, 0, 1);
  };
  EarthOrb.prototype.setLowPower = function (low) {
    this.lowPower = !!low;
  };
  EarthOrb.prototype.setState = function (state) {
    if (STATE_COLORS[state]) this.state = state;
  };
  EarthOrb.prototype.destroy = function () {
    this.dead = true;
    if (this.ro) this.ro.disconnect();
    window.removeEventListener('resize', this.resize);
    if (this.raf) cancelAnimationFrame(this.raf);
  };

  EarthOrb.prototype._resize = function () {
    var el = this.canvas.parentElement;
    if (!el) return;
    var w = el.clientWidth, h = el.clientHeight;
    if (!w || !h) return;
    this.size = Math.min(w, h);
    this.dpr = Math.min(window.devicePixelRatio || 1, 3);
    this.canvas.width = Math.round(w * this.dpr);
    this.canvas.height = Math.round(h * this.dpr);
  };

  EarthOrb.prototype._loop = function () {
    var self = this;
    function frame(now) {
      if (self.dead) return;
      self._draw(now);
      self.raf = requestAnimationFrame(frame);
    }
    this.raf = requestAnimationFrame(frame);
  };

  EarthOrb.prototype._draw = function (now) {
    var pts = this.pts;
    if (!pts || !this.size) return;
    var ctx = this.ctx;
    var S = this.size, dpr = this.dpr;
    var cx = S / 2, cy = S / 2;
    var t = now - this.startedAt;
    var lvl = this.level, en = this.energy;
    var low = this.lowPower;
    /* Breathe 0.97–1.03 (0.99–1.01 low power) + mic swell (spec §3.2/§3.3). */
    var ph = (now % this.pulseMs) / this.pulseMs * 2 * Math.PI;
    var breathe = low ? 0.99 + 0.01 * Math.sin((now % 2400) / 2400 * 2 * Math.PI)
                      : 0.97 + 0.03 * Math.sin(ph);
    var R = (S / 2) * breathe * (1 + 0.10 * lvl) * (1 + 0.05 * lvl);
    if (R <= 0) return;
    /* LOD by drawn size (spec §5.3): <32 px avatar, <64 px standard. */
    var lod = S < 32 ? 'avatar' : (S < 64 ? 'standard' : 'full');
    /* Rotation: 32 s/rev eastward; frozen at the poster phase in low power. */
    var centreLon = low ? REST_CENTRE_LON
      : REST_CENTRE_LON - (t % ROTATION_PERIOD_MS) / 1000 * (360 / (ROTATION_PERIOD_MS / 1000));
    var a = -centreLon * Math.PI / 180;
    var ca = Math.cos(a), sa = Math.sin(a);
    var ct = Math.cos(TILT), st = Math.sin(TILT);
    var twBase = (now % 2400) / 2400 * 2 * Math.PI;
    var twkAmp = low ? 0 : 0.20 + 0.25 * en;
    var second = Math.floor(now / 1000);
    var dotScale = 1 + 0.45 * lvl;
    var rimEnergy = low ? 0.7 : 0.8 + 0.5 * en;
    var F = this.feeling;
    var rimBase = F ? mix(F, EMBER, 0.5) : EMBER;
    var outlineBase = F ? mix(OUTLINE_C, F, 0.35) : OUTLINE_C;
    var fillBase = F ? mix(FILL_C, F, 0.55) : FILL_C;

    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, S, S);

    /* Halo (feeling colour exactly when set), 1.12 R. */
    var haloC = F || STATE_COLORS[this.state];
    var haloA = F ? 0.25 + 0.35 * en : 0.32;
    var grad = ctx.createRadialGradient(cx, cy, 0, cx, cy, R * HALO_R);
    grad.addColorStop(0, rgba(haloC, haloA));
    grad.addColorStop(1, rgba(haloC, 0));
    ctx.fillStyle = grad;
    ctx.beginPath(); ctx.arc(cx, cy, R * HALO_R, 0, 2 * Math.PI); ctx.fill();

    /* Orbital arc BEHIND the globe (full size only, 60 s precession). */
    if (lod === 'full' && !low) {
      var prec = ((t % ARC_PRECESSION_MS) / ARC_PRECESSION_MS) * 2 * Math.PI;
      ctx.save();
      ctx.translate(cx, cy); ctx.rotate(prec);
      ctx.strokeStyle = rgba(OUTLINE_C, 0.30);
      ctx.lineWidth = Math.max(1, R * 0.008);
      ctx.beginPath(); ctx.ellipse(0, 0, R * ARC_R, R * ARC_R * 0.41, 0, 0, 2 * Math.PI);
      ctx.stroke(); ctx.restore();
    }

    /* Project + bucket: 36 buckets (layer × depth band × brightness bin). */
    var buckets = [];
    for (var b = 0; b < 36; b++) buckets.push([]);
    var isAvatar = lod === 'avatar';
    var count = isAvatar ? this.avatarIdx.length : pts.n;
    for (var k = 0; k < count; k++) {
      var i = isAvatar ? this.avatarIdx[k] : k;
      var layer = pts.layer[i];
      if (lod === 'standard' && layer === 2) continue;
      if (low && layer === 2) continue;
      var x = pts.ux[i], y = pts.uy[i], z = pts.uz[i];
      var xr = x * ca + z * sa, zr = -x * sa + z * ca;
      var yr = y * ct - zr * st, zr2 = y * st + zr * ct;
      var depth = (zr2 + 1) / 2;
      if (isAvatar && depth < 0.5) continue; // avatar: front dots only (~120 of 240)
      var sx = cx + xr * R, sy = cy - yr * R;
      var dx = (sx - cx) / R, dy = (sy - cy) / R;
      var rr = Math.sqrt(dx * dx + dy * dy);
      var isRim = rr >= RIM_INNER && rr <= RIM_OUTER;
      var effLayer = isRim ? 3 : layer;
      var bright = 1;
      if (!low) {
        var twk = clamp(1 + twkAmp * Math.sin(twBase + pts.phase[i]), 0.1, 1.45);
        bright = twk * flicker(i, second);
        if (isRim) bright *= rimLight(dx, dy);
      } else if (isRim) {
        bright = rimLight(dx, dy);
      }
      var bin = bright < 0.8 ? 0 : (bright < 1.15 ? 1 : 2);
      var band = depth < 1 / 3 ? 0 : (depth < 2 / 3 ? 1 : 2);
      buckets[(effLayer * 3 + band) * 3 + bin].push(sx, sy);
    }
    /* Draw buckets: glow pass, then core pass. */
    for (var bb = 0; bb < 36; bb++) {
      var arr = buckets[bb];
      if (!arr.length) continue;
      var layerB = Math.floor(bb / 9), bandB = Math.floor((bb % 9) / 3), binB = bb % 3;
      var depthMid = bandB === 0 ? 0.165 : (bandB === 1 ? 0.5 : 0.83);
      var binA = binB === 0 ? 0.7 : (binB === 1 ? 1.0 : 1.25);
      var baseFrac = layerB === 0 ? 0.008 : (layerB === 1 ? 0.005 : (layerB === 2 ? 0.004 : 0.010));
      var layerA = layerB === 0 ? 1.0 : (layerB === 1 ? 0.8 : (layerB === 2 ? 0.27 : rimEnergy));
      /* QA-FIX F4: depth scale mirrors native EarthGlobe.DEPTH_BASE=0.50 /
         DEPTH_SLOPE=0.30 (was 0.9 + 2.0*depthMid = 2.56x at the front —
         outlines read as thick beige bands). Keep in sync with EarthGlobe.kt. */
      var rad = Math.max(0.75, (0.50 + 0.30 * depthMid) * baseFrac * R * dotScale);
      var hotness = (bandB / 2 + binB / 2) / 2;
      var col = layerB === 0 ? outlineBase : (layerB === 1 ? fillBase :
        (layerB === 2 ? OCEAN_C : mix(rimBase, RIM_HOT, hotness)));
      var coreA = clamp((70 + 170 * depthMid) / 255 * binA * (0.65 + 0.35 * lvl) * layerA, 0, 1);
      var glowA = clamp((26 + 70 * depthMid) / 255 * binA * (0.6 + 0.4 * lvl) * layerA, 0, 1);
      /* QA-FIX F4: glow halo = GLOW_FACTOR 2.0x core radius (was 2.3x).
         Keep in sync with EarthGlobe.GLOW_FACTOR. */
      drawDots(ctx, arr, rad * 2.0, rgba(col, glowA));
      drawDots(ctx, arr, rad, rgba(col, coreA));
    }

    /* Continuous molten-edge ring at 0.935 R. */
    ctx.strokeStyle = rgba(rimBase, 0.5);
    ctx.lineWidth = Math.max(1, R * RIM_RING_W);
    ctx.beginPath(); ctx.arc(cx, cy, R * RIM_RING_R, 0, 2 * Math.PI); ctx.stroke();

    /* Stray sparks outside the globe (full size only). */
    if (lod === 'full' && !low) {
      var tSec = now / 1000;
      for (var s2 = 0; s2 < this.sparks.length; s2++) {
        var sp = this.sparks[s2];
        var ang = sp.base + sp.drift * tSec;
        var sx2 = cx + Math.cos(ang) * sp.rad * R;
        var sy2 = cy + Math.sin(ang) * sp.rad * R * 0.9;
        var lifePh = ((now + sp.off) % sp.life) / sp.life;
        var sa2 = sp.peak * Math.sin(Math.PI * lifePh);
        if (sa2 <= 0.01) continue;
        ctx.fillStyle = rgba(OUTLINE_C, sa2);
        ctx.beginPath();
        ctx.arc(sx2, sy2, Math.max(0.75, 0.006 * R * dotScale), 0, 2 * Math.PI);
        ctx.fill();
      }
    }

    /* THINKING: rotating gold arc just outside the globe. */
    if (this.state === 'thinking') {
      var rot = ((now % 3000) / 3000) * 2 * Math.PI;
      ctx.strokeStyle = rgba(GOLD, 1);
      ctx.lineWidth = 2.5;
      ctx.lineCap = 'round';
      ctx.beginPath();
      ctx.arc(cx, cy, R + 4, rot, rot + (120 * Math.PI / 180));
      ctx.stroke();
    }
  };

  function drawDots(ctx, arr, radius, style) {
    ctx.fillStyle = style;
    ctx.beginPath();
    for (var k = 0; k < arr.length; k += 2) {
      ctx.moveTo(arr[k] + radius, arr[k + 1]);
      ctx.arc(arr[k], arr[k + 1], radius, 0, 2 * Math.PI);
    }
    ctx.fill();
  }

  /* ---- Auto-enhance every .orb on the page ---- */
  function scriptUrl() {
    var s = document.querySelector('script[src*="earth-orb.js"]');
    if (s) return s.getAttribute('src');
    return 'assets/earth-orb-points.json';
  }
  function pointsUrl() {
    var src = scriptUrl();
    if (src.indexOf('earth-orb.js') !== -1) {
      return src.replace('earth-orb.js', 'earth-orb-points.json');
    }
    return 'assets/earth-orb-points.json';
  }

  window.EarthOrb = EarthOrb;
  window.bhEarthOrbs = [];
  function init() {
    /* Fallback (spec §1.5): reduced motion → static poster, no canvas. */
    if (window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    var url = pointsUrl();
    document.querySelectorAll('.orb').forEach(function (el) {
      if (el.querySelector('canvas.earth-orb-canvas')) return;
      var canvas = document.createElement('canvas');
      canvas.className = 'earth-orb-canvas';
      canvas.setAttribute('aria-hidden', 'true');
      el.insertBefore(canvas, el.firstChild);
      try {
        var orb = new EarthOrb(canvas, { pointsUrl: url });
        window.bhEarthOrbs.push(orb);
      } catch (e) {
        if (canvas.parentNode) canvas.parentNode.removeChild(canvas);
      }
    });
  }
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
