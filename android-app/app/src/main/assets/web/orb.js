/* BADSHAH AI — Earth-globe orb (v8.1.0).
   Replaces the old red "living logo orb" (radial-gradient sphere + logo-chrome.png).
   Procedural dotted Earth on JS Canvas 2D — the Pinterest ember-globe pin
   (pin 794252084316690804): gold-white continent outlines, amber fill, ember
   rim, hollow speckled oceans. NO blur anywhere; glow is layered solid
   dots + alpha only.
   ---------------------------------------------------------------------------
   Math + constants mirror the native renderer 1:1
   (apk/.../ui/orb/EarthGlobe.kt + EarthGlobeData.kt, seed 222) so the web
   orb and the native orb can never disagree about what Earth looks like
   or how it turns: 32 s/rev (11.25 deg/s eastward), Africa centred at rest
   (centre lon +20 deg), 0.42 rad X-tilt, 36 depth/colour buckets, twinkle
   2.4 s, ~8%/s flicker, 12 deterministic sparks, orbital arc, THINKING
   gold arc, low-power freeze.
   Point cloud: website-v4/assets/earth-orb-points.json (9,958 pts converted
   from EarthGlobeData.kt — Natural Earth 110m, public domain).
   Fallback: if Canvas is unavailable, the points fail to load, or
   prefers-reduced-motion is set, the static poster
   (assets/earth-orb-poster.jpg, Africa-centred) is shown instead.
   ---------------------------------------------------------------------------
   Primary API:  const orb = new EarthOrb(canvas, pointsUrl, opt?);
                 orb.setFeeling(argb, energy, pulseMs);
                 orb.setLevel(level); orb.setLowPower(bool);
                 orb.setState(state); // idle | listening | speaking | thinking | emotion
   Compat API (old callers — bh-app.js / index.html — do not change):
                 const orb = new BadshahOrb(hostEl, {portrait?, varTarget?, pointsUrl?});
                 orb.setState(s); orb.setMood(m); orb.pulse(x);
                 orb.say(text); orb.useLevel(fn); orb.setBase(m);
                 BadshahOrb.detectMood(text); BadshahOrb.MOODS
   The portrait option is accepted and IGNORED (the photo is removed from
   the orb by design — the globe has no portrait). setPortrait() is a no-op.
*/
(function(){
'use strict';

/* ---- Constants mirrored from EarthGlobe.kt (do not invent new ones) ---- */
var ROTATION_PERIOD_MS = 32000;          // full revolution
var REST_CENTRE_LON_DEG = 20;            // rest / poster phase: Africa centred
var ROTATION_DEG_PER_SEC = 11.25;        // 360 deg per 32 s
var TILT_RAD = 0.42;                     // globe axis tilt about X
var RIM_INNER = 0.88, RIM_OUTER = 0.95;  // rim band, fraction of R
var DEPTH_BASE = 0.50, DEPTH_SLOPE = 0.30;
var GLOW_FACTOR = 2.0;                   // halo radius as multiple of core
var RIM_RING_R = 0.935, RIM_RING_WIDTH = 0.012;
var HALO_R = 1.12;                       // outer halo disc radius, fraction of R
var ARC_R = 1.25, ARC_PRECESSION_MS = 60000;
var SPARK_COUNT = 12;
var AVATAR_OUTLINE = 240;                // strided outline pts for <32px LOD
var TAU = Math.PI * 2;

/* Ember palette (measured from the pin) — [r,g,b] */
var EMBER        = [238, 149, 55];   // #EE9537 mean bright rim
var RIM_HOT      = [255, 234, 154];  // #FFEA9A hottest dots, near-white gold
var OUTLINE_C    = [255, 233, 196];  // #FFE9C4 gold-white continent outlines
var FILL_C       = [255, 179, 92];   // #FFB35C amber land fill
var OCEAN_C      = [255, 158, 79];   // #FF9E4F dim amber ocean speckle
var THINKING_GOLD= [246, 196, 69];   // #F6C445
var DEFAULT_HALO = [238, 149, 55];    // #EE9537 ember default halo (no feeling) — Design §5.2; FIX: was #F3122E red, rendered pink on light pages

/* State -> halo colour when no feeling is set (VoiceOrb table, kept).
   Feeling wins for rim/dots/fill; state drives the halo + arcs. */
var STATE_HALO = {
  idle:      [238, 149, 55],   // #EE9537 ember — Design §5.2 default look; FIX: was #F3122E red, rendered pink on light pages
  speaking:  [255, 46, 69],   // #FF2E45
  listening: [255, 158, 79],  // #FF9E4F OrbOrange
  thinking:  [246, 196, 69],  // #F6C445
  working:   [246, 196, 69],
  emotion:   [243, 18, 46],
  error:     [243, 18, 46]
};

/* Legacy mood names -> feeling colours (compat shim for setMood).
   ANGRY maps to calm cyan-blue on purpose (design §4.4: the assistant
   answers anger with calm, it does not go red). */
var MOODS = {
  calm:    null,               // default ember look (no feeling)
  happy:   [255, 211, 77],    // #FFD34D, energy .75
  love:    [236, 64, 122],    // #EC407A affectionate, energy .50
  sad:     [121, 134, 203],   // #7986CB comforting, energy .30
  angry:   [77, 208, 225],    // #4DD0E1 calm, energy .25 (deliberate)
  curious: [48, 144, 252]     // #3090FC, energy .50
};
var MOOD_ENERGY = { happy: .75, love: .50, sad: .30, angry: .25, curious: .50, calm: .50 };

var WORDS = {
  love: /(pyar|pyaar|ishq|mohabbat|jaan|love|miss you|dil\b|shona|baby|❤|💜|😍|🥰)/i,
  sad: /(udaas|udas|sad\b|rona|ro raha|ro rahi|dukh|ghum|gham|tanha|akela|alone|depress|cry|tension|pareshan|😢|😭|💔)/i,
  angry: /(gussa|ghussa|angry|hate|nafrat|bakwas|stupid|pagal|fuck|idiot|😡|🤬)/i,
  happy: /(khush|happy|haha|lol|mubarak|mubarik|great|mast|zabardast|awesome|congrat|party|shukriya|thanks|thank you|😂|😊|😄|🎉)/i,
  curious: /(code|error|bug|website|api|python|javascript|html|css|react|server|database|software|script)/i
};
function detectMood(t){
  if(!t) return 'calm';
  for(var k in WORDS) if(WORDS[k].test(t)) return k;
  return 'calm';
}

/* ---- small helpers ---- */
function clamp(v, lo, hi){ return v < lo ? lo : (v > hi ? hi : v); }
function mix(a, b, t){ // linear sRGB mix; t = weight of b
  t = clamp(t, 0, 1);
  return [Math.round(a[0] + (b[0]-a[0])*t),
          Math.round(a[1] + (b[1]-a[1])*t),
          Math.round(a[2] + (b[2]-a[2])*t)];
}
function argbToRgb(v){
  if(v == null) return null;
  if(Array.isArray(v)) return [v[0]|0, v[1]|0, v[2]|0];
  if(typeof v === 'string'){
    var h = v.replace('#','');
    if(h.length === 8) h = h.slice(2); // drop AA from #AARRGGBB
    if(h.length === 6) return [parseInt(h.slice(0,2),16), parseInt(h.slice(2,4),16), parseInt(h.slice(4,6),16)];
    return null;
  }
  if(typeof v === 'number') return [(v>>16)&255, (v>>8)&255, v&255];
  return null;
}
function rgba(c, a){ return 'rgba(' + c[0] + ',' + c[1] + ',' + c[2] + ',' + a.toFixed(3) + ')'; }
function mulberry32(seed){
  var s = seed | 0;
  return function(){
    s = (s + 0x6D2B79F5) | 0;
    var t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
/* Rim lighting: light from the top-right — brightest top arc + right limb,
   ~0.6x left limb, ~0.45x bottom (measured, spec §2.3). dx/dy are unit
   offsets from the globe centre, dy positive DOWN. */
function rimLightFactor(dx, dy){
  var len = Math.sqrt(dx*dx + dy*dy) || 1e-6;
  var dot = (dx/len)*0.38 + (dy/len)*(-0.92);
  return 0.45 + 0.55*((dot + 1)/2);
}
/* Deterministic ~8%/s flicker re-roll (spec §2.4): hash of (index, second).
   32-bit port of the native Long hash — same distribution, stable within
   each second, no RNG state. */
function flicker(i, second){
  var h = (Math.imul(i, 2654435761) ^ Math.imul(second|0, 40503)) | 0;
  h ^= h >>> 13; h = Math.imul(h, 1274126177); h ^= h >>> 16; h >>>= 0;
  var frac = ((h >>> 8) % 100) / 100;
  if(frac >= 0.08) return 1;
  var mult = ((h >>> 15) % 100) / 100;
  return 0.7 + 0.6*mult;
}

/* LOD by drawn CSS size (spec §5.3 — web sizes: base 120 / lg 180 full;
   sm 64 drops ocean/arc/sparks; < 32 rim + outline only):
   FULL > 64px, STANDARD 32..64 (outline+fill+rim; no ocean/arc/sparks),
   AVATAR < 32px (rim + ~120 brightest front outline dots only). */
function lodForSize(size){
  if(size < 32) return 2; // AVATAR
  if(size <= 64) return 1; // STANDARD (64px sm included)
  return 0;               // FULL
}

function EarthOrb(canvas, pointsUrl, opt){
  opt = opt || {};
  if(typeof canvas === 'string') canvas = document.querySelector(canvas);
  if(!canvas) throw new TypeError('EarthOrb: canvas element not found');
  this.canvas = canvas;
  this.pointsUrl = pointsUrl || 'assets/earth-orb-points.json';
  this.posterUrl = opt.posterUrl || 'assets/earth-orb-poster.jpg';
  this.ctx = null;
  try{ this.ctx = canvas.getContext('2d'); }catch(e){ this.ctx = null; }
  this.fallback = false;
  this.ready = false;
  this.state = 'idle';
  this.feeling = null;          // [r,g,b] or null = default ember look
  this.energy = 0.5;
  this.pulseMs = 2200;          // no feeling -> 2200 ms
  this.level = 0;               // smoothed 0..1
  this._levelTarget = 0;
  this._kick = 0;               // pulse() kick, decays
  this._synth = 0;              // synthetic mouth level from say()
  this._extLevel = null;        // useLevel(fn)
  this.lowPower = false;
  this._t0 = performance.now();
  this._centreLon = REST_CENTRE_LON_DEG; // rest phase until the first frame
  this._debugElapsed = null;    // debug: freeze rotation at this elapsed ms
  this._lastFrame = 0;
  this._lastDraw = -1e9; // never throttled before the first draw
  this._visible = true;
  this._raf = 0;
  this._destroyed = false;
  this._fps = 0;                // EMA, for QA/debug
  this._frames = 0;
  this._cssSize = 0;            // min(canvas css w, h)
  this._dpr = 1;

  // Reduced motion or no Canvas -> static poster, no animation.
  var reduced = false;
  try{ reduced = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches; }catch(e){}
  if(!this.ctx || reduced){ this._showFallback(reduced ? 'reduced-motion' : 'no-canvas'); return; }

  var self = this;
  this._resize = function(){ self._measure(); };
  if('ResizeObserver' in window){
    this._ro = new ResizeObserver(this._resize);
    this._ro.observe(canvas);
  } else if('addEventListener' in window){
    window.addEventListener('resize', this._resize);
  }
  if('IntersectionObserver' in window){
    this._io = new IntersectionObserver(function(es){ self._visible = es[0].isIntersecting; });
    this._io.observe(canvas);
  }
  this._measure();
  this._loadPoints(pointsUrl);
  this._loop = function(now){ self._frame(now); };
  this._raf = requestAnimationFrame(this._loop);
}

EarthOrb.prototype._measure = function(){
  var r = this.canvas.getBoundingClientRect();
  var w = r.width || this.canvas.clientWidth || 0;
  var h = r.height || this.canvas.clientHeight || 0;
  var size = Math.max(0, Math.min(w, h));
  if(size <= 0) return;
  this._cssSize = size;
  var dpr = Math.min(2, window.devicePixelRatio || 1);
  this._dpr = dpr;
  var px = Math.max(1, Math.round(size * dpr));
  if(this.canvas.width !== px || this.canvas.height !== px){
    this.canvas.width = px;
    this.canvas.height = px;
  }
};

EarthOrb.prototype._showFallback = function(reason){
  this.fallback = true;
  this.fallbackReason = reason;
  var c = this.canvas;
  c.style.display = 'none';
  if(c.parentNode && !c.parentNode.querySelector('.earth-orb-poster')){
    var img = document.createElement('img');
    img.className = 'earth-orb-poster';
    img.src = this.posterUrl;
    img.alt = 'BADSHAH AI';
    img.draggable = false;
    c.parentNode.insertBefore(img, c.nextSibling);
    this._posterImg = img;
  }
  if(this._raf) cancelAnimationFrame(this._raf);
};

EarthOrb.prototype._loadPoints = function(pointsUrl){
  var self = this;
  // Accept raw data as well as a URL (tests / inline embeds).
  if(Array.isArray(pointsUrl)){ this._buildPoints(pointsUrl); return; }
  if(pointsUrl && typeof pointsUrl === 'object' && Array.isArray(pointsUrl.points)){
    this._buildPoints(pointsUrl.points); return;
  }
  fetch(pointsUrl).then(function(r){
    if(!r.ok) throw new Error('HTTP ' + r.status);
    return r.json();
  }).then(function(doc){
    var pts = Array.isArray(doc) ? doc : doc.points;
    if(!Array.isArray(pts) || !pts.length) throw new Error('empty point cloud');
    self._buildPoints(pts);
  }).catch(function(){
    self._showFallback('points-load-failed'); // poster instead of a dead orb
  });
};

EarthOrb.prototype._buildPoints = function(pts){
  var n = pts.length;
  this._n = n;
  // Precomputed unit-sphere vectors (x=east, y=north, z=toward viewer at
  // lon 0) + twinkle phases. Built ONCE — no per-frame allocation.
  this._ux = new Float32Array(n);
  this._uy = new Float32Array(n);
  this._uz = new Float32Array(n);
  this._phase = new Float32Array(n);
  this._layer = new Uint8Array(n);
  var rng = mulberry32(222); // seed 222, same convention as the native globe
  var i, lat, lon, jlat, jlon, la, lo;
  for(i = 0; i < n; i++){
    var p = pts[i];
    lat = p[0]; lon = p[1]; jlat = p[3] || 0; jlon = p[4] || 0;
    la = (lat + jlat) * Math.PI / 180;
    lo = (lon + jlon) * Math.PI / 180;
    this._ux[i] = Math.cos(la) * Math.sin(lo);
    this._uy[i] = Math.sin(la);
    this._uz[i] = Math.cos(la) * Math.cos(lo);
    this._layer[i] = p[2] | 0;
    this._phase[i] = rng() * TAU;
  }
  // Strided outline subset for the <32px avatar LOD (240 pts, ~120 front).
  var outlineN = 0;
  for(i = 0; i < n; i++) if(this._layer[i] === 0) outlineN++;
  this._avatarIdx = new Int32Array(AVATAR_OUTLINE);
  for(var k = 0; k < AVATAR_OUTLINE; k++){
    var ord = Math.floor(k * outlineN / AVATAR_OUTLINE);
    // outline points are stored first, in order — index == ordinal.
    this._avatarIdx[k] = Math.min(ord, outlineN - 1);
  }
  // Stray sparks (deterministic, seed 222 — drawn after the phases, like native).
  this._sparkAngle = new Float32Array(SPARK_COUNT);
  this._sparkRFrac = new Float32Array(SPARK_COUNT);
  this._sparkDrift = new Float32Array(SPARK_COUNT);
  this._sparkLife = new Float32Array(SPARK_COUNT);
  this._sparkOffset = new Float32Array(SPARK_COUNT);
  this._sparkPeak = new Float32Array(SPARK_COUNT);
  for(var s = 0; s < SPARK_COUNT; s++){
    this._sparkAngle[s] = rng() * TAU;
    this._sparkRFrac[s] = 1.05 + rng() * 0.5;
    this._sparkDrift[s] = (rng() - 0.5) * 0.10; // rad/s
    this._sparkLife[s] = 3000 + rng() * 3000;
    this._sparkOffset[s] = rng() * 6000;
    this._sparkPeak[s] = 0.3 + rng() * 0.4;
  }
  // Per-frame working arrays (reused, never reallocated).
  this._tmpX = new Float32Array(n);
  this._tmpY = new Float32Array(n);
  this._tmpBucket = new Int32Array(n);
  this._kept = new Uint8Array(n);
  this._xy = new Float32Array(n * 2);
  this._bucketCount = new Int32Array(36);
  this._bucketStart = new Int32Array(36);
  this._bucketColor = new Array(36);
  this._bucketCoreA = new Float32Array(36);
  this._bucketGlowA = new Float32Array(36);
  this._bucketR = new Float32Array(36);
  for(var b = 0; b < 36; b++) this._bucketColor[b] = [0,0,0];
  this._cursor = new Int32Array(36);
  this.ready = true;
  if(this.onReady) this.onReady();
};

/* Centre longitude (deg) at elapsed ms since the orb appeared.
   Eastward rotation: centre longitude DECREASES, land enters at the left
   limb and exits at the right. Rest phase = Africa centred (+20 deg). */
EarthOrb.prototype.centreLonDeg = function(elapsedMs){
  var t = ((elapsedMs % ROTATION_PERIOD_MS) + ROTATION_PERIOD_MS) % ROTATION_PERIOD_MS / 1000;
  return REST_CENTRE_LON_DEG - ROTATION_DEG_PER_SEC * t;
};
/* Debug/QA hooks: freeze the rotation at an elapsed time, read the state. */
EarthOrb.prototype.debugSetElapsed = function(ms){ this._debugElapsed = ms; };
EarthOrb.prototype.debugClearElapsed = function(){ this._debugElapsed = null; };
EarthOrb.prototype.debugState = function(){
  return { centreLon: this._centreLon, drawn: this._drawn || 0,
           fps: Math.round(this._fps * 10) / 10, lod: this._lod,
           size: this._cssSize, fallback: this.fallback,
           ready: this.ready, state: this.state,
           frames: this._frames, lastDraw: this._lastDraw };
};

/* ---- public API ---- */
EarthOrb.prototype.setFeeling = function(argb, energy, pulseMs){
  var rgb = argbToRgb(argb);
  this.feeling = rgb; // null clears -> default ember look
  this.energy = clamp(typeof energy === 'number' ? energy : 0.5, 0, 1);
  if(typeof pulseMs === 'number' && pulseMs > 0){
    this.pulseMs = clamp(pulseMs, 1200, 2600);
  } else {
    this.pulseMs = rgb ? clamp(Math.round(2600 - 1400*this.energy), 1200, 2600) : 2200;
  }
};
EarthOrb.prototype.setLevel = function(level){ this._levelTarget = clamp(level || 0, 0, 1); };
EarthOrb.prototype.useLevel = function(fn){ this._extLevel = (typeof fn === 'function') ? fn : null; };
EarthOrb.prototype.setLowPower = function(b){ this.lowPower = !!b; };
EarthOrb.prototype.setState = function(s){
  if(!s || this.state === s) return;
  this.state = s;
  try{ this.canvas.dataset.state = s; }catch(e){}
  if(this.onState) this.onState(s);
};
/* Compat: mood name -> feeling (see MOODS; angry deliberately -> calm). */
EarthOrb.prototype.setMood = function(m){
  if(!MOODS.hasOwnProperty(m)) m = 'calm';
  var c = MOODS[m];
  if(c === null){ this.setFeeling(null, MOOD_ENERGY.calm); }
  else { this.setFeeling(c, MOOD_ENERGY[m] != null ? MOOD_ENERGY[m] : 0.5); }
  this.mood = m;
};
EarthOrb.prototype.setBase = function(m){ if(this.mood === 'calm' || !this.mood) this.setMood(m); };
EarthOrb.prototype.pulse = function(x){ this._kick = Math.min(1.4, this._kick + (x || 0.6)); };
EarthOrb.prototype.say = function(chunk){
  if(!chunk) return;
  for(var i = 0; i < chunk.length; i++){
    var ch = chunk[i];
    this._synth = /[aeiouAEIOU]/.test(ch) ? 0.95 : (/\s/.test(ch) ? 0.12 : (/[.,!?;:]/.test(ch) ? 0 : 0.55));
  }
};
EarthOrb.prototype.destroy = function(){
  this._destroyed = true;
  if(this._raf) cancelAnimationFrame(this._raf);
  if(this._ro) this._ro.disconnect();
  if(this._io) this._io.disconnect();
  if(!('ResizeObserver' in window) && 'removeEventListener' in window)
    window.removeEventListener('resize', this._resize);
};

/* ---- frame ---- */
EarthOrb.prototype._frame = function(now){
  if(this._destroyed) return;
  this._raf = requestAnimationFrame(this._loop);
  if(!this.ready || !this.ctx || this._cssSize <= 0) return;
  if(document.hidden || !this._visible) return;
  // Low power: the globe is frozen; breathe only — redraw at most every 250 ms.
  if(this.lowPower && now - this._lastDraw < 250) return;
  var dt = Math.min(0.05, (now - (this._lastFrame || now)) / 1000 || 0.016);
  this._lastFrame = now;
  this._lastDraw = now;
  if(dt > 0) this._fps += (1/Math.max(dt, 1e-3) - this._fps) * 0.05;
  this._frames++;

  var elapsed = (this._debugElapsed != null) ? this._debugElapsed : (now - this._t0);
  var tSec = elapsed / 1000;

  // Level dynamics (same shape as the old orb): external fn > synth > kick.
  this._kick *= Math.pow(0.02, dt);
  this._synth *= Math.pow(0.004, dt);
  var target = this._levelTarget;
  if(this._extLevel){ try{ target = clamp(this._extLevel(), 0, 1); }catch(e){} }
  else if(this.state === 'speaking'){ target = Math.max(0.18, this._synth * 0.9); }
  else if(this.state === 'listening'){ target = 0.2 + this._kick * 0.55; }
  else if(this.state === 'thinking'){ target = 0.3 + 0.08 * Math.sin(tSec * 5); }
  else { target = 0.07 + 0.03 * Math.sin(tSec * 1.4); }
  target += this._kick * 0.25;
  this.level += (Math.min(1.2, target) - this.level) * Math.min(1, dt * 14);

  this._draw(elapsed, tSec);
};

EarthOrb.prototype._draw = function(elapsedMs, tSec){
  var g = this.ctx;
  var S = this.canvas.width;              // backing px (square)
  var css = this._cssSize;                // css px
  var dpr = this._dpr;
  var cx = S / 2, cy = S / 2;
  var lod = lodForSize(css);
  this._lod = lod;
  var lowPower = this.lowPower;
  var lvl = this.level;
  var en = clamp(this.energy, 0, 1);

  // Rotation: frozen at the rest phase in low power (poster phase).
  var centreLon = lowPower ? REST_CENTRE_LON_DEG : this.centreLonDeg(elapsedMs);
  this._centreLon = centreLon;
  var angle = -centreLon * Math.PI / 180; // a = -centreLon
  var ca = Math.cos(angle), sa = Math.sin(angle);
  var ct = Math.cos(TILT_RAD), st = Math.sin(TILT_RAD);

  // Breathe: radius scale 0.97–1.03 (low power 0.99–1.01, 2400 ms).
  var pulseMs = lowPower ? 2400 : this.pulseMs;
  var breatheAmp = lowPower ? 0.01 : 0.03;
  var breathe = 1 + breatheAmp * Math.sin(TAU * (elapsedMs % pulseMs) / pulseMs);
  var R = 0.42 * S * breathe * (1 + 0.05 * lvl); // globe radius, backing px

  // Feeling tints the LIGHT, never repaints the Earth (spec §4.2).
  var f = this.feeling;
  var rimBase = f ? mix(f, EMBER, 0.5) : EMBER;
  var outlineBase = f ? mix(OUTLINE_C, f, 0.35) : OUTLINE_C;
  var fillBase = f ? mix(FILL_C, f, 0.55) : FILL_C;
  var haloColor = f || STATE_HALO[this.state] || DEFAULT_HALO;
  var glowAlpha = 0.25 + 0.35 * en;      // halo alpha (existing formula)
  var rimEnergy = lowPower ? 0.7 : 0.8 + 0.5 * en;
  var twkAmp = lowPower ? 0 : 0.20 + 0.25 * en;
  var twBase = TAU * ((elapsedMs % 2400) / 2400);
  var second = Math.floor(elapsedMs / 1000);
  var dotScale = 1 + 0.45 * lvl;
  var coreLvl = 0.65 + 0.35 * lvl;
  var glowLvl = 0.6 + 0.4 * lvl;

  g.clearRect(0, 0, S, S);

  // ---- Outer halo disc (layered solid circles + alpha — never blur). ----
  var breatheGlow = 0.9 + 0.1 * Math.sin(TAU * (elapsedMs % pulseMs) / pulseMs);
  var haloSteps = [1.12, 1.09, 1.06, 1.03];
  var haloAlphas = [0.10, 0.16, 0.24, 0.34];
  for(var hs = 0; hs < 4; hs++){
    g.fillStyle = rgba(haloColor, glowAlpha * haloAlphas[hs] * breatheGlow);
    g.beginPath(); g.arc(cx, cy, HALO_R * R * (haloSteps[hs] / 1.12), 0, TAU); g.fill();
  }

  // ---- Orbital arc (behind the globe, faint, precesses over 60 s). ----
  if(lod === 0 && !lowPower){
    var prec = TAU * ((elapsedMs % ARC_PRECESSION_MS) / ARC_PRECESSION_MS);
    g.save();
    g.translate(cx, cy);
    g.rotate(prec);
    g.scale(1, 0.38);
    g.strokeStyle = rgba(OUTLINE_C, 0.22);
    g.lineWidth = Math.max(1, 0.008 * R);
    g.beginPath(); g.arc(0, 0, ARC_R * R, 0, TAU); g.stroke();
    g.restore();
  }

  // ---- Pass 1: project + classify into 36 buckets, count. ----
  var bc = this._bucketCount;
  for(var b0 = 0; b0 < 36; b0++) bc[b0] = 0;
  var kept = this._kept;
  for(var k0 = 0; k0 < this._n; k0++) kept[k0] = 0;
  var useAvatar = (lod === 2);
  var count = useAvatar ? AVATAR_OUTLINE : this._n;
  var n = this._n, ux = this._ux, uy = this._uy, uz = this._uz,
      layerArr = this._layer, phase = this._phase,
      tmpX = this._tmpX, tmpY = this._tmpY, tmpB = this._tmpBucket;
  for(var k = 0; k < count; k++){
    var i = useAvatar ? this._avatarIdx[k] : k;
    var layer = layerArr[i];
    if(lod === 1 && layer === 2) continue;              // STANDARD: no ocean
    if(lowPower && layer === 2) continue;               // low power: no ocean
    var x = ux[i], y = uy[i], z = uz[i];
    var xr = x * ca + z * sa;
    var zr = -x * sa + z * ca;
    var yr = y * ct - zr * st;
    var zr2 = y * st + zr * ct;
    var depth = (zr2 + 1) / 2;
    if(useAvatar && depth < 0.5) continue;              // avatar: front dots only
    var sx = cx + xr * R;
    var sy = cy - yr * R;
    var dx = (sx - cx) / R, dy = (sy - cy) / R;
    var rr = Math.sqrt(dx * dx + dy * dy);
    var isRim = (rr >= RIM_INNER && rr <= RIM_OUTER);
    var effLayer = isRim ? 3 : layer;
    var bright = 1;
    if(!lowPower){
      var twk = 1 + twkAmp * Math.sin(twBase + phase[i]);
      twk = clamp(twk, 0.1, 1.45);
      bright = twk * flicker(i, second);
      if(isRim) bright *= rimLightFactor(dx, dy);
    } else if(isRim){
      bright = rimLightFactor(dx, dy);
    }
    var bin = (bright < 0.8) ? 0 : ((bright < 1.15) ? 1 : 2);
    var band = (depth < 1/3) ? 0 : ((depth < 2/3) ? 1 : 2);
    var bucket = (effLayer * 3 + band) * 3 + bin;
    tmpX[i] = sx; tmpY[i] = sy; tmpB[i] = bucket;
    kept[i] = 1;
    bc[bucket]++;
  }

  // ---- Pass 2: prefix sums, fill the contiguous xy array. ----
  var bs = this._bucketStart, cur = this._cursor;
  var offset = 0;
  for(var b1 = 0; b1 < 36; b1++){ bs[b1] = offset; offset += bc[b1]; cur[b1] = bs[b1]; }
  var xy = this._xy;
  for(var k2 = 0; k2 < count; k2++){
    var i2 = useAvatar ? this._avatarIdx[k2] : k2;
    if(!kept[i2]) continue;
    var bb = tmpB[i2];
    var o = cur[bb] * 2;
    xy[o] = tmpX[i2]; xy[o + 1] = tmpY[i2];
    cur[bb]++;
  }

  // ---- Per-bucket paint params. ----
  var bColor = this._bucketColor, bCoreA = this._bucketCoreA,
      bGlowA = this._bucketGlowA, bR = this._bucketR;
  for(var b2 = 0; b2 < 36; b2++){
    var bLayer = Math.floor(b2 / 9);
    var bBand = Math.floor((b2 % 9) / 3);
    var bBin = b2 % 3;
    var depthMid = (bBand === 0) ? 0.165 : ((bBand === 1) ? 0.5 : 0.83);
    var binAlpha = (bBin === 0) ? 0.7 : ((bBin === 1) ? 1.0 : 1.25);
    var baseFrac = (bLayer === 0) ? 0.008 : ((bLayer === 1) ? 0.005 : ((bLayer === 2) ? 0.004 : 0.010));
    var layerAlpha = (bLayer === 0) ? 1.0 : ((bLayer === 1) ? 0.8 : ((bLayer === 2) ? 0.27 : rimEnergy));
    var radiusPx = (DEPTH_BASE + DEPTH_SLOPE * depthMid) * baseFrac * R * dotScale;
    if(radiusPx < 0.75) radiusPx = 0.75; // never below 0.75 px core
    bR[b2] = radiusPx;
    var hotness = (bBand / 2 + bBin / 2) / 2;
    bColor[b2] = (bLayer === 0) ? outlineBase : ((bLayer === 1) ? fillBase :
                 ((bLayer === 2) ? OCEAN_C : mix(rimBase, RIM_HOT, hotness)));
    bCoreA[b2] = clamp(((70 + 170 * depthMid) / 255) * binAlpha * coreLvl * layerAlpha, 0, 1);
    bGlowA[b2] = clamp(((26 + 70 * depthMid) / 255) * binAlpha * glowLvl * layerAlpha, 0, 1);
  }

  // ---- Draw: one glow pass + one core pass per non-empty bucket. ----
  var drawn = 0;
  for(var b3 = 0; b3 < 36; b3++){
    var cnt = bc[b3];
    if(!cnt) continue;
    drawn += cnt;
    var start = bs[b3] * 2;
    var col = bColor[b3], rCore = bR[b3], rGlow = rCore * GLOW_FACTOR;
    g.fillStyle = rgba(col, bGlowA[b3]);
    g.beginPath();
    for(var p = 0; p < cnt; p++){
      var px = xy[start + p * 2], py = xy[start + p * 2 + 1];
      g.moveTo(px + rGlow, py);
      g.arc(px, py, rGlow, 0, TAU);
    }
    g.fill();
    g.fillStyle = rgba(col, bCoreA[b3]);
    g.beginPath();
    for(var p2 = 0; p2 < cnt; p2++){
      var qx = xy[start + p2 * 2], qy = xy[start + p2 * 2 + 1];
      g.moveTo(qx + rCore, qy);
      g.arc(qx, qy, rCore, 0, TAU);
    }
    g.fill();
  }
  this._drawn = drawn;

  // ---- Continuous molten-edge ring at 0.935 R. ----
  g.strokeStyle = rgba(rimBase, 0.5);
  g.lineWidth = Math.max(1, RIM_RING_WIDTH * R);
  g.beginPath(); g.arc(cx, cy, RIM_RING_R * R, 0, TAU); g.stroke();

  // ---- Stray sparks (full size only, never in low power). ----
  if(lod === 0 && !lowPower){
    var tSecF = elapsedMs / 1000;
    for(var s = 0; s < SPARK_COUNT; s++){
      var ang = this._sparkAngle[s] + this._sparkDrift[s] * tSecF;
      var sr = this._sparkRFrac[s] * R;
      var spx = cx + Math.cos(ang) * sr;
      var spy = cy + Math.sin(ang) * sr * 0.9;
      var lifePhase = ((elapsedMs + this._sparkOffset[s]) % this._sparkLife[s]) / this._sparkLife[s];
      var sAlpha = this._sparkPeak[s] * Math.sin(Math.PI * lifePhase);
      if(sAlpha <= 0.02) continue;
      var sRad = (0.006 + 0.006 * (s % 2)) * R * dotScale;
      g.fillStyle = rgba(OUTLINE_C, sAlpha * 0.35);
      g.beginPath(); g.arc(spx, spy, sRad * GLOW_FACTOR, 0, TAU); g.fill();
      g.fillStyle = rgba(RIM_HOT, sAlpha);
      g.beginPath(); g.arc(spx, spy, Math.max(0.75, sRad), 0, TAU); g.fill();
    }
  }

  // ---- THINKING gold arc (120 deg, 3 s rotation, just outside the globe). ----
  if(this.state === 'thinking'){
    var arcA = TAU * ((elapsedMs % 3000) / 3000);
    g.strokeStyle = rgba(THINKING_GOLD, 0.9);
    g.lineWidth = Math.max(1.5, 2.5 * (css / 120));
    g.lineCap = 'round';
    g.beginPath(); g.arc(cx, cy, 1.05 * R, arcA, arcA + (120 * Math.PI / 180)); g.stroke();
  }
};

/* ---- Compat: the old BadshahOrb(host, opt) shape.
   Creates a canvas inside the host (or reuses one already there) and drives
   it with EarthOrb. The portrait option is ignored (no photo in the orb);
   setPortrait() is a no-op. Everything else delegates 1:1. */
function BadshahOrb(host, opt){
  opt = opt || {};
  if(!host) throw new TypeError('BadshahOrb: host element not found');
  this.host = host;
  this.opt = opt;
  host.innerHTML = '';
  var cv = host.querySelector('canvas');
  if(!cv){
    cv = document.createElement('canvas');
    cv.className = 'earth-orb-canvas';
    host.appendChild(cv);
  }
  this.canvas = cv;
  this.earth = new EarthOrb(cv, opt.pointsUrl || 'assets/earth-orb-points.json',
                            { posterUrl: opt.posterUrl || 'assets/earth-orb-poster.jpg' });
  this.state = 'idle';
  this.mood = 'calm';
  this.onState = null;
  var self = this;
  this.earth.onState = function(s){ self.state = s; if(self.onState) self.onState(s); };
  this.earth.onReady = function(){ if(self.onReady) self.onReady(); };
  // Keep --mc / --lv CSS vars live for status UI reading them. --mc is
  // read across the app (field focus, floatbub shadow, chat avatar ring,
  // ask-box, caret — app-ui.css / index.html), so it goes on opt.varTarget
  // too, exactly like the old orb did (varTarget || host).
  this._vars = function(){
    var c = self.earth.feeling || DEFAULT_HALO;
    var mc = c[0] + ',' + c[1] + ',' + c[2];
    var lv = self.earth.level.toFixed(3);
    host.style.setProperty('--mc', mc);
    host.style.setProperty('--lv', lv);
    var vt = opt.varTarget;
    if(vt && vt !== host && vt.style) vt.style.setProperty('--mc', mc);
  };
  this._vars();
  this._varTimer = setInterval(this._vars, 500);
}
BadshahOrb.prototype.setState = function(s){ this.state = s; this.earth.setState(s); };
BadshahOrb.prototype.setMood = function(m){ this.mood = m; this.earth.setMood(m); if(this._vars) this._vars(); };
BadshahOrb.prototype.setBase = function(m){ this.earth.setBase(m); };
BadshahOrb.prototype.setFeeling = function(a, e, p){ this.earth.setFeeling(a, e, p); };
BadshahOrb.prototype.setLevel = function(l){ this.earth.setLevel(l); };
BadshahOrb.prototype.setLowPower = function(b){ this.earth.setLowPower(b); };
BadshahOrb.prototype.useLevel = function(fn){ this.earth.useLevel(fn); };
BadshahOrb.prototype.pulse = function(x){ this.earth.pulse(x); };
BadshahOrb.prototype.say = function(t){ this.earth.say(t); };
BadshahOrb.prototype.ripple = function(){};            // no-op (no rings anymore)
BadshahOrb.prototype.setPortrait = function(){};       // no-op (no photo in the orb)
BadshahOrb.prototype.destroy = function(){
  if(this._varTimer) clearInterval(this._varTimer);
  this.earth.destroy();
};
Object.defineProperty(BadshahOrb.prototype, 'level', {
  get: function(){ return this.earth.level; }
});
BadshahOrb.detectMood = detectMood;
BadshahOrb.MOODS = MOODS;

window.EarthOrb = EarthOrb;
window.BadshahOrb = BadshahOrb;
})();
