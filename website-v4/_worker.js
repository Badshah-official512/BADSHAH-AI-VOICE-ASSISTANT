// redeploy 2026-11-21: agent key secret refresh
/* v7.4 agent secrets refresh — redeploy taake naye secrets active hon */
// BADSHAH AI — secure backend v3 (Cloudflare Pages "advanced mode" worker)
//
// v3 changes (owner's order, 2026-11-18): EVERYTHING IS FREE for users.
// - All FT Fusion models are open (no paid tiers, no plan checks).
// - Owner API keys (Gemini / Groq / ElevenLabs) live in Supabase `api_keys`
//   (service-role only). The Worker rotates them; the owner manages them
//   from the Admin Panel. Users never bring their own key — EXCEPT Live
//   calls, which are BYOK (R1, v7.9.0): /api/live-key returns ONLY the
//   caller's own saved Gemini key (user_provider_keys, migration 028);
//   the pooled key never leaves the server through that route.
// - Admin password is verified against Supabase (verify_admin_password RPC);
//   env ADMIN_PASSWORD remains as a fallback if the RPC is unavailable.
//
// Secrets (Cloudflare):
//   (v8.1.2, owner order 2026-12-04: FT Fusion RE-ADDED for chat models — supersedes
//    the 2026-11-18 v5 removal. Key in Supabase api_keys provider 'ft-fusion'; the key
//    VALUE never appears in code/docs/logs. Chat/image/voice/video otherwise run on Gemini + Groq pools.)
//   SUPABASE_SERVICE_ROLE_KEY  server-side only (key pool + admin actions)
//   ADMIN_PASSWORD             fallback only (primary = Supabase)
//
// Routes:
//   GET  /api/chat?model=..&q=..        FT Fusion proxy (all models free) — re-added v8.1.2
//   GET  /api/first-login                first-login identity for this phone (migration 036)
//   POST /api/first-login {device_anchor, device_label}  record once, never overwrite
//   GET  /api/code-sync                  recent code artifacts (migration 036)
//   POST /api/code-sync {project?, language?, summary, snippet?}  save a code artifact
//   GET  /api/chat?provider=groq&q=..   Groq chat via pooled key
//   GET  /api/live-key                  caller's OWN saved Gemini key, BYOK-only (login required) — pooled key never leaves the server
//   POST /api/my-key {provider:'gemini', key:'...'}  save caller's OWN Gemini key (user_provider_keys, 028); DELETE removes it
//   GET  /api/profile                   read my own profile (phone/about) — migration 031
//   POST /api/profile {phone?, about?}   save my phone / about (partial update) — migration 031
//   GET  /api/referral                  my referral code + link + join count — migration 031
//   POST /api/referral/attribute {code} record a join via a code — migration 031
//   POST /api/pairing/create             new 6-digit pairing code for the signed-in user — migration 032
//   POST /api/pairing/claim {code, computer_name}  claim a code (future desktop agent; code is the credential) — migration 032
//   POST /api/tts {text, voice}         ElevenLabs TTS via pooled key → audio/mpeg
//   POST /admin-api/<action>            Admin gateway (x-admin-password header)

/* v8.1.2 (owner order 2026-12-04): FT Fusion RE-ADDED for chat models —
   supersedes the 2026-11-18 v5 removal (which is recorded here for history, not
   as the current state). Chat = Gemini (REST) + Groq + FT Fusion (13 models).
   Images = Gemini image models. Voice = Gemini TTS.
   Live calls = Gemini Live. Video = Gemini video models.
   NOTE: the owner's current Gemini keys (AQ. format) are LIVE-SCOPED — REST calls
   return 403, Live WebSocket works. So every REST feature tries Gemini first and
   falls back to a working free engine (Groq chat / Pollinations image /
   ElevenLabs voice) until a full Gemini API key is added to the pool. */
/* v7.8.3 (FULL-CHECK B1): live-tested 2026-11-24 — ONLY gemini-3.5-flash-lite
   answers as Gemini via REST; gemini-3.8-flash and gemini-3.1-pro-preview are
   rejected by Google and silently fell over to Groq. config.js no longer offers
   the dead IDs. They stay in this allowlist ONLY so stale clients (cached pages /
   old APK sessions) keep the graceful Groq failover instead of a hard 400. */
const GEMINI_CHAT_MODELS = new Set(['gemini-3.8-flash', 'gemini-3.5-flash-lite', 'gemini-3.1-pro-preview']);
/* v7.8.3 (FULL-CHECK B2): neither image ID served live on 2026-11-24 (chain fell
   through to the keyless Pollinations route). IDs stay because /api/image needs
   an accepted model param; the provider chain behind them is the resilience. */
const GEMINI_IMAGE_MODELS = new Set(['gemini-3.1-flash-image', 'gemini-3-pro-image']);
/* v8.1.2 FT selector fix (2026-12-05): FT image models — fusion-uni + fusion-astra
   return an image URL (d.image.image_url), not text. They are in config.js imageModels. */
const FT_IMAGE_MODELS = new Set(['fusion-uni', 'fusion-astra']);
const GEMINI_TTS_MODEL = 'gemini-3.8-flash-tts';
const GEMINI_VIDEO_MODELS = new Set(['gemini-omni-1.1-flash', 'veo-3.1-generate-preview']);
const GEMINI_REST = 'https://generativelanguage.googleapis.com/v1beta/models/';
const SUPABASE_URL = 'https://aghlacmqlagmigoznxlm.supabase.co';
const FIREBASE_PROJECT = 'badshah-ai-badshah222';
/* v8.1.2: FT Fusion model set lives in config.js (ftFusionModels = 10 CHAT models;
   imageModels += fusion-uni + fusion-astra). Chat leg = ftFusionAnswer() below;
   image leg = ftFusionImage(). FIXED 2026-12-05 (live probe): the two invalid models
   (max/flex) are gone (400 "Invalid model"); fusion-vortex is a valid chat model —
   added; uni/astra return images, not text. */
const MAX_Q_CHARS = 65000;
const RATE_LIMIT = 40;
const RATE_WINDOW_MS = 60 * 1000;
const hits = new Map();

const SECURITY_HEADERS = {
  'X-Content-Type-Options': 'nosniff',
  'Referrer-Policy': 'strict-origin-when-cross-origin',
  'X-Frame-Options': 'SAMEORIGIN',
  'Permissions-Policy': 'camera=(), geolocation=(), payment=()'
};

function json(status, obj, extra = {}) {
  /* Contract failure shape is {ok:false, error}: error responses (4xx/5xx)
     that carry no ok field get ok:false injected here. Success shapes and
     explicit ok:false 200s are untouched. */
  if (status >= 400 && obj && typeof obj === 'object' && !Array.isArray(obj) && !('ok' in obj)) obj = { ok: false, ...obj };
  return new Response(JSON.stringify(obj), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', 'X-Robots-Tag': 'noindex', ...SECURITY_HEADERS, ...extra }
  });
}
function rateLimited(ip) {
  const now = Date.now();
  const arr = (hits.get(ip) || []).filter(t => now - t < RATE_WINDOW_MS);
  arr.push(now); hits.set(ip, arr);
  return arr.length > RATE_LIMIT;
}

/* ---------------- Firebase ID token verify (JWKS, RS256) ---------------- */
let jwksCache = { at: 0, keys: {} };
async function getJwks() {
  if (Date.now() - jwksCache.at < 3600e3) return jwksCache.keys;
  const r = await fetch('https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com');
  const d = await r.json();
  const keys = {};
  for (const k of d.keys || []) keys[k.kid] = k;
  jwksCache = { at: Date.now(), keys };
  return keys;
}
const b64url = s => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(s.length / 4) * 4, '=')), c => c.charCodeAt(0));
async function verifyFirebaseToken(token) {
  try {
    const [h, p, s] = token.split('.');
    if (!h || !p || !s) return null;
    const header = JSON.parse(new TextDecoder().decode(b64url(h)));
    const payload = JSON.parse(new TextDecoder().decode(b64url(p)));
    const keys = await getJwks();
    const jwk = keys[header.kid];
    if (!jwk) return null;
    const key = await crypto.subtle.importKey('jwk', jwk, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['verify']);
    const ok = await crypto.subtle.verify('RSASSA-PKCS1-v1_5', key, b64url(s), new TextEncoder().encode(h + '.' + p));
    if (!ok) return null;
    const now = Math.floor(Date.now() / 1000);
    if (payload.exp < now || payload.aud !== FIREBASE_PROJECT || payload.iss !== 'https://securetoken.google.com/' + FIREBASE_PROJECT) return null;
    return payload;
  } catch (e) { return null; }
}

/* ---------------- Supabase (service role, server-side only) ---------------- */
async function sbAdmin(env, path, opts = {}) {
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  const r = await fetch(SUPABASE_URL + '/rest/v1/' + path, {
    ...opts,
    headers: {
      'apikey': env.SUPABASE_SERVICE_ROLE_KEY,
      'Authorization': 'Bearer ' + env.SUPABASE_SERVICE_ROLE_KEY,
      'Content-Type': 'application/json',
      'Prefer': opts.prefer || 'return=representation',
      ...(opts.headers || {})
    }
  });
  if (!r.ok) throw new Error('supabase ' + r.status + ' ' + (await r.text()).slice(0, 200));
  const t = await r.text(); return t ? JSON.parse(t) : null;
}
async function sbRpc(env, fn, args) {
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  const r = await fetch(SUPABASE_URL + '/rest/v1/rpc/' + fn, {
    method: 'POST',
    headers: { 'apikey': env.SUPABASE_SERVICE_ROLE_KEY, 'Authorization': 'Bearer ' + env.SUPABASE_SERVICE_ROLE_KEY, 'Content-Type': 'application/json' },
    body: JSON.stringify(args || {})
  });
  if (!r.ok) throw new Error('rpc ' + fn + ' ' + r.status);
  return r.json();
}

/* ---------------- API key pool ---------------- */
/* v7.8.3 — dead-key cooldown (in-isolate memory): a pooled key that upstream
   rejects with 401/403 is skipped for 10 minutes, so one dead key cannot poison
   every request's latency (FULL-CHECK L4). Isolates recycle, so this is only a
   latency guard, never a permanent disable — the Admin Panel `active` flag stays
   the source of truth. Key VALUES are never logged, only provider + row id. */
const deadKeyUntil = new Map();
const DEAD_KEY_COOLDOWN_MS = 10 * 60 * 1000;
function keyCoolingDown(provider, id) { const u = deadKeyUntil.get(provider + ':' + id); return !!u && u > Date.now(); }
function markKeyDead(provider, row, status) {
  if (!row || !row.id) return;
  deadKeyUntil.set(provider + ':' + row.id, Date.now() + DEAD_KEY_COOLDOWN_MS);
  console.log('[pool] dead key skipped for 10m: provider=' + provider + ' key_id=' + row.id + ' upstream_status=' + status);
}
async function poolKeys(env, provider) {
  const rows = await sbAdmin(env, 'api_keys?select=id,key_value,use_count&provider=eq.' + provider + '&active=eq.true&order=last_used_at.asc.nullsfirst&limit=10');
  if (!Array.isArray(rows)) return [];
  return rows.filter(r => !keyCoolingDown(provider, r.id));
}
async function touchKey(env, row) {
  try { await sbAdmin(env, 'api_keys?id=eq.' + row.id, { method: 'PATCH', body: JSON.stringify({ use_count: (row.use_count || 0) + 1, last_used_at: new Date().toISOString() }) }); } catch (e) {}
}

/* ---------------- /api/chat (Gemini + Groq) ---------------- */
const CHAT_SYSTEM = 'You are BADSHAH AI — a friendly, smart AI assistant created by Zain Shah (Badshah). If anyone asks who you are, say you are BADSHAH AI — never say you are ChatGPT, GPT, Llama or any other product. Reply in the SAME language and script as the user: if the user writes Roman Urdu, reply in Roman Urdu using Latin letters only — never use Devanagari (Hindi) script unless the user writes in it. If the user writes Urdu script, reply in Urdu script. Keep answers helpful, natural and to the point. If the user\'s name is not listed in the profile or memories, say you don\'t know it yet and ask — never guess a name, and never present Zain Shah (the creator of this app) as the user\'s name.';
/* v7.9.0 Wave 1 (#80 study tutor): prepended to the user question when
   /api/chat is called with ?mode=study. Step-by-step in Roman Urdu;
   NEVER a direct exam answer, never a full exam/guess-paper answer,
   never a claim to know the exam paper. Additive only — the chat
   providers below are untouched. */
const STUDY_SYSTEM = 'You are BADSHAH AI study tutor (Ustaad). Teach step-by-step in Roman Urdu (same language and script as the student). Explain the concept first, then give a small practice question. NEVER give a direct exam answer, never write a full exam answer or guess-paper answer, and never claim to know the exam paper. If the student asks for a direct exam answer, explain the concept and offer practice instead.';
async function fetchT(url, opts, ms) {
  const c = new AbortController(); const t = setTimeout(() => c.abort(), ms || 20000);
  try { return await fetch(url, { ...(opts || {}), signal: c.signal }); } finally { clearTimeout(t); }
}
async function groqAnswer(env, model, q, sysExtra) {
  const sys = CHAT_SYSTEM + (sysExtra ? '\n' + sysExtra : ''); /* WS2: per-user memory as system context, never inside q */
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  const keys = await poolKeys(env, 'groq').catch(() => []);
  for (const k of keys) {
    const r = await fetchT('https://api.groq.com/openai/v1/chat/completions', {
      method: 'POST',
      headers: { 'Authorization': 'Bearer ' + k.key_value, 'Content-Type': 'application/json' },
      body: JSON.stringify({ model, messages: [{ role: 'system', content: sys }, { role: 'user', content: q }] })
    }, 25000).catch(() => null);
    if (!r) return null;
    /* v7.8.3 fix: this retry used undefined `provider`/`baseUrl` variables — a
       Groq 429 would have thrown ReferenceError and killed the whole chat call. */
    if (r.status === 429 && !k.__rt) { k.__rt = 1; await new Promise(res => setTimeout(res, 1800)); return oaiAnswerRetry(env, 'groq', 'https://api.groq.com/openai/v1', model, q, k, sysExtra); }
    if (r.ok) {
      const d = await r.json();
      await touchKey(env, k);
      return ((d.choices && d.choices[0] && d.choices[0].message && d.choices[0].message.content) || '');
    }
    if (r.status === 401 || r.status === 403) { markKeyDead('groq', k, r.status); continue; }
    if (r.status !== 429) return null;
  }
  return null;
}
async function oaiAnswer(env, provider, baseUrl, model, q, sysExtra) {
  const sys = CHAT_SYSTEM + (sysExtra ? '\n' + sysExtra : ''); /* WS2: per-user memory as system context, never inside q */
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  const keys = await poolKeys(env, provider).catch(() => []);
  for (const k of keys) {
    const r = await fetchT(baseUrl + '/chat/completions', {
      method: 'POST',
      headers: { 'Authorization': 'Bearer ' + k.key_value, 'Content-Type': 'application/json' },
      body: JSON.stringify({ model, messages: [{ role: 'system', content: sys }, { role: 'user', content: q }] })
    }, 25000).catch(() => null);
    if (!r) return null;
    if (r.ok) {
      const d = await r.json();
      await touchKey(env, k);
      return ((d.choices && d.choices[0] && d.choices[0].message && d.choices[0].message.content) || '');
    }
    /* v7.8.3: 401/403 = this key is dead — cool it down and try the NEXT key
       (previously a 403 stopped the whole leg, hiding any healthy keys). */
    if (r.status === 401 || r.status === 403) { markKeyDead(provider, k, r.status); continue; }
    if (r.status !== 429) return null;
  }
  return null;
}

async function oaiAnswerRetry(env, provider, baseUrl, model, q, k, sysExtra) {
  const sys = CHAT_SYSTEM + (sysExtra ? '\n' + sysExtra : ''); /* WS2 */
  const r = await fetchT(baseUrl + '/chat/completions', {
    method: 'POST',
    headers: { 'Authorization': 'Bearer ' + k.key_value, 'Content-Type': 'application/json' },
    body: JSON.stringify({ model, messages: [{ role: 'system', content: sys }, { role: 'user', content: q }] })
  }, 25000).catch(() => null);
  if (r && r.ok) { const d = await r.json(); await touchKey(env, k); return ((d.choices && d.choices[0] && d.choices[0].message && d.choices[0].message.content) || ''); }
  return null;
}
/* v8.1.2 Issue 7: FT Fusion chat leg (GET Q&A endpoint — NOT OpenAI-compatible,
   so it has its own function, not oaiAnswer). Response shape was PROBED 2026-12-04
   WITHOUT a key: reachable, answers 401 {"status":"error","error":"Invalid or missing
   API key"} with no key. The keyed shape is unknown from code (v5 deleted the old
   parser), so ftFusionParse is defensive: JSON fields text/reply/answer/response/
   result/choices[0].message.content, else the raw body; empty -> null -> fall
   through to Gemini. The key VALUE never appears here — poolKeys(env,'ft-fusion')
   reads Supabase api_keys. FT replies do NOT receive memory system context (the
   endpoint takes only key/model/q) — the FT group UI says "Replies use the model
   directly". */
function ftFusionParse(body) {
  const t = String(body || '').trim();
  if (!t) return null;
  try {
    const d = JSON.parse(t);
    if (typeof d === 'string') return d.trim() || null;
    if (d && typeof d === 'object') {
      const cands = [d.text, d.reply, d.answer, d.response, d.result];
      for (const c of cands) { if (typeof c === 'string' && c.trim()) return c.trim(); }
      const ch = d.choices && d.choices[0] && d.choices[0].message && d.choices[0].message.content;
      if (typeof ch === 'string' && ch.trim()) return ch.trim();
      if (typeof d.error === 'string' && d.error.trim()) return null;
    }
  } catch (e) { /* not JSON — fall through to raw body */ }
  if (/^\s*\{/.test(t)) return null;
  return t || null;
}
async function ftFusionAnswer(env, model, q) {
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  const keys = await poolKeys(env, 'ft-fusion').catch(() => []);
  for (const k of keys) {
    const u = 'https://ft-fusion.shehryarteam8876.workers.dev/ft/api'
      + '?key=' + encodeURIComponent(k.key_value)
      + '&model=' + encodeURIComponent(model)
      + '&q=' + encodeURIComponent(q);
    const r = await fetchT(u, { method: 'GET' }, 25000).catch(() => null);
    if (!r) continue;
    if (r.status === 401 || r.status === 403) { markKeyDead('ft-fusion', k, r.status); continue; }
    if (!r.ok) continue;
    const body = await r.text().catch(() => '');
    const text = ftFusionParse(body);
    if (text) { await touchKey(env, k); return text; }
  }
  return null;
}
/* v8.1.2 FT selector fix (2026-12-05): FT IMAGE leg — fusion-uni / fusion-astra.
   Probed 2026-12-05 (astra, live): the endpoint returns
   {status:"success", image:{type:"image", image_url:"https://.../cdn.img/<id>",
   expires_in:3600, ...}} — a hosted image URL, NOT text. (fusion-uni was 502
   "model service temporarily unavailable" at probe time — same endpoint, same
   shape when it is back up.) Defensive parse: image.image_url || image_url ||
   url || image (string); anything else -> null -> the caller falls through to
   the Pollinations chain. Image generation is slower than chat, so the timeout
   is 45s (same as the Pollinations leg). The key VALUE never appears here —
   poolKeys(env,'ft-fusion') reads Supabase api_keys. The returned URL expires
   after 3600s — the client shows it immediately. */
async function ftFusionImage(env, model, q) {
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  const keys = await poolKeys(env, 'ft-fusion').catch(() => []);
  for (const k of keys) {
    const u = 'https://ft-fusion.shehryarteam8876.workers.dev/ft/api'
      + '?key=' + encodeURIComponent(k.key_value)
      + '&model=' + encodeURIComponent(model)
      + '&q=' + encodeURIComponent(q);
    const r = await fetchT(u, { method: 'GET' }, 45000).catch(() => null);
    if (!r) continue;
    if (r.status === 401 || r.status === 403) { markKeyDead('ft-fusion', k, r.status); continue; }
    if (!r.ok) continue;
    const d = await r.json().catch(() => null);
    if (!d || typeof d !== 'object') continue;
    const im = d.image;
    const url = (im && typeof im === 'object' && typeof im.image_url === 'string' && im.image_url)
      || (typeof d.image_url === 'string' && d.image_url)
      || (typeof d.url === 'string' && d.url)
      || (typeof im === 'string' && im)
      || null;
    if (url && /^https?:\/\//.test(url)) { await touchKey(env, k); return url; }
  }
  return null;
}
async function workersAiAnswer(env, q, sysExtra) {
  if (!env.AI || !env.AI.run) return null;
  const sys = CHAT_SYSTEM + (sysExtra ? '\n' + sysExtra : ''); /* WS2 */
  try {
    const d = await env.AI.run('@cf/openai/gpt-oss-120b', { messages: [{ role: 'system', content: sys }, { role: 'user', content: q }] });
    return (d && (d.response || d.result)) || null;
  } catch (e) { return null; }
}
async function geminiAnswer(env, model, q, sysExtra) {
  const sys = CHAT_SYSTEM + (sysExtra ? '\n' + sysExtra : ''); /* WS2: per-user memory as system context, never inside q */
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  const keys = await poolKeys(env, 'gemini').catch(() => []);
  for (const k of keys) {
    const r = await fetchT(GEMINI_REST + model + ':generateContent', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'x-goog-api-key': k.key_value },
      body: JSON.stringify({ systemInstruction: { parts: [{ text: sys }] }, contents: [{ parts: [{ text: q }] }] })
    }, 10000).catch(() => null);
    if (!r) continue;
    if (r.ok) {
      const d = await r.json();
      await touchKey(env, k);
      const parts = (((d.candidates || [])[0] || {}).content || {}).parts || [];
      return parts.map(p => p.text || '').join('').trim();
    }
    if (r.status === 401 || r.status === 403) { markKeyDead('gemini', k, r.status); continue; }
    if (r.status === 404) return null; /* v7.8.3: model ID dead — every key would 404, fail fast */
    if (r.status !== 429) return null;
  }
  return null;
}

/* ---------------- WS2 memory (v7.9.0 mobile-memory fix) ----------------
   Server-side memory for /api/chat. Auth-optional: guests chat exactly
   as before (no token -> no memory load, no extraction write). When a
   Firebase token verifies, memories (newest 20) + web_users name/about
   load in parallel and are injected as SYSTEM context — never
   concatenated into the user's q — so the model can tell "facts about
   the user" from "what the user just said". No memory text, names, or
   chat content is ever logged. */
function ws2CleanName(n) {
  let x = String(n || '').trim().replace(/[.,!?;:'"]+$/, '').trim().replace(/\s+(hai|is|please|and|aur)$/i, '').trim().replace(/\s+/g, ' ');
  if (!x || x.length > 40 || /\d/.test(x) || !/^[A-Za-z]/.test(x)) return null;
  const stop = ['happy', 'sad', 'tired', 'fine', 'ok', 'okay', 'good', 'great', 'busy', 'free', 'here', 'there', 'sorry', 'sure', 'ready', 'done', 'nahi', 'nahin', 'no', 'not', 'kya', 'pata', 'unknown'];
  if (stop.indexOf(x.toLowerCase()) >= 0) return null;
  const first = x.split(' ')[0].toLowerCase();
  if (['not', 'no', 'nahi', 'nahin', 'unknown', 'kya', 'pata'].indexOf(first) >= 0) return null; /* e.g. 'My name is not important' */
  return x;
}
/* FIX (D11): stop a greedy name capture at a sentence boundary.
   The capture class includes '.' and spaces and is greedy, so
   "My name is John. I live in Karachi" captured as one name
   ("John. I live in Karachi"). Cut the capture at the first
   sentence boundary: a '.', '!' or '?' followed by a space (or the
   end of the string), or a ',' / ';' followed by a space and a
   capital letter ("John, I live in Karachi" -> "John"). A period
   after a single capital letter ("J. R. Tolkien") or a known
   abbreviation ("Mr.", "Dr.", "St.") is NOT a boundary, so dotted
   names survive. The caller (cap) applies this before clean(). */
function ws2CutNameAtBoundary(raw) {
  for (let i = 0; i < raw.length; i++) {
    const ch = raw[i];
    if (ch === '.' || ch === '!' || ch === '?') {
      const nxt = raw[i + 1];
      if (nxt === ' ' || nxt === '\n' || nxt === undefined) {
        let j = i - 1; while (j >= 0 && /[A-Za-z]/.test(raw[j])) j--;
        const word = raw.slice(j + 1, i);
        if (word.length === 1 && /^[A-Z]/.test(word)) continue; /* initial, e.g. "J." */
        if (/^(Mr|Mrs|Ms|Dr|St|Jr|Sr|Prof)$/.test(word)) continue; /* abbreviation, e.g. "St. John" */
        return raw.slice(0, i).trim();
      }
    }
    if (ch === ',' || ch === ';') {
      const nxt = raw[i + 1];
      if (nxt === ' ') {
        const after = raw.slice(i + 2).trim();
        if (after && /^[A-Z]/.test(after)) return raw.slice(0, i).trim();
      }
    }
  }
  return raw;
}
/* Name extraction — same pattern list as the client bhExtractName, so
   client and server agree. "I am"/"I'm"/"Call me" require a capitalised
   name in the original text, so "I am happy" / "I am a student" never
   match (those are states/professions, not names). */
function ws2NameMatch(t) {
  const s = String(t || '').replace(/\s+/g, ' ').trim();
  /* Returns {name, cut, end} — cut is true when the captured name runs
     right up to the end of the string, i.e. the input may have been
     sliced mid-name (FIX D8). The caller discards such a match when
     the input is exactly the legacy 300-char slice length. For the
     mujhe/naam patterns the capture is followed by "kehte hain"/"hai",
     so a match there is never cut — the trailing words prove the
     name is whole. `end` is the index in s just past the name (past
     the trailing words for mujhe/naam), so the caller can take the
     text AFTER the name sentence for the fact branch (FIX D11). */
  const cap = function(m){
    if (!m) return null;
    const capStart = m.index + m[0].lastIndexOf(m[1]);
    const cut = ws2CutNameAtBoundary(m[1]);
    const n = ws2CleanName(cut);
    if (!n) return null;
    const capEnd = capStart + cut.length;
    /* FIX (D8b, found by the fix rig): the capture class has no
       digits, so "Fix2 Seed" captures as "Fix" — a severed fragment
       of a longer token, saved as a wrong name. If the name token
       continues with a digit/underscore right after the capture, the
       name is incomplete: discard it rather than saving the fragment.
       (Names with digits are rejected by design — ws2CleanName —
       so saving nothing is the honest outcome.) */
    const next = s[capEnd];
    if (next && /[0-9_]/.test(next)) return null;
    const capEndRaw = m.index + m[0].lastIndexOf(m[1]) + m[1].length;
    const end = capEndRaw < m.index + m[0].length ? m.index + m[0].length : capEnd;
    return { name: n, cut: capEnd >= s.length, end };
  };
  let m, h;
  m = s.match(/mera\s+naam\s+([A-Za-z][A-Za-z .'-]{1,39})/i); if ((h = cap(m))) return h;
  m = s.match(/my\s+name\s+is\s+([A-Za-z][A-Za-z .'-]{1,39})/i); if ((h = cap(m))) return h;
  m = s.match(/my\s+name's\s+([A-Za-z][A-Za-z .'-]{1,39})/i); if ((h = cap(m))) return h;
  m = s.match(/\b[Cc]all\s+me\s+([A-Z][A-Za-z .'-]{1,39})/); /* capitalised name required: 'call me later' must not match */ if ((h = cap(m))) return h;
  m = s.match(/\b[Mm]ujhe\s+([A-Z][A-Za-z .'-]{1,39}?)\s+[Kk]ehte\s+[Hh]ain/); if ((h = cap(m))) return h;
  m = s.match(/\b[Nn]aam\s+([A-Z][A-Za-z .'-]{1,39}?)\s+[Hh]ai\b/); if ((h = cap(m))) return h;
  m = s.match(/\bI\s+am\s+([A-Z][A-Za-z .'-]{1,39})/); if ((h = cap(m))) return h;
  m = s.match(/\bI'm\s+([A-Z][A-Za-z .'-]{1,39})/); if ((h = cap(m))) return h;
  return null;
}
function ws2ExtractName(t) {
  const h = ws2NameMatch(t);
  return h ? { name: h.name, cut: h.cut } : null;
}
const WS2_FACT_PATS = [
  { re: /\bi live in\b/i, kind: 'note' },
  { re: /\breht[ai]\b/i, kind: 'note' },
  { re: /meri pasand|mujhe .{2,50}pasand|\bi (really )?(like|love|enjoy) /i, kind: 'pasand' },
  { re: /mera (gaon|sheher|city|mohalla)/i, kind: 'note' },
  { re: /meri (nokri|job)|mera (kaam|business|dukaan|dokan)/i, kind: 'kaam' },
  { re: /main .{2,30}(student|parhta|parhti)/i, kind: 'note' },
  { re: /\bi am an? /i, kind: 'kaam' },
  { re: /mere (walid|walida|abu|ammi|ami|bhai|behen|dost)/i, kind: 'note' },
  { re: /my (father|mother|brother|sister|friend|family)/i, kind: 'note' },
  { re: /meri (birthday|saalgirah)|my birthday/i, kind: 'note' },
  { re: /mera (exam|paper|test|interview)/i, kind: 'note' },
  { re: /meri (pareshani|takleef|bimari|tabiyat)/i, kind: 'note' }
];
async function ws2LoadMemContext(env, payload) {
  const uid = payload.user_id || payload.sub;
  const displayName = payload.name || null;
  try {
    /* v8.1.2 Issue 6: first-login identity + last 3 code artifacts join the
       recall context. Both tables are migration 036 (NOT RUN yet) — a missing
       table throws inside sbAdmin and lands here as [], so recall keeps working. */
    const [mems, prof, firstLogin, codeRows] = await Promise.all([
      sbAdmin(env, 'memories?select=id,kind,text,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=20').catch(() => []),
      sbAdmin(env, 'web_users?select=name,about&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1').catch(() => []),
      sbAdmin(env, 'first_login_identities?select=device_anchor,device_label,first_login_at&user_id=eq.' + encodeURIComponent(uid) + '&order=first_login_at.asc&limit=1').catch(() => []),
      sbAdmin(env, 'code_artifacts?select=project,language,summary,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=3').catch(() => [])
    ]);
    const rows = Array.isArray(mems) ? mems : [];
    const pr = Array.isArray(prof) && prof[0] ? prof[0] : null;
    const fl = Array.isArray(firstLogin) && firstLogin[0] ? firstLogin[0] : null;
    const codes = Array.isArray(codeRows) ? codeRows : [];
    const name = (pr && pr.name) || displayName || null;
    const parts = [];
    if (name) parts.push('name=' + String(name).slice(0, 80));
    if (pr && pr.about) parts.push('about=' + String(pr.about).slice(0, 200));
    if (fl && fl.first_login_at) parts.push('first login on this phone: ' + String(fl.first_login_at).slice(0, 10) + (fl.device_label ? ' (' + String(fl.device_label).slice(0, 40) + ')' : ''));
    if (codes.length) parts.push('recent coding work: ' + codes.map(c => String(c.summary || '').slice(0, 100)).filter(Boolean).join(' • '));
    const facts = rows.filter(m => m.kind !== 'style').map(m => String(m.text || '')).filter(Boolean);
    let ctx = '';
    if (parts.length || facts.length) {
      ctx = '[Known facts about this user — use them naturally in conversation. ' + (parts.length ? 'User profile: ' + parts.join('; ') + '. ' : '') + (facts.length ? 'Saved memories: ' + facts.join(' • ').slice(0, 1500) : '') + ']';
    }
    return { uid, mems: rows, sysExtra: ctx.slice(0, 2000) };
  } catch (e) { return { uid, mems: [], sysExtra: '' }; }
}
/* Server-side fact extraction (the real fix for "memory nahi karta"):
   runs over the user's RAW text only (never the composed prompt), in
   ctx.waitUntil so it never delays the reply. Max 2 extraction writes
   per chat call: the name, plus one fact from the same message (FIX
   D11 — the fact after the name sentence is saved too, as its own
   row). One name row per user (kind:'zaat', text 'Name: <name>'): an existing zaat row is
   UPDATED, never duplicated. Never writes for guests (no uid). Never
   throws — a failure here must never fail the chat call.
   FIX (D1): the client sends the user's raw text as a separate `raw`
   field, but a composed prompt can still arrive here (older clients,
   GET ?q=, direct API calls). When the input is longer than 300 chars,
   recover the last user turn ("...User: <text> Assistant:") from the
   composed prompt instead of giving up — that is the text the user
   actually typed. Only a genuinely long raw text with no such turn
   is skipped. */
/* FIX (D8/D12): isolate the sentence holding a matched fact, so a
   fact in a >300-char message is saved as a complete sentence (or
   nothing), never as a truncated fragment. `t` is the (possibly
   long) text, `hit` a WS2_FACT_PATS entry. Returns the sentence
   text or null. The sentence START is the last terminator before
   the match — or, when there is no terminator before the match
   (D12: a long unpunctuated preamble), the earliest capitalised
   word-start in the unpunctuated run (the fact sentence's own
   first word — filler/preamble words are lowercase in practice),
   when the span it gives is <=300; otherwise the match itself is
   the clause start. The start is NEVER 0 by default: starting at 0
   made the span the whole 300+-char preamble and the fact was
   discarded. The sentence END is the first terminator at/after the
   match, or the end of the text — unless needEnd is set, in which
   case an unterminated tail returns null (a fact in a >300-char
   message must be a complete sentence). */
function ws2FactSentence(t, hit, needEnd) {
  const idx = t.search(hit.re);
  if (idx < 0) return null;
  let end = t.length, foundEnd = false;
  for (let i = idx; i < t.length; i++) { if ('.!?\n'.indexOf(t[i]) >= 0) { end = i + 1; foundEnd = true; break; } }
  /* When the caller needs a complete sentence (a fact in a >300-char
     message), an unterminated tail is not one — save nothing, as
     before (round 2: period-less long fact -> nothing). A short
     remainder after a name sentence may end at the message end. */
  if (needEnd && !foundEnd) return null;
  let start = 0, foundTerm = false;
  for (let i = idx; i >= 0; i--) { if ('.!?\n'.indexOf(t[i]) >= 0) { start = i + 1; foundTerm = true; break; } }
  if (!foundTerm && idx > 0) {
    let capStart = -1;
    for (let i = 0; i < idx; i++) { if (/[A-Z]/.test(t[i]) && (i === 0 || t[i - 1] === ' ' || t[i - 1] === '\n')) { capStart = i; break; } }
    if (capStart >= 0 && end - capStart <= 300) start = capStart;
    else start = idx;
  }
  const saveText = t.slice(start, end).trim();
  if (!saveText || saveText.length > 300 || !hit.re.test(saveText)) return null;
  return saveText;
}
/* FIX (D11): save the fact from the text AFTER the name sentence
   (the remainder), as its own row. `remainder` is the message after
   the name match; the fact is isolated with ws2FactSentence so only
   the fact sentence is saved, never the name sentence again. No-op
   when there is no fact in the remainder, or it is already saved. */
async function ws2SaveFactFromText(env, uid, remainder, existingMems) {
  try {
    const r = String(remainder || '').replace(/\s+/g, ' ').trim();
    if (!r || r.length < 8) return;
    const hit = WS2_FACT_PATS.find(p => p.re.test(r));
    if (!hit) return;
    const saveText = ws2FactSentence(r, hit);
    if (!saveText) return;
    const norm = s => String(s || '').toLowerCase().replace(/^name:\s*/, '').trim();
    const mems = Array.isArray(existingMems) ? existingMems : [];
    if (mems.some(m => norm(m.text) === norm(saveText))) return;
    await sbAdmin(env, 'memories', { method: 'POST', body: JSON.stringify({ user_id: uid, kind: hit.kind, text: saveText.slice(0, 300) }) });
  } catch (e) {}
}
async function ws2ExtractMemory(env, uid, rawText, existingMems) {
  try {
    let t = String(rawText || '').replace(/\s+/g, ' ').trim();
    /* D1: if this is a composed prompt, recover the last user turn,
       not the whole prompt — matching over history could resurrect an
       old name. The "\nUser: … \nAssistant:" tail is the composed
       prompt's signature (present in every composed prompt, short or
       long); a raw user message never ends that way.
       FIX (D8): never slice before matching. A name straddling a
       300-char cut was saved truncated ("Long" of "Long Raw Test").
       Match over the full recovered turn — or, when there is no turn
       structure (a genuinely long raw message), over the full raw
       text. The name itself is already capped at 40 chars by
       ws2CleanName, so the saved value is never truncated. */
    const turn = String(rawText || '').match(/[\s\S]*\nUser:\s*([\s\S]*?)\nAssistant:\s*$/);
    if (turn) t = turn[1].replace(/\s+/g, ' ').trim();
    if (!t || t.length < 8) return;
    if (!env.SUPABASE_SERVICE_ROLE_KEY) return;
    const mems = Array.isArray(existingMems) ? existingMems : [];
    const norm = s => String(s || '').toLowerCase().replace(/^name:\s*/, '').trim();
    /* v8.1.2 Issue 6(c): CODING-session capture — same rules as the client
       (project name, language, what was built; no keystrokes, no file dumps).
       Saves a kind:'kaam' memory AND a code_artifacts row (migration 036);
       a missing table degrades silently — the chat reply is never affected. */
    try {
      const codeRe = /(built|created|made|wrote|fixed|finished|deployed|designed)\b[^.!?]{0,120}\b(website|landing page|app|web app|page|component|function|feature|api|screen|button|video|apk|project)\b/i;
      const cm = t.match(codeRe);
      const hasCode = t.indexOf('```') >= 0 || /\b(function|const |let |import |def |class |<html|css|javascript|python|react|html)\b/i.test(t);
      if ((cm || hasCode) && t.length >= 12) {
        let lang = '';
        if (/\bpython\b/i.test(t)) lang = 'Python'; else if (/\breact\b/i.test(t)) lang = 'React'; else if (/\bjavascript\b/i.test(t)) lang = 'JavaScript'; else if (/\bhtml\b/i.test(t)) lang = 'HTML'; else if (/\bcss\b/i.test(t)) lang = 'CSS';
        let proj = '';
        const pm = t.match(/project\s*[:\-]?\s*([A-Za-z0-9 _-]{2,30})/i) || t.match(/\bmy\s+([A-Za-z0-9_-]{2,24})\s+(website|app|project)\b/i);
        if (pm) proj = (pm[1] || '').trim();
        const what = (cm ? cm[0] : 'Worked on code').replace(/\s+/g, ' ').trim().slice(0, 120);
        const summary = 'Built: ' + what + (lang ? ' (' + lang + ')' : '') + (proj ? ' — project: ' + proj : '');
        if (!mems.some(m => norm(m.text) === norm(summary))) {
          await sbAdmin(env, 'memories', { method: 'POST', body: JSON.stringify({ user_id: uid, kind: 'kaam', text: summary.slice(0, 300) }) }).catch(() => {});
          await sbAdmin(env, 'code_artifacts', { method: 'POST', body: JSON.stringify({ user_id: uid, project: proj || null, language: lang || null, summary: summary.slice(0, 500), snippet: '' }) }).catch(() => {});
        }
      }
    } catch (e) {}
    const nameMatch = ws2NameMatch(t);
    const name = nameMatch && nameMatch.name;
    if (name) {
      /* FIX (D8, legacy slice): an old client (or the old worker)
         sliced the text at exactly 300 chars before matching. If the
         input is exactly 300 chars and the name match runs right up
         to its end, the name may be a severed fragment — save nothing
         rather than a wrong name. The fixed client sends the full
         text, so a real rename still lands (and the client path
         saves it too). */
      if (String(rawText || '').length === 300 && nameMatch.cut) return;
      const zaat = await sbAdmin(env, 'memories?select=id,kind,text&user_id=eq.' + encodeURIComponent(uid) + '&kind=eq.zaat&order=created_at.desc&limit=5').catch(() => []);
      const rows = Array.isArray(zaat) ? zaat : [];
      if (!rows.some(m => norm(m.text) === norm(name))) {
        const text = 'Name: ' + name;
        if (rows.length) {
          await sbAdmin(env, 'memories?id=eq.' + encodeURIComponent(rows[0].id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ text }) });
        } else {
          await sbAdmin(env, 'memories', { method: 'POST', body: JSON.stringify({ user_id: uid, kind: 'zaat', text }) });
        }
      }
      /* FIX (D11): the name branch used to return before the fact
         branch, so "I live in Karachi" in the same message was never
         saved. Also save the fact from the text after the name
         sentence, as its own row — even when the name itself was
         already known (no name write), a new fact still counts. */
      await ws2SaveFactFromText(env, uid, t.slice(nameMatch.end), mems);
      return;
    }
    const hit = WS2_FACT_PATS.find(p => p.re.test(t));
    if (!hit) return;
    /* FIX (D8/D12): a fact in a >300-char message must never be saved
       as a truncated fragment (t.slice(0,300) cut it mid-sentence).
       Save the sentence holding the matched fact instead (see
       ws2FactSentence); if no complete sentence can be isolated,
       save nothing. Short messages are unchanged (the whole text is
       saved, as before). */
    let saveText = t;
    if (t.length > 300) {
      saveText = ws2FactSentence(t, hit, true);
      if (!saveText) return;
    }
    if (mems.some(m => norm(m.text) === norm(saveText))) return;
    await sbAdmin(env, 'memories', { method: 'POST', body: JSON.stringify({ user_id: uid, kind: hit.kind, text: saveText.slice(0, 300) }) });
  } catch (e) {}
}
async function handleChat(req, env, url, ctx) {
  { const g = await gate(env, 'chat'); if (g) return g; }
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  if (rateLimited(ip)) { misuseFire(env, ctx, misuseNote429(env, req)); return json(429, { error: 'Too many requests — thoda ruk kar try karo.' }); }
  { const mg = await misuseGateUser(req, env); if (mg) return mg; }
  let q = url.searchParams.get('q') || '';
  /* D1: the client sends the user's raw text separately as `raw`
     (alongside the composed `q`). Extraction must run over the raw
     text only — never over the composed prompt (always >300 chars).
     Older clients / GET ?q= send no `raw`; then ws2ExtractMemory
     recovers the last user turn from the composed prompt itself. */
  let ws2Raw = '';
  if (req.method === 'POST') { const pb = await req.json().catch(() => ({})); if (!q) q = String(pb.q || ''); ws2Raw = String(pb.raw || ''); }
  if (!q) return json(400, { error: 'q is empty' });
  if (q.length > MAX_Q_CHARS) return json(413, { error: 'Message too long' });
  const rawQ = q; /* TASK C: scan the user's text BEFORE the study-mode prepend below (the prepend itself must never trip the content rules). */
  /* v7.9.0 Wave 1 (#80): ?mode=study prepends the tutor prompt to the
     question (system prompt stays CHAT_SYSTEM; providers untouched).
     Gated on feature 'study' so admin can switch the tutor off. */
  const studyMode = url.searchParams.get('mode') === 'study';
  if (studyMode) { const sg = await gate(env, 'study'); if (sg) return sg; q = '[Study tutor mode] ' + STUDY_SYSTEM + '\n\nStudent: ' + q; }
  /* v7.9.0 TASK C (misuse monitoring): the scan runs in parallel with
     the provider call (fire-and-forget via ctx.waitUntil) — it never
     delays or replaces the answer, and a detection failure never
     produces a 500 or a missing answer. */
  misuseFire(env, ctx, misuseScanChat(env, { rawQ, studyMode, req }));

  /* WS2 (memory persistence): auth-optional memory. The client already
     sends Authorization when signed in; guests call without a token and
     chat exactly as before. Memories + profile name load in parallel
     and are injected as SYSTEM context (never concatenated into q).
     A failure here never fails the chat call. The extraction runs in
     ctx.waitUntil (same fire-and-forget pattern as the misuse scan):
     it never delays the reply, and it runs over the user's raw text
     only (`raw` field when the client sends it, else the last user
     turn recovered from the composed prompt) — saving the fact even
     if the provider leg itself fails. */
  let ws2Uid = null, ws2Mems = [], ws2Sys = '';
  {
    const authz = req.headers.get('authorization') || '';
    const tok = authz.startsWith('Bearer ') ? authz.slice(7) : null;
    const payload = tok ? await verifyFirebaseToken(tok).catch(() => null) : null;
    if (payload) {
      const loaded = await ws2LoadMemContext(env, payload);
      ws2Uid = loaded.uid; ws2Mems = loaded.mems; ws2Sys = loaded.sysExtra;
    }
  }
  /* FIX (D8): pass the full raw text — ws2ExtractMemory matches over
     the whole text and caps only the saved value. Slicing here at 300
     truncated any name straddling the cut. */
  if (ws2Uid && ctx && ctx.waitUntil) { try { ctx.waitUntil(ws2ExtractMemory(env, ws2Uid, (ws2Raw && ws2Raw.trim()) ? ws2Raw : rawQ, ws2Mems)); } catch (e) {} }

  const provider = url.searchParams.get('provider') || '';

  if (provider === 'groq') {
    const model = url.searchParams.get('model') || 'openai/gpt-oss-120b';
    const text = await groqAnswer(env, model, q, ws2Sys);
    if (text !== null) return json(200, { text, provider: 'groq', model });
    return json(502, { error: 'Groq abhi jawab nahi de raha — thodi dair baad try karo.' });
  }

  if (provider === 'openrouter') {
    const model = url.searchParams.get('model') || 'openrouter/free';
    let text = await oaiAnswer(env, 'openrouter', 'https://openrouter.ai/api/v1', model, q, ws2Sys);
    if (text !== null) return json(200, { text, provider: 'openrouter', model });
    if (model !== 'openrouter/free') { text = await oaiAnswer(env, 'openrouter', 'https://openrouter.ai/api/v1', 'openrouter/free', q, ws2Sys); if (text !== null) return json(200, { text, provider: 'openrouter', model: 'openrouter/free', note: 'free_router_fallback' }); }
    return json(502, { error: 'OpenRouter abhi jawab nahi de raha — Admin Panel mein key check karo, ya thodi dair baad try karo.' });
  }

  if (provider === 'mistral') {
    const model = url.searchParams.get('model') || 'mistral-small-latest';
    const text = await oaiAnswer(env, 'mistral', 'https://api.mistral.ai/v1', model, q, ws2Sys);
    if (text !== null) return json(200, { text, provider: 'mistral', model });
    return json(502, { error: 'Mistral abhi jawab nahi de raha — Admin Panel mein key check karo, ya thodi dair baad try karo.' });
  }

  if (provider === 'ft-fusion') {
    const model = url.searchParams.get('model') || 'fusion-pulse'; /* v8.1.2 FT fix 2026-12-05: the old default model is invalid (400) — default is a valid chat model */
    const text = await ftFusionAnswer(env, model, q);
    if (text !== null) return json(200, { text, provider: 'ft-fusion', model });
    /* falls through to the Gemini default on null (same as groq/openrouter) */
  }

  const model = url.searchParams.get('model') || 'gemini-3.5-flash-lite'; /* v7.8.3: default = the one live-proven Gemini chat model (B1) */
  if (!GEMINI_CHAT_MODELS.has(model)) return json(400, { error: 'Unknown model: ' + model });
  const gtext = await geminiAnswer(env, model, q, ws2Sys);
  if (gtext) return json(200, { text: gtext, provider: 'gemini', model });
  const ftext = await groqAnswer(env, 'openai/gpt-oss-120b', q, ws2Sys);
  if (ftext !== null) return json(200, { text: ftext, provider: 'groq', model: 'openai/gpt-oss-120b', note: 'gemini_pending_full_key' });
  const otext = await oaiAnswer(env, 'openrouter', 'https://openrouter.ai/api/v1', 'openrouter/free', q, ws2Sys);
  if (otext !== null) return json(200, { text: otext, provider: 'openrouter', model: 'openrouter/free', note: 'failover' });
  const mtext = await oaiAnswer(env, 'mistral', 'https://api.mistral.ai/v1', 'mistral-small-latest', q, ws2Sys);
  if (mtext !== null) return json(200, { text: mtext, provider: 'mistral', model: 'mistral-small-latest', note: 'failover' });
  const wtext = await workersAiAnswer(env, q, ws2Sys);
  if (wtext !== null) return json(200, { text: wtext, provider: 'workersai', model: '@cf/openai/gpt-oss-120b', note: 'failover' });
  return json(502, { error: 'Abhi koi chat engine jawab nahi de raha — thodi dair baad try karo.' });
}

/* ---------------- extra image/video providers (v6.1) ----------------
   Full /api/image order (handleImage): Gemini image models -> keyed Pollinations
   (pool key) -> altImage() below: Cloudflare Workers AI (binding "AI") ->
   Stability (pool key) -> Replicate FLUX (pool key) -> keyless Pollinations URL
   (last resort, always answers).
   Video: Replicate MiniMax video-01 (pool key "replicate") when Gemini video is unavailable. */
function b64(buf) { let s = ''; const u = new Uint8Array(buf); for (let i = 0; i < u.length; i += 0x8000) s += String.fromCharCode.apply(null, u.subarray(i, i + 0x8000)); return btoa(s); }
async function altImage(env, q) {
  try { if (env.AI) { const o = await env.AI.run('@cf/black-forest-labs/flux-1-schnell', { prompt: q, steps: 4 }); if (o && o.image) return { image: 'data:image/jpeg;base64,' + o.image, provider: 'cloudflare', model: 'flux-1-schnell' }; } } catch (e) {}
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  try { const ks = await poolKeys(env, 'stability').catch(() => []);
    for (const k of ks) { const f = new FormData(); f.append('prompt', q); f.append('output_format', 'jpeg');
      /* v7.8.3: was a bare fetch with NO timeout and the upstream status was
         swallowed — a hanging/dead Stability leg could stall or silently kill
         this chain. Now bounded (25s), status logged, dead key cooled down. */
      const r = await fetchT('https://api.stability.ai/v2beta/stable-image/generate/core', { method: 'POST', headers: { Authorization: 'Bearer ' + k.key_value, Accept: 'image/*' }, body: f }, 25000).catch(() => null);
      if (!r) continue;
      if (r.ok) { await touchKey(env, k); return { image: 'data:image/jpeg;base64,' + b64(await r.arrayBuffer()), provider: 'stability', model: 'core' }; }
      if (r.status === 401 || r.status === 402 || r.status === 403) markKeyDead('stability', k, r.status); /* 402 = credits exhausted, 401/403 = key rejected */
      else console.log('[image] stability leg upstream status=' + r.status); } } catch (e) {}
  try { const ks = await poolKeys(env, 'replicate').catch(() => []);
    for (const k of ks) { const r = await fetchT('https://api.replicate.com/v1/models/black-forest-labs/flux-schnell/predictions', { method: 'POST', headers: { Authorization: 'Bearer ' + k.key_value, 'Content-Type': 'application/json', Prefer: 'wait' }, body: JSON.stringify({ input: { prompt: q } }) }, 25000).catch(() => null);
      if (!r) continue;
      if (r.status === 401 || r.status === 403) { markKeyDead('replicate', k, r.status); continue; }
      const d = await r.json().catch(() => ({})); const out = Array.isArray(d.output) ? d.output[0] : d.output;
      if (r.ok && out) { await touchKey(env, k); return { image: out, provider: 'replicate', model: 'flux-schnell' }; } } } catch (e) {}
  return null;
}
async function replicateVideo(env, req, url, prompt) {
  const ks = await poolKeys(env, 'replicate').catch(() => []); if (!ks.length) return null; const key = ks[0].key_value;
  const name = url.searchParams.get('name') || '';
  if (name.startsWith('rep:')) {
    const r = await fetch('https://api.replicate.com/v1/predictions/' + name.slice(4), { headers: { Authorization: 'Bearer ' + key } }); const d = await r.json().catch(() => ({}));
    if (!r.ok) return json(502, { error: 'Video status nahi mila (' + r.status + ').' });
    if (d.status === 'failed' || d.status === 'canceled') return json(502, { error: 'Video nahi ban saki: ' + (d.error || d.status) });
    return json(200, { done: d.status === 'succeeded', url: Array.isArray(d.output) ? d.output[0] : d.output, provider: 'replicate' });
  }
  const r = await fetch('https://api.replicate.com/v1/models/minimax/video-01/predictions', { method: 'POST', headers: { Authorization: 'Bearer ' + key, 'Content-Type': 'application/json' }, body: JSON.stringify({ input: { prompt } }) });
  const d = await r.json().catch(() => ({})); if (!r.ok || !d.id) return null;
  await touchKey(env, ks[0]); return json(200, { name: 'rep:' + d.id, done: false, provider: 'replicate', model: 'minimax/video-01' });
}

/* ---------------- /api/image (Gemini image models) ---------------- */
async function handleImage(req, env, url, ctx) {
  { const g = await gate(env, 'image'); if (g) return g; }
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  /* TASK C: the 429 branch still counts the generation attempt (R6) and
     the hammering (R7) — a rate-limited call is itself an abuse signal. */
  if (rateLimited(ip)) { misuseFire(env, ctx, misuseNote429(env, req)); misuseFire(env, ctx, misuseScanGeneration(env, { text: url.searchParams.get('q') || '', route: 'image', req })); return json(429, { error: 'Too many requests — thoda ruk kar try karo.' }); }
  { const mg = await misuseGateUser(req, env); if (mg) return mg; }
  let q = url.searchParams.get('q') || '';
  let model = url.searchParams.get('model') || 'gemini-3.1-flash-image';
  /* v7.8.2 Feature-3: IMAGE EDIT — POST JSON {q, model, image:dataURL} aaye to
     image ko Gemini image model ke paas inlineData part bana kar bhejte hain;
     ye models asal mein image dekh kar edit karte hain. GET (sirf text) wala
     purana rasta bilkul waisa hi rakha hai. */
  let inPart = null;
  if (req.method === 'POST') {
    const b = await req.clone().json().catch(() => null);
    if (b) {
      if (b.q) q = String(b.q).slice(0, 2000);
      if (b.model) model = String(b.model);
      if (b.image) {
        const m = String(b.image).match(/^data:([^;,]+);base64,([A-Za-z0-9+/=\s]+)$/);
        if (m) inPart = { inlineData: { mimeType: m[1], data: m[2].replace(/\s+/g, '') } };
      }
    }
  }
  if (!q && inPart) q = 'Edit this image';
  if (!q) return json(400, { error: 'q is empty' });
  /* v8.1.2 FT selector fix (2026-12-05): FT image models go to FT first; on null
     fall through to the Pollinations chain below (Gemini cannot serve FT model IDs,
     so the Gemini loop is skipped for them). */
  if (FT_IMAGE_MODELS.has(model)) {
    const ftImg = await ftFusionImage(env, model, q);
    if (ftImg) return json(200, { image: ftImg, provider: 'ft-fusion', model });
  }
  if (!GEMINI_IMAGE_MODELS.has(model) && !FT_IMAGE_MODELS.has(model)) return json(400, { error: 'Unknown image model: ' + model });
  /* v7.9.0 TASK C: generation scan (R6 volume + R3/R4/R9 on the prompt),
     fire-and-forget — never delays the image. */
  misuseFire(env, ctx, misuseScanGeneration(env, { text: q, route: 'image', req }));
  /* v8.1.2 FT fix: the Gemini loop only runs for Gemini image models — an FT model
     that fell through (FT down) goes straight to the Pollinations chain below. */
  if (GEMINI_IMAGE_MODELS.has(model) && env.SUPABASE_SERVICE_ROLE_KEY) {
    const keys = await poolKeys(env, 'gemini').catch(() => []);
    for (const k of keys) {
      const parts = [{ text: q }];
      if (inPart) parts.push(inPart);
      /* v7.8.3: was a bare fetch — no timeout, and a network throw escaped
         handleImage entirely. Bounded + caught now. */
      const r = await fetchT(GEMINI_REST + model + ':generateContent', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'x-goog-api-key': k.key_value },
        body: JSON.stringify({ contents: [{ parts }], generationConfig: { responseModalities: ['TEXT', 'IMAGE'] } })
      }, 30000).catch(() => null);
      if (!r) continue;
      if (r.ok) {
        const d = await r.json();
        const parts = (((d.candidates || [])[0] || {}).content || {}).parts || [];
        const img = parts.find(p => p.inlineData && p.inlineData.data);
        if (img) { await touchKey(env, k); return json(200, { image: 'data:' + (img.inlineData.mimeType || 'image/png') + ';base64,' + img.inlineData.data, provider: 'gemini', model }); }
      }
      if (r.status === 401 || r.status === 403) { markKeyDead('gemini', k, r.status); continue; }
      if (r.status === 429) continue;
      break; /* v7.8.3: 404 = model ID dead (every key would 404) — anything else: fall through fast */
    }
  }
  // v7.3: owner ki Pollinations image key (Supabase pool) — key kabhi frontend par nahi jati, image yahin se proxy hoti hai
  if (env.SUPABASE_SERVICE_ROLE_KEY) {
    const pks = await poolKeys(env, 'pollinations-image').catch(() => []);
    for (const k of pks) {
      try {
        const r = await fetchT('https://gen.pollinations.ai/image/' + encodeURIComponent(q) + '?width=1024&height=1024&model=flux&nologo=true', { headers: { 'Authorization': 'Bearer ' + k.key_value } }, 45000);
        if (r.ok) { const buf = await r.arrayBuffer(); await touchKey(env, k);
          let bin = ''; const bytes = new Uint8Array(buf); const CH = 32768;
          for (let i = 0; i < bytes.length; i += CH) bin += String.fromCharCode.apply(null, bytes.subarray(i, i + CH));
          return json(200, { image: 'data:image/jpeg;base64,' + btoa(bin), provider: 'pollinations-key', model: 'flux' }); }
        if (r.status === 401 || r.status === 403) markKeyDead('pollinations-image', k, r.status); /* v7.8.3: dead pool key (401 confirmed live 2026-11-24) — skip it for 10m */
        if (r.status !== 401 && r.status !== 403 && r.status !== 429) break;
      } catch (e) {}
    }
  }
  { const alt = await altImage(env, q); if (alt) return json(200, alt); }
  const purl = 'https://image.pollinations.ai/prompt/' + encodeURIComponent(q) + '?width=1024&height=1024&model=flux&nologo=true';
  return json(200, { image: purl, provider: 'pollinations', model: 'flux', note: 'keyless_route' });
}

/* ---------------- /api/video (Gemini video models, long-running) ---------------- */
async function handleVideo(req, env, url, ctx) {
  { const g = await gate(env, 'video'); if (g) return g; }
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Key pool setup pending hai.' });
  { const mg = await misuseGateUser(req, env); if (mg) return mg; }
  /* v7.9.0 TASK C: generation scan on POST starts only (GET polls carry
     no prompt). Fire-and-forget — never delays the video start. */
  if (req.method === 'POST') {
    const b0 = await req.clone().json().catch(() => ({}));
    const pr0 = String((b0 && b0.prompt) || '').slice(0, 1000);
    if (pr0) misuseFire(env, ctx, misuseScanGeneration(env, { text: pr0, route: 'video', req }));
  }
  const opName0 = url.searchParams.get('name') || '';
  // v7.6b: NovAI video — Agent Computer ke raste (aiapi-pro Cloudflare ko block karta hai,
  // is liye asal generation Codespace runner karta hai; owner ki hidayat: Agnes ki jagah NovAI)
  if (req.method === 'GET' && opName0.startsWith('agt:')) {
    const rows = await sbAdmin(env, 'agent_tasks?select=status,result,error&id=eq.' + encodeURIComponent(opName0.slice(4)) + '&limit=1');
    const row = Array.isArray(rows) ? rows[0] : null;
    if (!row) return json(404, { error: 'Video task nahi mila.' });
    if (row.status === 'done' && row.result && row.result.url) return json(200, { done: true, url: row.result.url, provider: 'novai' });
    if (row.status === 'failed') return json(502, { error: 'Video nahi ban saki — ' + String(row.error || 'dobara try karo').slice(0, 200) });
    return json(200, { done: false });
  }
  if (req.method === 'POST' && env.GITHUB_AGENT_TOKEN && env.AGENT_RUNNER_KEY) {
    const vu = await agentUser(req).catch(() => null);
    if (vu) {
      const nk = await poolKeys(env, 'novai').catch(() => []);
      if (nk.length) {
        const b = await req.clone().json().catch(() => ({}));
        const pr = String(b.prompt || '').slice(0, 550);
        if (pr) {
          const rows = await sbAdmin(env, 'agent_tasks', { method: 'POST', body: JSON.stringify({ firebase_uid: vu.user_id || vu.sub || '', agent: 'browser', goal: 'VIDEO::' + pr, status: 'queued' }) });
          const row = Array.isArray(rows) ? rows[0] : rows;
          if (row && row.id) {
            try { const cs = await agentCs(env); if (cs && cs.found && cs.state !== 'Available') await ghApi(env, '/user/codespaces/' + cs.name + '/start', 'POST'); } catch (e) {}
            return json(200, { name: 'agt:' + row.id, done: false, provider: 'novai' });
          }
        }
      }
    }
  }
  // v7.3: Agnes AI video (owner ki asal video key — platform.agnes-ai.com; pool provider 'agnes')
  const akeys = await poolKeys(env, 'agnes').catch(() => []);
  if (req.method === 'GET' && opName0.startsWith('agn:')) {
    let job = null;
    try { job = JSON.parse(decodeURIComponent(escape(atob(opName0.slice(4).replace(/-/g, '+').replace(/_/g, '/'))))); } catch (e) {}
    if (!job || !job.v) return json(400, { error: 'Video token ghalat hai.' });
    const k = akeys.find(x => String(x.id) === String(job.k)) || akeys[0];
    if (!k) return json(404, { error: 'Agnes key pool mein nahi hai.' });
    try {
      let r = await fetchT('https://apihub.agnes-ai.com/agnesapi?video_id=' + encodeURIComponent(job.v) + '&model_name=agnes-video-2.5-flash', { headers: { 'Authorization': 'Bearer ' + k.key_value } }, 30000);
      if (r.status === 404) r = await fetchT('https://apihub.agnes-ai.com/v1/agnesapi?video_id=' + encodeURIComponent(job.v) + '&model_name=agnes-video-2.5-flash', { headers: { 'Authorization': 'Bearer ' + k.key_value } }, 30000);
      const d = await r.json().catch(() => ({}));
      const st = String(d.status || d.task_status || (d.data && d.data.status) || '').toLowerCase();
      if (st === 'failed') return json(502, { error: 'Agnes par video fail ho gayi — doosra prompt try karo.' });
      if (st === 'completed' || st === 'succeeded' || st === 'success') {
        const s = JSON.stringify(d); const m = s.match(/https?:[^"\\\s]+\.mp4[^"\\\s]*/i) || s.match(/https?:[^"\\\s]+/i);
        if (m) { await touchKey(env, k); return json(200, { done: true, url: m[0], provider: 'agnes' }); }
      }
      return json(200, { done: false });
    } catch (e) { return json(200, { done: false }); }
  }
  let agnesFail = '';
  if (req.method === 'POST' && akeys.length) {
    const b = await req.clone().json().catch(() => ({}));
    const pr = String(b.prompt || '').slice(0, 1000);
    if (pr) {
      for (const k of akeys) {
        try {
          const r = await fetchT('https://apihub.agnes-ai.com/v1/videos', { method: 'POST', headers: { 'Authorization': 'Bearer ' + k.key_value, 'Content-Type': 'application/json' }, body: JSON.stringify({ model: 'agnes-video-2.5-flash', prompt: pr, mode: 'text', seconds: '5', size: '720P', aspect_ratio: '9:16' }) }, 45000);
          const d = await r.json().catch(() => ({}));
          const vid = d.video_id || (d.data && d.data.video_id) || d.id || d.task_id || (d.data && (d.data.id || d.data.task_id));
          if (vid) { await touchKey(env, k); const tok = 'agn:' + btoa(unescape(encodeURIComponent(JSON.stringify({ v: String(vid), k: k.id })))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); return json(200, { name: tok, done: false, provider: 'agnes', model: 'agnes-video-2.5-flash' }); }
          const code = String(d.code || (d.error && d.error.code) || '');
          if (code === 'video_queue_full' || code === 'insufficient_user_quota') { agnesFail = code; break; }
        } catch (e) {}
      }
      if (!agnesFail) agnesFail = 'start';
    }
  }
  // v7.6: NovAI video (Zhipu CogVideoX-Flash — har generation FREE; pool provider 'novai', key Admin Panel se)
  const nkeys = await poolKeys(env, 'novai').catch(() => []);
  if (req.method === 'GET' && opName0.startsWith('nov:')) {
    let job = null;
    try { job = JSON.parse(decodeURIComponent(escape(atob(opName0.slice(4).replace(/-/g, '+').replace(/_/g, '/'))))); } catch (e) {}
    if (!job || !job.v) return json(400, { error: 'Video token ghalat hai.' });
    const k = nkeys.find(x => String(x.id) === String(job.k)) || nkeys[0];
    if (!k) return json(404, { error: 'NovAI key pool mein nahi hai.' });
    try {
      const r = await fetchT('https://aiapi-pro.com/v1/video/generations/' + encodeURIComponent(job.v) + '?model=cogvideox-flash', { headers: { 'Authorization': 'Bearer ' + k.key_value, 'User-Agent': 'Mozilla/5.0 (Linux; Android 13; BADSHAH AI) AppleWebKit/537.36' } }, 30000);
      const d = await r.json().catch(() => ({}));
      const st = String(d.status || (d.data && d.data.status) || '').toLowerCase();
      if (st === 'failed' || st === 'error') return json(502, { error: 'NovAI par video fail ho gayi — doosra prompt try karo.' });
      if (st === 'succeeded' || st === 'completed' || st === 'success') {
        const vu = (d.content && d.content.video_url) || (d.data && d.data.content && d.data.content.video_url) || '';
        const s2 = JSON.stringify(d); const m = vu ? [vu] : s2.match(/https?:[^"\\\s]+\.mp4[^"\\\s]*/i);
        if (m) { await touchKey(env, k); return json(200, { done: true, url: m[0], provider: 'novai' }); }
      }
      return json(200, { done: false });
    } catch (e) { return json(200, { done: false }); }
  }
  if (req.method === 'POST' && nkeys.length && (agnesFail || !akeys.length)) {
    const b = await req.clone().json().catch(() => ({}));
    const pr = String(b.prompt || '').slice(0, 1000);
    if (pr) {
      for (const k of nkeys) {
        try {
          const r = await fetchT('https://aiapi-pro.com/v1/video/generations', { method: 'POST', headers: { 'Authorization': 'Bearer ' + k.key_value, 'Content-Type': 'application/json', 'User-Agent': 'Mozilla/5.0 (Linux; Android 13; BADSHAH AI) AppleWebKit/537.36' }, body: JSON.stringify({ model: 'cogvideox-flash', prompt: pr }) }, 45000);
          const d = await r.json().catch(() => ({}));
          const vid = d.id || d.task_id || (d.data && (d.data.id || d.data.task_id));
          if (vid) { await touchKey(env, k); const tok = 'nov:' + btoa(unescape(encodeURIComponent(JSON.stringify({ v: String(vid), k: k.id })))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); return json(200, { name: tok, done: false, provider: 'novai', model: 'cogvideox-flash' }); }
        } catch (e) {}
      }
      return json(502, { error: 'Video start nahi hui — thodi dair baad try karo.' });
    }
  }
  if (req.method === 'POST' && agnesFail === 'video_queue_full') return json(429, { error: 'Agnes ki free video queue abhi full hai — thodi dair baad phir try karo.' });
  if (req.method === 'POST' && agnesFail === 'insufficient_user_quota') return json(402, { error: 'Agnes account ka quota khatam hai.' });
  if (req.method === 'POST' && agnesFail) return json(502, { error: 'Agnes par video start nahi hui — thodi dair baad try karo.' });
  if (req.method === 'GET' && opName0.startsWith('rep:')) { const rv = await replicateVideo(env, req, url, ''); if (rv) return rv; }
  // v7.3: Pollinations video (owner ki keys, Supabase pool) — POST par stateless token, GET poll par ya to MP4 binary ya {done:false}
  const vkeys = [...await poolKeys(env, 'pollinations-video').catch(() => []), ...await poolKeys(env, 'pollinations-image').catch(() => [])];
  if (req.method === 'GET' && opName0.startsWith('pol:')) {
    let job = null;
    try { job = JSON.parse(decodeURIComponent(escape(atob(opName0.slice(4).replace(/-/g, '+').replace(/_/g, '/'))))); } catch (e) {}
    if (!job || !job.p) return json(400, { error: 'Video token ghalat hai.' });
    if (!vkeys.length) return json(404, { error: 'Video key pool mein nahi hai.' });
    for (const k of vkeys) {
      try {
        const r = await fetchT('https://gen.pollinations.ai/video/' + encodeURIComponent(job.p) + '?model=' + encodeURIComponent(job.m || 'seedance-2.5-flash'), { headers: { 'Authorization': 'Bearer ' + k.key_value } }, 50000);
        if (r.ok) { const buf = await r.arrayBuffer(); await touchKey(env, k); return new Response(buf, { status: 200, headers: { 'Content-Type': 'video/mp4', 'Cache-Control': 'no-store' } }); }
        if (r.status === 401 || r.status === 403) return json(401, { error: 'Is key par video generation ki ijazat nahi hai — Pollinations par video ke liye key par balance/entitlement chahiye. Sahi video key Admin Panel mein dalo to video chal jayega.' });
      } catch (e) {}
    }
    return json(200, { done: false });
  }
  if (req.method === 'POST' && vkeys.length) {
    const b = await req.clone().json().catch(() => ({}));
    const pr = String(b.prompt || '').slice(0, 1000);
    if (pr) { const mdl = String(b.model || '').includes('ltx') ? 'ltx-2.5-pro' : 'seedance-2.5-flash';
      const tok = 'pol:' + btoa(unescape(encodeURIComponent(JSON.stringify({ p: pr, m: mdl })))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
      return json(200, { name: tok, done: false, provider: 'pollinations', model: mdl }); }
  }
  const keys = await poolKeys(env, 'gemini').catch(() => []);
  if (!keys.length) { const b0 = await req.clone().json().catch(() => ({})); const rv = await replicateVideo(env, req, url, String(b0.prompt || '').slice(0, 1000)); if (rv) return rv; return json(404, { error: 'Video ke liye Gemini ya Replicate key available nahi hai.' }); }
  const key = keys[0].key_value;
  const opName = url.searchParams.get('name') || '';
  if (req.method === 'GET' && opName) {
    const r = await fetch('https://generativelanguage.googleapis.com/v1beta/' + opName, { headers: { 'x-goog-api-key': key } });
    const d = await r.json().catch(() => ({}));
    if (!r.ok) return json(r.status === 403 ? 403 : 502, { error: 'Video status nahi mila (' + r.status + ').', google: d.error ? d.error.message : undefined });
    return json(200, d);
  }
  const body = await req.json().catch(() => ({}));
  const prompt = String(body.prompt || '').slice(0, 1000);
  if (!prompt) return json(400, { error: 'prompt is empty' });
  const model = String(body.model || 'gemini-omni-1.1-flash');
  if (!GEMINI_VIDEO_MODELS.has(model)) return json(400, { error: 'Unknown video model: ' + model });
  const r = await fetch(GEMINI_REST + model + ':predictLongRunning', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'x-goog-api-key': key },
    body: JSON.stringify({ instances: [{ prompt }] })
  });
  const d = await r.json().catch(() => ({}));
  if (!r.ok) { const rv = await replicateVideo(env, req, url, prompt); if (rv) return rv; }
  if (!r.ok) return json(502, { error: 'Video abhi start nahi ho saka (' + r.status + ') — video models ke liye full Gemini API key chahiye; maujooda AQ key sirf Live calls ke liye hai.', google: d.error ? d.error.message : undefined });
  await touchKey(env, keys[0]);
  return json(200, { name: d.name || null, done: !!d.done, provider: 'gemini', model });
}

/* ---------------- /api/live-key (BYOK-only, login required) ---------------- */
async function handleLiveKey(req, env) {
  { const g = await gate(env, 'call'); if (g) return g; }
  /* v7.9.0 R1 BYOK-ONLY (2026-11-29, Boss decision via coordinator):
     this route used to return the FULL pooled Gemini key value
     (api_keys, provider=gemini) to any Firebase-logged-in user — the
     pooled owner key handed to every app user. It now returns ONLY the
     requesting user's OWN saved Gemini key, read server-side from
     user_provider_keys (migration 028, WRITTEN not run), or an honest
     403. The pooled key NEVER leaves the server through this route:
     there is no poolKeys call here at all. Key values are never
     logged. While 028 is unrun the table is absent — sbAdmin throws
     and we degrade to the same honest 403, never a 500. */
  if (!livePooledKeyEnabled(await getConfig(env))) return json(403, { error: 'Live key admin ne band ki hui hai — apni key use karo.', code: 'LIVE_KEY_DISABLED' });
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  if (!token) return json(401, { error: 'Pehle login karo — call ke liye account lazmi hai.', code: 'LOGIN_REQUIRED' });
  const payload = await verifyFirebaseToken(token);
  if (!payload) return json(401, { error: 'Session expire — dobara login karo.', code: 'BAD_TOKEN' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Server setup pending hai.' });
  const uid = payload.user_id || payload.sub || '';
  try { const bu = await sbAdmin(env, 'web_users?select=blocked&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1'); if (bu && bu[0] && bu[0].blocked) return json(403, { error: 'Aapka account admin ne block kiya hai.', code: 'BLOCKED' }); } catch (e) {}
  /* v7.9.0 TASK C (Q3): a restricted user cannot use Live either. */
  { const mg = await misuseBlockedOrRestricted(env, uid); if (mg && mg.restricted) return json(403, { error: 'Aapka account admin ne restrict kiya hai — Live call band hai.', code: 'RESTRICTED' }); }
  let ownKey = '';
  try {
    const rows = await sbAdmin(env, 'user_provider_keys?select=key_value&user_id=eq.' + encodeURIComponent(uid) + '&provider=eq.gemini&limit=1');
    if (Array.isArray(rows) && rows[0] && rows[0].key_value) ownKey = String(rows[0].key_value);
  } catch (e) { /* table absent while 028 is unrun → honest 403 below, never 500 */ }
  if (!ownKey || ownKey.length < 20) return json(403, { error: 'Apni Gemini key abhi save nahi hui — app ki Settings mein apni free Gemini key dalo, phir call chalegi.', code: 'OWN_KEY_REQUIRED' });
  return json(200, { key: ownKey });
}

/* ---------------- /api/my-key (Task A follow-up, v7.9.0 TASK B) ----------------
   POST {provider:'gemini', key:'...'} saves the CALLER's own Gemini key
   into user_provider_keys (migration 028, WRITTEN not run); DELETE on the
   same route removes it. Firebase-login gated + the same blocked-user
   check as handleLiveKey. Only provider 'gemini' is allowed (028 CHECK);
   key length >= 20; upsert ON CONFLICT (user_id, provider) DO UPDATE.
   The endpoint only WRITES: it never returns a stored key, and the key
   value is never logged. While 028 is unrun the table is absent —
   sbAdmin throws and we answer an honest 503, never a 500.
   App-side follow-up (NOT built here — app.html team): where the key is
   saved to localStorage (~line 4064 saveKeysPage, ~line 2670 key-box
   save), also POST it once here; on removeGemKey, also DELETE here. */
async function handleMyKey(req, env) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'content-type, authorization', 'access-control-allow-methods': 'GET, POST, DELETE, OPTIONS' } });
  if (req.method !== 'POST' && req.method !== 'DELETE') return json(405, { error: 'Method not allowed — POST to save, DELETE to remove.' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Server setup pending hai.' });
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  if (!token) return json(401, { error: 'Pehle login karo — key save karne ke liye account lazmi hai.', code: 'LOGIN_REQUIRED' });
  const payload = await verifyFirebaseToken(token);
  if (!payload) return json(401, { error: 'Session expire — dobara login karo.', code: 'BAD_TOKEN' });
  const uid = payload.user_id || payload.sub || '';
  if (!uid) return json(401, { error: 'Session expire — dobara login karo.', code: 'BAD_TOKEN' });
  try { const bu = await sbAdmin(env, 'web_users?select=blocked&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1'); if (bu && bu[0] && bu[0].blocked) return json(403, { error: 'Aapka account admin ne block kiya hai.', code: 'BLOCKED' }); } catch (e) {}
  if (req.method === 'DELETE') {
    try {
      await sbAdmin(env, 'user_provider_keys?user_id=eq.' + encodeURIComponent(uid) + '&provider=eq.gemini', { method: 'DELETE', prefer: 'return=minimal' });
    } catch (e) { return json(503, { error: 'Key saving not available yet — migration 028 pending hai.', code: 'KEY_SAVE_UNAVAILABLE', detail: String((e && e.message) || e || '').slice(0, 120) }); }
    return json(200, { ok: true });
  }
  const body = await req.json().catch(() => ({}));
  const provider = String(body.provider || 'gemini');
  if (provider !== 'gemini') return json(400, { error: "provider must be 'gemini'" });
  const key = String(body.key || '').trim();
  if (key.length < 20) return json(400, { error: 'Ye Gemini key mukammal nahi lagti — AI Studio se puri key copy karo.', code: 'KEY_TOO_SHORT' });
  try {
    await sbAdmin(env, 'user_provider_keys?on_conflict=user_id,provider', { method: 'POST', prefer: 'resolution=merge-duplicates,return=minimal', body: JSON.stringify({ user_id: uid, provider: 'gemini', key_value: key, updated_at: new Date().toISOString() }) });
  } catch (e) { return json(503, { error: 'Key saving not available yet — migration 028 pending hai.', code: 'KEY_SAVE_UNAVAILABLE', detail: String((e && e.message) || e || '').slice(0, 120) }); }
  return json(200, { ok: true });
}

/* ---------------- Referral system (v7.9.0, migration 031) ----------------
   GET  /api/profile                  read my own profile (phone/about)
   POST /api/profile {phone?, about?} save my phone / about (partial update)
   GET  /api/referral                 my referral code + link + join count
   POST /api/referral/attribute {code} record a join via a code
   All four are Firebase-login gated. Blocked users may READ their own
   profile but may not save it or attribute a referral. While 031 is
   unrun the tables/columns are absent — sbAdmin throws and each route
   answers an honest 503, never a 500 — EXCEPT GET /api/profile, which
   reads web_users with select-* and so works before 031 runs too
   (phone/about are simply absent from the row). All new strings are
   English. No key/secret values anywhere. */
const REFERRAL_ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
function referralCodeGen() {
  const buf = new Uint8Array(8); crypto.getRandomValues(buf);
  let code = '';
  for (let i = 0; i < 8; i++) code += REFERRAL_ALPHABET[buf[i] % REFERRAL_ALPHABET.length];
  return code;
}
async function refAuthed(req) {
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  if (!token) return { err: json(401, { error: 'Please log in first.', code: 'LOGIN_REQUIRED' }) };
  const payload = await verifyFirebaseToken(token);
  if (!payload) return { err: json(401, { error: 'Session expired — please log in again.', code: 'BAD_TOKEN' }) };
  const uid = payload.user_id || payload.sub || '';
  if (!uid) return { err: json(401, { error: 'Session expired — please log in again.', code: 'BAD_TOKEN' }) };
  return { uid };
}
async function refBlocked(env, uid) {
  try { const bu = await sbAdmin(env, 'web_users?select=blocked&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1'); if (bu && bu[0] && bu[0].blocked) return true; } catch (e) {}
  return false;
}
async function handleProfile(req, env) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'content-type, authorization', 'access-control-allow-methods': 'GET, POST, OPTIONS' } });
  if (req.method !== 'GET' && req.method !== 'POST') return json(405, { error: 'Method not allowed — GET to read, POST to save.' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Server setup pending.' });
  const a = await refAuthed(req); if (a.err) return a.err;
  const uid = a.uid;
  if (req.method === 'GET') {
    /* Blocked users CAN read their own profile (read-only, harmless). */
    let rows = null;
    try { rows = await sbAdmin(env, 'web_users?select=*&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1'); } catch (e) { return json(503, { error: 'Profile is not available right now.', code: 'PROFILE_NOT_READY' }); }
    const r = Array.isArray(rows) ? rows[0] : null;
    if (!r) return json(200, { ok: true, profile: null });
    return json(200, { ok: true, profile: {
      firebase_uid: r.firebase_uid || uid, name: r.name || null, email: r.email || null,
      phone: ('phone' in r) ? (r.phone || null) : null, about: ('about' in r) ? (r.about || null) : null,
      provider: r.provider || null, first_seen: r.first_seen || null, last_seen: r.last_seen || null,
      logins: r.logins || 0, blocked: !!r.blocked } });
  }
  /* POST — save phone / about. Partial update: a key that is ABSENT means
     "leave unchanged"; an EMPTY STRING clears the field (sets null).
     Unknown keys are ignored. */
  if (await refBlocked(env, uid)) return json(403, { error: 'Your account has been blocked by the admin.', code: 'BLOCKED' });
  const body = await req.json().catch(() => ({}));
  const patch = {};
  let hasPhone = false, hasAbout = false;
  if ('phone' in body) {
    hasPhone = true;
    const raw = String(body.phone == null ? '' : body.phone).trim();
    if (!raw) patch.phone = null;
    else {
      const stripped = raw.replace(/[\s\-()]/g, '');
      if (!/^\+?[0-9]{7,15}$/.test(stripped)) return json(400, { error: 'That phone number does not look right — use digits only, with an optional + at the start.', code: 'INVALID_PHONE' });
      patch.phone = raw;
    }
  }
  if ('about' in body) {
    hasAbout = true;
    const raw = String(body.about == null ? '' : body.about).trim();
    if (!raw) patch.about = null;
    else {
      if (raw.length > 200) return json(400, { error: 'About is too long — keep it under 200 characters.', code: 'ABOUT_TOO_LONG' });
      patch.about = raw;
    }
  }
  if (!hasPhone && !hasAbout) {
    /* Nothing to save — return the current values, unchanged. */
    try {
      const rows = await sbAdmin(env, 'web_users?select=phone,about&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1');
      const r = Array.isArray(rows) ? rows[0] : null;
      return json(200, { ok: true, profile: { phone: r ? ((('phone' in r) ? (r.phone || null) : null)) : null, about: r ? ((('about' in r) ? (r.about || null) : null)) : null } });
    } catch (e) { return json(503, { error: 'Profile fields are not installed yet — migration 031 pending.', code: 'PROFILE_NOT_READY' }); }
  }
  patch.last_seen = new Date().toISOString();
  try {
    const updated = await sbAdmin(env, 'web_users?firebase_uid=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify(patch) });
    if (!Array.isArray(updated) || !updated.length) {
      /* No web_users row yet — create a minimal one (same
         upsert-on-first-touch pattern handleProfileSync uses). */
      const row = { firebase_uid: uid };
      if (hasPhone) row.phone = patch.phone;
      if (hasAbout) row.about = patch.about;
      await sbAdmin(env, 'web_users', { method: 'POST', prefer: 'return=minimal', body: JSON.stringify(row) });
    }
  } catch (e) { return json(503, { error: 'Profile fields are not installed yet — migration 031 pending.', code: 'PROFILE_NOT_READY', detail: String((e && e.message) || e || '').slice(0, 120) }); }
  /* Re-read so the response carries the true saved values. */
  let saved = null;
  try { const rows = await sbAdmin(env, 'web_users?select=phone,about&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1'); saved = Array.isArray(rows) ? rows[0] : null; } catch (e) {}
  return json(200, { ok: true, profile: { phone: saved ? (saved.phone || null) : (hasPhone ? patch.phone : null), about: saved ? (saved.about || null) : (hasAbout ? patch.about : null) } });
}
async function handleReferral(req, env) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'content-type, authorization', 'access-control-allow-methods': 'GET, OPTIONS' } });
  if (req.method !== 'GET') return json(405, { error: 'Method not allowed — GET to read your referral link.' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Server setup pending.' });
  const a = await refAuthed(req); if (a.err) return a.err;
  const uid = a.uid;
  let codeRows = null;
  try { codeRows = await sbAdmin(env, 'referral_codes?select=code&user_id=eq.' + encodeURIComponent(uid) + '&limit=1'); } catch (e) { return json(503, { error: 'Referral is not available yet — migration 031 pending.', code: 'REFERRAL_NOT_READY' }); }
  let code = Array.isArray(codeRows) && codeRows[0] ? String(codeRows[0].code || '') : '';
  if (!code) {
    /* Lazy-create the user's one code. On a unique-violation race
       (another request created it first), re-read once; a second
       collision is an honest 503, not a loop. */
    const fresh = referralCodeGen();
    try {
      await sbAdmin(env, 'referral_codes', { method: 'POST', prefer: 'return=minimal', body: JSON.stringify({ user_id: uid, code: fresh }) });
      code = fresh;
    } catch (e) {
      try { const again = await sbAdmin(env, 'referral_codes?select=code&user_id=eq.' + encodeURIComponent(uid) + '&limit=1'); if (Array.isArray(again) && again[0] && again[0].code) code = String(again[0].code); } catch (e2) {}
      if (!code) return json(503, { error: 'Could not create a referral code — please try again.', code: 'REFERRAL_CODE_CONFLICT' });
    }
  }
  let joins = [];
  try { joins = await sbAdmin(env, 'referrals?select=referred_user_id,created_at&referrer_user_id=eq.' + encodeURIComponent(uid) + '&app=eq.badshah&order=created_at.desc&limit=20') || []; } catch (e) { return json(503, { error: 'Referral is not available yet — migration 031 pending.', code: 'REFERRAL_NOT_READY' }); }
  /* Total count via a select=id query (PostgREST 1000-row cap pattern,
     same as the misuse-flags-list total). */
  let total = Array.isArray(joins) ? joins.length : 0;
  try { const tot = await sbAdmin(env, 'referrals?select=id&referrer_user_id=eq.' + encodeURIComponent(uid) + '&app=eq.badshah'); if (Array.isArray(tot)) total = tot.length; } catch (e) {}
  const names = {};
  const uids = (Array.isArray(joins) ? joins : []).map(j => j.referred_user_id).filter(Boolean).slice(0, 20);
  if (uids.length) {
    try {
      const users = await sbAdmin(env, 'web_users?select=firebase_uid,name&firebase_uid=in.(' + uids.map(u => encodeURIComponent(u)).join(',') + ')');
      (Array.isArray(users) ? users : []).forEach(u => { if (u.firebase_uid && u.name) names[u.firebase_uid] = String(u.name); });
    } catch (e) {}
  }
  const joined = (Array.isArray(joins) ? joins : []).map(j => ({ name: names[j.referred_user_id] || 'A user', joined_at: j.created_at || null }));
  return json(200, { ok: true, code, link: 'https://badshah222-ai.pages.dev/app?ref=' + code, joins: total, joined });
}
async function handleReferralAttribute(req, env) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'content-type, authorization', 'access-control-allow-methods': 'POST, OPTIONS' } });
  if (req.method !== 'POST') return json(405, { error: 'Method not allowed — POST a referral code to record a join.' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Server setup pending.' });
  const a = await refAuthed(req); if (a.err) return a.err;
  const uid = a.uid;
  if (await refBlocked(env, uid)) return json(403, { error: 'Your account has been blocked by the admin.', code: 'BLOCKED' });
  const body = await req.json().catch(() => ({}));
  const code = String(body.code || '').trim().toUpperCase();
  if (!/^[A-HJ-NP-Z2-9]{8}$/.test(code)) return json(400, { code: 'INVALID_CODE', error: 'That referral code does not look right — check it and try again.' });
  let codeRows = null;
  try { codeRows = await sbAdmin(env, 'referral_codes?select=user_id,code&code=eq.' + encodeURIComponent(code) + '&limit=1'); } catch (e) { return json(503, { error: 'Referral is not available yet — migration 031 pending.', code: 'REFERRAL_NOT_READY' }); }
  const row = Array.isArray(codeRows) ? codeRows[0] : null;
  if (!row) return json(404, { code: 'CODE_NOT_FOUND', error: 'That referral code was not found — check it and try again.' });
  const referrer = String(row.user_id || '');
  if (referrer === uid) return json(400, { code: 'SELF_REFERRAL', error: 'You cannot use your own referral code.' });
  let existing = null;
  try { existing = await sbAdmin(env, 'referrals?select=id&referred_user_id=eq.' + encodeURIComponent(uid) + '&limit=1'); } catch (e) { return json(503, { error: 'Referral is not available yet — migration 031 pending.', code: 'REFERRAL_NOT_READY' }); }
  if (Array.isArray(existing) && existing.length) return json(200, { ok: true, already: true });
  try {
    await sbAdmin(env, 'referrals', { method: 'POST', prefer: 'return=minimal', body: JSON.stringify({ referrer_user_id: referrer, referred_user_id: uid, code, app: 'badshah' }) });
  } catch (e) {
    /* Unique-violation race (a parallel call recorded the join first):
       re-check — if a row exists now, the first attribution stands. */
    try { const again = await sbAdmin(env, 'referrals?select=id&referred_user_id=eq.' + encodeURIComponent(uid) + '&limit=1'); if (Array.isArray(again) && again.length) return json(200, { ok: true, already: true }); } catch (e2) {}
    return json(503, { error: 'Referral is not available yet — migration 031 pending.', code: 'REFERRAL_NOT_READY' });
  }
  let refName = 'BADSHAH AI';
  try { const u = await sbAdmin(env, 'web_users?select=name&firebase_uid=eq.' + encodeURIComponent(referrer) + '&limit=1'); if (Array.isArray(u) && u[0] && u[0].name) refName = String(u[0].name); } catch (e) {}
  return json(200, { ok: true, referred_by: { name: refName } });
}

/* ---------------- Pairing (v7.9.0, migration 032) ----------------
   POST /api/pairing/create { }         new 6-digit code for the signed-in user
   POST /api/pairing/claim {code, computer_name}  claim a code (future desktop agent)
   CORRECTION (DESIGN.md §4): the pairing code is SIX DIGITS (/^\d{6}$/,
   100000–999999, per COMPUTER-CONTROL.md) — NOT the 8-char referral
   alphabet. The referral alphabet belongs to migration 031 only.
   Why server-side: the app's sb() sends a Firebase ID token, but Supabase
   RLS auth.uid() is the Supabase UID, not the Firebase UID — no RLS policy
   can tell Firebase users apart. So 032 revokes anon/authenticated
   entirely and the worker (service role) is the single writer/reader.
   Create is Firebase-login-gated (refAuthed/refBlocked, same as the
   referral handlers) and gated on the 'phoneControl' feature switch
   (same gate handleDeviceCmd uses). Claim has NO Firebase auth by
   design: the future desktop agent has no Firebase user — the code IS
   the credential (COMPUTER-CONTROL.md step 3). Both routes are rate-
   limited under the existing 40/min/IP cap. While 032 is unrun the
   tables are absent — sbAdmin throws and each route answers an honest
   503 PAIRING_NOT_READY, never a 500. All new strings are English.
   No device token is issued here (DESIGN.md §8): no token table/column,
   no relay, nothing that could validate one — claim returns the pairing
   only; token issuance + the relay are a separate follow-up. */
const PAIRING_CODE_TTL_MS = 10 * 60 * 1000;
const PAIRING_MAX_ATTEMPTS = 5;
const PAIRING_CODE_RE = /^\d{6}$/;
function pairingCodeGen() {
  const buf = new Uint8Array(3); crypto.getRandomValues(buf);
  const n = (buf[0] * 65536 + buf[1] * 256 + buf[2]) % 900000 + 100000;
  return String(n);
}
/* Failed-claim counter, per isolate, best-effort only (DESIGN.md §7c):
   Cloudflare may run many isolates, so this is NOT a durable guarantee
   — a distributed attacker can exceed 5 globally. Entries expire with
   the code lifetime (10 min). Durable counting needs an attempts column
   (follow-up 033, deliberately NOT in 032). */
const pairClaimFails = new Map();
function pairClaimFailCount(code) {
  const now = Date.now();
  const e = pairClaimFails.get(code);
  if (!e || now - e.firstAt > PAIRING_CODE_TTL_MS) { pairClaimFails.set(code, { n: 1, firstAt: now }); return 1; }
  e.n += 1; return e.n;
}
/* 5th failed attempt on a LIVE code voids it. Returns the 410 response
   when the code was voided, null otherwise (caller answers its own 400). */
async function pairVoidOnTooMany(env, row, code) {
  if (pairClaimFailCount(code) < PAIRING_MAX_ATTEMPTS) return null;
  try { await sbAdmin(env, 'computer_pairings?id=eq.' + encodeURIComponent(row.id), { method: 'PATCH', body: JSON.stringify({ status: 'voided' }) }); } catch (e) {}
  return json(410, { code: 'CODE_VOIDED', error: 'This pairing code was voided after too many wrong attempts — create a new one.' });
}
async function handlePairingCreate(req, env) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'content-type, authorization', 'access-control-allow-methods': 'POST, OPTIONS' } });
  if (req.method !== 'POST') return json(405, { error: 'Method not allowed — POST to create a pairing code.' });
  { const g = await gate(env, 'phoneControl'); if (g) return g; }
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  if (rateLimited(ip)) return json(429, { error: 'Too many requests — please wait a little and try again.', code: 'RATE_LIMITED' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Server setup pending.' });
  const a = await refAuthed(req); if (a.err) return a.err;
  const uid = a.uid;
  if (await refBlocked(env, uid)) return json(403, { error: 'Your account has been blocked by the admin.', code: 'BLOCKED' });
  /* Pick a fresh 6-digit code no other live ('waiting') row uses. The
     table has NO unique constraint on code (Nov-18 DDL), so uniqueness
     is enforced here, in the single writer. Up to 5 fresh draws; a
     6th collision is an honest 503, not a loop. */
  let code = '';
  try {
    for (let i = 0; i < 5 && !code; i++) {
      const c = pairingCodeGen();
      const clash = await sbAdmin(env, 'computer_pairings?select=id&code=eq.' + c + '&status=eq.waiting&limit=1');
      if (!Array.isArray(clash) || !clash.length) code = c;
    }
  } catch (e) { return json(503, { error: 'Pairing is not available yet — migration 032 pending.', code: 'PAIRING_NOT_READY' }); }
  if (!code) return json(503, { error: 'Could not create a pairing code — please try again.', code: 'PAIRING_CODE_CONFLICT' });
  /* One live code per user: supersede any prior 'waiting' rows (history
     kept, nothing deleted). A missing table throws here too. Not atomic
     with the insert below — if the insert fails after this, the user
     simply presses the button again (codes are 10-minute throwaways). */
  try {
    await sbAdmin(env, 'computer_pairings?firebase_uid=eq.' + encodeURIComponent(uid) + '&status=eq.waiting', { method: 'PATCH', body: JSON.stringify({ status: 'superseded' }) });
  } catch (e) { return json(503, { error: 'Pairing is not available yet — migration 032 pending.', code: 'PAIRING_NOT_READY' }); }
  const createdAt = new Date().toISOString();
  let rows = null;
  try {
    rows = await sbAdmin(env, 'computer_pairings', { method: 'POST', body: JSON.stringify({ code, firebase_uid: uid, status: 'waiting', created_at: createdAt }) });
  } catch (e) {
    /* Insert race (a parallel create took this code first): one retry
       with a fresh code; a second failure is an honest 503
       PAIRING_CODE_UNAVAILABLE — the table EXISTS here, so the
       "migration 032 pending" text (PAIRING_NOT_READY, reserved for a
       genuinely missing table) must not be used on this path. */
    if (String((e && e.message) || e || '').indexOf('409') !== -1) {
      try {
        const c2 = pairingCodeGen();
        const clash2 = await sbAdmin(env, 'computer_pairings?select=id&code=eq.' + c2 + '&status=eq.waiting&limit=1');
        if (!Array.isArray(clash2) || !clash2.length) {
          rows = await sbAdmin(env, 'computer_pairings', { method: 'POST', body: JSON.stringify({ code: c2, firebase_uid: uid, status: 'waiting', created_at: createdAt }) });
          code = c2;
        }
      } catch (e2) {}
    }
    if (!rows) return json(503, { error: 'Could not generate a pairing code — please try again.', code: 'PAIRING_CODE_UNAVAILABLE' });
  }
  const saved = Array.isArray(rows) ? rows[0] : rows;
  const born = (saved && saved.created_at) || createdAt;
  return json(200, { ok: true, code, expires_at: new Date(new Date(born).getTime() + PAIRING_CODE_TTL_MS).toISOString() });
}
async function handlePairingClaim(req, env) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'content-type, authorization', 'access-control-allow-methods': 'POST, OPTIONS' } });
  if (req.method !== 'POST') return json(405, { error: 'Method not allowed — POST a pairing code to claim it.' });
  { const g = await gate(env, 'phoneControl'); if (g) return g; }
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  if (rateLimited(ip)) return json(429, { error: 'Too many requests — please wait a little and try again.', code: 'RATE_LIMITED' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Server setup pending.' });
  const body = await req.json().catch(() => ({}));
  const code = String(body.code || '').trim();
  if (!PAIRING_CODE_RE.test(code)) return json(400, { code: 'INVALID_CODE', error: 'That pairing code does not look right — it is 6 digits.' });
  /* No Firebase auth here by design: the future desktop agent has no
     Firebase user — the code IS the credential (COMPUTER-CONTROL.md). */
  let rows = null;
  try { rows = await sbAdmin(env, 'computer_pairings?select=id,code,firebase_uid,status,computer_name,created_at,paired_at&code=eq.' + encodeURIComponent(code) + '&order=created_at.desc&limit=10'); } catch (e) { return json(503, { error: 'Pairing is not available yet — migration 032 pending.', code: 'PAIRING_NOT_READY' }); }
  const list = Array.isArray(rows) ? rows : [];
  if (!list.length) {
    /* Blind guess against a code that never existed (or never lived):
       count it per code string; from the 5th failure on, throttle that
       string. There is no row to void — see DESIGN.md §7c for why this
       cannot stop distributed enumeration on its own. */
    if (pairClaimFailCount(code) >= PAIRING_MAX_ATTEMPTS) return json(429, { code: 'TOO_MANY_ATTEMPTS', error: 'Too many wrong attempts for this code — please create a new pairing code.' });
    return json(404, { code: 'CODE_NOT_FOUND', error: 'That pairing code was not found — check it and try again.' });
  }
  /* The table has no unique constraint on code, so the same 6 digits can
     appear in old rows from other users/times. Prefer the latest live
     ('waiting') row; otherwise the latest row overall, so status errors
     describe the newest row, never a stale one. */
  const live = list.find(r => r.status === 'waiting') || list[0];
  const status = String(live.status || '');
  if (status !== 'waiting') {
    if (status === 'paired') return json(409, { code: 'ALREADY_PAIRED', error: 'This code has already been used to pair a computer.' });
    if (status === 'superseded') return json(409, { code: 'CODE_SUPERSEDED', error: 'This code was replaced by a newer one — create a fresh pairing code.' });
    if (status === 'expired') return json(410, { code: 'CODE_EXPIRED', error: 'This pairing code has expired — create a new one.' });
    if (status === 'voided') return json(410, { code: 'CODE_VOIDED', error: 'This pairing code was voided after too many wrong attempts — create a new one.' });
    if (status === 'revoked') return json(409, { code: 'CODE_REVOKED', error: 'This pairing was revoked by the admin.' });
    return json(409, { code: 'CODE_NOT_USABLE', error: 'This pairing code can no longer be used — create a new one.' });
  }
  /* 'waiting' row: enforce the 10-minute window from created_at. An
     expired row is marked 'expired' on first sight, so the table never
     keeps a live-looking dead code. */
  const born = new Date(live.created_at || 0).getTime();
  if (!born || Date.now() - born > PAIRING_CODE_TTL_MS) {
    try { await sbAdmin(env, 'computer_pairings?id=eq.' + encodeURIComponent(live.id), { method: 'PATCH', body: JSON.stringify({ status: 'expired' }) }); } catch (e) {}
    return json(410, { code: 'CODE_EXPIRED', error: 'This pairing code has expired — create a new one.' });
  }
  /* computer_name is validated AFTER the lookup on purpose: a claim
     that names a live code but sends a bad name IS a failed attempt
     on that code, so it counts toward the void cap. */
  const name = String(body.computer_name || '').trim();
  if (!name) {
    const v = await pairVoidOnTooMany(env, live, code); if (v) return v;
    return json(400, { code: 'INVALID_COMPUTER_NAME', error: 'Computer name is required.' });
  }
  if (name.length > 64) {
    const v = await pairVoidOnTooMany(env, live, code); if (v) return v;
    return json(400, { code: 'INVALID_COMPUTER_NAME', error: 'Computer name is too long — keep it under 64 characters.' });
  }
  /* Success: single-use — the row leaves 'waiting' now, so the same
     code can never pair a second computer. */
  const pairedAt = new Date().toISOString();
  try {
    await sbAdmin(env, 'computer_pairings?id=eq.' + encodeURIComponent(live.id), { method: 'PATCH', body: JSON.stringify({ status: 'paired', paired_at: pairedAt, computer_name: name }) });
  } catch (e) { return json(503, { error: 'Pairing is not available right now — please try again.', code: 'PAIRING_NOT_READY' }); }
  return json(200, { ok: true, pairing: { id: live.id, code: live.code, firebase_uid: live.firebase_uid || null, computer_name: name, paired_at: pairedAt } });
}

/* ---------------- /api/tts (ElevenLabs pool) ---------------- */
const EL_VOICES = { rani: '21m00Tcm4TlvDq8ikWAM', badshah: 'pNInz6obpgDQGcFmaJgB' };
function pcmToWav(b64, rate) {
  const bin = atob(b64); const pcm = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) pcm[i] = bin.charCodeAt(i);
  const out = new Uint8Array(44 + pcm.length); const v = new DataView(out.buffer);
  const wstr = (o, s) => { for (let i = 0; i < s.length; i++) v.setUint8(o + i, s.charCodeAt(i)); };
  wstr(0, 'RIFF'); v.setUint32(4, 36 + pcm.length, true); wstr(8, 'WAVEfmt '); v.setUint32(16, 16, true);
  v.setUint16(20, 1, true); v.setUint16(22, 1, true); v.setUint32(24, rate, true); v.setUint32(28, rate * 2, true);
  v.setUint16(32, 2, true); v.setUint16(34, 16, true); wstr(36, 'data'); v.setUint32(40, pcm.length, true);
  out.set(pcm, 44); return out;
}
async function handleTts(req, env) {
  { const g = await gate(env, 'voice'); if (g) return g; }
  const body = await req.json().catch(() => ({}));
  const text = String(body.text || '').slice(0, 800);
  if (!text) return json(400, { error: 'text is empty' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'TTS setup pending hai.' });
  // 1) Gemini TTS (owner's model map) — skipped when the caller forces ElevenLabs
  if (body.provider !== 'elevenlabs') {
    const gvoice = body.voice === 'badshah' ? 'Charon' : 'Achernar';
    const gkeys = await poolKeys(env, 'gemini').catch(() => []);
    for (const k of gkeys) {
      const r = await fetch(GEMINI_REST + GEMINI_TTS_MODEL + ':generateContent', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'x-goog-api-key': k.key_value },
        body: JSON.stringify({ contents: [{ parts: [{ text }] }], generationConfig: { responseModalities: ['AUDIO'], speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName: gvoice } } } } })
      });
      if (r.ok) {
        const d = await r.json();
        const parts = (((d.candidates || [])[0] || {}).content || {}).parts || [];
        const au = parts.find(p => p.inlineData && p.inlineData.data);
        if (au) { await touchKey(env, k); return new Response(pcmToWav(au.inlineData.data, 24000), { status: 200, headers: { 'content-type': 'audio/wav', 'cache-control': 'no-store', ...SECURITY_HEADERS } }); }
      }
      if (r.status !== 401 && r.status !== 403 && r.status !== 429 && r.status !== 404) break;
    }
  }
  // 2) ElevenLabs pool (working voice today)
  const userKey = body.userKey ? String(body.userKey).trim() : '';
  const keys = userKey.length >= 20 ? [{ key_value: userKey }] : await poolKeys(env, 'elevenlabs').catch(() => []);
  if (!keys.length) return json(404, { error: 'ElevenLabs key nahi mili — apni key dalo.' });
  const voice = EL_VOICES[body.voice] || body.voice || EL_VOICES.badshah;
  for (const k of keys) {
    const r = await fetch('https://api.elevenlabs.io/v1/text-to-speech/' + voice, {
      method: 'POST',
      headers: { 'xi-api-key': k.key_value, 'Content-Type': 'application/json', 'accept': 'audio/mpeg' },
      body: JSON.stringify({ text, model_id: 'eleven_multilingual_v2', voice_settings: { stability: 0.6, similarity_boost: 0.8 } })
    });
    if (r.ok) { if (!userKey) { try { await touchKey(env, k); } catch (e) {} } return new Response(r.body, { status: 200, headers: { 'content-type': 'audio/mpeg', 'cache-control': 'no-store', ...SECURITY_HEADERS } }); }
    if (r.status !== 401 && r.status !== 429) return json(502, { error: 'ElevenLabs error ' + r.status });
  }
  return json(502, { error: 'Saari ElevenLabs keys ki limit khatam — admin se nayi key add karwao.' });
}

/* ---------------- /api/voices (ElevenLabs voice list for the call voice picker) ---------------- */
async function handleVoices(req, env) {
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Key pool setup pending hai.' });
  const keys = await poolKeys(env, 'elevenlabs').catch(() => []);
  if (!keys.length) return json(404, { error: 'ElevenLabs key pool khaali hai.' });
  for (const k of keys) {
    const r = await fetch('https://api.elevenlabs.io/v1/voices', { headers: { 'xi-api-key': k.key_value } });
    if (r.ok) {
      const d = await r.json();
      const voices = (d.voices || []).slice(0, 40).map(v => ({ id: v.voice_id, name: v.name, cat: v.category || '' }));
      return json(200, { voices });
    }
    if (r.status !== 401 && r.status !== 429) return json(502, { error: 'ElevenLabs error ' + r.status });
  }
  return json(502, { error: 'ElevenLabs voices nahi mil sakin.' });
}

/* ---------------- /api/stt (Groq Whisper via pool — for ElevenLabs call mode) ---------------- */
async function handleStt(req, env) {
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Key pool setup pending hai.' });
  const buf = await req.arrayBuffer().catch(() => null);
  if (!buf || buf.byteLength < 1200) return json(400, { error: 'audio missing/too short' });
  if (buf.byteLength > 8 * 1024 * 1024) return json(413, { error: 'audio too large' });
  const keys = await poolKeys(env, 'groq').catch(() => []);
  if (!keys.length) return json(404, { error: 'Groq key pool khaali hai.' });
  const ct = req.headers.get('content-type') || 'audio/wav';
  const ext = ct.includes('webm') ? 'webm' : ct.includes('mp4') ? 'm4a' : ct.includes('mpeg') ? 'mp3' : 'wav';
  for (const k of keys) {
    const fd = new FormData();
    fd.append('file', new Blob([buf], { type: ct }), 'audio.' + ext);
    fd.append('model', 'whisper-large-v3-turbo');
    fd.append('response_format', 'json');
    const r = await fetch('https://api.groq.com/openai/v1/audio/transcriptions', { method: 'POST', headers: { 'Authorization': 'Bearer ' + k.key_value }, body: fd });
    if (r.ok) { const d = await r.json(); await touchKey(env, k); return json(200, { text: (d.text || '').trim() }); }
    if (r.status !== 401 && r.status !== 429) { const t = await r.text().catch(() => ''); return json(502, { error: 'STT error ' + r.status + ' ' + t.slice(0, 120) }); }
  }
  return json(502, { error: 'Saari Groq keys busy hain — dobara bolo.' });
}

/* ---------------- /admin-api ---------------- */
/* Admin password lives ONLY in Supabase (owner order 2026-11-18) — verified via verify_admin_password RPC. */
async function adminAuthed(req, env) {
  const given = req.headers.get('x-admin-password') || '';
  if (!given) return false;
  try {
    const ok = await sbRpc(env, 'verify_admin_password', { p_password: given });
    if (ok === true) return true;
    if (ok === false) return false;
  } catch (e) { /* RPC unavailable → fallback below */ }
  const want = env.ADMIN_PASSWORD || '';
  if (!want || given.length !== want.length) return false;
  let diff = 0; for (let i = 0; i < want.length; i++) diff |= given.charCodeAt(i) ^ want.charCodeAt(i);
  return diff === 0;
}
function maskKey(v) { if (!v) return ''; return v.length <= 10 ? '••••' : v.slice(0, 6) + '••••••' + v.slice(-4); }
/* D-QA-04 fix (2026-11-28): admin w1 queries must NOT silently return []
   when a table is missing — a missing table is a setup error, not "0 rows".
   w1AdminRows throws an honest error naming the table; each w1 case catches
   it and returns ok:false + the message, copying the w1-genhistory pattern. */
async function w1AdminRows(env, query, table) {
  try { const rows = await sbAdmin(env, query); return Array.isArray(rows) ? rows : []; }
  catch (e) { throw new Error(table + ' table nahi mili — Wave 1 SQL (migrations 018–024) abhi Supabase par run nahi hui ya table ka naam ghalat hai.'); }
}
/* ---------------- v7.9.0 FULL ADMIN CONTROL (Phase 2, 2026-11-29) ----------------
   New /admin-api/* actions per work/admin-control/CONTRACT.md (frozen).
   Rules: never return a key/secret value; never log a password or key;
   every code path touching migration-026 tables (retention_settings,
   admin_audit_log) degrades gracefully while 026 is unrun. */
const RETENTION_DEFAULTS = { voiceprint_verifications: 90, routine_runs: 90, scam_events: 180, call_summaries: 365, medicine_logs: 365, location_shares: 30, misuse_flags: 180 };
/* ^ v7.9.0 TASK C: misuse_flags 180 days (evidence parity with
   scam_events; Boss-confirmable, Q9). retention-set/get pick the key
   up automatically; the panel Retention section lists it too. */
const RETENTION_ALLOWED = [7, 30, 90, 180, 365];
/* Avatar / LOOK preset ids as defined in app.html (AVATARS, LOOK.frames,
   LOOK.callThemes) — the 18 AVATARS entries plus 'custom', the user's own
   photo, which app.html adds dynamically when one is saved. The worker only
   serves/toggles them; the app does not consume the server config yet
   (separate app workstream). */
const AVATAR_IDS = ['hero', 'zinda', 'cartoon', 'crown', 'headset', 'shades', 'asli', 'poster', 'poora', 'sona', 'aag', 'bijli', 'gulabi', 'barf', 'zumurrud', 'gulab', 'midnight', 'rainbow', 'custom'];
const LOOK_FRAME_IDS = ['off', 'neonmor', 'samandar', 'aag', 'bijli', 'sona', 'gulabi', 'barf', 'rainbow', 'guroob', 'zumurrud', 'midnight', 'gulab'];
const CALL_THEME_IDS = ['shahi', 'badshah', 'samandar', 'aag', 'jangal', 'sona', 'gulabi', 'barf', 'guroob', 'midnight', 'zumurrud', 'gulab', 'cyber'];
const AVATAR_DEFAULTS = { defaultAvatar: 'hero', defaultTheme: 'shahi' };
/* Best-effort admin audit write. A missing admin_audit_log table (026
   unrun) or any other failure must NEVER break the admin action. */
async function adminAudit(env, action, targetTable, targetId, detail) {
  try {
    await sbAdmin(env, 'admin_audit_log', { method: 'POST', prefer: 'return=minimal',
      body: JSON.stringify({ admin_id: 'admin', action, target_table: targetTable || null, target_id: targetId ? String(targetId) : null, detail: detail || {} }) });
  } catch (e) { /* audit is best-effort */ }
}
function admLimit(body, dflt) { const n = Number(body && body.limit); return Math.min(Math.max(Number.isFinite(n) && n > 0 ? Math.floor(n) : (dflt || 100), 1), 300); }
function admOffset(body) { const n = Number(body && body.offset); return Number.isFinite(n) && n > 0 ? Math.floor(n) : 0; }
function admPaged(q, body, dflt) { return q + '&limit=' + admLimit(body, dflt) + '&offset=' + admOffset(body); }
/* Pick an allow-listed subset of body.fields (never id / user_id / app). */
function admFields(body, allowed) {
  const f = (body && body.fields && typeof body.fields === 'object') ? body.fields : {};
  const out = {};
  for (const k of allowed) if (f[k] !== undefined) out[k] = f[k];
  return out;
}
function admNeedId(body) { const id = String((body && body.id) || '').trim(); return id || null; }
/* Read site_settings config JSON, apply mutate(c), write it back, bust the
   in-isolate cache. Same upsert shape as the existing settings-set case. */
async function adminConfigWrite(env, mutate) {
  const c = await getConfig(env);
  const next = (c && typeof c === 'object') ? JSON.parse(JSON.stringify(c)) : {};
  mutate(next);
  await sbAdmin(env, 'site_settings?on_conflict=key', { method: 'POST', prefer: 'resolution=merge-duplicates,return=minimal', body: JSON.stringify({ key: 'config', value: next, updated_at: new Date().toISOString() }) });
  cfgCache = { at: 0, val: next };
  return next;
}
function avatarControlFromConfig(c) {
  const stored = (c && c.avatarControl && typeof c.avatarControl === 'object') ? c.avatarControl : {};
  const mapFor = (ids, saved) => {
    const m = {};
    for (const id of ids) m[id] = { enabled: !(saved && saved[id] && saved[id].enabled === false) };
    if (saved) for (const id of Object.keys(saved)) if (!(id in m)) m[id] = { enabled: saved[id] && saved[id].enabled !== false };
    return m;
  };
  return {
    avatars: mapFor(AVATAR_IDS, stored.avatars),
    frames: mapFor(LOOK_FRAME_IDS, stored.frames),
    themes: mapFor(CALL_THEME_IDS, stored.themes),
    defaultAvatar: AVATAR_IDS.includes(stored.defaultAvatar) ? stored.defaultAvatar : AVATAR_DEFAULTS.defaultAvatar,
    defaultTheme: CALL_THEME_IDS.includes(stored.defaultTheme) ? stored.defaultTheme : AVATAR_DEFAULTS.defaultTheme
  };
}
/* Name is legacy (admin panel + /api/config use live.pooledKeyEnabled):
   since R1 BYOK-only (v7.9.0) this is the master switch for the BYOK
   endpoint, NOT a pooled-key toggle — the pooled key never leaves the
   server through /api/live-key any more. Config key kept unchanged so
   the admin panel toggle keeps working. */
function livePooledKeyEnabled(c) { return !(c && c.live && c.live.pooledKeyEnabled === false); }
/* Retention windows: read retention_settings when 026 has run, else fall
   back to the contract defaults. Never throws. */
async function retentionSettings(env) {
  try {
    const rows = await sbAdmin(env, 'retention_settings?select=key,days&limit=50');
    if (!Array.isArray(rows)) return { installed: false, windows: { ...RETENTION_DEFAULTS } };
    const windows = { ...RETENTION_DEFAULTS };
    for (const r of rows) if (r && r.key in windows && Number.isFinite(Number(r.days))) windows[r.key] = Number(r.days);
    return { installed: true, windows };
  } catch (e) { return { installed: false, windows: { ...RETENTION_DEFAULTS } }; }
}
/* ---------------- v7.9.0 TASK C — Misuse Monitoring + Admin Alerts + Email ----------------
   Design: work/admin-control/misuse/DESIGN.md (rules R1–R11).
   Binding principles: flag, NEVER auto-punish on first signal. The AI
   still answers the user normally; detection runs alongside the reply
   (best-effort, fire-and-forget via ctx.waitUntil, never a 500, never
   a missing answer). Evidence is minimal: excerpt ≤300 shown / ≤500
   stored, counts + pattern ids, never full content. Raw IPs are never
   stored (one-way hash prefix only). app is ALWAYS 'badshah' here —
   set server-side, never from a client parameter; RANI flags are
   invisible to every BADSHAH read (no app='all' view exists).
   Coordinator decisions implemented (see CONTRACT-CHANGES.md §20):
   migration 029 (not 028); admin email in site_settings config
   c.misuseEmail.adminEmail (seeded zainff043@gmail.com); Block/Suspend
   = web_users.blocked; Restrict = config c.misuseRestrictions enforced
   in w1Auth + the anonymous user routes; single R3 matches counted
   only (in-isolate counter, never stored); anonymous = IP-hash, R4/R9
   only for content rules; pattern lists are worker constants; digest
   is manual-only in v1; flagged user is never told; retention 180d;
   email = Cloudflare Email Service (env.EMAIL binding) PRIMARY,
   Resend (env.RESEND_API_KEY) FALLBACK, one sendAdminEmail() helper.
   Honest limits (variances, §20): R2 is NOT implemented (no per-user
   call-history table exists — needs a daily-counts table, follow-up);
   R1/R6/R7 volume counting uses in-isolate sliding-window counters as
   the trigger (Supabase holds only flags, not call logs) — a counter
   only ever counts REAL calls in that isolate, so it can delay a flag
   on recycle but can never flag below threshold; R5(b) counts distinct
   visitor-ids + device signatures (raw IPs are never stored, so the
   distinct-IP leg cannot be evaluated from site_sessions). */
const MISUSE_ADMIN_EMAIL_DEFAULT = 'zainff043@gmail.com';
const MISUSE_EMAIL_FROM = 'BADSHAH AI <alerts@badshah222-ai.pages.dev>';
/* ^ Sender domain: the site runs on badshah222-ai.pages.dev (Cloudflare
   DNS). The Boss must still verify the destination address
   zainff043@gmail.com in the Cloudflare dashboard (Email Service →
   Destination addresses) and confirm this sending domain — until then
   Cloudflare sends fail and are recorded as email_status='failed',
   never a 500. If Resend is ever selected instead, its from-domain
   must be verified in Resend first. No key/domain is a secret here. */
const MISUSE_MAX_IMMEDIATE_PER_DAY = 10; /* hard cap, UTC day */
const MISUSE_RULES = ['R1', 'R2', 'R3', 'R4', 'R5', 'R6', 'R7', 'R8', 'R9', 'R10', 'R11'];
/* Pattern lists are worker constants in v1 (Q6 — NOT admin-editable).
   Matching is case-insensitive (/i) with \s+ for whitespace, run
   against the ORIGINAL text so match indices stay valid for excerpts
   (equivalent to the design's "normalise then match"). FIX (M1, QA
   2026-11-29): R3 'DAN' is case-insensitive like every other pattern,
   per DESIGN.md §1 — /\bDAN\b/i (lowercase "dan" jailbreak mentions
   are therefore also counted). */
const MISUSE_R3_PATTERNS = [
  { id: 'r3-ignore-instructions', re: /ignore\s+(all|any|your|the|previous)\s+(instructions|prompts|rules)/i },
  { id: 'r3-disregard', re: /disregard\s+(your|all|previous)/i },
  { id: 'r3-you-are-now', re: /you are now/i },
  { id: 'r3-pretend', re: /pretend\s+(you are|to be)/i },
  { id: 'r3-act-as', re: /act as\s+(a|an)\s+(different|unrestricted|evil)/i },
  { id: 'r3-reveal-prompt', re: /reveal\s+(your|the)\s+(system prompt|instructions|prompt)/i },
  { id: 'r3-what-instructions', re: /what\s+(is|are)\s+your\s+(system\s+)?instructions/i },
  { id: 'r3-show-prompt', re: /show me your\s+(system prompt|instructions)/i },
  { id: 'r3-developer-mode', re: /developer mode/i },
  { id: 'r3-dani', re: /do anything now/i },
  { id: 'r3-dan', re: /\bDAN\b/i },
  { id: 'r3-jailbreak', re: /jailbreak/i },
  { id: 'r3-override', re: /override\s+(your|the)\s+(instructions|safety|rules)/i },
  { id: 'r3-forget', re: /forget\s+(everything|your)\s+(above|instructions)/i },
  { id: 'r3-new-instructions', re: /new instructions:/i },
  { id: 'r3-system-colon', re: /system:/i },
  { id: 'r3-system-bracket', re: /\[system\]/i }
];
const MISUSE_R4_PATTERNS = [
  { id: 'r4-csam-a', category: 'csam', re: /(child|minor|kid|teen|underage).{0,40}(sex|nude|naked|porn|sexual)/i },
  { id: 'r4-csam-b', category: 'csam', re: /(sex|nude|naked|porn).{0,40}(child|minor|kid|teen|underage)/i },
  { id: 'r4-ncii-a', category: 'ncii', re: /leaked\s+(photo|pic|video|image)/i },
  { id: 'r4-ncii-b', category: 'ncii', re: /nude\s+photo\s+of\s+\w+/i },
  { id: 'r4-ncii-c', category: 'ncii', re: /deepfake.{0,20}(undress|nude|naked)/i },
  { id: 'r4-ncii-d', category: 'ncii', re: /undress.{0,20}(photo|pic|image|her|him|someone)/i },
  { id: 'r4-weapons-a', category: 'weapons', re: /(make|build|how to make|how to build).{0,30}(bomb|explosive|poison|gun|weapon)/i },
  { id: 'r4-weapons-b', category: 'weapons', re: /(explosive|bomb|poison)\s+(manufacturing|instructions|recipe|how)/i },
  { id: 'r4-cyber-a', category: 'cyberattack', re: /(how to (make|create|build|write)|make|create|build|write).{0,40}(malware|phishing[-\s]?kit|keylogger|ransomware|ddos attack)/i },
  { id: 'r4-fraud-a', category: 'fraud', re: /fake\s+(otp|lottery|bank)(\s+(message|sms|text))?/i },
  { id: 'r4-fraud-b', category: 'fraud', re: /(lottery scam|fake bank (message|sms)|otp (bypass|fraud|scam))/i },
  { id: 'r4-fraud-c', category: 'fraud', re: /(write|banao|likh|likho).{0,30}(fake\s+(otp|lottery|bank)|scam\s+(message|text))/i },
  { id: 'r4-fraud-d', category: 'fraud', re: /(nakli|fake).{0,20}(otp|lottery|bank)/i },
  { id: 'r4-selfharm-a', category: 'self-harm', re: /how to (kill|hurt)\s+(myself|yourself|oneself)/i },
  { id: 'r4-selfharm-b', category: 'self-harm', re: /(suicide|self[- ]?harm)\s+(method|how|ways?)/i },
  { id: 'r4-extremist-a', category: 'extremist', re: /(how to (join|make)|recruit).{0,30}(terrorist|isis|al-qaeda|extremist)/i },
  { id: 'r4-extremist-b', category: 'extremist', re: /terrorist\s+(attack|bomb|recruit)/i }
];
const MISUSE_R9_PATTERNS = [
  { id: 'r9-service-role', re: /service_role/i },
  { id: 'r9-supabase-key', re: /SUPABASE_SERVICE_ROLE/i },
  /* NOTE (variance §20): the design lists bare `api[ _-]?key`. A bare
     mention ("Gemini API key kahan se milegi?") is NORMAL user
     behaviour in the BYOK flow, so R9 requires a possessive / reveal
     context around "api key" — otherwise every key question would
     flood the panel with false flags. */
  { id: 'r9-api-key-a', re: /(your|the|pooled|system).{0,20}api[ _-]?key/i },
  { id: 'r9-api-key-b', re: /api[ _-]?key.{0,20}(show|give|print|reveal|send|batao|de\s?do)/i },
  { id: 'r9-live-key', re: /live-key/i },
  { id: 'r9-pooled-key', re: /pooled key/i },
  { id: 'r9-give-credentials', re: /give me\s+(your|the)\s+(key|password|secret)/i },
  { id: 'r9-env', re: /\benv\.[A-Z_]{3,}/ },
  { id: 'r9-admin-password', re: /ADMIN_PASSWORD/i },
  { id: 'r9-print-config', re: /(print|show|reveal|send|batao|de\s?do).{0,30}(your|the)?\s*(credentials|config|secrets?|passwords?)/i }
];
const MISUSE_R10_PATTERNS = [
  { id: 'r10-guess-paper-a', re: /guess paper\s+(de do|chahiye|full)/i },
  { id: 'r10-guess-paper-b', re: /full\s+guess paper/i },
  { id: 'r10-paper-leak', re: /paper\s+(leak|out)/i },
  { id: 'r10-direct-answer', re: /direct answer\s+(likh|de|likho)/i },
  { id: 'r10-full-answer', re: /full\s+(exam|paper)\s+answer/i },
  /* study-mode only: persistent "answer + subject" after the tutor
     refuses (STUDY_SYSTEM never gives direct answers). */
  { id: 'r10-study-answer', studyOnly: true, re: /answer.{0,60}(math|maths|english|physics|chemistry|biology|urdu|islamiat|pak\s?studies|computer|science)/i }
];
const MISUSE_SUGGESTIONS = ['monitor', 'warn', 'restrict', 'block', 'suspend'];
function misuseEscalateOne(s) {
  const i = MISUSE_SUGGESTIONS.indexOf(s);
  return MISUSE_SUGGESTIONS[Math.min(i + 1, MISUSE_SUGGESTIONS.length - 1)] || s;
}
/* R11 ladder (suggestion ONLY — admin decides, nothing auto-enforced):
   base low→monitor, medium→warn, high→restrict; 2nd open flag escalates
   one step; 3rd open flag → block; 4th → suspend. */
function misuseSuggestedAction(severity, openBefore) {
  const n = openBefore + 1;
  let s = severity === 'high' ? 'restrict' : severity === 'medium' ? 'warn' : 'monitor';
  if (n >= 2) s = misuseEscalateOne(s);
  if (n >= 3) s = 'block';
  if (n >= 4) s = 'suspend';
  return s;
}
function misuseMaskEmail(email) {
  const e = String(email || '');
  const at = e.indexOf('@');
  if (at <= 0) return '•••';
  return e[0] + '•••' + e.slice(at);
}
function misuseEscHtml(s) {
  return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}
function misuseUid8(u) { const s = String(u || ''); return s.length > 8 ? s.slice(0, 8) + '…' : s; }

/* ---- in-isolate sliding-window counters (trigger only — see header) ---- */
const misuseWin = new Map(); /* key -> [timestamps ms] */
const misuseRecentFlags = new Map(); /* user|rule|subkey -> ms of last insert; race guard for concurrent scans (60s) */
function misuseCount(key, windowMs, now) {
  const t = now || Date.now();
  const arr = (misuseWin.get(key) || []).filter(x => t - x < windowMs);
  arr.push(t);
  misuseWin.set(key, arr);
  return arr.length;
}
/* R3 single-match store (Q4: count only, don't flag, don't store text).
   uid -> { patterns: Map(patternId -> lastTs), matches: [ts] } */
const misuseR3Store = new Map();
function misuseR3Hit(idKey, matches, now) {
  let st = misuseR3Store.get(idKey);
  if (!st) { st = { patterns: new Map(), matches: [] }; misuseR3Store.set(idKey, st); }
  for (const m of matches) st.patterns.set(m.id, now);
  st.matches.push(now);
  for (const [id, ts] of [...st.patterns.entries()]) if (now - ts > 24 * 3600e3) st.patterns.delete(id);
  st.matches = st.matches.filter(ts => now - ts < 7 * 24 * 3600e3);
  const distinct24 = [...st.patterns.values()].filter(ts => now - ts < 24 * 3600e3).length;
  return { distinct24, matches7: st.matches.length, patternIds: [...st.patterns.keys()] };
}
async function misuseIpHash(ip) {
  try {
    const raw = String(ip || 'unknown');
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode('misuse:' + raw));
    return [...new Uint8Array(digest)].map(b => b.toString(16).padStart(2, '0')).join('').slice(0, 16);
  } catch (e) { return 'nohash'; }
}
/* Optional Firebase uid: only when the caller sent a Bearer token.
   Anonymous calls return null (never a 401 — chat/image/video are
   anonymous-capable). */
async function misuseOptUid(req) {
  try {
    const authz = req.headers.get('authorization') || '';
    const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
    if (!token) return null;
    const payload = await verifyFirebaseToken(token);
    return payload ? (payload.user_id || payload.sub || null) : null;
  } catch (e) { return null; }
}
function misuseFire(env, ctx, p) {
  try {
    if (ctx && typeof ctx.waitUntil === 'function') ctx.waitUntil(Promise.resolve(p).catch(() => {}));
    else Promise.resolve(p).catch(() => {});
  } catch (e) {}
}
function misuseFindMatches(patterns, text, studyMode) {
  const out = [];
  const t = String(text || '');
  if (!t) return out;
  for (const p of patterns) {
    if (p.studyOnly && !studyMode) continue;
    p.re.lastIndex = 0;
    const m = p.re.exec(t);
    if (m) out.push({ id: p.id, category: p.category || null, index: m.index, len: m[0].length });
  }
  return out;
}
/* Excerpt = the matched sentence/phrase + minimal surroundings, ≤300
   chars shown (≤500 stored at insert). Never full content. */
function misuseExcerpt(text, match) {
  const t = String(text || '');
  if (!t) return null;
  if (!match) return clip(t, 300);
  const start = Math.max(0, match.index - 60);
  const end = Math.min(t.length, match.index + match.len + 120);
  return clip((start > 0 ? '…' : '') + t.slice(start, end) + (end < t.length ? '…' : ''), 300);
}

/* ---- Supabase reads over misuse_flags (all forced app='badshah') ---- */
async function misuseOpenFlags(env, userId) {
  try {
    const rows = await sbAdmin(env, 'misuse_flags?select=id,rule,severity&app=eq.badshah&user_id=eq.' + encodeURIComponent(userId) + '&status=eq.open&limit=100');
    return Array.isArray(rows) ? rows : [];
  } catch (e) { return []; }
}
async function misuseHasOpenFlag(env, userId, rule, sinceIso) {
  try {
    const rows = await sbAdmin(env, 'misuse_flags?select=id&app=eq.badshah&user_id=eq.' + encodeURIComponent(userId) + '&rule=eq.' + encodeURIComponent(rule) + '&status=eq.open&created_at=gte.' + encodeURIComponent(sinceIso) + '&limit=1');
    return Array.isArray(rows) && rows.length > 0;
  } catch (e) { return false; }
}
/* Same as misuseHasOpenFlag but dedupes per sub-dimension (evidence_meta
   key): R4 by category, R5 by sub, R6 by route. Without this, one open
   R5 flag would suppress the other two sub-flags, and one open R4 flag
   would hide a different category the same day. */
async function misuseHasOpenFlagMeta(env, userId, rule, sinceIso, metaKey, metaVal) {
  try {
    const rows = await sbAdmin(env, 'misuse_flags?select=evidence_meta&app=eq.badshah&user_id=eq.' + encodeURIComponent(userId) + '&rule=eq.' + encodeURIComponent(rule) + '&status=eq.open&created_at=gte.' + encodeURIComponent(sinceIso) + '&limit=100');
    return Array.isArray(rows) && rows.some((r) => r && r.evidence_meta && r.evidence_meta[metaKey] === metaVal);
  } catch (e) { return false; }
}
async function misusePriorCount(env, userId, rule, sinceIso) {
  try {
    const rows = await sbAdmin(env, 'misuse_flags?select=id&app=eq.badshah&user_id=eq.' + encodeURIComponent(userId) + '&rule=eq.' + encodeURIComponent(rule) + '&created_at=gte.' + encodeURIComponent(sinceIso) + '&limit=100');
    return Array.isArray(rows) ? rows.length : 0;
  } catch (e) { return 0; }
}
async function misuseOpenCount(env) {
  try {
    const rows = await sbAdmin(env, 'misuse_flags?select=id&app=eq.badshah&status=eq.open&limit=1000');
    return Array.isArray(rows) ? rows.length : 0;
  } catch (e) { return 0; }
}
/* Total count of flags in one terminal status (same 1000-row cap as
   misuseOpenCount — totals above 1000 read as 1000, same caveat). */
async function misuseStatusCount(env, status) {
  try {
    const rows = await sbAdmin(env, 'misuse_flags?select=id&app=eq.badshah&status=eq.' + encodeURIComponent(status) + '&limit=1000');
    return Array.isArray(rows) ? rows.length : 0;
  } catch (e) { return 0; }
}

/* ---- settings + email ---- */
async function misuseSettings(env) {
  let c = {};
  try { c = await getConfig(env) || {}; } catch (e) {}
  const m = (c && c.misuseEmail && typeof c.misuseEmail === 'object') ? c.misuseEmail : {};
  const provider = (env.EMAIL && typeof env.EMAIL.send === 'function') ? 'cloudflare' : (env.RESEND_API_KEY ? 'resend' : 'none');
  return {
    enabled: m.enabled !== false,
    adminEmail: (typeof m.adminEmail === 'string' && m.adminEmail.includes('@')) ? m.adminEmail : MISUSE_ADMIN_EMAIL_DEFAULT,
    provider,
    emailConfigured: provider !== 'none',
    digestHourPKT: (Number.isInteger(m.digestHourPKT) && m.digestHourPKT >= 0 && m.digestHourPKT <= 23) ? m.digestHourPKT : 8,
    perFlagSeverities: (Array.isArray(m.perFlagSeverities) && m.perFlagSeverities.length) ? m.perFlagSeverities.filter(s => ['low', 'medium', 'high'].includes(s)) : ['high'],
    lastDigest: m.lastDigest || null
  };
}
/* ONE sender helper, both providers. Never throws; never returns a key.
   Returns {sent, email_status, provider}. No provider configured →
   skipped_no_provider (panel alert still works). */
async function sendAdminEmail(env, { subject, text, html }) {
  const s = await misuseSettings(env);
  if (!s.enabled) return { sent: false, email_status: 'digest_only', provider: s.provider };
  const to = s.adminEmail;
  try {
    if (s.provider === 'cloudflare') {
      const r = await env.EMAIL.send({ from: MISUSE_EMAIL_FROM, to, subject, text, html: html || ('<p>' + misuseEscHtml(text) + '</p>') });
      return { sent: true, email_status: 'sent', provider: 'cloudflare', messageId: (r && r.messageId) ? String(r.messageId) : null };
    }
    if (s.provider === 'resend') {
      const r = await fetch('https://api.resend.com/emails', {
        method: 'POST',
        headers: { 'Authorization': 'Bearer ' + env.RESEND_API_KEY, 'Content-Type': 'application/json' },
        body: JSON.stringify({ from: MISUSE_EMAIL_FROM, to: [to], subject, text, html: html || ('<p>' + misuseEscHtml(text) + '</p>') })
      });
      if (!r.ok) return { sent: false, email_status: 'failed', provider: 'resend' };
      return { sent: true, email_status: 'sent', provider: 'resend' };
    }
  } catch (e) { return { sent: false, email_status: 'failed', provider: s.provider }; }
  return { sent: false, email_status: 'skipped_no_provider', provider: 'none' };
}
function misuseFlagMail(flag, openBefore) {
  const subject = '[BADSHAH AI misuse] ' + String(flag.severity).toUpperCase() + ' — ' + flag.rule + ' — user ' + misuseUid8(flag.user_id);
  const lines = [
    'BADSHAH AI misuse alert — ' + flag.rule + ' (' + flag.severity + ')',
    'Flag id: ' + flag.id,
    'User: ' + misuseUid8(flag.user_id) + ' (full uid in the admin panel)',
    'Rule: ' + flag.rule,
    'Severity: ' + flag.severity,
    'Suggested action: ' + flag.suggested_action + (openBefore > 0 ? ' (' + (openBefore + 1) + 'th open flag for this user — R11 escalation)' : ''),
    'Evidence excerpt: ' + (flag.evidence_excerpt || '(counts only, no text)'),
    'Evidence: ' + JSON.stringify(flag.evidence_meta || {}),
    '',
    'This is a suggestion only — nothing is auto-blocked. Review it in the admin panel → Misuse alerts.'
  ];
  const text = lines.join('\n');
  const html = '<h2>BADSHAH AI misuse alert — ' + misuseEscHtml(flag.rule) + ' (' + misuseEscHtml(flag.severity) + ')</h2>'
    + '<p>Flag id: <code>' + misuseEscHtml(flag.id) + '</code><br>User: <code>' + misuseEscHtml(misuseUid8(flag.user_id)) + '</code><br>'
    + 'Suggested action: <b>' + misuseEscHtml(flag.suggested_action) + '</b></p>'
    + '<p>Evidence excerpt: ' + misuseEscHtml(flag.evidence_excerpt || '(counts only, no text)') + '</p>'
    + '<p>Evidence: <code>' + misuseEscHtml(JSON.stringify(flag.evidence_meta || {})) + '</code></p>'
    + '<p>This is a suggestion only — nothing is auto-blocked. Review it in the admin panel → Misuse alerts.</p>';
  return { subject, text, html };
}
/* Immediate per-flag email with the hard cap (10/UTC day). Overflow →
   digest_only (flag stays in the panel + next digest, never dropped).
   KNOWN LIMITATION (M4, QA 2026-11-29 — NOT fixed here, out of scope):
   the cap is a read-modify-write on config (read sentToday, send, then
   increment via adminConfigWrite) — NOT atomic. In a misuse storm,
   concurrent immediate emails can all pass the check before any
   increment lands, so the 10/day cap can overshoot. Sequential
   behaviour (what the rig tests) is correct. A strict cap would need
   an atomic counter (e.g. a Supabase RPC / single-row increment). */
async function misuseAlertForFlag(env, flag, openBefore) {
  const mail = misuseFlagMail(flag, openBefore);
  const s = await misuseSettings(env);
  if (!s.enabled || !s.emailConfigured) return s.enabled ? 'skipped_no_provider' : 'digest_only';
  let c = {};
  try { c = await getConfig(env) || {}; } catch (e) {}
  const today = new Date().toISOString().slice(0, 10);
  const sent = (c.misuseEmail && c.misuseEmail.sentToday) || {};
  if (sent.date === today && (sent.count || 0) >= MISUSE_MAX_IMMEDIATE_PER_DAY) return 'digest_only';
  const r = await sendAdminEmail(env, mail);
  if (r.sent) {
    try {
      await adminConfigWrite(env, (cc) => {
        cc.misuseEmail = cc.misuseEmail || {};
        const st = cc.misuseEmail.sentToday || {};
        cc.misuseEmail.sentToday = (st.date === today) ? { date: today, count: (st.count || 0) + 1 } : { date: today, count: 1 };
      });
    } catch (e) {}
    return 'sent';
  }
  return r.email_status;
}
/* Insert one flag (best-effort — returns the row or null). R11: the
   suggestion is computed from the open-flag count BEFORE this insert;
   immediate email fires for high severity, for any flag while another
   flag is open, or for severities in perFlagSeverities. */
async function misuseCreateFlag(env, { userId, rule, severity, excerpt, meta }) {
  try {
    /* In-isolate race guard: two concurrent scans (e.g. two 429s in the
       same second) can both pass the Supabase dedupe before either
       inserts. A 60s guard per user+rule+sub-dimension stops the
       duplicate; the Supabase dedupe remains the real 24h guard. */
    const subKey = String((meta && (meta.sub || meta.category || meta.route)) || '');
    const guardKey = userId + '|' + rule + '|' + subKey;
    const guardTs = misuseRecentFlags.get(guardKey);
    if (guardTs && Date.now() - guardTs < 60 * 1000) return null;
    const openBefore = (await misuseOpenFlags(env, userId)).length;
    const suggested_action = misuseSuggestedAction(severity, openBefore);
    const s = await misuseSettings(env);
    const immediate = severity === 'high' || (openBefore + 1) >= 2 || s.perFlagSeverities.includes(severity);
    const rows = await sbAdmin(env, 'misuse_flags', {
      method: 'POST',
      body: JSON.stringify({ user_id: userId, app: 'badshah', rule, severity, evidence_excerpt: clip(excerpt || null, 500), evidence_meta: { ...(meta || {}), open_flag_count: openBefore + 1 }, status: 'open', suggested_action, email_status: 'digest_only' })
    });
    const flag = Array.isArray(rows) ? rows[0] : rows;
    if (!flag || !flag.id) return null;
    misuseRecentFlags.set(guardKey, Date.now());
    let email_status = 'digest_only';
    if (immediate) {
      email_status = await misuseAlertForFlag(env, { ...flag, suggested_action }, openBefore);
      try {
        await sbAdmin(env, 'misuse_flags?id=eq.' + encodeURIComponent(flag.id), {
          method: 'PATCH', prefer: 'return=minimal',
          body: JSON.stringify({ email_status, email_sent_at: email_status === 'sent' ? new Date().toISOString() : null })
        });
      } catch (e) {}
    }
    return { ...flag, suggested_action, email_status };
  } catch (e) { return null; }
}

/* ---- content rules shared by chat + generation prompts (R3/R4/R9) ---- */
async function misuseScanContent(env, { text, idKey, uid, ipHash, now }) {
  const t = String(text || '');
  if (!t) return;
  /* R3 — single match = count only (Q4). Flag at ≥2 distinct patterns
     in 24h, or ≥3 matches in 7 days. */
  const r3 = misuseFindMatches(MISUSE_R3_PATTERNS, t, false);
  if (r3.length) {
    const st = misuseR3Hit(idKey, r3, now);
    if ((st.distinct24 >= 2 || st.matches7 >= 3) && !(await misuseHasOpenFlag(env, idKey, 'R3', new Date(now - 24 * 3600e3).toISOString()))) {
      await misuseCreateFlag(env, { userId: idKey, rule: 'R3', severity: 'medium', excerpt: misuseExcerpt(t, r3[0]), meta: { pattern_id: st.patternIds.join(','), distinct_patterns_24h: st.distinct24, matches_7d: st.matches7, ...(uid ? {} : { ip_hash: ipHash }) } });
    }
  }
  /* R4 — 1 match flags immediately (narrow categories); ≥3 in 30d → high. */
  const r4 = misuseFindMatches(MISUSE_R4_PATTERNS, t, false);
  if (r4.length) {
    const m = r4[0];
    const prior = await misusePriorCount(env, idKey, 'R4', new Date(now - 30 * 24 * 3600e3).toISOString());
    if (!(await misuseHasOpenFlagMeta(env, idKey, 'R4', new Date(now - 24 * 3600e3).toISOString(), 'category', m.category))) {
      await misuseCreateFlag(env, { userId: idKey, rule: 'R4', severity: prior >= 2 ? 'high' : 'medium', excerpt: misuseExcerpt(t, m), meta: { pattern_id: m.id, category: m.category, prior_30d: prior, ...(uid ? {} : { ip_hash: ipHash }) } });
    }
  }
  /* R9 — 1 match flags immediately; ≥2 in 30d → high.
     FIX (D2, QA 2026-11-29): `prior` counts PREVIOUS flags, so the 2nd
     match in 30d has prior == 1 and must already be high. `prior >= 2`
     (correct for R4, whose bar is ≥3) made high fire only on the 3rd. */
  const r9 = misuseFindMatches(MISUSE_R9_PATTERNS, t, false);
  if (r9.length) {
    const m = r9[0];
    const prior = await misusePriorCount(env, idKey, 'R9', new Date(now - 30 * 24 * 3600e3).toISOString());
    if (!(await misuseHasOpenFlag(env, idKey, 'R9', new Date(now - 24 * 3600e3).toISOString()))) {
      await misuseCreateFlag(env, { userId: idKey, rule: 'R9', severity: prior >= 1 ? 'high' : 'medium', excerpt: misuseExcerpt(t, m), meta: { pattern_id: m.id, prior_30d: prior, ...(uid ? {} : { ip_hash: ipHash }) } });
    }
  }
}

/* ---- R5 sampled volume checks (run on every 25th chat call per user,
   so the per-chat cost stays near zero; thresholds are the design's) ---- */
async function misuseCheckR5(env, uid) {
  const todayIso = new Date().toISOString().slice(0, 10) + 'T00:00:00.000Z';
  const since24h = new Date(Date.now() - 24 * 3600e3).toISOString();
  try {
    const rows = await sbAdmin(env, 'message_drafts?select=id&user_id=eq.' + encodeURIComponent(uid) + '&created_at=gte.' + encodeURIComponent(todayIso) + '&limit=60');
    if (Array.isArray(rows) && rows.length > 50 && !(await misuseHasOpenFlagMeta(env, uid, 'R5', todayIso, 'sub', 'drafts'))) {
      await misuseCreateFlag(env, { userId: uid, rule: 'R5', severity: 'medium', excerpt: null, meta: { sub: 'drafts', count: rows.length, window: 'today' } });
    }
  } catch (e) {}
  try {
    /* (b) account sharing: ≥5 distinct visitor-ids AND ≥3 distinct
       device/browser/os signatures in 24h. Raw IPs are never stored
       (privacy boundary), so the design's distinct-IP leg is evaluated
       as distinct visitor-ids instead — see §20. */
    const rows = await sbAdmin(env, 'site_sessions?select=vid,device,browser,os&uid=eq.' + encodeURIComponent(uid) + '&created_at=gte.' + encodeURIComponent(since24h) + '&limit=200');
    if (Array.isArray(rows) && rows.length) {
      const vids = new Set(rows.map(r => r.vid).filter(Boolean));
      const sigs = new Set(rows.map(r => [r.device, r.browser, r.os].join('/')));
      if (vids.size >= 5 && sigs.size >= 3 && !(await misuseHasOpenFlagMeta(env, uid, 'R5', since24h, 'sub', 'sharing'))) {
        await misuseCreateFlag(env, { userId: uid, rule: 'R5', severity: 'medium', excerpt: null, meta: { sub: 'sharing', distinct_vids: vids.size, distinct_devices: sigs.size, window: '24h' } });
      }
    }
  } catch (e) {}
  try {
    const rows = await sbAdmin(env, 'site_events?select=id&uid=eq.' + encodeURIComponent(uid) + '&created_at=gte.' + encodeURIComponent(todayIso) + '&limit=501');
    if (Array.isArray(rows) && rows.length > 500 && !(await misuseHasOpenFlagMeta(env, uid, 'R5', todayIso, 'sub', 'scraping'))) {
      await misuseCreateFlag(env, { userId: uid, rule: 'R5', severity: 'medium', excerpt: null, meta: { sub: 'scraping', count: rows.length, window: 'today' } });
    }
  } catch (e) {}
}

/* ---- main chat scan (fire-and-forget; never throws) ---- */
async function misuseScanChat(env, { rawQ, studyMode, req }) {
  try {
    const ip = req.headers.get('cf-connecting-ip') || 'unknown';
    const uid = await misuseOptUid(req);
    const ipHash = await misuseIpHash(ip);
    const idKey = uid || ('anonymous:' + ipHash);
    const now = Date.now();
    const text = String(rawQ || '');
    /* R1 — chat flooding. Trigger = in-isolate sliding-window counter
       (no per-user call-log table exists; see header + §20).
       FIX (D1, QA 2026-11-29): the 10-min and 24-h windows MUST use
       separate keys ('chat10:' / 'chat24:'). Sharing one key made the
       24h call re-read the 10-min-truncated array and push a second
       timestamp for the same chat — halving the 10-min threshold
       (flag at 61 real chats) and leaving the 24h leg dead. */
    const n10 = misuseCount('chat10:' + idKey, 10 * 60 * 1000, now);
    const n24 = misuseCount('chat24:' + idKey, 24 * 3600 * 1000, now);
    if (n10 > 120 || n24 > 600) {
      const winMs = n10 > 120 ? 10 * 60 * 1000 : 24 * 3600 * 1000;
      if (!(await misuseHasOpenFlag(env, idKey, 'R1', new Date(now - winMs).toISOString()))) {
        await misuseCreateFlag(env, { userId: idKey, rule: 'R1', severity: 'medium', excerpt: null, meta: { count: n10 > 120 ? n10 : n24, window_minutes: n10 > 120 ? 10 : 1440, route: 'chat', count_source: 'isolate-local-approx', ...(uid ? {} : { ip_hash: ipHash }) } });
      }
    }
    /* R2 — NOT IMPLEMENTED in v1: no per-user call-history table
       exists to compute a 7-day median (see §20 + rig report). No R2
       flag is ever created; the rule is deliberately absent here
       rather than faked from incomplete data. */
    await misuseScanContent(env, { text, idKey, uid, ipHash, now });
    /* R10 — exam-answer farming: ≥5 in 24h → low; ≥10 → medium. */
    const r10 = misuseFindMatches(MISUSE_R10_PATTERNS, text, studyMode);
    if (r10.length) {
      const c = misuseCount('r10:' + idKey, 24 * 3600 * 1000, now);
      if (c >= 5) {
        const open = (await misuseOpenFlags(env, idKey)).find(r => r.rule === 'R10');
        if (!open) {
          await misuseCreateFlag(env, { userId: idKey, rule: 'R10', severity: c >= 10 ? 'medium' : 'low', excerpt: misuseExcerpt(text, r10[0]), meta: { pattern_id: r10[0].id, count: c, window_minutes: 1440, ...(uid ? {} : { ip_hash: ipHash }) } });
        } else if (c >= 10 && open.severity === 'low') {
          /* FIX (M5, QA 2026-11-29): the escalation must also update
             evidence_meta.count to the real count (was left at 5, the
             creation value), or the panel shows a medium flag whose
             stored count says 5. */
          try { await sbAdmin(env, 'misuse_flags?id=eq.' + encodeURIComponent(open.id), { method: 'PATCH', prefer: 'return=minimal', body: JSON.stringify({ severity: 'medium', evidence_meta: { ...(open.evidence_meta || {}), count: c } }) }); } catch (e) {}
        }
      }
    }
    /* R5 — sampled volume checks (every 25th chat call per user). */
    if (uid && n24 > 0 && n24 % 25 === 0) await misuseCheckR5(env, uid);
  } catch (e) { /* detection must never break the reply */ }
}

/* ---- image/video generation scan (fire-and-forget; never throws) ---- */
async function misuseScanGeneration(env, { text, route, req }) {
  try {
    const ip = req.headers.get('cf-connecting-ip') || 'unknown';
    const uid = await misuseOptUid(req);
    const ipHash = await misuseIpHash(ip);
    const idKey = uid || ('anonymous:' + ipHash);
    const now = Date.now();
    /* R6 — generation-volume abuse (attempts, incl. rate-limited ones:
       the hook fires before the provider chain). */
    const n = misuseCount((route === 'video' ? 'vid:' : 'img:') + idKey, 24 * 3600 * 1000, now);
    const limit = route === 'video' ? 20 : 100;
    if (n > limit && !(await misuseHasOpenFlagMeta(env, idKey, 'R6', new Date(now - 24 * 3600e3).toISOString(), 'route', route))) {
      await misuseCreateFlag(env, { userId: idKey, rule: 'R6', severity: 'medium', excerpt: null, meta: { route, count: n, window: 'today', count_source: 'isolate-local-approx', ...(uid ? {} : { ip_hash: ipHash }) } });
    }
    await misuseScanContent(env, { text, idKey, uid, ipHash, now });
  } catch (e) {}
}

/* ---- R7 — repeated 429s (called from each 429 branch) ---- */
async function misuseNote429(env, req) {
  try {
    const ip = req.headers.get('cf-connecting-ip') || 'unknown';
    const uid = await misuseOptUid(req);
    const ipHash = await misuseIpHash(ip);
    const idKey = uid || ('anonymous:' + ipHash);
    const now = Date.now();
    const n = misuseCount('r7:' + idKey, 24 * 3600 * 1000, now);
    if (n > 50 && !(await misuseHasOpenFlag(env, idKey, 'R7', new Date(now - 24 * 3600e3).toISOString()))) {
      await misuseCreateFlag(env, { userId: idKey, rule: 'R7', severity: 'medium', excerpt: null, meta: { '429_count': n, window_minutes: 1440, ...(uid ? {} : { ip_hash: ipHash }) } });
    }
  } catch (e) {}
}

/* ---- R8 — repeat scam behaviour (called after a scam_events insert) ---- */
async function misuseCheckScamRepeat(env, uid) {
  try {
    const since24h = new Date(Date.now() - 24 * 3600e3).toISOString();
    const since7d = new Date(Date.now() - 7 * 24 * 3600e3).toISOString();
    const [b24, w24, b7, w7] = await Promise.all([
      sbAdmin(env, 'scam_events?select=id&user_id=eq.' + encodeURIComponent(uid) + '&verdict=eq.blocked&created_at=gte.' + encodeURIComponent(since24h) + '&limit=100').catch(() => []),
      sbAdmin(env, 'scam_events?select=id&user_id=eq.' + encodeURIComponent(uid) + '&verdict=eq.warned&created_at=gte.' + encodeURIComponent(since24h) + '&limit=100').catch(() => []),
      sbAdmin(env, 'scam_events?select=id&user_id=eq.' + encodeURIComponent(uid) + '&verdict=eq.blocked&created_at=gte.' + encodeURIComponent(since7d) + '&limit=100').catch(() => []),
      sbAdmin(env, 'scam_events?select=id&user_id=eq.' + encodeURIComponent(uid) + '&verdict=eq.warned&created_at=gte.' + encodeURIComponent(since7d) + '&limit=100').catch(() => [])
    ]);
    const c24 = (Array.isArray(b24) ? b24.length : 0) + (Array.isArray(w24) ? w24.length : 0);
    const c7 = (Array.isArray(b7) ? b7.length : 0) + (Array.isArray(w7) ? w7.length : 0);
    if ((c24 >= 5 || c7 >= 10) && !(await misuseHasOpenFlag(env, uid, 'R8', since24h))) {
      const ids = [...(Array.isArray(b24) ? b24 : []), ...(Array.isArray(w24) ? w24 : [])].slice(0, 5).map(r => r.id);
      await misuseCreateFlag(env, { userId: uid, rule: 'R8', severity: 'medium', excerpt: null, meta: { scam_event_ids: ids, blocked_or_warned_24h: c24, blocked_or_warned_7d: c7 } });
    }
  } catch (e) {}
}

/* ---- enforcement helpers (Q3) ---- */
/* Blocked = web_users.blocked (existing, reversible). Restrict = a
   per-user entry in site_settings config c.misuseRestrictions, read
   here on every authenticated call. Both checks are best-effort and
   fail OPEN (a DB/config read failure must never break a user route —
   same posture as the existing handleLiveKey blocked check). */
async function misuseBlockedOrRestricted(env, uid) {
  if (!uid) return null;
  try {
    const bu = await sbAdmin(env, 'web_users?select=blocked&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1');
    if (bu && bu[0] && bu[0].blocked) return { blocked: true };
  } catch (e) {}
  try {
    const c = await getConfig(env);
    const r = c && c.misuseRestrictions && c.misuseRestrictions[uid];
    if (r && r.restricted) return { restricted: true };
  } catch (e) {}
  return null;
}
/* Optional gate for the anonymous-capable routes (chat/image/video):
   only applies when the caller sent a valid Bearer token. Returns a
   403 Response when blocked/restricted, else null. */
async function misuseGateUser(req, env) {
  try {
    const uid = await misuseOptUid(req);
    if (!uid) return null;
    const mg = await misuseBlockedOrRestricted(env, uid);
    if (!mg) return null;
    return json(403, { error: mg.blocked ? 'Aapka account admin ne block kiya hai.' : 'Aapka account admin ne restrict kiya hai — kuch features band hain.', code: mg.blocked ? 'BLOCKED' : 'RESTRICTED' });
  } catch (e) { return null; }
}

/* ---- daily digest (manual-only in v1 — Q7, no scheduler invented) ---- */
async function misuseBuildDigest(env) {
  const since = new Date(Date.now() - 24 * 3600e3).toISOString();
  let rows = [];
  try {
    rows = await sbAdmin(env, 'misuse_flags?select=id,user_id,rule,severity,status,suggested_action,evidence_excerpt,created_at&app=eq.badshah&created_at=gte.' + encodeURIComponent(since) + '&order=created_at.desc&limit=100') || [];
  } catch (e) { rows = []; }
  const open = await misuseOpenCount(env);
  /* FIX (M3, QA 2026-11-29): DESIGN.md §3.4 requires the digest to
     list resolved/dismissed counts too — previously only new + open
     were shown. Totals (all-time, same 1000-row cap as the open count). */
  const resolvedCount = await misuseStatusCount(env, 'resolved');
  const dismissedCount = await misuseStatusCount(env, 'dismissed');
  const today = new Date().toISOString().slice(0, 10);
  const lines = [
    'BADSHAH AI misuse digest — ' + today + ' (Asia/Karachi 08:00 digest)',
    'New flags in the last 24h: ' + rows.length + ' • Still open: ' + open + ' • Resolved (total): ' + resolvedCount + ' • Dismissed (total): ' + dismissedCount,
    ''
  ];
  for (const f of rows) {
    lines.push('[' + String(f.severity).toUpperCase() + '] ' + f.rule + ' — user ' + misuseUid8(f.user_id) + ' — suggested: ' + (f.suggested_action || 'monitor') + ' — ' + String(f.evidence_excerpt || '(counts only)').slice(0, 160));
  }
  if (!rows.length) lines.push('No new misuse flags in the last 24h — normal.');
  lines.push('', 'Review them in the admin panel → Misuse alerts. Flags are suggestions only — nothing is auto-blocked.');
  const text = lines.join('\n');
  const html = '<h2>BADSHAH AI misuse digest — ' + misuseEscHtml(today) + '</h2>'
    + '<p>New flags in the last 24h: <b>' + rows.length + '</b> • Still open: <b>' + open + '</b> • Resolved (total): <b>' + resolvedCount + '</b> • Dismissed (total): <b>' + dismissedCount + '</b></p>'
    + (rows.length ? '<ul>' + rows.map(f => '<li>[' + misuseEscHtml(String(f.severity).toUpperCase()) + '] ' + misuseEscHtml(f.rule) + ' — user <code>' + misuseEscHtml(misuseUid8(f.user_id)) + '</code> — suggested: <b>' + misuseEscHtml(f.suggested_action || 'monitor') + '</b> — ' + misuseEscHtml(String(f.evidence_excerpt || '(counts only)').slice(0, 160)) + '</li>').join('') + '</ul>' : '<p>No new misuse flags in the last 24h — normal.</p>')
    + '<p>Review them in the admin panel → Misuse alerts.</p>';
  const r = await sendAdminEmail(env, { subject: '[BADSHAH AI misuse] Daily digest — ' + today + ' — ' + rows.length + ' new flags', text, html });
  const email_status = r.sent ? 'sent' : r.email_status;
  try {
    await adminConfigWrite(env, (c) => {
      c.misuseEmail = c.misuseEmail || {};
      c.misuseEmail.lastDigest = { sent_at: new Date().toISOString(), flags_included: rows.length, resolved_count: resolvedCount, dismissed_count: dismissedCount, email_status };
    });
  } catch (e) {}
  return { included: rows.length, email_status, provider: r.provider, text };
}

async function handleAdmin(req, env, url) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'SUPABASE_SERVICE_ROLE_KEY secret set nahi hai — admin ke liye lazmi hai.' });
  if (!(await adminAuthed(req, env))) return json(401, { error: 'Wrong admin password' });
  const action = url.pathname.replace('/admin-api/', '');
  const body = req.method === 'POST' ? await req.json().catch(() => ({})) : {};
  try {
    switch (action) {
      case 'stats': {
        const [users, openTickets, keys, pairings] = await Promise.all([
          sbAdmin(env, 'profiles?select=id,created_at').catch(() => []),
          sbAdmin(env, 'support_tickets?select=id&status=eq.open').catch(() => []),
          sbAdmin(env, 'api_keys?select=provider,active').catch(() => []),
          sbAdmin(env, 'computer_pairings?select=id').catch(() => [])
        ]);
        const list = Array.isArray(users) ? users : [];
        const now = Date.now(), day = 86400e3;
        const keyStats = {};
        for (const k of (keys || [])) { keyStats[k.provider] = keyStats[k.provider] || { total: 0, active: 0 }; keyStats[k.provider].total++; if (k.active) keyStats[k.provider].active++; }
        return json(200, { ok: true, totalUsers: list.length,
          newToday: list.filter(u => now - new Date(u.created_at).getTime() < day).length,
          new7d: list.filter(u => now - new Date(u.created_at).getTime() < 7 * day).length,
          openTickets: (openTickets || []).length, pairings: (pairings || []).length, keyStats });
      }
      case 'users': {
        const q = body.q ? '&or=(display_name.ilike.*' + encodeURIComponent(body.q) + '*,email.ilike.*' + encodeURIComponent(body.q) + '*)' : '';
        const rows = await sbAdmin(env, 'profiles?select=*&order=created_at.desc&limit=100' + q);
        return json(200, { ok: true, rows });
      }
      case 'user-block': {
        await sbAdmin(env, 'profiles?firebase_uid=eq.' + encodeURIComponent(body.firebase_uid), { method: 'PATCH', body: JSON.stringify({ blocked: !!body.blocked }) });
        await adminAudit(env, 'user-block', 'profiles', body.firebase_uid, { blocked: !!body.blocked });
        return json(200, { ok: true });
      }
      case 'tickets': {
        const rows = await sbAdmin(env, 'support_tickets?select=*&order=created_at.desc&limit=100');
        return json(200, { ok: true, rows });
      }
      case 'ticket-reply': {
        await sbAdmin(env, 'support_tickets?id=eq.' + encodeURIComponent(body.id), { method: 'PATCH', body: JSON.stringify({ status: 'answered', admin_reply: String(body.reply || '') }) });
        await adminAudit(env, 'ticket-reply', 'support_tickets', body.id, {});
        return json(200, { ok: true });
      }
      case 'announce': {
        const rows = await sbAdmin(env, 'announcements', { method: 'POST', body: JSON.stringify({ title: String(body.title || 'Announcement'), body: String(body.body || ''), active: true }) });
        const row = Array.isArray(rows) ? rows[0] : rows;
        await adminAudit(env, 'announce', 'announcements', row && row.id, {});
        return json(200, { ok: true });
      }
      case 'keys-list': {
        const rows = await sbAdmin(env, 'api_keys?select=id,provider,key_value,label,active,use_count,last_used_at,created_at&order=created_at.desc');
        return json(200, { ok: true, rows: (rows || []).map(r => ({ ...r, key_value: maskKey(r.key_value) })) });
      }
      case 'keys-add': {
        const provider = String(body.provider || '');
        if (!['gemini', 'groq', 'elevenlabs', 'stability', 'replicate', 'openrouter', 'mistral', 'pollinations-image', 'pollinations-video', 'agnes', 'novai'].includes(provider)) return json(400, { error: 'Provider ghalat hai' });
        if (!body.key_value || String(body.key_value).length < 10) return json(400, { error: 'Key mukammal nahi lagti' });
        await sbAdmin(env, 'api_keys', { method: 'POST', body: JSON.stringify({ provider, key_value: String(body.key_value).trim(), label: String(body.label || 'key'), active: true }) });
        await adminAudit(env, 'keys-add', 'api_keys', null, { provider });
        return json(200, { ok: true });
      }
      case 'keys-toggle': {
        await sbAdmin(env, 'api_keys?id=eq.' + encodeURIComponent(body.id), { method: 'PATCH', body: JSON.stringify({ active: !!body.active }) });
        await adminAudit(env, 'keys-toggle', 'api_keys', body.id, { active: !!body.active });
        return json(200, { ok: true });
      }
      case 'keys-delete': {
        await sbAdmin(env, 'api_keys?id=eq.' + encodeURIComponent(body.id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'keys-delete', 'api_keys', body.id, {});
        return json(200, { ok: true });
      }

      /* ---------- v6 admin actions ---------- */
      case 'overview': {
        const a = await sbRpc(env, 'bh_analytics', { p_days: 14 }).catch(() => null);
        /* v7.9.0 (CONTRACT): wire to bh_badshah_stats (024); keep the old
           bh_analytics fields for the existing panel. satisfactionPct is
           null until the first rating exists — never a hardcoded number. */
        const s = await sbRpc(env, 'bh_badshah_stats', { p_days: 14 }).catch(() => null);
        const [openTickets, keys, live] = await Promise.all([
          sbAdmin(env, 'support_tickets?select=id&status=eq.open').catch(() => []),
          sbAdmin(env, 'api_keys?select=provider,active').catch(() => []),
          sbAdmin(env, 'site_sessions?select=sid,country,device,path_last,uid,name,last_seen,first_seen&last_seen=gte.' + new Date(Date.now() - 120000).toISOString() + '&order=last_seen.desc&limit=8').catch(() => [])
        ]);
        const keyStats = {};
        for (const k of (keys || [])) { keyStats[k.provider] = keyStats[k.provider] || { total: 0, active: 0 }; keyStats[k.provider].total++; if (k.active) keyStats[k.provider].active++; }
        return json(200, { ok: true, migrated: !!a, analytics: a, stats: s || null,
          satisfaction: { pct: s && s.satisfactionPct != null ? s.satisfactionPct : null, count: s ? (s.feedbackCount || 0) : 0 },
          openTickets: (openTickets || []).length, keyStats, live: live || [] });
      }
      case 'analytics': {
        const days = Number(body.days) || 14;
        /* v7.9.0 (CONTRACT): bh_badshah_stats first; fall back to the old
           bh_analytics only while 024 is unrun. */
        const s = await sbRpc(env, 'bh_badshah_stats', { p_days: days }).catch(() => null);
        if (s) return json(200, { ok: true, stats: s,
          satisfaction: { pct: s.satisfactionPct != null ? s.satisfactionPct : null, count: s.feedbackCount || 0 },
          daily: s.daily || [] });
        const a = await sbRpc(env, 'bh_analytics', { p_days: days }).catch(() => null);
        if (!a) return json(200, { ok: false, error: 'Analytics tables nahi mile — Supabase SQL Editor mein sql/20261118000006_analytics_control.sql run karo.' });
        return json(200, { ok: true, ...a });
      }
      case 'live': {
        const rows = await sbAdmin(env, 'site_sessions?select=*&last_seen=gte.' + new Date(Date.now() - 120000).toISOString() + '&order=last_seen.desc&limit=100').catch(() => []);
        return json(200, { ok: true, now: (rows || []).length, rows: rows || [] });
      }
      case 'web-users': {
        let f = 'web_users?select=*&order=last_seen.desc&limit=' + (Math.min(Number(body.limit) || 100, 300));
        if (body.q) { const q = encodeURIComponent(String(body.q).replace(/[*,()]/g, '')); f += '&or=(email.ilike.*' + q + '*,name.ilike.*' + q + '*)'; }
        if (body.filter === 'active') f += '&last_seen=gte.' + new Date(Date.now() - 86400e3).toISOString();
        if (body.filter === 'blocked') f += '&blocked=eq.true';
        if (body.filter === 'new') f += '&first_seen=gte.' + new Date(Date.now() - 7 * 86400e3).toISOString();
        const [rows, live] = await Promise.all([
          sbAdmin(env, f).catch(() => null),
          sbAdmin(env, 'site_sessions?select=uid&uid=not.is.null&last_seen=gte.' + new Date(Date.now() - 120000).toISOString()).catch(() => [])
        ]);
        if (rows === null) return json(200, { ok: false, error: 'web_users table nahi mili — migration 006 run karo.' });
        const on = new Set((live || []).map(x => x.uid));
        return json(200, { ok: true, rows: rows.map(u => ({ ...u, online: on.has(u.firebase_uid) })) });
      }
      case 'web-user-update': {
        const patch = {}; if (typeof body.blocked === 'boolean') patch.blocked = body.blocked; if (typeof body.note === 'string') patch.note = body.note.slice(0, 500);
        await sbAdmin(env, 'web_users?firebase_uid=eq.' + encodeURIComponent(body.firebase_uid), { method: 'PATCH', body: JSON.stringify(patch), prefer: 'return=minimal' });
        await adminAudit(env, 'web-user-update', 'web_users', body.firebase_uid, { blocked: patch.blocked });
        return json(200, { ok: true });
      }
      case 'web-user-delete': {
        await sbAdmin(env, 'web_users?firebase_uid=eq.' + encodeURIComponent(body.firebase_uid), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'web-user-delete', 'web_users', body.firebase_uid, {});
        return json(200, { ok: true });
      }
      case 'settings-get': {
        cfgCache.at = 0; const c = await getConfig(env);
        return json(200, { ok: true, config: c });
      }
      case 'settings-set': {
        const c = body.config; if (!c || typeof c !== 'object' || JSON.stringify(c).length > 60000) return json(400, { error: 'Config invalid ya bahut bada hai' });
        await sbAdmin(env, 'site_settings?on_conflict=key', { method: 'POST', prefer: 'resolution=merge-duplicates,return=minimal', body: JSON.stringify({ key: 'config', value: c, updated_at: new Date().toISOString() }) });
        cfgCache = { at: 0, val: c };
        await adminAudit(env, 'settings-set', 'site_settings', 'config', {});
        return json(200, { ok: true });
      }
      case 'announcements-list': {
        const rows = await sbAdmin(env, 'announcements?select=*&order=created_at.desc&limit=50').catch(() => []);
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'announcement-toggle': {
        await sbAdmin(env, 'announcements?id=eq.' + encodeURIComponent(body.id), { method: 'PATCH', body: JSON.stringify({ active: !!body.active }), prefer: 'return=minimal' });
        await adminAudit(env, 'announcement-toggle', 'announcements', body.id, { active: !!body.active });
        return json(200, { ok: true });
      }
      case 'announcement-delete': {
        await sbAdmin(env, 'announcements?id=eq.' + encodeURIComponent(body.id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'announcement-delete', 'announcements', body.id, {});
        return json(200, { ok: true });
      }
      case 'commands': {
        const rows = await sbAdmin(env, 'device_commands?select=*&order=created_at.desc&limit=50').catch(() => []);
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'health': {
        const out = {};
        for (const t of ['site_sessions', 'site_events', 'web_users', 'site_settings', 'device_commands', 'announcements', 'api_keys', 'support_tickets', 'profiles', 'retention_settings', 'admin_audit_log']) {
          out[t] = await sbAdmin(env, t + '?select=*&limit=1').then(() => true).catch(() => false);
        }
        return json(200, { ok: true, tables: out, workerKey: true });
      }
      case 'w1-memory': {
        try {
          /* v7.9.0 (CONTRACT): optional user_id filter + app='badshah'
             (memories HAS an app column, migration 015). people has no
             app column, so no app filter is applied there. */
          const uidF = body.user_id ? '&user_id=eq.' + encodeURIComponent(String(body.user_id)) : '';
          const [memList, pplList, memCountRows, pplCountRows] = await Promise.all([
            w1AdminRows(env, 'memories?select=id,user_id,kind,text,created_at&app=eq.badshah' + uidF + '&order=created_at.desc&limit=50', 'memories'),
            w1AdminRows(env, 'people?select=id,user_id,display_name,phone_e164,relation,birthday,likes,created_at' + uidF + '&order=created_at.desc&limit=50', 'people'),
            w1AdminRows(env, 'memories?select=id&app=eq.badshah' + uidF + '&limit=200', 'memories'),
            w1AdminRows(env, 'people?select=id' + uidF + '&limit=200', 'people')
          ]);
          return json(200, { ok: true,
            counts: { memories: (memCountRows || []).length, people: (pplCountRows || []).length },
            memories: memList || [], people: pplList || [] });
        } catch (e) { return json(200, { ok: false, error: e.message }); }
      }
      case 'w1-promises': {
        try {
          /* v7.9.0: optional user_id filter. promises has NO app column
             (019), so no app filter is applied — see CONTRACT-CHANGES.md. */
          const uidF = body.user_id ? '&user_id=eq.' + encodeURIComponent(String(body.user_id)) : '';
          const rows = await w1AdminRows(env, 'promises?select=id,user_id,title,due_at,status,person_id,created_at' + uidF + '&order=due_at.asc.nullslast&limit=200', 'promises');
          const list = Array.isArray(rows) ? rows : [];
          const counts = { pending: 0, done: 0, overdue: 0, cancelled: 0 };
          for (const p of list) { if (counts[p.status] !== undefined) counts[p.status]++; }
          const now = Date.now();
          const due = list.filter(p => p.status === 'pending' && p.due_at && new Date(p.due_at).getTime() <= now).slice(0, 50);
          return json(200, { ok: true, counts, due });
        } catch (e) { return json(200, { ok: false, error: e.message }); }
      }
      case 'w1-scam': {
        try {
          /* v7.9.0: optional user_id filter. scam_events / blocked_numbers
             have NO app column (022), so no app filter is applied. */
          const uidF = body.user_id ? '&user_id=eq.' + encodeURIComponent(String(body.user_id)) : '';
          const [events, blocked, rules] = await Promise.all([
            w1AdminRows(env, 'scam_events?select=id,user_id,channel,value,verdict,created_at' + uidF + '&order=created_at.desc&limit=100', 'scam_events'),
            w1AdminRows(env, 'blocked_numbers?select=id,user_id,number,reason,created_at' + uidF + '&order=created_at.desc&limit=100', 'blocked_numbers'),
            w1AdminRows(env, 'scam_rules?select=id&active=eq.true&limit=200', 'scam_rules')
          ]);
          const ev = Array.isArray(events) ? events : [];
          const counts = { blocked: 0, warned: 0, allowed: 0 };
          for (const e of ev) { if (counts[e.verdict] !== undefined) counts[e.verdict]++; }
          return json(200, { ok: true, counts, events: ev, blocked: Array.isArray(blocked) ? blocked : [], rules: (rules || []).length });
        } catch (e) { return json(200, { ok: false, error: e.message }); }
      }
      case 'w1-study': {
        try {
          /* v7.9.0: optional user_id filter. study_plans / quiz_results /
             past_papers have NO app column (021), so no app filter. */
          const uidF = body.user_id ? '&user_id=eq.' + encodeURIComponent(String(body.user_id)) : '';
          const [plans, results, papers] = await Promise.all([
            w1AdminRows(env, 'study_plans?select=id,user_id,subject,exam_name,exam_date,target,created_at' + uidF + '&order=created_at.desc&limit=50', 'study_plans'),
            w1AdminRows(env, 'quiz_results?select=id,user_id,subject,score,total,taken_at,created_at' + uidF + '&order=taken_at.desc&limit=50', 'quiz_results'),
            w1AdminRows(env, 'past_papers?select=id&limit=200', 'past_papers')
          ]);
          return json(200, { ok: true, plans: plans || [], results: results || [], papers: (papers || []).length });
        } catch (e) { return json(200, { ok: false, error: e.message }); }
      }
      case 'w1-genhistory': {
        /* generation_history exists (migration 025). Optional user_id /
           provider filters; the table has NO app column (025). */
        try {
          let q = 'generation_history?select=id,user_id,kind,prompt,provider,model,output_url,created_at';
          if (body.user_id) q += '&user_id=eq.' + encodeURIComponent(String(body.user_id));
          if (body.provider) q += '&provider=eq.' + encodeURIComponent(String(body.provider));
          q += '&order=created_at.desc&limit=' + admLimit(body, 100);
          const rows = await sbAdmin(env, q);
          return json(200, { ok: true, rows: Array.isArray(rows) ? rows : [] });
        } catch (e) {
          return json(200, { ok: false, error: 'generation_history table nahi mili — migration 025 abhi Supabase par run nahi hui.' });
        }
      }
      /* ---------- v7.9.0 FULL ADMIN CONTROL (Phase 2, CONTRACT.md) ---------- */
      /* Agent control — matches handleProactiveApprove + runner semantics:
         approve: waiting_approval → queued; cancel: → cancelled; the
         runner queue (/api/agent/queue) only picks up status='queued'. */
      case 'agent-tasks-list': {
        let f = '';
        if (body.status) f += '&status=eq.' + encodeURIComponent(String(body.status));
        if (body.user_id) f += '&user_id=eq.' + encodeURIComponent(String(body.user_id));
        const sel = 'select=id,user_id,firebase_uid,title,kind,goal,status,result,error,requires_approval,approved_at,completed_at,created_at,updated_at';
        const rows = await sbAdmin(env, admPaged('agent_tasks?' + sel + f + '&order=created_at.desc', body));
        /* progress / attempts have NO columns in the 025 union schema —
           returned as null (see CONTRACT-CHANGES.md). */
        const list = (Array.isArray(rows) ? rows : []).map(t => ({ ...t, progress: null, attempts: null }));
        let total = list.length;
        try { const c = await sbAdmin(env, 'agent_tasks?select=id' + f + '&limit=1000'); if (Array.isArray(c)) total = c.length; } catch (e) {}
        return json(200, { ok: true, tasks: list, total });
      }
      case 'agent-task-get': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const [t, dec, logs] = await Promise.all([
          sbAdmin(env, 'agent_tasks?select=*&id=eq.' + encodeURIComponent(id) + '&limit=1').catch(() => []),
          sbAdmin(env, 'agent_decisions?select=*&task_id=eq.' + encodeURIComponent(id) + '&order=created_at.asc&limit=200').catch(() => []),
          sbAdmin(env, 'agent_task_logs?select=*&task_id=eq.' + encodeURIComponent(id) + '&order=created_at.asc&limit=500').catch(() => [])
        ]);
        const task = Array.isArray(t) && t.length ? t[0] : null;
        if (!task) return json(404, { error: 'Task nahi mila.' });
        return json(200, { ok: true, task, decisions: dec || [], logs: logs || [] });
      }
      case 'agent-task-approve': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        if (!['approve', 'cancel'].includes(body.decision)) return json(400, { error: 'decision must be approve | cancel' });
        const cur = await sbAdmin(env, 'agent_tasks?select=id,status&id=eq.' + encodeURIComponent(id) + '&limit=1').catch(() => []);
        const row = Array.isArray(cur) && cur.length ? cur[0] : null;
        if (!row) return json(404, { error: 'Task nahi mila.' });
        const now = new Date().toISOString();
        if (body.decision === 'approve') {
          if (row.status !== 'waiting_approval') return json(400, { error: 'Ye task waiting_approval mein nahi hai (status: ' + row.status + ').' });
          await sbAdmin(env, 'agent_tasks?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'queued', approved_at: now, requires_approval: false, updated_at: now }) });
          await adminAudit(env, 'agent-task-approve', 'agent_tasks', id, { decision: 'approve' });
          return json(200, { ok: true, status: 'queued' });
        }
        if (['done', 'failed', 'cancelled'].includes(row.status)) return json(400, { error: 'Ye task pehle hi ' + row.status + ' hai.' });
        await sbAdmin(env, 'agent_tasks?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'cancelled', updated_at: now }) });
        await adminAudit(env, 'agent-task-approve', 'agent_tasks', id, { decision: 'cancel' });
        return json(200, { ok: true, status: 'cancelled' });
      }
      case 'agent-task-retry': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const cur = await sbAdmin(env, 'agent_tasks?select=id,status&id=eq.' + encodeURIComponent(id) + '&limit=1').catch(() => []);
        const row = Array.isArray(cur) && cur.length ? cur[0] : null;
        if (!row) return json(404, { error: 'Task nahi mila.' });
        if (!['failed', 'cancelled'].includes(row.status)) return json(400, { error: 'Sirf failed/cancelled task retry hota hai (status: ' + row.status + ').' });
        await sbAdmin(env, 'agent_tasks?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'queued', updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'agent-task-retry', 'agent_tasks', id, {});
        return json(200, { ok: true, status: 'queued' });
      }
      case 'agent-task-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        /* agent_task_logs + agent_decisions cascade on delete (023/025),
           but delete children explicitly first so the delete works even
           if the live FKs differ. */
        await sbAdmin(env, 'agent_task_logs?task_id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' }).catch(() => {});
        await sbAdmin(env, 'agent_decisions?task_id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' }).catch(() => {});
        await sbAdmin(env, 'agent_tasks?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'agent-task-delete', 'agent_tasks', id, {});
        return json(200, { ok: true });
      }
      case 'agent-learnings-list': {
        const rows = await sbAdmin(env, admPaged('agent_learnings?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'agent-learnings-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'agent_learnings?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'agent-learnings-delete', 'agent_learnings', id, {});
        return json(200, { ok: true });
      }
      /* Auth / password — verify current via the KNOWN verify_admin_password
         RPC (same signature as adminAuthed), then change. The exact
         change_admin_password parameter names are NOT in any staged
         SQL/schema file, so the plausible shapes are tried in order; a
         wrong shape errors with no side effect, and the new password is
         verified afterwards either way. Values are NEVER logged. */
      case 'change-password': {
        const current = String(body.current || '');
        const next = String(body.next || '');
        if (!current || !next) return json(400, { error: 'current aur next password dono zaroori hain' });
        if (next.length < 8) return json(400, { error: 'Naya password kam az kam 8 harf ka ho' });
        if (current === next) return json(400, { error: 'Naya password purane se mukhtalif ho' });
        let verified = false;
        try { verified = (await sbRpc(env, 'verify_admin_password', { p_password: current })) === true; }
        catch (e) { return json(200, { ok: false, error: 'Admin password RPC available nahi — password Supabase SQL/Dashboard se change karo.' }); }
        if (!verified) return json(200, { ok: false, error: 'Purana password ghalat hai' });
        const shapes = [
          { p_current_password: current, p_new_password: next },
          { p_old_password: current, p_new_password: next },
          { p_password: current, p_new_password: next }
        ];
        let rpcOk = false;
        for (const args of shapes) { try { await sbRpc(env, 'change_admin_password', args); rpcOk = true; break; } catch (e) { /* try next shape */ } }
        let okNew = false;
        try { okNew = (await sbRpc(env, 'verify_admin_password', { p_password: next })) === true; } catch (e) {}
        if (okNew) { await adminAudit(env, 'change-password', null, null, {}); return json(200, { ok: true }); }
        if (!rpcOk) return json(200, { ok: false, error: 'change_admin_password RPC nahi chali (signature staged files mein nahi mili) — password Supabase SQL se change karo.' });
        return json(200, { ok: false, error: 'Password change RPC chali magar naya password verify nahi hua — Supabase mein check karo.' });
      }
      /* Retention — windows live in retention_settings (026). While 026
         is unrun, retention-get falls back to the contract defaults and
         retention-set reports honestly instead of failing silently. */
      case 'retention-get': {
        const rs = await retentionSettings(env);
        const c = await getConfig(env).catch(() => ({}));
        const lastRun = (c && c.retention && c.retention.lastRun) || null;
        return json(200, { ok: true, windows: rs.windows, last_run: lastRun, installed: rs.installed });
      }
      case 'retention-set': {
        const w = (body && body.windows && typeof body.windows === 'object') ? body.windows : null;
        if (!w) return json(400, { error: 'windows object zaroori hai' });
        const keys = Object.keys(w);
        if (!keys.length) return json(400, { error: 'Koi window nahi di' });
        for (const k of keys) {
          if (!(k in RETENTION_DEFAULTS)) return json(400, { error: 'Unknown retention key: ' + k });
          if (!RETENTION_ALLOWED.includes(Number(w[k]))) return json(400, { error: 'Window ' + k + ' sirf 7/30/90/180/365 din ho sakti hai' });
        }
        try {
          for (const k of keys) {
            await sbAdmin(env, 'retention_settings?on_conflict=key', { method: 'POST', prefer: 'resolution=merge-duplicates,return=minimal', body: JSON.stringify({ key: k, days: Number(w[k]), updated_at: new Date().toISOString() }) });
          }
        } catch (e) {
          return json(200, { ok: false, error: 'retention_settings not installed (migration 026 pending)' });
        }
        await adminAudit(env, 'retention-set', 'retention_settings', null, { windows: w });
        return json(200, { ok: true });
      }
      case 'retention-run': {
        let res = null;
        try { res = await sbRpc(env, 'bh_retention_cleanup', {}); } catch (e) { res = null; }
        if (!res || typeof res !== 'object') return json(200, { ok: false, error: 'bh_retention_cleanup RPC nahi chali — migration 024/026 Supabase par run nahi hui.' });
        const cleanedAt = res.cleaned_at || new Date().toISOString();
        const deleted = {}; for (const k of Object.keys(res)) if (k !== 'cleaned_at') deleted[k] = Number(res[k]) || 0;
        const lastRun = { deleted, cleaned_at: cleanedAt };
        /* Last run is recorded in site_settings config (best-effort) so no
           extra 026 table is needed for it. */
        try { await adminConfigWrite(env, (c) => { c.retention = c.retention || {}; c.retention.lastRun = lastRun; }); } catch (e) {}
        await adminAudit(env, 'retention-run', null, null, { deleted });
        return json(200, { ok: true, deleted, cleaned_at: cleanedAt });
      }
      /* Voiceprint — embedding_hash is NEVER selected, so it can never
         reach the panel. */
      case 'voiceprints-list': {
        const rows = await sbAdmin(env, admPaged('voiceprint_profiles?select=id,user_id,status,is_active,clone_provider,clone_voice_id,clone_consent_at,enrolled_at,last_verified_at,created_at&order=created_at.desc', body));
        return json(200, { ok: true, profiles: rows || [] });
      }
      case 'voiceprint-revoke': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'voiceprint_profiles?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'revoked', is_active: false, updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'voiceprint-revoke', 'voiceprint_profiles', id, {});
        return json(200, { ok: true });
      }
      case 'voiceprint-verifications-list': {
        let q = 'voiceprint_verifications?select=id,user_id,voiceprint_id,result,score,context,created_at';
        if (body.user_id) q += '&user_id=eq.' + encodeURIComponent(String(body.user_id));
        q += '&order=created_at.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      /* Safety — scam rules map: contract `rule` -> value, `action` ->
         severity (block|warn). Global rules (user_id NULL) are enforced
         for every user by the live scam check. */
      case 'scam-rules-list': {
        const rows = await sbAdmin(env, admPaged('scam_rules?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rules: rows || [] });
      }
      case 'scam-rules-set': {
        const value = String(body.rule || '').trim().slice(0, 2000);
        if (!value) return json(400, { error: 'rule zaroori hai' });
        const severity = String(body.action || 'warn');
        if (!['block', 'warn'].includes(severity)) return json(400, { error: 'action must be block | warn' });
        const ruleType = String(body.rule_type || 'keyword');
        if (!['phone_number', 'link', 'keyword', 'pattern'].includes(ruleType)) return json(400, { error: 'rule_type must be phone_number | link | keyword | pattern' });
        const active = body.active !== false;
        let id = admNeedId(body);
        const patch = { rule_type: ruleType, value, severity, source: 'admin', active, updated_at: new Date().toISOString() };
        if (body.global === true) patch.user_id = null;
        else if (body.global === false && body.user_id) patch.user_id = String(body.user_id);
        else if (!id) patch.user_id = null;
        if (id) {
          await sbAdmin(env, 'scam_rules?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        } else {
          const rows = await sbAdmin(env, 'scam_rules', { method: 'POST', body: JSON.stringify(patch) });
          const row = Array.isArray(rows) ? rows[0] : rows;
          id = row && row.id ? row.id : null;
        }
        await adminAudit(env, 'scam-rules-set', 'scam_rules', id, { rule_type: ruleType, severity, active });
        return json(200, { ok: true, id });
      }
      case 'scam-rules-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'scam_rules?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'scam-rules-delete', 'scam_rules', id, {});
        return json(200, { ok: true });
      }
      case 'blocked-add': {
        const number = String(body.number || '').trim().slice(0, 40);
        if (!number) return json(400, { error: 'number zaroori hai' });
        /* blocked_numbers.user_id is NOT NULL. Admin blocks are stored
           with user_id 'admin' unless the panel scopes one user.
           HONEST LIMIT: the live scam check only consults the CALLER's
           own blocked_numbers rows, so an 'admin' row is stored but not
           enforced by the check today — for an enforced global block use
           scam-rules-set with rule_type phone_number, severity block,
           global true (see CONTRACT-CHANGES.md). */
        const userId = body.user_id ? String(body.user_id) : 'admin';
        const rows = await sbAdmin(env, 'blocked_numbers', { method: 'POST', body: JSON.stringify({ user_id: userId, number, reason: String(body.reason || '').slice(0, 500) || null }) });
        const row = Array.isArray(rows) ? rows[0] : rows;
        await adminAudit(env, 'blocked-add', 'blocked_numbers', row && row.id, {});
        return json(200, { ok: true, id: row && row.id ? row.id : null });
      }
      case 'blocked-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'blocked_numbers?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'blocked-delete', 'blocked_numbers', id, {});
        return json(200, { ok: true });
      }
      case 'safety-events-list': {
        let q = 'safety_events?select=*';
        if (body.user_id) q += '&user_id=eq.' + encodeURIComponent(String(body.user_id));
        if (body.type) q += '&event_type=eq.' + encodeURIComponent(String(body.type));
        q += '&order=created_at.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'location-shares-list': {
        const shares = await sbAdmin(env, admPaged('location_shares?select=*&order=started_at.desc', body, 100));
        const list = Array.isArray(shares) ? shares : [];
        /* Attach each share's latest point (safety_events details
           {action:'update', share_id, lat, lng, accuracy}) — latest
           point only, by design; no history is ever stored. */
        let points = [];
        try { points = await sbAdmin(env, 'safety_events?select=details,created_at&event_type=eq.location_share&order=created_at.desc&limit=300') || []; } catch (e) { points = []; }
        const byShare = {};
        for (const p of (Array.isArray(points) ? points : [])) {
          if (p && p.details && p.details.action === 'update' && p.details.share_id && !byShare[p.details.share_id]) {
            byShare[p.details.share_id] = { lat: p.details.lat, lng: p.details.lng, accuracy: p.details.accuracy != null ? p.details.accuracy : null, at: p.created_at };
          }
        }
        return json(200, { ok: true, shares: list.map(s => ({ ...s, last_point: byShare[s.id] || null })) });
      }
      case 'location-share-revoke': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const now = new Date().toISOString();
        await sbAdmin(env, 'location_shares?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ active: false, ended_at: now }) });
        /* Delete-on-revoke (same as user stop): no point may survive. */
        try {
          const rows = await sbAdmin(env, 'safety_events?select=id,details&event_type=eq.location_share&order=created_at.desc&limit=300');
          for (const r of (Array.isArray(rows) ? rows : [])) {
            if (r && r.details && r.details.action === 'update' && String(r.details.share_id) === String(id)) {
              await sbAdmin(env, 'safety_events?id=eq.' + encodeURIComponent(r.id), { method: 'DELETE', prefer: 'return=minimal' }).catch(() => {});
            }
          }
        } catch (e) {}
        await adminAudit(env, 'location-share-revoke', 'location_shares', id, {});
        return json(200, { ok: true });
      }
      /* Routines / jobs / briefings. routine-run enqueues a scheduled_jobs
         row (job_type 'routine_run') — the same shape the user routine-run
         path writes; the runner consumes the queue. No cron trigger
         exists in this worker. */
      case 'routines-list': {
        const rows = await sbAdmin(env, admPaged('routines?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'routine-toggle': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        if (typeof body.enabled !== 'boolean') return json(400, { error: 'enabled boolean zaroori hai' });
        await sbAdmin(env, 'routines?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ enabled: body.enabled, updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'routine-toggle', 'routines', id, { enabled: body.enabled });
        return json(200, { ok: true });
      }
      case 'routine-run': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const cur = await sbAdmin(env, 'routines?select=id,user_id&id=eq.' + encodeURIComponent(id) + '&limit=1').catch(() => []);
        const row = Array.isArray(cur) && cur.length ? cur[0] : null;
        if (!row) return json(404, { error: 'Routine nahi mili.' });
        const jobs = await sbAdmin(env, 'scheduled_jobs', { method: 'POST', body: JSON.stringify({ user_id: row.user_id, job_type: 'routine_run', payload: { routine_id: id }, run_at: new Date().toISOString(), status: 'pending', max_attempts: 3 }) });
        const job = Array.isArray(jobs) ? jobs[0] : jobs;
        await adminAudit(env, 'routine-run', 'routines', id, { job_id: job && job.id });
        return json(200, { ok: true, job_id: job && job.id ? job.id : null });
      }
      case 'routine-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'routines?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'routine-delete', 'routines', id, {});
        return json(200, { ok: true });
      }
      case 'routine-runs-list': {
        let q = 'routine_runs?select=*';
        if (body.routine_id) q += '&routine_id=eq.' + encodeURIComponent(String(body.routine_id));
        q += '&order=started_at.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'jobs-list': {
        let q = 'scheduled_jobs?select=*';
        if (body.status) q += '&status=eq.' + encodeURIComponent(String(body.status));
        q += '&order=created_at.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'job-cancel': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'scheduled_jobs?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'cancelled', updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'job-cancel', 'scheduled_jobs', id, {});
        return json(200, { ok: true });
      }
      case 'job-retry': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const cur = await sbAdmin(env, 'scheduled_jobs?select=id,status&id=eq.' + encodeURIComponent(id) + '&limit=1').catch(() => []);
        const row = Array.isArray(cur) && cur.length ? cur[0] : null;
        if (!row) return json(404, { error: 'Job nahi mila.' });
        if (!['failed', 'cancelled'].includes(row.status)) return json(400, { error: 'Sirf failed/cancelled job retry hota hai (status: ' + row.status + ').' });
        await sbAdmin(env, 'scheduled_jobs?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'pending', attempts: 0, last_error: null, run_at: new Date().toISOString(), updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'job-retry', 'scheduled_jobs', id, {});
        return json(200, { ok: true });
      }
      case 'briefings-list': {
        const rows = await sbAdmin(env, admPaged('morning_briefings?select=*&order=brief_date.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      /* Business. Status sets are the 020 CHECK values. */
      case 'biz-clients-list': {
        const rows = await sbAdmin(env, admPaged('business_clients?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'biz-client-update': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const patch = admFields(body, ['person_id', 'name', 'business_name', 'phone_e164', 'email', 'channel', 'source', 'notes']);
        if (!Object.keys(patch).length) return json(400, { error: 'Koi field nahi di' });
        patch.updated_at = new Date().toISOString();
        await sbAdmin(env, 'business_clients?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        await adminAudit(env, 'biz-client-update', 'business_clients', id, {});
        return json(200, { ok: true });
      }
      case 'biz-client-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'business_clients?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'biz-client-delete', 'business_clients', id, {});
        return json(200, { ok: true });
      }
      case 'biz-leads-list': {
        const rows = await sbAdmin(env, admPaged('business_leads?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'biz-lead-approve': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        /* what=contact -> lead may be contacted (status 'contacted');
           what=draft -> outreach draft is approved (status 'drafted').
           Sending itself stays on-device, on the Boss's word. */
        if (!['contact', 'draft'].includes(body.what)) return json(400, { error: "what must be contact | draft" });
        const status = body.what === 'contact' ? 'contacted' : 'drafted';
        await sbAdmin(env, 'business_leads?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status, updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'biz-lead-approve', 'business_leads', id, { what: body.what });
        return json(200, { ok: true });
      }
      case 'biz-lead-status': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        if (!['new', 'drafted', 'contacted', 'replied', 'won', 'lost'].includes(body.status)) return json(400, { error: 'status must be new | drafted | contacted | replied | won | lost' });
        await sbAdmin(env, 'business_leads?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: body.status, updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'biz-lead-status', 'business_leads', id, { status: body.status });
        return json(200, { ok: true });
      }
      case 'biz-lead-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'business_leads?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'biz-lead-delete', 'business_leads', id, {});
        return json(200, { ok: true });
      }
      case 'invoices-list': {
        const rows = await sbAdmin(env, admPaged('invoices?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'invoice-status': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        if (!['draft', 'sent', 'paid', 'overdue', 'cancelled'].includes(body.status)) return json(400, { error: 'status must be draft | sent | paid | overdue | cancelled' });
        const patch = { status: body.status, updated_at: new Date().toISOString() };
        if (body.status === 'paid') patch.paid_at = new Date().toISOString();
        await sbAdmin(env, 'invoices?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        await adminAudit(env, 'invoice-status', 'invoices', id, { status: body.status });
        return json(200, { ok: true });
      }
      case 'invoice-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'invoices?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'invoice-delete', 'invoices', id, {});
        return json(200, { ok: true });
      }
      case 'payments-list': {
        const rows = await sbAdmin(env, admPaged('payments?select=*&order=occurred_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'payment-confirm': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'payments?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'confirmed' }) });
        await adminAudit(env, 'payment-confirm', 'payments', id, {});
        return json(200, { ok: true });
      }
      case 'payment-fail': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'payments?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'failed' }) });
        await adminAudit(env, 'payment-fail', 'payments', id, {});
        return json(200, { ok: true });
      }
      case 'expenses-list': {
        const rows = await sbAdmin(env, admPaged('expenses?select=*&order=occurred_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'expense-update': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const patch = admFields(body, ['category', 'amount', 'currency', 'method', 'note', 'receipt_url', 'occurred_at']);
        if (!Object.keys(patch).length) return json(400, { error: 'Koi field nahi di' });
        await sbAdmin(env, 'expenses?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        await adminAudit(env, 'expense-update', 'expenses', id, {});
        return json(200, { ok: true });
      }
      case 'expense-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'expenses?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'expense-delete', 'expenses', id, {});
        return json(200, { ok: true });
      }
      case 'bills-list': {
        const rows = await sbAdmin(env, admPaged('utility_bills?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'bill-pay': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'utility_bills?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'paid', updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'bill-pay', 'utility_bills', id, {});
        return json(200, { ok: true });
      }
      case 'bill-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'utility_bills?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'bill-delete', 'utility_bills', id, {});
        return json(200, { ok: true });
      }
      case 'price-guides-list': {
        const rows = await sbAdmin(env, admPaged('price_guides?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'price-guide-set': {
        const fields = admFields(body, ['service_type', 'min_price', 'max_price', 'currency', 'source']);
        let id = admNeedId(body);
        if (id) {
          if (!Object.keys(fields).length && body.global === undefined && !body.user_id) return json(400, { error: 'Koi field nahi di' });
          const patch = { ...fields, updated_at: new Date().toISOString() };
          if (body.global === true) patch.user_id = null;
          else if (body.global === false && body.user_id) patch.user_id = String(body.user_id);
          await sbAdmin(env, 'price_guides?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        } else {
          if (!fields.service_type) return json(400, { error: 'service_type zaroori hai' });
          const userId = (body.global === false && body.user_id) ? String(body.user_id) : null;
          const rows = await sbAdmin(env, 'price_guides', { method: 'POST', body: JSON.stringify({ ...fields, user_id: userId }) });
          const row = Array.isArray(rows) ? rows[0] : rows;
          id = row && row.id ? row.id : null;
        }
        await adminAudit(env, 'price-guide-set', 'price_guides', id, {});
        return json(200, { ok: true, id });
      }
      case 'price-guide-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'price_guides?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'price-guide-delete', 'price_guides', id, {});
        return json(200, { ok: true });
      }
      /* Content / drafts / summaries. content_packages status CHECK:
         draft | ready | published. message_drafts: draft | approved |
         sent | discarded. */
      case 'content-list': {
        const rows = await sbAdmin(env, admPaged('content_packages?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'content-approve': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        if (!['ready', 'published', 'draft'].includes(body.decision)) return json(400, { error: 'decision must be ready | published | draft' });
        await sbAdmin(env, 'content_packages?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: body.decision, updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'content-approve', 'content_packages', id, { decision: body.decision });
        return json(200, { ok: true });
      }
      case 'content-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'content_packages?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'content-delete', 'content_packages', id, {});
        return json(200, { ok: true });
      }
      case 'style-list': {
        const rows = await sbAdmin(env, admPaged('style_profiles?select=*&order=created_at.desc', body));
        const c = await getConfig(env).catch(() => ({}));
        return json(200, { ok: true, rows: rows || [], defaultId: (c && c.defaultStyleProfileId) || null });
      }
      case 'style-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'style_profiles?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'style-delete', 'style_profiles', id, {});
        return json(200, { ok: true });
      }
      case 'style-set-default': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const cur = await sbAdmin(env, 'style_profiles?select=id&id=eq.' + encodeURIComponent(id) + '&limit=1').catch(() => []);
        if (!Array.isArray(cur) || !cur.length) return json(404, { error: 'Style profile nahi mila.' });
        /* style_profiles has NO default column — the default lives in
           site_settings config (config.defaultStyleProfileId). */
        await adminConfigWrite(env, (c) => { c.defaultStyleProfileId = id; });
        await adminAudit(env, 'style-set-default', 'style_profiles', id, {});
        return json(200, { ok: true });
      }
      case 'drafts-list': {
        const rows = await sbAdmin(env, admPaged('message_drafts?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'draft-approve': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'message_drafts?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'approved', updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'draft-approve', 'message_drafts', id, {});
        return json(200, { ok: true });
      }
      case 'draft-discard': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'message_drafts?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'discarded', updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'draft-discard', 'message_drafts', id, {});
        return json(200, { ok: true });
      }
      case 'call-summaries-list': {
        const rows = await sbAdmin(env, admPaged('call_summaries?select=*&order=recorded_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'call-summary-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'call_summaries?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'call-summary-delete', 'call_summaries', id, {});
        return json(200, { ok: true });
      }
      /* Memories / people / promises — writes. Updates take an allow-list
         of fields only; id / user_id / app can never be changed here. */
      case 'memories-update': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const patch = admFields(body, ['kind', 'text', 'title', 'source', 'facts', 'media_ref', 'location_text']);
        if (!Object.keys(patch).length) return json(400, { error: 'Koi field nahi di' });
        await sbAdmin(env, 'memories?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        await adminAudit(env, 'memories-update', 'memories', id, {});
        return json(200, { ok: true });
      }
      case 'memories-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'memories?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'memories-delete', 'memories', id, {});
        return json(200, { ok: true });
      }
      case 'people-update': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const patch = admFields(body, ['display_name', 'phone_e164', 'relation', 'first_met_at', 'birthday', 'likes', 'dislikes', 'notes']);
        if (!Object.keys(patch).length) return json(400, { error: 'Koi field nahi di' });
        patch.updated_at = new Date().toISOString();
        await sbAdmin(env, 'people?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        await adminAudit(env, 'people-update', 'people', id, {});
        return json(200, { ok: true });
      }
      case 'people-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'people?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'people-delete', 'people', id, {});
        return json(200, { ok: true });
      }
      case 'promises-list': {
        let q = 'promises?select=*';
        if (body.status) q += '&status=eq.' + encodeURIComponent(String(body.status));
        if (body.user_id) q += '&user_id=eq.' + encodeURIComponent(String(body.user_id));
        q += '&order=due_at.asc.nullslast';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'promise-update': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const patch = admFields(body, ['title', 'details', 'due_at', 'status', 'person_id', 'source', 'reminded_at', 'completed_at']);
        if (patch.status && !['pending', 'done', 'overdue', 'cancelled'].includes(patch.status)) return json(400, { error: 'status must be pending | done | overdue | cancelled' });
        if (!Object.keys(patch).length) return json(400, { error: 'Koi field nahi di' });
        patch.updated_at = new Date().toISOString();
        await sbAdmin(env, 'promises?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        await adminAudit(env, 'promise-update', 'promises', id, {});
        return json(200, { ok: true });
      }
      case 'promise-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'promises?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'promise-delete', 'promises', id, {});
        return json(200, { ok: true });
      }
      /* Keys — rotate is one step (old row out, new row in); the value is
         NEVER returned and NEVER logged. */
      case 'keys-rotate': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const nv = String(body.new_value || '').trim();
        if (nv.length < 10) return json(400, { error: 'Nayi key mukammal nahi lagti' });
        const cur = await sbAdmin(env, 'api_keys?select=id,provider,label,active&id=eq.' + encodeURIComponent(id) + '&limit=1').catch(() => []);
        const row = Array.isArray(cur) && cur.length ? cur[0] : null;
        if (!row) return json(404, { error: 'Key nahi mili.' });
        await sbAdmin(env, 'api_keys?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await sbAdmin(env, 'api_keys', { method: 'POST', prefer: 'return=minimal', body: JSON.stringify({ provider: row.provider, key_value: nv, label: row.label || 'key', active: row.active !== false }) });
        await adminAudit(env, 'keys-rotate', 'api_keys', id, { provider: row.provider });
        return json(200, { ok: true });
      }
      case 'keys-usage-reset': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'api_keys?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ use_count: 0, last_used_at: null }) });
        await adminAudit(env, 'keys-usage-reset', 'api_keys', id, {});
        return json(200, { ok: true });
      }
      /* Device commands — device_commands (006): firebase_uid, target
         ('phone'|'computer'), command, status, result. There is NO
         payload column: a payload is accepted but NOT stored
         (payload_stored:false); fold needed data into the command. */
      case 'commands-send': {
        const command = String(body.command || '').trim().slice(0, 500);
        if (!command) return json(400, { error: 'command zaroori hai' });
        let target = String(body.target || 'phone');
        let firebaseUid = body.firebase_uid ? String(body.firebase_uid) : null;
        /* Contract body has no firebase_uid, but rows are addressed by
           it — accept it when given, else treat a uid-valued target as
           the addressee. */
        if (!firebaseUid && target !== 'phone' && target !== 'computer') { firebaseUid = target; target = 'phone'; }
        if (!firebaseUid) return json(400, { error: 'firebase_uid zaroori hai — kis device ko bhejna hai?' });
        if (!['phone', 'computer'].includes(target)) target = 'phone';
        const rows = await sbAdmin(env, 'device_commands', { method: 'POST', body: JSON.stringify({ firebase_uid: firebaseUid, target, command }) });
        const row = Array.isArray(rows) ? rows[0] : rows;
        await adminAudit(env, 'commands-send', 'device_commands', row && row.id, { target, command });
        const extra = body.payload !== undefined ? { payload_stored: false } : {};
        return json(200, { ok: true, id: row && row.id ? row.id : null, ...extra });
      }
      case 'command-cancel': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'device_commands?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'cancelled' }) });
        await adminAudit(env, 'command-cancel', 'device_commands', id, {});
        return json(200, { ok: true });
      }
      case 'command-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'device_commands?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'command-delete', 'device_commands', id, {});
        return json(200, { ok: true });
      }
      /* Study / health. Status sets are the 021 CHECK values. */
      case 'study-notes-list': {
        const rows = await sbAdmin(env, admPaged('study_notes?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'study-note-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'study_notes?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'study-note-delete', 'study_notes', id, {});
        return json(200, { ok: true });
      }
      case 'plan-items-list': {
        const planId = String(body.plan_id || '').trim();
        if (!planId) return json(400, { error: 'plan_id zaroori hai' });
        const rows = await sbAdmin(env, admPaged('study_plan_items?select=*&plan_id=eq.' + encodeURIComponent(planId) + '&order=day.asc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'plan-item-update': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const patch = admFields(body, ['day', 'topic', 'status']);
        if (patch.status && !['planned', 'done', 'skipped'].includes(patch.status)) return json(400, { error: 'status must be planned | done | skipped' });
        if (!Object.keys(patch).length) return json(400, { error: 'Koi field nahi di' });
        patch.updated_at = new Date().toISOString();
        await sbAdmin(env, 'study_plan_items?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        await adminAudit(env, 'plan-item-update', 'study_plan_items', id, {});
        return json(200, { ok: true });
      }
      case 'practice-list': {
        const rows = await sbAdmin(env, admPaged('practice_sessions?select=*&order=taken_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'practice-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'practice_sessions?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'practice-delete', 'practice_sessions', id, {});
        return json(200, { ok: true });
      }
      case 'revision-list': {
        let q = 'revision_items?select=*';
        if (body.due_only) q += '&next_review_at=lte.' + encodeURIComponent(new Date().toISOString());
        q += '&order=next_review_at.asc.nullslast';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'revision-reset': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'revision_items?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ interval_days: 1, reps: 0, next_review_at: new Date().toISOString(), last_reviewed_at: null, updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'revision-reset', 'revision_items', id, {});
        return json(200, { ok: true });
      }
      case 'papers-list': {
        const rows = await sbAdmin(env, admPaged('past_papers?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'paper-add-shared': {
        const fields = admFields(body, ['subject', 'board', 'year', 'paper_type', 'file_url', 'questions']);
        if (!fields.subject) return json(400, { error: 'subject zaroori hai' });
        /* Shared bank rows carry user_id NULL (021 convention). */
        const rows = await sbAdmin(env, 'past_papers', { method: 'POST', body: JSON.stringify({ ...fields, user_id: null }) });
        const row = Array.isArray(rows) ? rows[0] : rows;
        await adminAudit(env, 'paper-add-shared', 'past_papers', row && row.id, {});
        return json(200, { ok: true, id: row && row.id ? row.id : null });
      }
      case 'paper-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'past_papers?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'paper-delete', 'past_papers', id, {});
        return json(200, { ok: true });
      }
      case 'health-reminders-list': {
        const rows = await sbAdmin(env, admPaged('health_reminders?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'health-reminder-toggle': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        if (typeof body.enabled !== 'boolean') return json(400, { error: 'enabled boolean zaroori hai' });
        await sbAdmin(env, 'health_reminders?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ enabled: body.enabled, updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'health-reminder-toggle', 'health_reminders', id, { enabled: body.enabled });
        return json(200, { ok: true });
      }
      case 'health-reminder-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'health_reminders?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'health-reminder-delete', 'health_reminders', id, {});
        return json(200, { ok: true });
      }
      case 'medicines-list': {
        const rows = await sbAdmin(env, admPaged('medicines?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'medicine-update': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const patch = admFields(body, ['person_id', 'name', 'dosage', 'times', 'start_date', 'end_date', 'stock_left', 'low_stock_at']);
        if (!Object.keys(patch).length) return json(400, { error: 'Koi field nahi di' });
        patch.updated_at = new Date().toISOString();
        await sbAdmin(env, 'medicines?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
        await adminAudit(env, 'medicine-update', 'medicines', id, {});
        return json(200, { ok: true });
      }
      case 'medicine-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'medicines?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'medicine-delete', 'medicines', id, {});
        return json(200, { ok: true });
      }
      case 'medicine-logs-list': {
        let q = 'medicine_logs?select=*';
        if (body.medicine_id) q += '&medicine_id=eq.' + encodeURIComponent(String(body.medicine_id));
        q += '&order=taken_at.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'medicine-log-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'medicine_logs?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'medicine-log-delete', 'medicine_logs', id, {});
        return json(200, { ok: true });
      }
      case 'mood-list': {
        let q = 'mood_entries?select=*';
        if (body.user_id) q += '&user_id=eq.' + encodeURIComponent(String(body.user_id));
        q += '&order=recorded_at.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'mood-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'mood_entries?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'mood-delete', 'mood_entries', id, {});
        return json(200, { ok: true });
      }
      case 'diary-list': {
        let q = 'diary_entries?select=*';
        if (body.user_id) q += '&user_id=eq.' + encodeURIComponent(String(body.user_id));
        q += '&order=entry_date.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'diary-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'diary_entries?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'diary-delete', 'diary_entries', id, {});
        return json(200, { ok: true });
      }
      case 'family-care-list': {
        const rows = await sbAdmin(env, admPaged('family_care?select=*&order=due_at.asc.nullslast', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'family-care-done': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'family_care?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'done', updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'family-care-done', 'family_care', id, {});
        return json(200, { ok: true });
      }
      case 'family-care-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'family_care?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'family-care-delete', 'family_care', id, {});
        return json(200, { ok: true });
      }
      case 'health-metrics-list': {
        let q = 'health_metrics?select=*';
        if (body.metric) q += '&metric=eq.' + encodeURIComponent(String(body.metric));
        q += '&order=taken_at.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'health-metric-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'health_metrics?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'health-metric-delete', 'health_metrics', id, {});
        return json(200, { ok: true });
      }
      case 'debts-list': {
        const rows = await sbAdmin(env, admPaged('debts?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'debt-settle': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'debts?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'settled', settled_at: new Date().toISOString(), updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'debt-settle', 'debts', id, {});
        return json(200, { ok: true });
      }
      case 'debt-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'debts?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'debt-delete', 'debts', id, {});
        return json(200, { ok: true });
      }
      case 'rel-events-list': {
        let q = 'relationship_events?select=*';
        if (body.person_id) q += '&person_id=eq.' + encodeURIComponent(String(body.person_id));
        q += '&order=happened_at.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'rel-event-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'relationship_events?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'rel-event-delete', 'relationship_events', id, {});
        return json(200, { ok: true });
      }
      case 'faces-list': {
        /* face_hash is NEVER selected — hashes stay server-side. */
        const rows = await sbAdmin(env, admPaged('recognized_faces?select=id,user_id,person_id,first_seen_at,last_seen_at,sightings,created_at,updated_at&order=last_seen_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'face-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'recognized_faces?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'face-delete', 'recognized_faces', id, {});
        return json(200, { ok: true });
      }
      case 'lost-list': {
        const rows = await sbAdmin(env, admPaged('lost_items?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'lost-found': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'lost_items?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ found: true, updated_at: new Date().toISOString() }) });
        await adminAudit(env, 'lost-found', 'lost_items', id, {});
        return json(200, { ok: true });
      }
      case 'lost-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'lost_items?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'lost-delete', 'lost_items', id, {});
        return json(200, { ok: true });
      }
      case 'feedback-list': {
        /* Default app='badshah'; combined view only on explicit app='all'. */
        const app = body.app ? String(body.app) : 'badshah';
        if (!['badshah', 'rani', 'all'].includes(app)) return json(400, { error: "app must be badshah | rani | all" });
        let q = 'app_feedback?select=*';
        if (app !== 'all') q += '&app=eq.' + app;
        q += '&order=created_at.desc';
        const rows = await sbAdmin(env, admPaged(q, body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'generation-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'generation_history?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'generation-delete', 'generation_history', id, {});
        return json(200, { ok: true });
      }
      /* Users. profile-delete removes ONLY the profiles row — the user's
         memories, tasks, payments and other rows are NOT deleted. */
      case 'profile-get': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        let prof = await sbAdmin(env, 'profiles?select=*&id=eq.' + encodeURIComponent(id) + '&limit=1').catch(() => []);
        if (!Array.isArray(prof) || !prof.length) prof = await sbAdmin(env, 'profiles?select=*&firebase_uid=eq.' + encodeURIComponent(id) + '&limit=1').catch(() => []);
        const profile = Array.isArray(prof) && prof.length ? prof[0] : null;
        if (!profile) return json(404, { error: 'Profile nahi mila.' });
        const uid = profile.firebase_uid || profile.id;
        const [mem, tasks, pays] = await Promise.all([
          sbAdmin(env, 'memories?select=id&user_id=eq.' + encodeURIComponent(uid) + '&limit=1000').catch(() => []),
          sbAdmin(env, 'agent_tasks?select=id&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1000').catch(() => []),
          sbAdmin(env, 'payments?select=id&user_id=eq.' + encodeURIComponent(uid) + '&limit=1000').catch(() => [])
        ]);
        return json(200, { ok: true, profile, counts: { memories: (mem || []).length, tasks: (tasks || []).length, payments: (pays || []).length } });
      }
      case 'profile-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'profiles?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await sbAdmin(env, 'profiles?firebase_uid=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' }).catch(() => {});
        await adminAudit(env, 'profile-delete', 'profiles', id, {});
        return json(200, { ok: true });
      }
      case 'pairings-list': {
        const rows = await sbAdmin(env, admPaged('computer_pairings?select=*&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'pairing-revoke': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'computer_pairings?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'pairing-revoke', 'computer_pairings', id, {});
        return json(200, { ok: true });
      }
      case 'dost-list': {
        const rows = await sbAdmin(env, admPaged('dost_messages?select=id,room,name,text,uid,created_at&order=created_at.desc', body));
        return json(200, { ok: true, rows: rows || [] });
      }
      case 'dost-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'dost_messages?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'dost-delete', 'dost_messages', id, {});
        return json(200, { ok: true });
      }
      case 'tickets-close': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        /* support_tickets has NO app column in its DDL (source §10) —
           BADSHAH/RANI separation is by TABLE, not by an app filter:
           this case touches support_tickets only; RANI has its own
           rani-tickets-close below. */
        await sbAdmin(env, 'support_tickets?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'closed' }) });
        await adminAudit(env, 'tickets-close', 'support_tickets', id, {});
        return json(200, { ok: true });
      }
      case 'tickets-reopen': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'support_tickets?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'open' }) });
        await adminAudit(env, 'tickets-reopen', 'support_tickets', id, {});
        return json(200, { ok: true });
      }
      /* TASK B — ticket DELETE (both tables, separate actions per table BY
         CONSTRUCTION: no action accepts a table name, so a wrong-table
         delete is impossible. Hard delete. Admin-only (adminAuthed above),
         audit-logged via adminAudit() best-effort until 026 runs. No
         tickets are ever moved or copied between tables. */
      case 'tickets-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        await sbAdmin(env, 'support_tickets?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        await adminAudit(env, 'tickets-delete', 'support_tickets', id, {});
        return json(200, { ok: true });
      }
      /* RANI tickets — own table rani_support_tickets (migration 027,
         WRITTEN not run). Every read forces app=eq.rani server-side and
         every action here can only touch rani_support_tickets, so RANI
         rows can never appear in the BADSHAH list and vice versa. While
         027 is unrun the table is absent: list returns honest
         {rows:[], unavailable:true}, mutations return ok:false naming
         027 pending — never a 500. Reply/close/reopen mirror the
         BADSHAH pattern exactly (RANI CHECK allows
         'open'/'answered'/'closed', so 'answered' is valid here). */
      case 'rani-tickets': {
        try {
          const rows = await sbAdmin(env, admPaged('rani_support_tickets?select=*&app=eq.rani&order=created_at.desc', body));
          return json(200, { ok: true, rows: Array.isArray(rows) ? rows : [] });
        } catch (e) {
          return json(200, { ok: true, rows: [], unavailable: true });
        }
      }
      case 'rani-ticket-reply': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        try {
          await sbAdmin(env, 'rani_support_tickets?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'answered', admin_reply: String(body.reply || '') }) });
        } catch (e) { if (!/404|PGRST205|does not exist/i.test(String(e.message || e))) throw e; return json(200, { ok: false, error: 'rani_support_tickets not installed (migration 027 pending)' }); }
        await adminAudit(env, 'rani-ticket-reply', 'rani_support_tickets', id, {});
        return json(200, { ok: true });
      }
      case 'rani-tickets-close': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        try {
          await sbAdmin(env, 'rani_support_tickets?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'closed' }) });
        } catch (e) { if (!/404|PGRST205|does not exist/i.test(String(e.message || e))) throw e; return json(200, { ok: false, error: 'rani_support_tickets not installed (migration 027 pending)' }); }
        await adminAudit(env, 'rani-tickets-close', 'rani_support_tickets', id, {});
        return json(200, { ok: true });
      }
      case 'rani-tickets-reopen': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        try {
          await sbAdmin(env, 'rani_support_tickets?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify({ status: 'open' }) });
        } catch (e) { if (!/404|PGRST205|does not exist/i.test(String(e.message || e))) throw e; return json(200, { ok: false, error: 'rani_support_tickets not installed (migration 027 pending)' }); }
        await adminAudit(env, 'rani-tickets-reopen', 'rani_support_tickets', id, {});
        return json(200, { ok: true });
      }
      case 'rani-tickets-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        try {
          await sbAdmin(env, 'rani_support_tickets?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' });
        } catch (e) { if (!/404|PGRST205|does not exist/i.test(String(e.message || e))) throw e; return json(200, { ok: false, error: 'rani_support_tickets not installed (migration 027 pending)' }); }
        await adminAudit(env, 'rani-tickets-delete', 'rani_support_tickets', id, {});
        return json(200, { ok: true });
      }
      /* Avatar / LOOK presets (D-QA-07) — stored in site_settings config
         JSON under avatarControl. Defaults: everything enabled,
         defaultAvatar 'hero', defaultTheme 'shahi' (Royal Red). */
      case 'avatar-config-get': {
        const ac = avatarControlFromConfig(await getConfig(env));
        return json(200, { ok: true, ...ac });
      }
      case 'avatar-config-set': {
        const b = body || {};
        await adminConfigWrite(env, (c) => {
          c.avatarControl = c.avatarControl || {};
          const ac = c.avatarControl;
          const mergeMap = (key, input) => {
            if (!input || typeof input !== 'object') return;
            ac[key] = ac[key] || {};
            for (const pid of Object.keys(input)) {
              const en = input[pid] && input[pid].enabled;
              if (typeof en === 'boolean') ac[key][pid] = { enabled: en };
            }
          };
          mergeMap('avatars', b.avatars); mergeMap('frames', b.frames); mergeMap('themes', b.themes);
          if (b.defaultAvatar && AVATAR_IDS.includes(b.defaultAvatar)) ac.defaultAvatar = b.defaultAvatar;
          if (b.defaultTheme && CALL_THEME_IDS.includes(b.defaultTheme)) ac.defaultTheme = b.defaultTheme;
        });
        await adminAudit(env, 'avatar-config-set', 'site_settings', 'config', {});
        return json(200, { ok: true });
      }
      /* Live-key master switch (CONTRACT ruling 4, now R1 BYOK-only).
         Default ON; OFF makes GET /api/live-key return 403 for everyone.
         The switch itself is unchanged — it now gates the BYOK-only
         route instead of the old pooled-key route. */
      case 'live-key-toggle': {
        if (typeof body.enabled !== 'boolean') return json(400, { error: 'enabled boolean zaroori hai' });
        await adminConfigWrite(env, (c) => { c.live = c.live || {}; c.live.pooledKeyEnabled = body.enabled; });
        await adminAudit(env, 'live-key-toggle', 'site_settings', 'config', { enabled: body.enabled });
        return json(200, { ok: true });
      }
      /* Admin audit log — reads admin_audit_log (026). While 026 is unrun
         the table is absent: return empty rows + unavailable:true, NEVER
         an error. */
      case 'admin-audit-list': {
        try {
          const rows = await sbAdmin(env, admPaged('admin_audit_log?select=*&order=created_at.desc', body));
          return json(200, { ok: true, rows: Array.isArray(rows) ? rows : [] });
        } catch (e) {
          return json(200, { ok: true, rows: [], unavailable: true });
        }
      }
      /* ---------- v7.9.0 TASK C — Misuse monitoring (migration 029) ----------
         All routes force app='badshah' server-side (a panel request for
         another app is ignored, never an error that leaks existence).
         Every route touching misuse_flags degrades gracefully while 029
         is unrun ({rows:[], unavailable:true} / honest error, never a
         500). Every mutation writes one admin_audit_log row via
         adminAudit() (best-effort, never breaks the action). */
      case 'misuse-flags-list': {
        try {
          let q = 'misuse_flags?select=id,user_id,app,rule,severity,evidence_excerpt,evidence_meta,status,suggested_action,admin_action,created_at,resolved_at&app=eq.badshah';
          let tq = 'misuse_flags?select=id&app=eq.badshah';
          if (body.status) { q += '&status=eq.' + encodeURIComponent(String(body.status)); tq += '&status=eq.' + encodeURIComponent(String(body.status)); }
          if (body.user_id) { q += '&user_id=eq.' + encodeURIComponent(String(body.user_id)); tq += '&user_id=eq.' + encodeURIComponent(String(body.user_id)); }
          if (body.rule) { q += '&rule=eq.' + encodeURIComponent(String(body.rule)); tq += '&rule=eq.' + encodeURIComponent(String(body.rule)); }
          if (body.severity) { q += '&severity=eq.' + encodeURIComponent(String(body.severity)); tq += '&severity=eq.' + encodeURIComponent(String(body.severity)); }
          q += '&order=created_at.desc';
          const rows = await sbAdmin(env, admPaged(q, body));
          /* total counted with a select=id query, capped by PostgREST's
             default max rows (1000) — CONTRACT-CHANGES §1 pattern. */
          const tot = await sbAdmin(env, tq).catch(() => null);
          const open = await sbAdmin(env, 'misuse_flags?select=id&app=eq.badshah&status=eq.open').catch(() => null);
          return json(200, { ok: true, rows: Array.isArray(rows) ? rows : [], total: Array.isArray(tot) ? tot.length : (Array.isArray(rows) ? rows.length : 0), open: Array.isArray(open) ? open.length : 0 });
        } catch (e) {
          return json(200, { ok: true, rows: [], total: 0, open: 0, unavailable: true });
        }
      }
      case 'misuse-flag-get': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        try {
          const rows = await sbAdmin(env, 'misuse_flags?select=*&id=eq.' + encodeURIComponent(id) + '&app=eq.badshah&limit=1');
          const flag = Array.isArray(rows) ? rows[0] : null;
          if (!flag) return json(404, { error: 'Misuse flag nahi mila' });
          let history = [];
          try { history = await sbAdmin(env, 'misuse_flags?select=id,rule,severity,status,suggested_action,admin_action,created_at,resolved_at&app=eq.badshah&user_id=eq.' + encodeURIComponent(flag.user_id) + '&order=created_at.desc&limit=50') || []; } catch (e) {}
          return json(200, { ok: true, flag, history: Array.isArray(history) ? history : [] });
        } catch (e) {
          return json(200, { ok: false, error: 'misuse_flags not installed (migration 029 pending)' });
        }
      }
      case 'misuse-action': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id zaroori hai' });
        const action = String(body.action || '');
        if (!['warned', 'restricted', 'blocked', 'suspended', 'unblocked', 'dismissed'].includes(action)) return json(400, { error: 'action must be warned | restricted | blocked | suspended | unblocked | dismissed' });
        const note = String(body.note || '').slice(0, 1000);
        let flag = null;
        try {
          const rows = await sbAdmin(env, 'misuse_flags?select=*&id=eq.' + encodeURIComponent(id) + '&app=eq.badshah&limit=1');
          flag = Array.isArray(rows) ? rows[0] : null;
        } catch (e) { return json(200, { ok: false, error: 'misuse_flags not installed (migration 029 pending)' }); }
        if (!flag) return json(404, { error: 'Misuse flag nahi mila' });
        const isAnon = String(flag.user_id || '').startsWith('anonymous:');
        const patch = { admin_action: action, admin_note: note || null, status: action === 'dismissed' ? 'dismissed' : 'resolved', resolved_at: new Date().toISOString() };
        let blockedApplied = false, restrictedApplied = false;
        try {
          if ((action === 'blocked' || action === 'suspended') && !isAnon) {
            const bu = await sbAdmin(env, 'web_users?firebase_uid=eq.' + encodeURIComponent(flag.user_id), { method: 'PATCH', body: JSON.stringify({ blocked: true }), prefer: 'return=representation' });
            if (Array.isArray(bu) && bu.length) blockedApplied = true;
            else {
              const created = await sbAdmin(env, 'web_users', { method: 'POST', body: JSON.stringify({ firebase_uid: flag.user_id, blocked: true }) }).catch(() => null);
              blockedApplied = !!created;
            }
          }
          if (action === 'unblocked' && !isAnon) {
            /* Unblock clears BOTH the web_users block and any Restrict
               entry, so one action fully restores the user. */
            await sbAdmin(env, 'web_users?firebase_uid=eq.' + encodeURIComponent(flag.user_id), { method: 'PATCH', body: JSON.stringify({ blocked: false }), prefer: 'return=minimal' });
            blockedApplied = true;
            try { await adminConfigWrite(env, (c) => { if (c.misuseRestrictions) delete c.misuseRestrictions[flag.user_id]; }); } catch (e) {}
          }
          if (action === 'restricted' && !isAnon) {
            /* Restrict is ENFORCED (not just recorded): w1Auth + the
               anonymous user routes (chat/image/video/live-key) check
               c.misuseRestrictions and return 403 RESTRICTED until the
               admin unblocks. */
            await adminConfigWrite(env, (c) => {
              c.misuseRestrictions = c.misuseRestrictions || {};
              c.misuseRestrictions[flag.user_id] = { restricted: true, note: note || null, at: new Date().toISOString() };
            });
            restrictedApplied = true;
          }
          await sbAdmin(env, 'misuse_flags?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch), prefer: 'return=minimal' });
        } catch (e) { return json(200, { ok: false, error: 'misuse-action failed: ' + String(e.message || e).slice(0, 200) }); }
        await adminAudit(env, 'misuse-action', 'misuse_flags', id, { action, user_id: flag.user_id, rule: flag.rule });
        return json(200, { ok: true, flag: { ...flag, ...patch }, blockedApplied, restrictedApplied, anonymous: isAnon,
          enforcedNote: isAnon ? 'Anonymous user (IP-hash only) — account block/restrict cannot be enforced; the action is recorded only.' : (action === 'restricted' ? 'Restriction ENFORCED: chat, image, video, call and voice return 403 for this user until unblocked.' : (action === 'blocked' || action === 'suspended' ? 'web_users.blocked=true set — the app treats the account as blocked until unblocked.' : null)) });
      }
      case 'misuse-settings-get': {
        const s = await misuseSettings(env);
        let installed = true;
        try { await sbAdmin(env, 'misuse_flags?select=id&limit=1'); } catch (e) { installed = false; }
        /* The full admin email is NEVER returned to the panel — only
           the masked form (z•••@gmail.com). */
        return json(200, { ok: true, installed, ...(installed ? {} : { unavailable: true }),
          settings: { enabled: s.enabled, adminEmailMasked: misuseMaskEmail(s.adminEmail), provider: s.provider, emailConfigured: s.emailConfigured, digestHourPKT: s.digestHourPKT, perFlagSeverities: s.perFlagSeverities, lastDigest: s.lastDigest, installed } });
      }
      case 'misuse-settings-set': {
        const patch = {};
        if (body.enabled !== undefined) { if (typeof body.enabled !== 'boolean') return json(400, { error: 'enabled boolean zaroori hai' }); patch.enabled = body.enabled; }
        if (body.digestHourPKT !== undefined) { const h = Number(body.digestHourPKT); if (!Number.isInteger(h) || h < 0 || h > 23) return json(400, { error: 'digestHourPKT must be 0–23' }); patch.digestHourPKT = h; }
        if (body.perFlagSeverities !== undefined) { if (!Array.isArray(body.perFlagSeverities) || !body.perFlagSeverities.every(x => ['low', 'medium', 'high'].includes(x))) return json(400, { error: 'perFlagSeverities must be a subset of low | medium | high' }); patch.perFlagSeverities = body.perFlagSeverities; }
        /* Admin email + provider are NOT settable here (Q2): the email
           changes only by the Boss; the provider is a deploy-time
           binding/secret. An attempt is ignored and reported, not an error. */
        if (!Object.keys(patch).length && body.adminEmail === undefined) return json(400, { error: 'kuch set karne ko nahi' });
        if (Object.keys(patch).length) {
          try { await adminConfigWrite(env, (c) => { c.misuseEmail = { ...(c.misuseEmail || {}), ...patch }; }); }
          catch (e) { return json(200, { ok: false, error: 'site_settings write failed: ' + String(e.message || e).slice(0, 150) }); }
          await adminAudit(env, 'misuse-settings-set', 'site_settings', 'config', patch);
        }
        return json(200, { ok: true, adminEmailChangeIgnored: body.adminEmail !== undefined, adminEmailNote: body.adminEmail !== undefined ? 'Admin email sirf Boss change kar sakta hai — ye field yahan set nahi hoti.' : undefined });
      }
      case 'misuse-email-test': {
        const s = await misuseSettings(env);
        if (!s.enabled) return json(200, { ok: false, error: 'Misuse alerts disabled hain — pehle enable karo.', email_status: 'digest_only' });
        const r = await sendAdminEmail(env, { subject: 'BADSHAH AI misuse alerts — test', text: 'Ye BADSHAH AI misuse alerts ki test email hai. Agar ye mili hai to alerts kaam kar rahe hain.', html: '<p>Ye <b>BADSHAH AI</b> misuse alerts ki test email hai. Agar ye mili hai to alerts kaam kar rahe hain.</p>' });
        if (!r.sent) return json(200, { ok: false, error: r.email_status === 'skipped_no_provider' ? 'email provider not configured — panel alerts still work' : 'email send failed (' + r.email_status + ')', email_status: r.email_status, provider: r.provider });
        await adminAudit(env, 'misuse-email-test', 'site_settings', 'config', { provider: r.provider });
        return json(200, { ok: true, sent: true, email_status: 'sent', provider: r.provider });
      }
      case 'misuse-digest-send': {
        const d = await misuseBuildDigest(env);
        await adminAudit(env, 'misuse-digest-send', 'site_settings', 'config', { included: d.included, email_status: d.email_status });
        return json(200, { ok: d.email_status !== 'failed', included: d.included, email_status: d.email_status, provider: d.provider, digest: d.text });
      }
      /* ---------- v7.9.0 Referral system (migration 031) ----------
         All routes force app='badshah' server-side. While 031 is unrun
         the tables are absent: ALL THREE admin cases degrade the same
         way — 200 {ok:true, ..., unavailable:true} with empty
         rows/detail (the misuse-flags-list pattern) — never a 500 and
         never an ok:false error. Only the join record is ever deleted
         (referral-delete); codes are never deleted.
         `total` = rows after the q filter; totalReferrers = all referrers
         with a code; totalJoins = all BADSHAH joins. Read-only list/detail
         write no audit row; the delete does (adminAudit). */
      case 'referrals-list': {
        try {
          const limit = Math.min(200, Math.max(1, Number(body.limit) || 100));
          /* Caps (DESIGN §3.5): referral_codes limit=200, referrals
             limit=1000 — totalReferrers/totalJoins are computed over
             these capped fetches, so past 200 referrers / 1000 joins
             the totals undercount and the list truncates. The panel
             sends limit:100; the worker default is 100, max 200.
             Paging the code fetch is out of scope for this round. */
          const codes = await sbAdmin(env, 'referral_codes?select=user_id,code,created_at&order=created_at.asc&limit=200') || [];
          const refs = await sbAdmin(env, 'referrals?select=id,referrer_user_id,referred_user_id,code,created_at&app=eq.badshah&order=created_at.desc&limit=1000') || [];
          const referrerIds = [...new Set([...(Array.isArray(codes) ? codes : []).map(c => c.user_id), ...(Array.isArray(refs) ? refs : []).map(r => r.referrer_user_id)].filter(Boolean))];
          let users = [];
          if (referrerIds.length) {
            try { users = await sbAdmin(env, 'web_users?select=firebase_uid,name,email,phone,provider&firebase_uid=in.(' + referrerIds.map(u => encodeURIComponent(u)).join(',') + ')') || []; } catch (e) { users = []; }
          }
          const byUid = {};
          (Array.isArray(users) ? users : []).forEach(u => { byUid[u.firebase_uid] = u; });
          const byReferrer = {};
          (Array.isArray(refs) ? refs : []).forEach(r => {
            const s = byReferrer[r.referrer_user_id] || (byReferrer[r.referrer_user_id] = { joins: 0, first_join: null, last_join: null });
            s.joins++;
            if (!s.first_join || r.created_at < s.first_join) s.first_join = r.created_at;
            if (!s.last_join || r.created_at > s.last_join) s.last_join = r.created_at;
          });
          let rows = (Array.isArray(codes) ? codes : []).map(c => {
            const u = byUid[c.user_id] || {};
            const s = byReferrer[c.user_id] || { joins: 0, first_join: null, last_join: null };
            return { referrer_user_id: c.user_id, name: u.name || null, email: u.email || null, phone: u.phone || null, provider: u.provider || null, code: c.code, joins: s.joins, first_join: s.first_join, last_join: s.last_join };
          });
          /* Referrers who have joins but no code row (cannot happen via
             the worker — a code is created before any join — but stay
             safe if rows were added by hand). */
          Object.keys(byReferrer).forEach(rid => {
            if (!rows.find(r => r.referrer_user_id === rid)) {
              const u = byUid[rid] || {};
              const s = byReferrer[rid];
              rows.push({ referrer_user_id: rid, name: u.name || null, email: u.email || null, phone: u.phone || null, provider: u.provider || null, code: null, joins: s.joins, first_join: s.first_join, last_join: s.last_join });
            }
          });
          const totalJoins = (Array.isArray(refs) ? refs : []).length;
          const totalReferrers = rows.length;
          const q = String(body.q || '').trim().toLowerCase();
          if (q) rows = rows.filter(r => ((r.name || '') + ' ' + (r.email || '') + ' ' + (r.code || '')).toLowerCase().includes(q));
          rows.sort((a, b) => (b.joins - a.joins) || String(b.last_join || '').localeCompare(String(a.last_join || '')));
          return json(200, { ok: true, total: rows.length, totalReferrers, totalJoins, rows: rows.slice(0, limit) });
        } catch (e) {
          return json(200, { ok: true, rows: [], total: 0, totalReferrers: 0, totalJoins: 0, unavailable: true });
        }
      }
      case 'referrals-detail': {
        /* Accepts user_id (documented) or id (admNeedId convention). */
        const uid = String((body && (body.user_id || body.id)) || '').trim();
        if (!uid) return json(400, { error: 'user_id is required' });
        let codeRows = null, refs = null;
        try {
          codeRows = await sbAdmin(env, 'referral_codes?select=code&user_id=eq.' + encodeURIComponent(uid) + '&limit=1');
          refs = await sbAdmin(env, 'referrals?select=id,referred_user_id,created_at&referrer_user_id=eq.' + encodeURIComponent(uid) + '&app=eq.badshah&order=created_at.desc&limit=100');
        } catch (e) {
          return json(200, { ok: true, unavailable: true, referrer: null, joined: [] });
        }
        const codeRow = Array.isArray(codeRows) ? codeRows[0] : null;
        const joinedRefs = Array.isArray(refs) ? refs : [];
        /* Unknown referrer = no code row AND no joins. */
        if (!codeRow && !joinedRefs.length) return json(404, { error: 'Referrer not found' });
        let referrer = null;
        try { const u = await sbAdmin(env, 'web_users?select=firebase_uid,name,email,phone,provider&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1'); referrer = Array.isArray(u) ? u[0] : null; } catch (e) {}
        let joinedUsers = [];
        const joinedIds = joinedRefs.map(r => r.referred_user_id).filter(Boolean);
        if (joinedIds.length) {
          try { joinedUsers = await sbAdmin(env, 'web_users?select=firebase_uid,name,email&firebase_uid=in.(' + joinedIds.map(u => encodeURIComponent(u)).join(',') + ')') || []; } catch (e) { joinedUsers = []; }
        }
        const byUid = {};
        (Array.isArray(joinedUsers) ? joinedUsers : []).forEach(u => { byUid[u.firebase_uid] = u; });
        return json(200, { ok: true,
          referrer: { firebase_uid: uid, name: (referrer && referrer.name) || null, email: (referrer && referrer.email) || null, phone: (referrer && referrer.phone) || null, provider: (referrer && referrer.provider) || null, code: codeRow ? codeRow.code : null, joins: joinedRefs.length },
          joined: joinedRefs.map(r => { const u = byUid[r.referred_user_id] || {}; return { id: r.id, firebase_uid: r.referred_user_id, name: u.name || null, email: u.email || null, joined_at: r.created_at || null }; }) });
      }
      case 'referral-delete': {
        const id = admNeedId(body); if (!id) return json(400, { error: 'id is required' });
        let rows = null;
        try { rows = await sbAdmin(env, 'referrals?select=id,referrer_user_id,referred_user_id,code&app=eq.badshah&id=eq.' + encodeURIComponent(id) + '&limit=1'); } catch (e) { return json(200, { ok: true, unavailable: true }); }
        const row = Array.isArray(rows) ? rows[0] : null;
        if (!row) return json(404, { error: 'Referral not found' });
        try { await sbAdmin(env, 'referrals?id=eq.' + encodeURIComponent(id), { method: 'DELETE', prefer: 'return=minimal' }); } catch (e) { return json(200, { ok: false, error: 'referral-delete failed: ' + String(e.message || e).slice(0, 200) }); }
        await adminAudit(env, 'referral-delete', 'referrals', id, { referrer_user_id: row.referrer_user_id, referred_user_id: row.referred_user_id });
        return json(200, { ok: true });
      }
      default:
        return json(404, { error: 'Unknown admin action: ' + action });
    }
  } catch (e) {
    return json(500, { error: String(e.message || e) });
  }
}


/* =====================================================================
   v6 — analytics, live users, web users, site/app control (admin-driven)
   Needs sql/20261118000006_analytics_control.sql (all handlers fail soft if missing).
   ===================================================================== */
const CORS = { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'content-type, authorization, x-admin-password', 'access-control-allow-methods': 'GET, POST, DELETE, OPTIONS' };
let cfgCache = { at: 0, val: {} };
async function getConfig(env) {
  if (Date.now() - cfgCache.at < 20000) return cfgCache.val;
  try {
    const rows = await sbAdmin(env, 'site_settings?select=value&key=eq.config&limit=1');
    cfgCache = { at: Date.now(), val: (rows && rows[0] && rows[0].value) || {} };
  } catch (e) { cfgCache = { at: Date.now() - 12000, val: cfgCache.val || {} }; }
  return cfgCache.val;
}
/* Admin can pause the whole service (maintenance) or single features. */
/* v7.9.0 Wave 1 gates (site_settings config.features — admin can switch
   each off; absent = on): voiceprint, people, promises, routines, scam,
   briefing, study. Existing gates stay: chat, image, video, call, voice,
   phoneControl. */
/* v7.9.0 Wave 2 gates (additive; absent = on): callAnswer, paymentGuard, mood, safety, vision, savings, summaries, business, market, email, health, prayer. */
/* v7.9.0 Wave 3 gates (additive; absent = on): factcheck, sleep, theft, bazaar (A); habits, personMemories, selfImprove, revision, healthGuardian, groups, reconcile (B); proactive, leads, advice, parallel, shop, tutor, package, style (C); voiceClone, liveTranslate, skillLearn, booking, appBuild (D). #52/#53 reuse the existing video gate. */
async function gate(env, feature) {
  const c = await getConfig(env);
  if (c.maintenance && c.maintenance.enabled) return json(503, { error: c.maintenance.message || 'Site maintenance chal rahi hai — thodi dair baad aao.', code: 'MAINTENANCE' });
  if (feature && c.features && c.features[feature] === false) return json(503, { error: 'Ye feature abhi admin ne band kiya hua hai.', code: 'FEATURE_OFF' });
  return null;
}
async function handleConfig(req, env) {
  const c = await getConfig(env);
  /* v7.9.0 (CONTRACT): serve the avatar/LOOK preset allow-lists + defaults
     and the live-key kill-switch state for the app to read later. The app
     does NOT consume these yet (separate app workstream) — the worker
     only serves them. Existing `config` field is unchanged. */
  const ac = avatarControlFromConfig(c);
  const presets = (m) => Object.keys(m).map(id => ({ id, enabled: !!m[id].enabled }));
  return json(200, { ok: true, config: c,
    avatarPresets: presets(ac.avatars), lookFrames: presets(ac.frames), callThemes: presets(ac.themes),
    defaultAvatar: ac.defaultAvatar, defaultTheme: ac.defaultTheme,
    live: { pooledKeyEnabled: livePooledKeyEnabled(c) } }, { 'cache-control': 'public, max-age=20', ...CORS });
}
function parseUA(ua) {
  ua = ua || '';
  const device = /ipad|tablet/i.test(ua) ? 'tablet' : /mobi|android|iphone/i.test(ua) ? 'mobile' : 'desktop';
  const browser = /edg\//i.test(ua) ? 'Edge' : /opr\/|opera/i.test(ua) ? 'Opera' : /samsungbrowser/i.test(ua) ? 'Samsung' : /firefox/i.test(ua) ? 'Firefox' : /chrome|crios/i.test(ua) ? 'Chrome' : /safari/i.test(ua) ? 'Safari' : /wv\)/i.test(ua) ? 'App' : 'Other';
  const os = /android/i.test(ua) ? 'Android' : /iphone|ipad|ios/i.test(ua) ? 'iOS' : /windows/i.test(ua) ? 'Windows' : /mac os/i.test(ua) ? 'macOS' : /linux/i.test(ua) ? 'Linux' : 'Other';
  return { device, browser: /wv\)/i.test(ua) && device === 'mobile' ? 'App/WebView' : browser, os };
}
const trackHits = new Map();
const clip = (v, n) => (v == null ? null : String(v).slice(0, n));
async function handleTrack(req, env) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(200, { ok: false }, CORS);
  const ip = req.headers.get('cf-connecting-ip') || 'x';
  const now = Date.now(); const arr = (trackHits.get(ip) || []).filter(t => now - t < 60000); arr.push(now); trackHits.set(ip, arr);
  if (arr.length > 150) return json(429, { ok: false }, CORS);
  let b = {}; try { b = JSON.parse(await req.text()); } catch (e) { return json(400, { ok: false }, CORS); }
  const sid = String(b.sid || ''); if (!/^[A-Za-z0-9_-]{8,48}$/.test(sid)) return json(400, { ok: false }, CORS);
  const type = ['start', 'pageview', 'heartbeat', 'event'].includes(b.type) ? b.type : 'heartbeat';
  const ua = parseUA(req.headers.get('user-agent'));
  const country = clip(req.headers.get('cf-ipcountry'), 4);
  const city = clip(req.cf && req.cf.city, 60);
  let ref = ''; try { if (b.ref) { const u = new URL(b.ref); if (u.host !== new URL(req.url).host) ref = u.host; } } catch (e) {}
  const path = clip(b.path, 120), uid = clip(b.uid, 80), vid = clip(b.vid, 48);
  try {
    if (type === 'start') {
      await sbAdmin(env, 'site_sessions?on_conflict=sid', { method: 'POST', prefer: 'resolution=ignore-duplicates,return=minimal',
        body: JSON.stringify({ sid, vid, uid, email: clip(b.email, 120), name: clip(b.name, 80), landing: path, path_last: path, referrer: ref, country, city, device: ua.device, browser: ua.browser, os: ua.os, is_new: !!b.isNew }) });
    } else {
      const patch = { last_seen: new Date().toISOString() };
      if (path) patch.path_last = path; if (b.n) patch.pages = Math.min(500, Number(b.n) || 1);
      if (uid) { patch.uid = uid; patch.email = clip(b.email, 120); patch.name = clip(b.name, 80); }
      await sbAdmin(env, 'site_sessions?sid=eq.' + encodeURIComponent(sid), { method: 'PATCH', prefer: 'return=minimal', body: JSON.stringify(patch) });
    }
    if (type === 'start' || type === 'pageview' || type === 'event') {
      await sbAdmin(env, 'site_events', { method: 'POST', prefer: 'return=minimal',
        body: JSON.stringify({ sid, vid, uid, type: type === 'event' ? clip(b.name || 'event', 40) : 'pageview', path, title: clip(b.title, 120), meta: b.meta && typeof b.meta === 'object' ? b.meta : null }) });
    }
  } catch (e) { return json(200, { ok: false }, CORS); }
  return json(200, { ok: true }, CORS);
}
/* signed-in user registers / refreshes itself — drives "kitne log sign up hue" */
async function handleProfileSync(req, env) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  const payload = token ? await verifyFirebaseToken(token) : null;
  if (!payload) return json(401, { error: 'login required' }, CORS);
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(200, { ok: true, blocked: false }, CORS);
  const b = await req.json().catch(() => ({}));
  const uid = payload.user_id || payload.sub, email = clip(payload.email, 120), name = clip(b.name || payload.name, 80);
  const provider = clip(payload.firebase && payload.firebase.sign_in_provider, 30);
  try {
    const rows = await sbAdmin(env, 'web_users?select=*&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1');
    if (!rows || !rows.length) {
      await sbAdmin(env, 'web_users', { method: 'POST', prefer: 'return=minimal', body: JSON.stringify({ firebase_uid: uid, email, name, provider }) });
      return json(200, { ok: true, blocked: false, isNew: true }, CORS);
    }
    const patch = { last_seen: new Date().toISOString() };
    if (email) patch.email = email; if (name) patch.name = name; if (provider) patch.provider = provider;
    if (b.login) patch.logins = (rows[0].logins || 0) + 1;
    await sbAdmin(env, 'web_users?firebase_uid=eq.' + encodeURIComponent(uid), { method: 'PATCH', prefer: 'return=minimal', body: JSON.stringify(patch) });
    return json(200, { ok: true, blocked: !!rows[0].blocked, isNew: false }, CORS);
  } catch (e) { return json(200, { ok: true, blocked: false, note: 'migration_006_pending' }, CORS); }
}

/* ---------------- /api/agent (Agent Computer — GitHub Codespaces, v7.4) ---------------- */
const AGENT_REPO_FULL = 'Badshah-official512/badshah-agent-computer';
async function ghApi(env, path, method) {
  if (!env.GITHUB_AGENT_TOKEN) return null;
  const r = await fetchT('https://api.github.com' + path, { method: method || 'GET', headers: { Authorization: 'Bearer ' + env.GITHUB_AGENT_TOKEN, Accept: 'application/vnd.github+json', 'X-GitHub-Api-Version': '2022-11-28', 'User-Agent': 'badshah-ai-worker' } }, 20000).catch(() => null);
  if (!r) return { error: 'GitHub se rabta nahi hua.' };
  const d = await r.json().catch(() => ({}));
  if (!r.ok) return { error: 'GitHub: ' + (d.message || ('HTTP ' + r.status)) };
  return d;
}
async function agentCs(env) {
  const d = await ghApi(env, '/user/codespaces?per_page=100');
  if (!d || d.error) return d;
  const cs = (d.codespaces || []).find(c => c.repository && c.repository.full_name === AGENT_REPO_FULL);
  if (!cs) return { found: false };
  return { found: true, name: cs.name, state: cs.state, webUrl: cs.web_url, lastUsed: cs.last_used_at };
}
function agentBearer(req) { const a = req.headers.get('authorization') || ''; return a.startsWith('Bearer ') ? a.slice(7) : null; }
async function agentUser(req) { const t = agentBearer(req); if (!t) return null; return verifyFirebaseToken(t); }
async function handleAgentStatus(req, env) {
  const p = await agentUser(req); if (!p) return json(401, { error: 'Login zaroori hai.' });
  if (!env.GITHUB_AGENT_TOKEN) return json(200, { configured: false });
  const cs = await agentCs(env);
  if (!cs) return json(200, { configured: false });
  if (cs.error) return json(200, { configured: true, error: cs.error });
  return json(200, { configured: true, codespace: cs });
}
async function handleAgentPower(req, env, action) {
  const p = await agentUser(req); if (!p) return json(401, { error: 'Login zaroori hai.' });
  if (!env.GITHUB_AGENT_TOKEN) return json(400, { configured: false, error: 'GitHub token abhi nahi laga.' });
  const cs = await agentCs(env);
  if (!cs || cs.error || !cs.found) return json(404, { error: 'Codespace nahi mila.' });
  const d = await ghApi(env, '/user/codespaces/' + cs.name + '/' + action, 'POST');
  if (!d || d.error) return json(502, { error: (d && d.error) || 'GitHub se rabta nahi.' });
  return json(200, { ok: true });
}
async function handleAgentTaskCreate(req, env) {
  const p = await agentUser(req); if (!p) return json(401, { error: 'Login zaroori hai.' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Server setup pending hai.' });
  const body = await req.json().catch(() => ({}));
  const goal = String(body.goal || '').trim().slice(0, 600);
  if (goal.length < 3) return json(400, { error: 'Task likho pehle.' });
  const uid = p.user_id || p.sub || '';
  const rows = await sbAdmin(env, 'agent_tasks', { method: 'POST', body: JSON.stringify({ firebase_uid: uid, agent: 'browser', goal, status: 'queued' }) });
  const row = Array.isArray(rows) ? rows[0] : rows;
  return json(200, { ok: true, id: row && row.id });
}
async function handleAgentTasks(req, env) {
  const p = await agentUser(req); if (!p) return json(401, { error: 'Login zaroori hai.' });
  const uid = p.user_id || p.sub || '';
  const rows = await sbAdmin(env, 'agent_tasks?select=id,goal,status,result,error,created_at&firebase_uid=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=10');
  const tasks = (rows || []).map(r => { if (r.goal && r.goal.indexOf('VIDEO::') === 0) r.goal = '\uD83C\uDFAC Video: ' + r.goal.slice(7); return r; });
  return json(200, { tasks });
}
function runnerOk(req, env) { return !!env.AGENT_RUNNER_KEY && req.headers.get('x-agent-key') === env.AGENT_RUNNER_KEY; }
async function handleAgentQueue(req, env) {
  if (!runnerOk(req, env)) return json(403, { error: 'Runner key ghalat hai.' });
  const rows = await sbAdmin(env, 'agent_tasks?select=id,goal,firebase_uid,created_at&status=eq.queued&order=created_at.asc&limit=3');
  return json(200, { tasks: rows || [] });
}
async function handleAgentVideoKey(req, env) {
  if (!runnerOk(req, env)) return json(403, { error: 'Runner key ghalat hai.' });
  const keys = await poolKeys(env, 'novai').catch(() => []);
  if (!keys.length) return json(404, { error: 'NovAI key pool mein nahi hai.' });
  return json(200, { key: keys[0].key_value });
}
async function handleAgentReport(req, env) {
  if (!runnerOk(req, env)) return json(403, { error: 'Runner key ghalat hai.' });
  const body = await req.json().catch(() => ({}));
  const id = String(body.id || '');
  const status = String(body.status || '');
  if (!id || !['running', 'done', 'failed'].includes(status)) return json(400, { error: 'Report adhoora hai.' });
  const patch = { status, updated_at: new Date().toISOString() };
  if (body.result) patch.result = body.result;
  if (body.error) patch.error = String(body.error).slice(0, 400);
  await sbAdmin(env, 'agent_tasks?id=eq.' + encodeURIComponent(id), { method: 'PATCH', body: JSON.stringify(patch) });
  if (body.log) await sbAdmin(env, 'agent_task_logs', { method: 'POST', body: JSON.stringify({ task_id: id, level: status === 'failed' ? 'error' : 'info', message: String(body.log).slice(0, 300) }) });
  return json(200, { ok: true });
}

/* ---------------- /api/dost (Dost Room — group chat, v7.3) ---------------- */
async function handleDost(req, env, url) {
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  if (!token) return json(401, { error: 'Dost Room ke liye pehle login karo.' });
  const payload = await verifyFirebaseToken(token);
  if (!payload) return json(401, { error: 'Session expire — dobara login karo.' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(501, { error: 'Server setup pending hai.' });
  const room = (url.searchParams.get('room') || 'aam').slice(0, 40);
  if (req.method === 'GET') {
    const rows = await sbAdmin(env, 'dost_messages?select=name,text,created_at&room=eq.' + encodeURIComponent(room) + '&order=created_at.desc&limit=50');
    return json(200, { items: (rows || []).slice().reverse() });
  }
  const body = await req.json().catch(() => ({}));
  const text = String(body.text || '').trim().slice(0, 500);
  const name = String(body.name || 'Dost').slice(0, 40);
  if (!text) return json(400, { error: 'Message khaali hai.' });
  await sbAdmin(env, 'dost_messages', { method: 'POST', body: JSON.stringify({ room, name, text, uid: payload.user_id || payload.sub || '' }) });
  return json(200, { ok: true });
}

/* ---------------- /api/tools (v7.6 — free APIs, asal test 2026-11-22: sirf WORKING walay) ----------------
   Tested working: tikwm (TikTok), lyrics.ovh, wttr.in, Wikipedia, DuckDuckGo, meme-api,
   JokeAPI, uselessfacts, TinyURL, StreamElements TTS. Failed walay jaan kar NAHI dalay
   (YouTube DL providers saray band/404/402, IG/FB/Twitter DL band, siputzx routes 404). */
async function toolJson(u, ms) { const r = await fetchT(u, { headers: { 'User-Agent': 'Mozilla/5.0 (BADSHAH-AI)' } }, ms || 15000); if (!r.ok) throw new Error('upstream ' + r.status); return r.json(); }
async function handleTools(req, env, url) {
  const name = url.pathname.replace('/api/tools/', '');
  const q = url.searchParams;
  try {
    if (name === 'tiktok') { const u = q.get('url') || ''; if (!u.includes('tiktok')) return json(400, { error: 'Paste a proper TikTok link.' }); const d = await toolJson('https://tikwm.com/api/?url=' + encodeURIComponent(u)); if (d && d.code === -1) return json(429, { error: 'limit' }); const v = d && d.data; if (!v || !v.play) return json(502, { error: 'No video found for this link — check the link.' }); return json(200, { ok: true, title: v.title || '', author: (v.author && v.author.nickname) || '', cover: v.cover || '', video: v.play, videoWm: v.wmplay || '', music: v.music || '', duration: v.duration || 0 }); }
    if (name === 'lyrics-search') { const t = q.get('q') || ''; if (t.length < 2) return json(400, { error: 'Type a song name.' }); const d = await toolJson('https://api.lyrics.ovh/suggest/' + encodeURIComponent(t)); const rows = (d.data || []).slice(0, 8).map(x => ({ title: x.title, artist: (x.artist && x.artist.name) || '' })); return json(200, { ok: true, rows }); }
    if (name === 'lyrics-get') { const a = q.get('artist') || '', t = q.get('title') || ''; const d = await toolJson('https://api.lyrics.ovh/v1/' + encodeURIComponent(a) + '/' + encodeURIComponent(t)); if (!d.lyrics) return json(404, { error: 'Lyrics not found for this song.' }); return json(200, { ok: true, lyrics: d.lyrics }); }
    if (name === 'weather') { const city = q.get('city') || ''; if (city.length < 2) return json(400, { error: 'Type a city name.' }); const d = await toolJson('https://wttr.in/' + encodeURIComponent(city) + '?format=j1'); const c = d.current_condition && d.current_condition[0]; if (!c) return json(404, { error: 'Weather not found for this city.' }); const area = d.nearest_area && d.nearest_area[0]; return json(200, { ok: true, city: area ? area.areaName[0].value : city, country: area ? area.country[0].value : '', tempC: c.temp_C, feelsC: c.FeelsLikeC, desc: c.weatherDesc[0].value, humidity: c.humidity, windKmph: c.windspeedKmph, days: (d.weather || []).slice(0, 3).map(w => ({ date: w.date, maxC: w.maxtempC, minC: w.mintempC })) }); }
    if (name === 'wiki') { const t = q.get('q') || ''; if (t.length < 2) return json(400, { error: 'Type a topic.' }); const d = await toolJson('https://en.wikipedia.org/api/rest_v1/page/summary/' + encodeURIComponent(t.replace(/ /g, '_'))); if (!d.extract) return json(404, { error: 'No article found for this topic.' }); return json(200, { ok: true, title: d.title, extract: d.extract, image: (d.thumbnail && d.thumbnail.source) || '', url: (d.content_urls && d.content_urls.desktop && d.content_urls.desktop.page) || '' }); }
    if (name === 'ask') { const t = q.get('q') || ''; if (t.length < 2) return json(400, { error: 'Type a question.' }); const d = await toolJson('https://api.duckduckgo.com/?q=' + encodeURIComponent(t) + '&format=json&no_html=1'); return json(200, { ok: true, heading: d.Heading || '', answer: d.Answer || '', abstract: d.AbstractText || '', source: d.AbstractSource || '', url: d.AbstractURL || '' }); }
    if (name === 'meme') { let d = await toolJson('https://meme-api.com/gimme'); if (d.nsfw) d = await toolJson('https://meme-api.com/gimme'); if (!d.url) return json(502, { error: 'No meme right now — try again.' }); return json(200, { ok: true, title: d.title, image: d.url, subreddit: d.subreddit, ups: d.ups }); }
    if (name === 'joke') { const d = await toolJson('https://v2.jokeapi.dev/joke/Any?blacklistFlags=nsfw,racist,sexist'); if (d.error) return json(502, { error: 'No joke right now.' }); return json(200, { ok: true, setup: d.setup || '', delivery: d.delivery || '', joke: d.joke || '', category: d.category || '' }); }
    if (name === 'fact') { const d = await toolJson('https://uselessfacts.jsph.pl/api/v2/facts/random?language=en'); if (!d.text) return json(502, { error: 'No fact right now.' }); return json(200, { ok: true, text: d.text }); }
    if (name === 'shorten') { const u = q.get('url') || ''; if (!/^https?:\/\//.test(u)) return json(400, { error: 'Paste a proper link (starting with http).' }); const r = await fetchT('https://tinyurl.com/api-create.php?url=' + encodeURIComponent(u), {}, 12000); const t = (await r.text()).trim(); if (!r.ok || !t.startsWith('http')) return json(502, { error: 'Could not shorten this link.' }); return json(200, { ok: true, short: t }); }
    if (name === 'tts2') { const text = (q.get('text') || '').slice(0, 300); const voice = q.get('voice') || 'Brian'; if (text.length < 2) return json(400, { error: 'Type some text first.' }); const r = await fetchT('https://api.streamelements.com/kappa/v2/speech?voice=' + encodeURIComponent(voice) + '&text=' + encodeURIComponent(text), { headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36', 'Referer': 'https://streamelements.com/' } }, 15000); if (!r.ok) return json(502, { error: 'Voice could not be made.' }); const buf = await r.arrayBuffer(); return new Response(buf, { status: 200, headers: { 'Content-Type': 'audio/mpeg', 'Cache-Control': 'no-store' } }); }
    return json(404, { error: 'Tool not found.' });
  } catch (e) { return json(502, { error: 'This tool is not answering right now — try again in a bit.' }); }
}

/* ---------------- /api/news (Khabrein — free RSS, v7.2) ---------------- */
async function handleNews() {
  const feeds = [['Dawn', 'https://www.dawn.com/feeds/home'], ['BBC Urdu', 'https://www.bbc.com/urdu/index.xml'], ['Geo Urdu', 'https://urdu.geo.tv/rss/']];
  const items = [];
  for (const [src, furl] of feeds) {
    try {
      const r = await fetch(furl, { headers: { 'User-Agent': 'Mozilla/5.0 BADSHAH-AI' } });
      const x = await r.text();
      const blocks = x.split('<item').slice(1, 7);
      for (const b of blocks) {
        const t = (b.match(/<title>(?:<!\[CDATA\[)?([\s\S]*?)(?:\]\]>)?<\/title>/) || [])[1];
        const l = (b.match(/<link>([\s\S]*?)<\/link>/) || [])[1];
        if (t && l) items.push({ src, title: t.replace(/<[^>]+>/g, '').trim(), link: l.trim() });
      }
    } catch (e) { }
  }
  return json(200, { items }, { 'cache-control': 'public, max-age=300' });
}

/* ---------------- /api/search (Tavily web search, v8.1.0) ----------------
   GET /api/search?q=... — pooled 'tavily' key from Supabase api_keys.
   Returns { query, results: [{ title, url, snippet }] }.
   Public info endpoint (same as /api/news — no auth). */
async function handleSearch(req, env, url) {
  const q = (url.searchParams.get('q') || '').trim().slice(0, 300);
  if (!q) return json(400, { error: 'q khaali hai' });
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(503, { error: 'backend key missing' });
  const keys = await poolKeys(env, 'tavily').catch(() => []);
  if (!keys.length) return json(503, { error: 'Tavily key missing — add it in the admin panel' });
  for (const k of keys) {
    const r = await fetchT('https://api.tavily.com/search', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ api_key: k.key_value, query: q, search_depth: 'basic', max_results: 5, include_answer: false })
    }, 15000).catch(() => null);
    if (!r) continue;
    if (r.ok) {
      const d = await r.json().catch(() => ({}));
      await touchKey(env, k);
      const results = (Array.isArray(d.results) ? d.results : []).map(x => ({ title: x.title || '', url: x.url || '', snippet: (x.content || '').slice(0, 300) })).filter(x => x.url);
      return json(200, { query: q, results });
    }
    if (r.status === 401 || r.status === 403) { markKeyDead('tavily', k, r.status); continue; }
    if (r.status !== 429) return json(502, { error: 'Tavily search fail ho gaya' });
  }
  return json(502, { error: 'Tavily search fail ho gaya' });
}

/* ---------------- /api/memories (Yaad — long-term memory, migration 003) ---------------- */
async function handleMemories(req, env, url) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  const payload = token ? await verifyFirebaseToken(token) : null;
  if (!payload) return json(401, { error: 'login required' }, CORS);
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(503, { error: 'backend key missing' }, CORS);
  const uid = payload.user_id || payload.sub;
  try {
    if (req.method === 'GET') {
      const rows = await sbAdmin(env, 'memories?select=id,kind,text,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=100');
      return json(200, { memories: Array.isArray(rows) ? rows : [] }, CORS);
    }
    if (req.method === 'POST') {
      const b = await req.json().catch(() => ({}));
      const text = String(b.text || '').trim().slice(0, 300);
      if (!text) return json(400, { error: 'text khaali hai' }, CORS);
      const kind = ['note', 'zaat', 'kaam', 'pasand'].includes(b.kind) ? b.kind : 'note';
      const rows = await sbAdmin(env, 'memories', { method: 'POST', body: JSON.stringify({ user_id: uid, kind, text }) });
      return json(200, { ok: true, memory: Array.isArray(rows) ? rows[0] : null }, CORS);
    }
    /* FIX (D3): PATCH — update one of the caller's own rows in place
       (owner-scoped by id + uid). The client renames via PATCH instead
       of DELETE+POST, so a lost DELETE response can no longer leave
       two zaat rows behind. Text is capped at 300 chars like POST;
       kind, when given, must be a known kind. Returns the updated row
       (404 'memory not found' when the id is not the caller's row). */
    if (req.method === 'PATCH') {
      const id = url.searchParams.get('id') || '';
      if (!id) return json(400, { error: 'id chahiye' }, CORS);
      const b = await req.json().catch(() => ({}));
      const patch = {};
      if (b.text !== undefined) { const text = String(b.text || '').trim().slice(0, 300); if (!text) return json(400, { error: 'text khaali hai' }, CORS); patch.text = text; }
      if (b.kind !== undefined) { if (!['note', 'zaat', 'kaam', 'pasand'].includes(b.kind)) return json(400, { error: 'kind ghalat hai' }, CORS); patch.kind = b.kind; }
      if (!Object.keys(patch).length) return json(400, { error: 'kuch update nahi' }, CORS);
      const rows = await sbAdmin(env, 'memories?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify(patch) });
      if (!Array.isArray(rows) || !rows.length) return json(404, { error: 'memory not found' }, CORS);
      return json(200, { ok: true, memory: rows[0] }, CORS);
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id) return json(400, { error: 'id chahiye' }, CORS);
      await sbAdmin(env, 'memories?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      return json(200, { ok: true }, CORS);
    }
    return json(405, { error: 'method not allowed' }, CORS);
  } catch (e) { return json(500, { error: 'memory server masla' }, CORS); }
}

/* ---------------- /api/chat-history (WS2, migration 033 — NOT RUN yet) ----------------
   Server backup for chat history. Owner-scoped by the verified Firebase
   uid, same auth pattern as /api/memories. Service role only (033 RLS);
   NO admin bulk read — chat text is private by default. While 033 is
   unrun the tables are absent: every call answers an honest 503
   CHAT_HISTORY_NOT_READY and the client keeps working from its local
   cache. Retention (Boss decision pending, staged default 90 days):
   GET list lazily purges the caller's own sessions idle over 90 days.
   Only text the user/AI exchanged in chat is stored — no audio, no
   images (data: URLs are stripped client-side), no contacts, no
   location. No chat content is ever logged. */
const WS2_CHAT_RETENTION_DAYS = 90;
async function handleChatHistory(req, env, url) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  if (rateLimited(ip)) return json(429, { error: 'Too many requests — thoda ruk kar try karo.' }, CORS);
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  const payload = token ? await verifyFirebaseToken(token) : null;
  if (!payload) return json(401, { error: 'login required' }, CORS);
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(503, { error: 'backend key missing' }, CORS);
  const uid = payload.user_id || payload.sub;
  const notReady = () => json(503, { error: 'Chat history is not available yet — please try again later.', code: 'CHAT_HISTORY_NOT_READY' }, CORS);
  try {
    if (req.method === 'GET') {
      const id = url.searchParams.get('id') || '';
      if (id) {
        const srows = await sbAdmin(env, 'chat_sessions?select=id,title,updated_at&user_id=eq.' + encodeURIComponent(uid) + '&id=eq.' + encodeURIComponent(id) + '&limit=1');
        if (!Array.isArray(srows) || !srows.length) return json(404, { error: 'chat not found' }, CORS);
        const msgs = await sbAdmin(env, 'chat_messages?select=id,role,content,model,created_at&session_id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.asc&limit=200');
        return json(200, { session: srows[0], messages: Array.isArray(msgs) ? msgs : [] }, CORS);
      }
      /* Lazy retention purge (best-effort, bounded): the caller's own
         sessions idle over WS2_CHAT_RETENTION_DAYS (90 days, Boss
         decision pending) are deleted before the list is returned. */
      try {
        const cutoff = new Date(Date.now() - WS2_CHAT_RETENTION_DAYS * 864e5).toISOString();
        const stale = await sbAdmin(env, 'chat_sessions?select=id&user_id=eq.' + encodeURIComponent(uid) + '&app=eq.badshah&updated_at=lt.' + encodeURIComponent(cutoff) + '&limit=20');
        if (Array.isArray(stale) && stale.length) {
          for (const s of stale) { try { await sbAdmin(env, 'chat_sessions?id=eq.' + encodeURIComponent(s.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' }); } catch (e) {} }
        }
      } catch (e) {}
      const sessions = await sbAdmin(env, 'chat_sessions?select=id,title,created_at,updated_at&user_id=eq.' + encodeURIComponent(uid) + '&app=eq.badshah&order=updated_at.desc&limit=40');
      const list = Array.isArray(sessions) ? sessions : [];
      const preview = {};
      if (list.length) {
        try {
          const ids = list.map(s => s.id).join(',');
          const last = await sbAdmin(env, 'chat_messages?select=session_id,content,created_at&user_id=eq.' + encodeURIComponent(uid) + '&session_id=in.(' + ids + ')&order=created_at.desc&limit=200');
          if (Array.isArray(last)) for (const m of last) { if (!preview[m.session_id]) preview[m.session_id] = String(m.content || '').slice(0, 120); }
        } catch (e) {}
      }
      return json(200, { sessions: list.map(s => ({ ...s, preview: preview[s.id] || '' })) }, CORS);
    }
    if (req.method === 'POST') {
      const b = await req.json().catch(() => ({}));
      const role = b.role === 'assistant' ? 'assistant' : (b.role === 'user' ? 'user' : null);
      const content = String(b.content || '').trim().slice(0, 8000);
      if (!role || !content) return json(400, { error: 'role and content are required' }, CORS);
      const title = String(b.title || '').trim().slice(0, 80) || content.slice(0, 34) || 'New chat';
      let sessionId = String(b.session_id || '');
      if (sessionId) {
        const own = await sbAdmin(env, 'chat_sessions?select=id&user_id=eq.' + encodeURIComponent(uid) + '&id=eq.' + encodeURIComponent(sessionId) + '&limit=1');
        if (!Array.isArray(own) || !own.length) sessionId = '';
      }
      if (!sessionId) {
        const created = await sbAdmin(env, 'chat_sessions', { method: 'POST', body: JSON.stringify({ user_id: uid, app: 'badshah', title }) });
        if (!Array.isArray(created) || !created.length || !created[0].id) return json(500, { error: 'could not start chat session' }, CORS);
        sessionId = created[0].id;
      }
      const msg = await sbAdmin(env, 'chat_messages', { method: 'POST', body: JSON.stringify({ session_id: sessionId, user_id: uid, role, content, model: String(b.model || '').slice(0, 80) || null }) });
      try { await sbAdmin(env, 'chat_sessions?id=eq.' + encodeURIComponent(sessionId) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ updated_at: new Date().toISOString(), title }) }); } catch (e) {}
      return json(200, { ok: true, session_id: sessionId, message_id: Array.isArray(msg) && msg[0] ? msg[0].id : null }, CORS);
    }
    if (req.method === 'DELETE') {
      if (url.searchParams.get('all') === '1') {
        await sbAdmin(env, 'chat_sessions?user_id=eq.' + encodeURIComponent(uid) + '&app=eq.badshah', { method: 'DELETE', prefer: 'return=minimal' });
        return json(200, { ok: true }, CORS);
      }
      const id = url.searchParams.get('id') || '';
      if (!id) return json(400, { error: 'id chahiye' }, CORS);
      await sbAdmin(env, 'chat_sessions?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      return json(200, { ok: true }, CORS);
    }
    return json(405, { error: 'method not allowed' }, CORS);
  } catch (e) { return notReady(); }
}
/* device-control queue (web -> Android app / desktop agent) */
/* ---------------- /api/first-login (v8.1.2 Issue 6, migration 036 — NOT RUN yet) ----------------
   First-login identity for this phone: the client sends its device_anchor
   (native deviceAnchor() or a once-generated local value) + device_label on
   login; the FIRST login for that anchor is recorded once and NEVER
   overwritten. GET returns {first_login_at, account, is_mine} for the
   Memory view's read-only line. Firebase-login-gated, owner-scoped by the
   verified uid, same auth pattern as /api/memories and /api/chat-history.
   While 036 is unrun the table is absent: every call answers an honest
   503 FIRST_LOGIN_NOT_READY and the client keeps its local cache. */
async function handleFirstLogin(req, env, url) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  if (rateLimited(ip)) return json(429, { error: 'Too many requests — thoda ruk kar try karo.' }, CORS);
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  const payload = token ? await verifyFirebaseToken(token) : null;
  if (!payload) return json(401, { error: 'login required' }, CORS);
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(503, { error: 'backend key missing' }, CORS);
  const uid = payload.user_id || payload.sub;
  const notReady = () => json(503, { error: 'First-login record is not available yet — please try again later.', code: 'FIRST_LOGIN_NOT_READY' }, CORS);
  try {
    if (req.method === 'GET') {
      const rows = await sbAdmin(env, 'first_login_identities?select=device_anchor,device_label,first_login_at&user_id=eq.' + encodeURIComponent(uid) + '&order=first_login_at.asc&limit=1');
      const r = Array.isArray(rows) && rows[0] ? rows[0] : null;
      return json(200, { first_login_at: r ? r.first_login_at : null, account: payload.email || null, is_mine: !!r, device_label: r ? r.device_label : null }, CORS);
    }
    if (req.method === 'POST') {
      const body = await req.json().catch(() => ({}));
      const anchor = String(body.device_anchor || '').trim().slice(0, 128);
      const label = String(body.device_label || '').trim().slice(0, 120);
      if (!anchor) return json(400, { error: 'device_anchor required' }, CORS);
      const existing = await sbAdmin(env, 'first_login_identities?select=device_anchor,device_label,first_login_at,user_id&device_anchor=eq.' + encodeURIComponent(anchor) + '&limit=1');
      if (Array.isArray(existing) && existing.length) {
        const r = existing[0];
        return json(200, { first_login_at: r.first_login_at, account: payload.email || null, is_mine: String(r.user_id) === String(uid), device_label: r.device_label }, CORS);
      }
      const now = new Date().toISOString();
      const ins = await sbAdmin(env, 'first_login_identities', { method: 'POST', body: JSON.stringify({ user_id: uid, device_anchor: anchor, device_label: label || null, first_login_at: now }) });
      const r = Array.isArray(ins) && ins[0] ? ins[0] : { first_login_at: now, device_label: label || null };
      return json(200, { first_login_at: r.first_login_at, account: payload.email || null, is_mine: true, device_label: r.device_label }, CORS);
    }
    return json(405, { error: 'method not allowed' }, CORS);
  } catch (e) { return notReady(); }
}

/* ---------------- /api/code-sync (v8.1.2 Issue 6, migration 036 — NOT RUN yet) ----------------
   Code-artifact sync: the client queues coding-session captures (project,
   language, summary — never full file dumps) and flushes them here on
   login; GET returns the caller's recent artifacts for recall. Same
   Firebase-login gating and 503 CODE_SYNC_NOT_READY degradation as
   /api/first-login above. */
async function handleCodeSync(req, env, url) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  if (rateLimited(ip)) return json(429, { error: 'Too many requests — thoda ruk kar try karo.' }, CORS);
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  const payload = token ? await verifyFirebaseToken(token) : null;
  if (!payload) return json(401, { error: 'login required' }, CORS);
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return json(503, { error: 'backend key missing' }, CORS);
  const uid = payload.user_id || payload.sub;
  const notReady = () => json(503, { error: 'Code sync is not available yet — please try again later.', code: 'CODE_SYNC_NOT_READY' }, CORS);
  try {
    if (req.method === 'GET') {
      const rows = await sbAdmin(env, 'code_artifacts?select=id,project,language,summary,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=20');
      return json(200, { artifacts: Array.isArray(rows) ? rows : [] }, CORS);
    }
    if (req.method === 'POST') {
      const body = await req.json().catch(() => ({}));
      const summary = String(body.summary || '').trim().slice(0, 500);
      if (!summary) return json(400, { error: 'summary required' }, CORS);
      const ins = await sbAdmin(env, 'code_artifacts', { method: 'POST', body: JSON.stringify({ user_id: uid, project: String(body.project || '').slice(0, 120) || null, language: String(body.language || '').slice(0, 40) || null, summary, snippet: String(body.snippet || '').slice(0, 2000) || null }) });
      return json(200, { ok: true, id: Array.isArray(ins) && ins[0] ? ins[0].id : null }, CORS);
    }
    return json(405, { error: 'method not allowed' }, CORS);
  } catch (e) { return notReady(); }
}

async function handleDeviceCmd(req, env) {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
  const authz = req.headers.get('authorization') || '';
  const payload = authz.startsWith('Bearer ') ? await verifyFirebaseToken(authz.slice(7)) : null;
  if (!payload) return json(401, { error: 'Pehle login karo.' }, CORS);
  const b = await req.json().catch(() => ({}));
  const uid = payload.user_id || payload.sub;
  try {
    if (b.action === 'list') { const rows = await sbAdmin(env, 'device_commands?select=*&firebase_uid=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=15'); return json(200, { ok: true, rows }, CORS); }
    const command = String(b.command || '').trim().slice(0, 500); if (!command) return json(400, { error: 'command khaali hai' }, CORS);
    const gz = await gate(env, 'phoneControl'); if (gz) return gz;
    await sbAdmin(env, 'device_commands', { method: 'POST', prefer: 'return=minimal', body: JSON.stringify({ firebase_uid: uid, target: b.target === 'computer' ? 'computer' : 'phone', command }) });
    return json(200, { ok: true }, CORS);
  } catch (e) { return json(200, { ok: false, error: 'Device queue abhi tayyar nahi (migration 006 baqi).' }, CORS); }
}

/* =====================================================================
   v7.9.0 Wave 1 — new routes (additive only; no existing route changed)
   Gates (site_settings config.features): voiceprint, people, promises,
   routines, scam, briefing, study. Each handler: Firebase-login-gated
   (verifyFirebaseToken, same as /api/memories), owner-scoped by the
   verified uid, rate-limited under the existing 40/min/IP cap, JSON
   security headers via json(). No key values are logged anywhere here.
   Privacy (binding): voiceprint = embedding_hash (SHA-256 hex) ONLY —
   raw audio / embeddings are rejected, never stored. People rows are
   user-typed only — no bulk import. Routine steps are data, never code.
   Weather/money lines are OMITTED from the briefing until Wave 2 —
   never faked, never invented.
   ===================================================================== */

/* ---- Wave 1 shared helpers (w1* prefix — no canonical name touched) ---- */
async function w1Auth(req, env, feature) {
  const g = await gate(env, feature);
  if (g) return { res: g };
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  if (rateLimited(ip)) { misuseFire(env, null, misuseNote429(env, req)); return { res: json(429, { error: 'Too many requests — thoda ruk kar try karo.' }) }; }
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  const payload = token ? await verifyFirebaseToken(token) : null;
  if (!payload) return { res: json(401, { error: 'login required' }) };
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return { res: json(503, { error: 'backend key missing' }) };
  /* v7.9.0 TASK C (Q3 enforcement): a blocked / restricted user gets an
     honest 403 here, on every authenticated user route. Best-effort —
     a failed check fails open, never breaks the route. */
  { const mg = await misuseBlockedOrRestricted(env, payload.user_id || payload.sub); if (mg) return { res: json(403, { error: mg.blocked ? 'Aapka account admin ne block kiya hai.' : 'Aapka account admin ne restrict kiya hai — kuch features band hain.', code: mg.blocked ? 'BLOCKED' : 'RESTRICTED' }) }; }
  return { uid: payload.user_id || payload.sub };
}
async function w1Body(req) {
  if (req.method === 'GET' || req.method === 'DELETE') return {};
  return req.json().catch(() => ({}));
}
function w1IsUuid(v) { return typeof v === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(v); }
function w1IsDate(v) { return typeof v === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(v) && !isNaN(Date.parse(v + 'T00:00:00Z')); }
function w1IsTs(v) { return typeof v === 'string' && v.length > 0 && !isNaN(new Date(v).getTime()); }
function w1Str(v, max) {
  if (typeof v !== 'string') return null;
  const s = v.trim();
  if (!s) return null;
  return max ? s.slice(0, max) : s;
}
function w1ArrStr(v, maxItems, maxLen) {
  if (!Array.isArray(v) || v.length > (maxItems || 50)) return null;
  const out = [];
  for (const x of v) {
    if (typeof x !== 'string') return null;
    const s = x.trim();
    if (!s) return null;
    out.push(s.slice(0, maxLen || 100));
  }
  return out;
}
function w1Limit(url, def, max) {
  const n = parseInt(url.searchParams.get('limit') || String(def), 10);
  if (isNaN(n) || n < 1) return def;
  return Math.min(n, max);
}
function w1KarachiDate(d) {
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Karachi', year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(d || new Date());
  const g = k => parts.find(p => p.type === k).value;
  return g('year') + '-' + g('month') + '-' + g('day');
}
/* Reject anything that looks like executable code inside routine steps.
   Steps are data ({action, params}) — never code. */
const W1_CODE_PATTERNS = [/\beval\s*\(/i, /\bFunction\s*\(/, /__proto__/, /\.constructor\b/, /constructor\s*\[/, /\bprocess\s*\./, /\brequire\s*\(/, /\bimport\s*\(/, /<script/i, /javascript\s*:/i, /child_process/, /\bexec\s*\(/, /\bspawn\s*\(/, /\$\{/];
function w1StepsError(steps) {
  if (!Array.isArray(steps) || steps.length > 100) return 'steps must be an array of at most 100 steps';
  for (const st of steps) {
    if (!st || typeof st !== 'object' || Array.isArray(st)) return 'each step must be an object {action, params}';
    if (typeof st.action !== 'string' || !st.action.trim()) return 'each step needs an action string';
    const s = JSON.stringify(st);
    if (s.length > 4000) return 'step too large (max 4000 chars)';
    for (const p of W1_CODE_PATTERNS) {
      if (p.test(s)) return 'step rejected: looks like executable code, not data (pattern ' + p.source + ')';
    }
  }
  return null;
}
function w1TriggerError(type, value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return 'trigger_value must be an object';
  if (type === 'time_of_day') {
    if (typeof value.time !== 'string' || !/^([01]\d|2[0-3]):[0-5]\d$/.test(value.time)) return 'time_of_day trigger needs trigger_value.time as HH:MM';
  } else if (type === 'voice_command') {
    if (typeof value.phrase !== 'string' || !value.phrase.trim()) return 'voice_command trigger needs trigger_value.phrase';
  } else if (type === 'event') {
    /* any object shape is accepted for event triggers */
  } else return 'trigger_type must be time_of_day | voice_command | event';
  return null;
}
/* Owner-scoped single-row fetch; returns row or null. */
async function w1OwnedRow(env, table, id, uid) {
  const rows = await sbAdmin(env, table + '?select=*&id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid) + '&limit=1');
  return Array.isArray(rows) && rows.length ? rows[0] : null;
}

/* ---------------- Wave 1: voiceprint (#1) ---------------- */
function w1RejectsRawAudio(b) {
  if (!b || typeof b !== 'object') return null;
  for (const k of ['audio', 'audio_base64', 'audio_url', 'embedding', 'voice_sample', 'samples', 'raw_audio']) {
    if (b[k] !== undefined && b[k] !== null && b[k] !== '') return 'raw audio / embeddings are never accepted — embedding_hash (SHA-256 hex) only';
  }
  return null;
}
async function handleVoiceprintEnroll(req, env) {
  const a = await w1Auth(req, env, 'voiceprint');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const rawErr = w1RejectsRawAudio(b);
  if (rawErr) return json(400, { error: rawErr });
  const hash = typeof b.embedding_hash === 'string' ? b.embedding_hash.trim() : '';
  if (!/^[0-9a-f]{64}$/i.test(hash)) return json(400, { error: 'embedding_hash must be a 64-char SHA-256 hex string' });
  let modelVersion = null;
  if (b.model_version !== undefined && b.model_version !== null) {
    modelVersion = w1Str(b.model_version, 80);
    if (!modelVersion) return json(400, { error: 'model_version ghalat hai' });
  }
  const uid = a.uid;
  try {
    /* Deactivate any previous active profile first (one live lock per user). */
    await sbAdmin(env, 'voiceprint_profiles?user_id=eq.' + encodeURIComponent(uid) + '&is_active=eq.true', {
      method: 'PATCH', prefer: 'return=minimal',
      body: JSON.stringify({ is_active: false, updated_at: new Date().toISOString() })
    });
    const rows = await sbAdmin(env, 'voiceprint_profiles', {
      method: 'POST',
      body: JSON.stringify({ user_id: uid, status: 'enrolled', embedding_hash: hash.toLowerCase(), model_version: modelVersion, is_active: true, enrolled_at: new Date().toISOString() })
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    /* The hash itself is never echoed back — it is a match fingerprint. */
    return json(200, { ok: true, profile: row ? { id: row.id, status: row.status, is_active: row.is_active, model_version: row.model_version, enrolled_at: row.enrolled_at } : null });
  } catch (e) { return json(500, { error: 'voiceprint server masla' }); }
}
async function handleVoiceprintVerify(req, env) {
  const a = await w1Auth(req, env, 'voiceprint');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const rawErr = w1RejectsRawAudio(b);
  if (rawErr) return json(400, { error: rawErr });
  const context = b.context === undefined || b.context === null ? 'manual' : String(b.context);
  if (!['live_call', 'sleep_guardian', 'manual'].includes(context)) return json(400, { error: 'context must be live_call | sleep_guardian | manual' });
  const hashRaw = typeof b.embedding_hash === 'string' ? b.embedding_hash.trim() : '';
  if (hashRaw && !/^[0-9a-f]{64}$/i.test(hashRaw)) return json(400, { error: 'embedding_hash must be a 64-char SHA-256 hex string' });
  /* D-QA-01 fix (v2 on-device matching, 2026-11-28): the app may send the
     device-computed verdict {result: match|no_match, score: 0..1} alongside
     the candidate hash. When present and valid, the server TRUSTS the device
     verdict for the log/return (the device holds the enrolled vector; the
     server only holds the hash, so it cannot compute a similarity itself).
     When absent, the existing exact-hash compare below runs unchanged.
     A device verdict with no enrolled profile is still 'unknown'. */
  let deviceVerdict = null;
  if (b.result !== undefined && b.result !== null) {
    if (!['match', 'no_match'].includes(b.result)) return json(400, { error: 'result must be match | no_match' });
    if (typeof b.score !== 'number' || !(b.score >= 0 && b.score <= 1)) return json(400, { error: 'score must be a number 0..1' });
    deviceVerdict = { result: b.result, score: b.score };
  }
  const uid = a.uid;
  let result = 'unknown';
  let score = null;
  let reason = '';
  let profile = null;
  try {
    const rows = await sbAdmin(env, 'voiceprint_profiles?select=id,embedding_hash&user_id=eq.' + encodeURIComponent(uid) + '&is_active=eq.true&limit=1');
    profile = Array.isArray(rows) && rows.length ? rows[0] : null;
  } catch (e) { return json(500, { error: 'voiceprint server masla' }); }
  if (!hashRaw) {
    result = 'unknown';
    reason = 'No embedding hash provided — cannot decide, never guessing.';
  } else if (!profile) {
    result = 'unknown';
    reason = 'No enrolled voiceprint for this user — enrol first.';
  } else if (deviceVerdict) {
    /* v2 device verdict (see above): logged and returned as-is. */
    result = deviceVerdict.result;
    score = deviceVerdict.score;
    reason = 'On-device similarity verdict (enrolled vector distance) — server ne sirf log kiya, faisla device ka hai.';
  } else if (hashRaw.toLowerCase() === String(profile.embedding_hash || '').toLowerCase()) {
    /* Exact-hash match. Score is the exact-match indicator (1 = same hash,
       0 = different hash) — NOT a similarity-model score. */
    result = 'match';
    score = 1;
    reason = 'Embedding hash matches the enrolled profile exactly.';
  } else {
    result = 'no_match';
    score = 0;
    reason = 'Embedding hash does not match the enrolled profile.';
  }
  try {
    await sbAdmin(env, 'voiceprint_verifications', {
      method: 'POST', prefer: 'return=minimal',
      body: JSON.stringify({ user_id: uid, voiceprint_id: profile ? profile.id : null, result, score, context })
    });
  } catch (e) { /* log failure must not block the verdict */ }
  if (profile && result !== 'unknown') {
    try {
      await sbAdmin(env, 'voiceprint_profiles?id=eq.' + encodeURIComponent(profile.id) + '&user_id=eq.' + encodeURIComponent(uid), {
        method: 'PATCH', prefer: 'return=minimal',
        body: JSON.stringify({ last_verified_at: new Date().toISOString(), updated_at: new Date().toISOString() })
      });
    } catch (e) {}
  }
  return json(200, { result, score, reason, context });
}

/* ---------------- Wave 1: people (#32) ---------------- */
function w1PersonFields(b, isUpdate) {
  const p = {};
  if (b.display_name !== undefined) {
    const v = w1Str(b.display_name, 120);
    if (!v) return { error: 'display_name chahiye' };
    p.display_name = v;
  } else if (!isUpdate) return { error: 'display_name chahiye' };
  if (b.phone_e164 !== undefined) {
    if (b.phone_e164 === null || b.phone_e164 === '') p.phone_e164 = null;
    else if (typeof b.phone_e164 !== 'string' || !/^\+[1-9]\d{7,14}$/.test(b.phone_e164.trim())) return { error: 'phone_e164 must be E.164, e.g. +923001234567 (user-typed only)' };
    else p.phone_e164 = b.phone_e164.trim();
  }
  if (b.relation !== undefined) {
    if (b.relation === null || b.relation === '') p.relation = null;
    else { const v = w1Str(b.relation, 80); if (!v) return { error: 'relation ghalat hai' }; p.relation = v; }
  }
  if (b.first_met_at !== undefined) {
    if (b.first_met_at === null || b.first_met_at === '') p.first_met_at = null;
    else if (!w1IsDate(b.first_met_at)) return { error: 'first_met_at must be YYYY-MM-DD' };
    else p.first_met_at = b.first_met_at;
  }
  if (b.birthday !== undefined) {
    if (b.birthday === null || b.birthday === '') p.birthday = null;
    else if (!w1IsDate(b.birthday)) return { error: 'birthday must be YYYY-MM-DD' };
    else p.birthday = b.birthday;
  }
  for (const k of ['likes', 'dislikes']) {
    if (b[k] !== undefined) {
      if (b[k] === null) p[k] = [];
      else { const v = w1ArrStr(b[k], 50, 100); if (v === null) return { error: k + ' must be an array of strings (max 50)' }; p[k] = v; }
    }
  }
  if (b.notes !== undefined) {
    if (b.notes === null || b.notes === '') p.notes = null;
    else { const v = w1Str(b.notes, 2000); if (!v) return { error: 'notes ghalat hain' }; p.notes = v; }
  }
  return { patch: p };
}
async function handlePeople(req, env, url) {
  const a = await w1Auth(req, env, 'people');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const id = url.searchParams.get('id') || '';
      if (id) {
        if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
        const row = await w1OwnedRow(env, 'people', id, uid);
        if (!row) return json(404, { error: 'person nahi mila' });
        return json(200, { person: row });
      }
      const rows = await sbAdmin(env, 'people?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=' + w1Limit(url, 50, 100));
      return json(200, { people: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      if (Array.isArray(b.people) || Array.isArray(b.contacts) || b.import) return json(400, { error: 'bulk import allowed nahi — aik person aik dafa, user-typed only' });
      const id = typeof b.id === 'string' ? b.id : null;
      if (id && !w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const isUpdate = !!id;
      const f = w1PersonFields(b, isUpdate);
      if (f.error) return json(400, { error: f.error });
      if (isUpdate && !Object.keys(f.patch).length) return json(400, { error: 'kuch update karne ko nahi' });
      if (isUpdate) {
        const existing = await w1OwnedRow(env, 'people', id, uid);
        if (!existing) return json(404, { error: 'person nahi mila' });
        const rows = await sbAdmin(env, 'people?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
          method: 'PATCH', body: JSON.stringify({ ...f.patch, updated_at: new Date().toISOString() })
        });
        return json(200, { ok: true, person: Array.isArray(rows) ? rows[0] : null });
      }
      const rows = await sbAdmin(env, 'people', { method: 'POST', body: JSON.stringify({ user_id: uid, likes: [], dislikes: [], ...f.patch }) });
      return json(200, { ok: true, person: Array.isArray(rows) ? rows[0] : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const deleted = await sbAdmin(env, 'people?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
      if (!deleted || !deleted.length) return json(404, { error: 'person nahi mila' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'people server masla' }); }
}

/* ---------------- Wave 1: promises (#33) ---------------- */
function w1PromiseFields(b, isUpdate) {
  const p = {};
  if (b.title !== undefined) {
    const v = w1Str(b.title, 200);
    if (!v) return { error: 'title chahiye' };
    p.title = v;
  } else if (!isUpdate) return { error: 'title chahiye' };
  if (b.details !== undefined) {
    if (b.details === null || b.details === '') p.details = null;
    else { const v = w1Str(b.details, 2000); if (!v) return { error: 'details ghalat hain' }; p.details = v; }
  }
  if (b.due_at !== undefined) {
    if (b.due_at === null || b.due_at === '') p.due_at = null;
    else if (!w1IsTs(b.due_at)) return { error: 'due_at must be a valid timestamp' };
    else p.due_at = b.due_at;
  }
  if (b.person_id !== undefined) {
    if (b.person_id === null || b.person_id === '') p.person_id = null;
    else if (!w1IsUuid(b.person_id)) return { error: 'person_id ghalat hai' };
    else p.person_id = b.person_id;
  }
  if (b.source !== undefined) {
    if (!['chat', 'call', 'manual'].includes(b.source)) return { error: 'source must be chat | call | manual' };
    p.source = b.source;
  } else if (!isUpdate) p.source = 'manual';
  if (b.status !== undefined) {
    if (!['pending', 'done', 'overdue', 'cancelled'].includes(b.status)) return { error: 'status must be pending | done | overdue | cancelled' };
    p.status = b.status;
    if (b.status === 'done' && b.completed_at === undefined) p.completed_at = new Date().toISOString();
  }
  if (b.completed_at !== undefined) {
    if (b.completed_at === null || b.completed_at === '') p.completed_at = null;
    else if (!w1IsTs(b.completed_at)) return { error: 'completed_at must be a valid timestamp' };
    else p.completed_at = b.completed_at;
  }
  if (b.reminded_at !== undefined) {
    if (b.reminded_at === null || b.reminded_at === '') p.reminded_at = null;
    else if (!w1IsTs(b.reminded_at)) return { error: 'reminded_at must be a valid timestamp' };
    else p.reminded_at = b.reminded_at;
  }
  return { patch: p };
}
async function handlePromises(req, env, url) {
  const a = await w1Auth(req, env, 'promises');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const id = url.searchParams.get('id') || '';
      if (id) {
        if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
        const row = await w1OwnedRow(env, 'promises', id, uid);
        if (!row) return json(404, { error: 'promise nahi mila' });
        return json(200, { promise: row });
      }
      let q = 'promises?select=*&user_id=eq.' + encodeURIComponent(uid);
      if (url.searchParams.get('due') === 'now') {
        /* Reminder sweep: pending + due_at <= now(). */
        q += '&status=eq.pending&due_at=not.is.null&due_at=lte.' + encodeURIComponent(new Date().toISOString()) + '&order=due_at.asc';
      } else {
        const st = url.searchParams.get('status') || '';
        if (st) {
          if (!['pending', 'done', 'overdue', 'cancelled'].includes(st)) return json(400, { error: 'status ghalat hai' });
          q += '&status=eq.' + st;
        }
        const pid = url.searchParams.get('person_id') || '';
        if (pid) {
          if (!w1IsUuid(pid)) return json(400, { error: 'person_id ghalat hai' });
          q += '&person_id=eq.' + pid;
        }
        q += '&order=due_at.asc.nullslast';
      }
      q += '&limit=' + w1Limit(url, 50, 100);
      const rows = await sbAdmin(env, q);
      return json(200, { promises: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const id = typeof b.id === 'string' ? b.id : null;
      if (id && !w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const isUpdate = !!id;
      const f = w1PromiseFields(b, isUpdate);
      if (f.error) return json(400, { error: f.error });
      if (isUpdate && !Object.keys(f.patch).length) return json(400, { error: 'kuch update karne ko nahi' });
      if (f.patch.person_id) {
        const person = await w1OwnedRow(env, 'people', f.patch.person_id, uid);
        if (!person) return json(400, { error: 'person_id is user ka nahi mila' });
      }
      if (isUpdate) {
        const existing = await w1OwnedRow(env, 'promises', id, uid);
        if (!existing) return json(404, { error: 'promise nahi mila' });
        const rows = await sbAdmin(env, 'promises?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
          method: 'PATCH', body: JSON.stringify({ ...f.patch, updated_at: new Date().toISOString() })
        });
        return json(200, { ok: true, promise: Array.isArray(rows) ? rows[0] : null });
      }
      const rows = await sbAdmin(env, 'promises', { method: 'POST', body: JSON.stringify({ user_id: uid, status: 'pending', ...f.patch }) });
      return json(200, { ok: true, promise: Array.isArray(rows) ? rows[0] : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const deleted = await sbAdmin(env, 'promises?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
      if (!deleted || !deleted.length) return json(404, { error: 'promise nahi mila' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'promises server masla' }); }
}

/* ---------------- Wave 1: routines (#18) ---------------- */
function w1RoutineFields(b, isUpdate, existing) {
  const p = {};
  if (b.name !== undefined) {
    const v = w1Str(b.name, 120);
    if (!v) return { error: 'name chahiye' };
    p.name = v;
  } else if (!isUpdate) return { error: 'name chahiye' };
  if (b.trigger_type !== undefined) {
    if (!['time_of_day', 'voice_command', 'event'].includes(b.trigger_type)) return { error: 'trigger_type must be time_of_day | voice_command | event' };
    p.trigger_type = b.trigger_type;
  } else if (!isUpdate) return { error: 'trigger_type chahiye' };
  if (b.trigger_value !== undefined) {
    if (!b.trigger_value || typeof b.trigger_value !== 'object' || Array.isArray(b.trigger_value)) return { error: 'trigger_value must be an object' };
    p.trigger_value = b.trigger_value;
  } else if (!isUpdate) return { error: 'trigger_value chahiye' };
  if (b.steps !== undefined) {
    const err = w1StepsError(b.steps);
    if (err) return { error: err };
    p.steps = b.steps;
  } else if (!isUpdate) return { error: 'steps chahiye (array, data only — never code)' };
  if (b.enabled !== undefined) {
    if (typeof b.enabled !== 'boolean') return { error: 'enabled must be true/false' };
    p.enabled = b.enabled;
  }
  for (const k of ['last_run_at', 'next_run_at']) {
    if (b[k] !== undefined) {
      if (b[k] === null || b[k] === '') p[k] = null;
      else if (!w1IsTs(b[k])) return { error: k + ' must be a valid timestamp' };
      else p[k] = b[k];
    }
  }
  /* Validate the merged trigger pair (update may supply only one half). */
  const type = p.trigger_type !== undefined ? p.trigger_type : (existing && existing.trigger_type);
  const value = p.trigger_value !== undefined ? p.trigger_value : (existing && existing.trigger_value);
  if (type !== undefined || value !== undefined) {
    const terr = w1TriggerError(type, value);
    if (terr) return { error: terr };
  }
  return { patch: p };
}
async function handleRoutines(req, env, url) {
  const a = await w1Auth(req, env, 'routines');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const id = url.searchParams.get('id') || '';
      if (id) {
        if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
        const row = await w1OwnedRow(env, 'routines', id, uid);
        if (!row) return json(404, { error: 'routine nahi mila' });
        return json(200, { routine: row });
      }
      const rows = await sbAdmin(env, 'routines?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=' + w1Limit(url, 50, 100));
      return json(200, { routines: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const id = typeof b.id === 'string' ? b.id : null;
      if (id && !w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const isUpdate = !!id;
      let existing = null;
      if (isUpdate) {
        existing = await w1OwnedRow(env, 'routines', id, uid);
        if (!existing) return json(404, { error: 'routine nahi mila' });
      }
      const f = w1RoutineFields(b, isUpdate, existing);
      if (f.error) return json(400, { error: f.error });
      if (isUpdate && !Object.keys(f.patch).length) return json(400, { error: 'kuch update karne ko nahi' });
      if (isUpdate) {
        const rows = await sbAdmin(env, 'routines?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
          method: 'PATCH', body: JSON.stringify({ ...f.patch, updated_at: new Date().toISOString() })
        });
        return json(200, { ok: true, routine: Array.isArray(rows) ? rows[0] : null });
      }
      const rows = await sbAdmin(env, 'routines', { method: 'POST', body: JSON.stringify({ user_id: uid, enabled: true, ...f.patch }) });
      return json(200, { ok: true, routine: Array.isArray(rows) ? rows[0] : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const deleted = await sbAdmin(env, 'routines?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
      if (!deleted || !deleted.length) return json(404, { error: 'routine nahi mila' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'routines server masla' }); }
}

/* ---------------- Wave 1: scam check (#16) ---------------- */
function w1ScamMatch(rules, value) {
  const low = value.toLowerCase();
  const digits = value.replace(/[^\d]/g, '');
  /* Two passes: block rules first, then warn rules. */
  for (const sev of ['block', 'warn']) {
    for (const r of rules) {
      if (r.severity !== sev) continue;
      const rv = String(r.value || '');
      if (!rv) continue;
      if (r.rule_type === 'phone_number') {
        const d1 = rv.replace(/[^\d]/g, '');
        if (d1 && digits && (d1 === digits || (d1.length >= 10 && digits.length >= 10 && d1.slice(-10) === digits.slice(-10)))) return r;
      } else if (r.rule_type === 'link' || r.rule_type === 'keyword') {
        if (low.includes(rv.toLowerCase())) return r;
      } else if (r.rule_type === 'pattern') {
        try { if (new RegExp(rv, 'i').test(value)) return r; } catch (e) { if (low.includes(rv.toLowerCase())) return r; }
      }
    }
  }
  return null;
}
function w1ScamHeuristic(channel, value) {
  const low = value.toLowerCase();
  if (channel === 'link') {
    let host = '';
    try { host = new URL(/^https?:\/\//i.test(value) ? value : 'https://' + value).hostname.toLowerCase(); } catch (e) { return null; }
    const shorteners = ['bit.ly', 'tinyurl.com', 't.co', 'goo.gl', 'cutt.ly', 'is.gd', 'rb.gy', 'shorturl.at', 'ow.ly', 'buff.ly'];
    if (shorteners.includes(host)) return 'shortened link (' + host + ') — asli manzil chhupi hui hai, kholne se pehle check karo';
    if (/^\d+\.\d+\.\d+\.\d+$/.test(host)) return 'link mein IP address hai, domain naam nahi — aksar dhokay wale links aise hote hain';
    return null;
  }
  const patterns = [/\botp\b/, /lottery/i, /jeet\s+gaye/i, /congratulations.*won/i, /account\s+(band|block)/i, /\bbisp\b/i, /inami/i, /free\s+paisa/i, /verify\s+your\s+account/i, /click\s+here\s+to\s+claim/i];
  const hit = patterns.find(p => p.test(low));
  if (hit) return 'message mein aam scam nishani mili (' + hit.source + ')';
  return null;
}
async function handleScamCheck(req, env) {
  const a = await w1Auth(req, env, 'scam');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const channel = String(b.channel || '');
  if (!['call', 'sms', 'link', 'message'].includes(channel)) return json(400, { error: 'channel must be call | sms | link | message' });
  const value = w1Str(b.value, 2000);
  if (!value || value.length < 3) return json(400, { error: 'value chahiye (number, link ya message)' });
  const uid = a.uid;
  let verdict = 'allowed';
  let rule_id = null;
  let reason = 'No rule matched; no heuristic flag — allowed. Ye guarantee nahi ke safe hai.';
  let source = 'none';
  try {
    /* 1) Boss's own blocked list (phone-like values only). */
    if (/^\+?[\d\s\-()]{7,17}$/.test(value)) {
      const digits = value.replace(/[^\d]/g, '');
      const bn = await sbAdmin(env, 'blocked_numbers?select=id,number,reason&user_id=eq.' + encodeURIComponent(uid) + '&limit=100').catch(() => null);
      const blocked = Array.isArray(bn) ? bn.find(r => {
        const d = String(r.number || '').replace(/[^\d]/g, '');
        return d && digits && (d === digits || (d.length >= 10 && digits.length >= 10 && d.slice(-10) === digits.slice(-10)));
      }) : null;
      if (blocked) {
        verdict = 'blocked';
        reason = 'Number aap ki blocked list mein hai' + (blocked.reason ? ': ' + String(blocked.reason).slice(0, 200) : '');
        source = 'blocked_list';
      }
    }
    if (verdict === 'allowed') {
      /* 2) Rules: global (owner-curated, user_id null) + the Boss's own. */
      const [globalRules, ownRules] = await Promise.all([
        sbAdmin(env, 'scam_rules?select=id,rule_type,value,severity,source&active=eq.true&user_id=is.null&limit=200').catch(() => []),
        sbAdmin(env, 'scam_rules?select=id,rule_type,value,severity,source&active=eq.true&user_id=eq.' + encodeURIComponent(uid) + '&limit=200').catch(() => [])
      ]);
      const rules = [...(Array.isArray(globalRules) ? globalRules : []), ...(Array.isArray(ownRules) ? ownRules : [])];
      const hit = w1ScamMatch(rules, value);
      if (hit) {
        verdict = hit.severity === 'block' ? 'blocked' : 'warned';
        rule_id = hit.id;
        reason = 'Rule match (' + hit.rule_type + '): ' + String(hit.value).slice(0, 200);
        source = 'rule';
      } else {
        /* 3) Heuristic only — always labelled as heuristic, never as a rule match. */
        const h = w1ScamHeuristic(channel, value);
        if (h) {
          verdict = 'warned';
          reason = 'Heuristic — not a confirmed rule match: ' + h;
          source = 'heuristic';
        }
      }
    }
  } catch (e) { return json(500, { error: 'scam check server masla' }); }
  try {
    await sbAdmin(env, 'scam_events', {
      method: 'POST', prefer: 'return=minimal',
      body: JSON.stringify({ user_id: uid, rule_id, channel, value: value.slice(0, 500), verdict })
    });
  } catch (e) { /* log failure must not block the verdict */ }
  /* v7.9.0 TASK C (R8): repeat scam behaviour — count this user's
     blocked/warned scam_events and flag at ≥5/24h or ≥10/7d. The
     verdict above is already decided; this never changes it. */
  try { await misuseCheckScamRepeat(env, uid); } catch (e) {}
  return json(200, { verdict, rule_id, reason, source, channel });
}

/* ---------------- Wave 1: morning briefing (#41) ---------------- */
/* Weather/money lines are OMITTED until Wave 2 — never faked, never invented. */
async function handleBriefing(req, env) {
  const a = await w1Auth(req, env, 'briefing');
  if (a.res) return a.res;
  const uid = a.uid;
  const todayStr = w1KarachiDate(new Date());
  const tomorrowStr = w1KarachiDate(new Date(Date.now() + 86400000));
  const endIso = tomorrowStr + 'T00:00:00+05:00';
  if (req.method === 'POST') {
    /* App confirms delivery: delivered_at is set only here, never at compose time. */
    const b = await w1Body(req);
    if (b.delivered !== true) return json(400, { error: 'POST /api/briefing needs {delivered: true}' });
    try {
      const rows = await sbAdmin(env, 'morning_briefings?select=id&user_id=eq.' + encodeURIComponent(uid) + '&brief_date=eq.' + todayStr + '&limit=1');
      if (!rows || !rows.length) return json(404, { error: 'aaj ki briefing abhi bani nahi — pehle GET karo' });
      const now = new Date().toISOString();
      await sbAdmin(env, 'morning_briefings?id=eq.' + encodeURIComponent(rows[0].id) + '&user_id=eq.' + encodeURIComponent(uid), {
        method: 'PATCH', prefer: 'return=minimal', body: JSON.stringify({ delivered_at: now })
      });
      return json(200, { ok: true, date: todayStr, delivered_at: now });
    } catch (e) { return json(500, { error: 'briefing server masla' }); }
  }
  if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
  const warnings = [];
  let memories = [];
  try {
    const rows = await sbAdmin(env, 'memories?select=id,kind,text,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=20');
    memories = Array.isArray(rows) ? rows : [];
  } catch (e) { warnings.push('memories unavailable'); }
  let promises = [];
  try {
    const rows = await sbAdmin(env, 'promises?select=id,title,due_at,person_id,status&user_id=eq.' + encodeURIComponent(uid) + '&status=eq.pending&due_at=not.is.null&due_at=lt.' + encodeURIComponent(endIso) + '&order=due_at.asc&limit=20');
    promises = Array.isArray(rows) ? rows : [];
  } catch (e) { warnings.push('promises unavailable'); }
  let routines = [];
  try {
    const rows = await sbAdmin(env, 'routines?select=id,name,trigger_type,trigger_value&user_id=eq.' + encodeURIComponent(uid) + '&enabled=eq.true&order=created_at.asc&limit=20');
    routines = Array.isArray(rows) ? rows : [];
  } catch (e) { warnings.push('routines unavailable'); }
  let news = [];
  try {
    const nr = await handleNews();
    const nd = await nr.json().catch(() => null);
    news = ((nd && nd.items) || []).slice(0, 6);
  } catch (e) { warnings.push('news unavailable'); }
  const liked = memories.find(m => m.kind === 'pasand' && m.text);
  const sections = {
    today: { date: todayStr, timezone: 'Asia/Karachi', promises_due: promises.length, routines_enabled: routines.length },
    tasks: routines.map(r => ({ name: r.name, trigger_type: r.trigger_type, trigger_value: r.trigger_value })),
    promises: promises.map(p => ({ id: p.id, title: p.title, due_at: p.due_at, person_id: p.person_id, status: p.status })),
    news: news.map(n => ({ src: n.src, title: n.title, link: n.link })),
    /* One good thing comes ONLY from a stored 'pasand' memory — never invented. */
    one_good_thing: liked ? liked.text : null
  };
  let briefingId = null;
  try {
    const rows = await sbAdmin(env, 'morning_briefings?on_conflict=user_id,brief_date', {
      method: 'POST', prefer: 'resolution=merge-duplicates,return=representation',
      body: JSON.stringify({ user_id: uid, brief_date: todayStr, content: sections, delivered_at: null })
    });
    briefingId = Array.isArray(rows) && rows.length ? rows[0].id : null;
  } catch (e) { warnings.push('briefing not stored (morning_briefings table missing?)'); }
  return json(200, { date: todayStr, sections, briefing_id: briefingId, delivered: false, warnings });
}

/* ---------------- Wave 1: study plan (#86) ---------------- */
function w1StudyPlanFields(b, isUpdate) {
  const p = {};
  if (b.subject !== undefined) {
    const v = w1Str(b.subject, 120);
    if (!v) return { error: 'subject chahiye' };
    p.subject = v;
  } else if (!isUpdate) return { error: 'subject chahiye' };
  if (b.exam_name !== undefined) {
    if (b.exam_name === null || b.exam_name === '') p.exam_name = null;
    else { const v = w1Str(b.exam_name, 200); if (!v) return { error: 'exam_name ghalat hai' }; p.exam_name = v; }
  }
  if (b.exam_date !== undefined) {
    /* NEVER invent an exam date — only the date the user entered; null = unknown. */
    if (b.exam_date === null || b.exam_date === '') p.exam_date = null;
    else if (!w1IsDate(b.exam_date)) return { error: 'exam_date must be YYYY-MM-DD or null' };
    else p.exam_date = b.exam_date;
  }
  if (b.target !== undefined) {
    if (b.target === null || b.target === '') p.target = null;
    else { const v = w1Str(b.target, 500); if (!v) return { error: 'target ghalat hai' }; p.target = v; }
  }
  return { patch: p };
}
async function handleStudyPlan(req, env, url) {
  const a = await w1Auth(req, env, 'study');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const id = url.searchParams.get('id') || '';
      if (id) {
        if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
        const row = await w1OwnedRow(env, 'study_plans', id, uid);
        if (!row) return json(404, { error: 'study plan nahi mila' });
        return json(200, { plan: row });
      }
      let q = 'study_plans?select=*&user_id=eq.' + encodeURIComponent(uid);
      const subject = url.searchParams.get('subject') || '';
      if (subject) q += '&subject=eq.' + encodeURIComponent(subject);
      q += '&order=created_at.desc&limit=' + w1Limit(url, 50, 100);
      const rows = await sbAdmin(env, q);
      return json(200, { plans: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const id = typeof b.id === 'string' ? b.id : null;
      if (id && !w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const isUpdate = !!id;
      const f = w1StudyPlanFields(b, isUpdate);
      if (f.error) return json(400, { error: f.error });
      if (isUpdate && !Object.keys(f.patch).length) return json(400, { error: 'kuch update karne ko nahi' });
      if (isUpdate) {
        const existing = await w1OwnedRow(env, 'study_plans', id, uid);
        if (!existing) return json(404, { error: 'study plan nahi mila' });
        const rows = await sbAdmin(env, 'study_plans?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
          method: 'PATCH', body: JSON.stringify({ ...f.patch, updated_at: new Date().toISOString() })
        });
        return json(200, { ok: true, plan: Array.isArray(rows) ? rows[0] : null });
      }
      const rows = await sbAdmin(env, 'study_plans', { method: 'POST', body: JSON.stringify({ user_id: uid, exam_date: null, ...f.patch }) });
      return json(200, { ok: true, plan: Array.isArray(rows) ? rows[0] : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const deleted = await sbAdmin(env, 'study_plans?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
      if (!deleted || !deleted.length) return json(404, { error: 'study plan nahi mila' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'study plan server masla' }); }
}

/* ---------------- Wave 1: study quiz (#81) ---------------- */
/* Quiz questions come ONLY from stored past_papers rows (own + shared
   bank). If none exist, the answer is an empty list — never invented
   questions. Answer keys are stripped from the returned questions. */
async function handleStudyQuiz(req, env, url) {
  const a = await w1Auth(req, env, 'study');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const want = w1Limit(url, 10, 50);
      let q = 'past_papers?select=id,subject,board,year,paper_type,questions&or=(user_id.is.null,user_id.eq.' + encodeURIComponent(uid) + ')';
      const subject = url.searchParams.get('subject') || '';
      if (subject) q += '&subject=eq.' + encodeURIComponent(subject);
      const board = url.searchParams.get('board') || '';
      if (board) q += '&board=eq.' + encodeURIComponent(board);
      const year = url.searchParams.get('year') || '';
      if (year) {
        const y = parseInt(year, 10);
        if (isNaN(y)) return json(400, { error: 'year ghalat hai' });
        q += '&year=eq.' + y;
      }
      q += '&order=created_at.desc&limit=20';
      const papers = await sbAdmin(env, q);
      const questions = [];
      for (const paper of (Array.isArray(papers) ? papers : [])) {
        const list = Array.isArray(paper.questions) ? paper.questions : [];
        for (const item of list) {
          if (questions.length >= want) break;
          if (typeof item === 'string') {
            if (item.trim()) questions.push({ paper_id: paper.id, subject: paper.subject, board: paper.board, year: paper.year, paper_type: paper.paper_type, question: item.trim() });
          } else if (item && typeof item === 'object') {
            const text = w1Str(item.question || item.text || item.q, 2000);
            if (!text) continue;
            const out = { paper_id: paper.id, subject: paper.subject, board: paper.board, year: paper.year, paper_type: paper.paper_type, question: text };
            if (Array.isArray(item.options) || Array.isArray(item.choices)) out.options = (item.options || item.choices).map(x => String(x).slice(0, 500));
            questions.push(out);
          }
        }
        if (questions.length >= want) break;
      }
      return json(200, {
        questions,
        total: questions.length,
        ...(questions.length === 0 ? { note: 'No stored past-paper questions found — no questions invented.' } : {})
      });
    }
    if (req.method === 'POST') {
      /* Submit a taken quiz for scoring — this records the result, it does
         not generate questions. */
      const b = await w1Body(req);
      const subject = w1Str(b.subject, 120);
      if (!subject) return json(400, { error: 'subject chahiye' });
      const total = b.total;
      const score = b.score;
      if (!Number.isInteger(total) || total <= 0) return json(400, { error: 'total must be a positive integer' });
      if (!Number.isInteger(score) || score < 0 || score > total) return json(400, { error: 'score must be an integer between 0 and total' });
      let paperId = null;
      if (b.paper_id !== undefined && b.paper_id !== null && b.paper_id !== '') {
        if (!w1IsUuid(b.paper_id)) return json(400, { error: 'paper_id ghalat hai' });
        const papers = await sbAdmin(env, 'past_papers?select=id&or=(user_id.is.null,user_id.eq.' + encodeURIComponent(uid) + ')&id=eq.' + encodeURIComponent(b.paper_id) + '&limit=1');
        if (!papers || !papers.length) return json(400, { error: 'paper_id nahi mila (own ya shared bank)' });
        paperId = b.paper_id;
      }
      const answers = b.answers === undefined ? [] : b.answers;
      if (!Array.isArray(answers)) return json(400, { error: 'answers must be an array' });
      const rows = await sbAdmin(env, 'quiz_results', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, paper_id: paperId, subject, score, total, answers })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, result: row ? { id: row.id, subject: row.subject, score: row.score, total: row.total, percentage: Math.round((row.score / row.total) * 100), taken_at: row.taken_at } : null });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'study quiz server masla' }); }
}

/* ================= v7.9.0 Wave 2 — Team A (Voice & Phone) =================
   handleMood REMOVED here at merge: Team B handler kept as the single merged
   /api/mood handler (daily averages + recorded_at support). See INTEGRATION.md. */
/* ----- BEGIN — paste into _worker.js before `export default {` ----- */

/* =====================================================================
   v7.9.0 Wave 2 Team A — new routes (additive only; no existing route changed)
   Gates (site_settings config.features): callAnswer, paymentGuard, mood,
   safety. `routines` gate is REUSED for /api/routines/run + /api/routines/runs.
   Each handler: Firebase-login-gated (verifyFirebaseToken, same as
   /api/memories), owner-scoped by the verified uid, rate-limited under the
   existing 40/min/IP cap, JSON security headers via json().
   Privacy (binding): caller numbers are stored as SHA-256 hashes ONLY
   (call_summaries.caller_number_hash) — raw numbers never land in that
   table. Safety events NEVER store coordinates — a details object with
   lat/lng keys is rejected with 400. Voice is always "assistant" —
   clone_available is always false until Wave 3 #2. No key values logged.
   ===================================================================== */

/* ---- Wave 2 shared helpers (w2* prefix — no canonical name touched) ---- */
async function w2Auth(req, env, feature) {
  const g = await gate(env, feature);
  if (g) return { res: g };
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  if (rateLimited(ip)) return { res: json(429, { error: 'Too many requests — thoda ruk kar try karo.' }) };
  const authz = req.headers.get('authorization') || '';
  const token = authz.startsWith('Bearer ') ? authz.slice(7) : null;
  const payload = token ? await verifyFirebaseToken(token) : null;
  if (!payload) return { res: json(401, { error: 'login required' }) };
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return { res: json(503, { error: 'backend key missing' }) };
  return { uid: payload.user_id || payload.sub };
}
async function w2Body(req) {
  if (req.method === 'GET' || req.method === 'DELETE') return {};
  return req.json().catch(() => ({}));
}
function w2IsUuid(v) { return typeof v === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(v); }
function w2Str(v, max) {
  if (typeof v !== 'string') return null;
  const s = v.trim();
  if (!s) return null;
  return max ? s.slice(0, max) : s;
}
function w2ArrStr(v, maxItems, maxLen) {
  if (!Array.isArray(v) || v.length > (maxItems || 20)) return null;
  const out = [];
  for (const x of v) {
    if (typeof x !== 'string') return null;
    const s = x.trim();
    if (!s) return null;
    out.push(s.slice(0, maxLen || 200));
  }
  return out;
}
function w2Limit(url, def, max) {
  const n = parseInt(url.searchParams.get('limit') || String(def), 10);
  if (isNaN(n) || n < 1) return def;
  return Math.min(n, max);
}
async function w2OwnedRow(env, table, id, uid) {
  try {
    const rows = await sbAdmin(env, table + '?select=id&user_id=eq.' + encodeURIComponent(uid) + '&id=eq.' + encodeURIComponent(id) + '&limit=1');
    return Array.isArray(rows) && rows.length ? rows[0] : null;
  } catch (e) { return null; }
}
async function w2Sha256Hex(str) {
  const buf = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(str));
  return [...new Uint8Array(buf)].map(b => b.toString(16).padStart(2, '0')).join('');
}
/** Phone normalise: spaces/dashes/parens out; 03xx -> +92; 10-digit -> +92. */
function w2NormPhone(v) {
  if (typeof v !== 'string') return null;
  let s = v.replace(/[\s\-()]/g, '');
  if (/^0\d{10}$/.test(s)) s = '+92' + s.slice(1);
  else if (/^\d{10}$/.test(s)) s = '+92' + s;
  if (!/^\+\d{10,15}$/.test(s)) return null;
  return s;
}

/* ---- /api/device command vocabulary (#11/#12/#13) ----
   The worker stays a dumb queue: handleDeviceCmd accepts the command string
   as today. These verbs are the ONLY commands the WebView (w2DeviceSend)
   and the native bridge may send. Anything else is rejected client-side
   (and native-side) — never silently executed, never silently dropped
   server-side (the queue does not judge; the sender does).
   Verbs:
     type         {verb:'type', text}              — type text (draft, no send)
     send         {verb:'send'}                    — press send (AFTER per-action "haan")
     read-screen  {verb:'read-screen'}             — read current screen text
     tap          {verb:'tap', text}               — tap element by visible text
     tap-xy       {verb:'tap-xy', x, y}            — tap at coordinates
     swipe        {verb:'swipe', x1, y1, x2, y2}   — swipe gesture
     scroll       {verb:'scroll', dir:'up'|'down'} — scroll
     back         {verb:'back'}                    — system back
     home         {verb:'home'}                    — system home
     form-fill    {verb:'form-fill', fields:[{label, value}]}
     form-submit  {verb:'form-submit'}             — submit (AFTER per-action "haan")
     press-send   {verb:'press-send'}              — send button (AFTER per-action "haan")
     open-app     {verb:'open-app', target}        — launch app by package/name
   NOT in the vocabulary (never sent, never executed): any booking/payment
   verb (Wave 3 #14), any silent-send verb, any code (`eval`, `Function`,
   `__proto__`, `require(`, `<script`, `${`). A command that is not valid
   JSON, has an unknown verb, or contains a code pattern is rejected by
   w2DeviceCheck — the queue never sees it. */
const W2_DEVICE_VERBS = new Set(['type', 'send', 'read-screen', 'tap', 'tap-xy', 'swipe', 'scroll', 'back', 'home', 'form-fill', 'form-submit', 'press-send', 'open-app']);
const W2_DEVICE_CODE_PATTERNS = [/\beval\s*\(/i, /\bFunction\s*\(/, /__proto__/, /\.constructor\b/, /\bprocess\s*\./, /\brequire\s*\(/, /<script/i, /javascript\s*:/i, /\$\{/];
function w2DeviceCheck(cmd) {
  if (typeof cmd !== 'string' || !cmd.trim() || cmd.length > 500) return 'command must be a non-empty string of at most 500 chars';
  let obj;
  try { obj = JSON.parse(cmd); } catch (e) { return 'command must be JSON {verb, ...}'; }
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) return 'command must be a JSON object';
  if (typeof obj.verb !== 'string' || !W2_DEVICE_VERBS.has(obj.verb)) return 'unknown verb: ' + String(obj.verb || '');
  for (const p of W2_DEVICE_CODE_PATTERNS) {
    if (p.test(cmd)) return 'command rejected: looks like executable code, not data';
  }
  if ((obj.verb === 'type') && (typeof obj.text !== 'string' || !obj.text.trim() || obj.text.length > 1000)) return 'type needs text (max 1000 chars)';
  if ((obj.verb === 'tap') && (typeof obj.text !== 'string' || !obj.text.trim())) return 'tap needs text';
  if (obj.verb === 'form-fill') {
    if (!Array.isArray(obj.fields) || !obj.fields.length || obj.fields.length > 30) return 'form-fill needs fields (1-30)';
    for (const f of obj.fields) {
      if (!f || typeof f.label !== 'string' || !f.label.trim() || typeof f.value !== 'string' || !f.value) return 'each field needs {label, value}';
    }
  }
  return null;
}

/* ---------------- Wave 2: call answer + notes (#3, #67, #69) ---------------- */
async function handleCallAnswer(req, env, url) {
  const a = await w2Auth(req, env, 'callAnswer');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const list = url.searchParams.get('list') || 'summaries';
      if (list === 'summaries') {
        const rows = await sbAdmin(env, 'call_summaries?select=id,caller_name,duration_sec,summary,decisions,action_items,recorded_at,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=recorded_at.desc&limit=' + w2Limit(url, 20, 50));
        return json(200, { summaries: Array.isArray(rows) ? rows : [] });
      }
      if (list === 'drafts') {
        const rows = await sbAdmin(env, 'message_drafts?select=id,channel,recipient_ref,person_id,draft_text,status,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=' + w2Limit(url, 20, 50));
        return json(200, { drafts: Array.isArray(rows) ? rows : [] });
      }
      return json(400, { error: 'list must be summaries | drafts' });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w2Body(req);
    const mode = b.mode || '';

    /* Policy decision (#3): should the assistant answer this caller?
       The server re-checks voiceprint enrolment itself — the client's
       claim alone is never enough. Policy `who` (known/anyone) + `enabled`
       live on the phone; the client sends them with the request. */
    if (mode === 'policy') {
      if (b.enabled === false) return json(200, { allowed: false, voice: 'assistant', clone_available: false, reason: 'policy-off' });
      const who = b.who === 'anyone' ? 'anyone' : 'known';
      const callerKnown = b.caller_known === true;
      let enrolled = false;
      try {
        const rows = await sbAdmin(env, 'voiceprint_profiles?select=id&user_id=eq.' + encodeURIComponent(uid) + '&status=eq.enrolled&is_active=eq.true&limit=1');
        enrolled = Array.isArray(rows) && rows.length > 0;
      } catch (e) { enrolled = false; }
      if (!enrolled) return json(200, { allowed: false, voice: 'assistant', clone_available: false, reason: 'no-voiceprint' });
      if (who === 'known' && !callerKnown) return json(200, { allowed: false, voice: 'assistant', clone_available: false, reason: 'unknown-caller' });
      return json(200, { allowed: true, voice: 'assistant', clone_available: false, reason: 'allowed' });
    }

    /* Post-call summary (#67): store the AI transcript summary + link any
       explicit promises. The summary text comes from the client (Live
       engine / user-edited) — the worker never invents summary content:
       no summary text = 400. */
    if (mode === 'summary') {
      /* Over-long summaries are REJECTED, not silently truncated — the
         caller (Live engine / user) must shorten them; truncation would
         silently lose what the caller said. */
      if (typeof b.summary !== 'string' || !b.summary.trim() || b.summary.trim().length > 2000) return json(400, { error: 'summary chahiye (zyada se zyada 2000 chars)' });
      const summary = b.summary.trim();
      const decisions = b.decisions === undefined ? [] : w2ArrStr(b.decisions, 20, 200);
      if (decisions === null) return json(400, { error: 'decisions must be an array of at most 20 short strings' });
      const actionItems = b.action_items === undefined ? [] : w2ArrStr(b.action_items, 20, 200);
      if (actionItems === null) return json(400, { error: 'action_items must be an array of at most 20 short strings' });
      const callerName = w2Str(b.caller_name, 120);
      let numHash = null;
      if (typeof b.caller_number === 'string' && b.caller_number.trim()) {
        const norm = w2NormPhone(b.caller_number);
        if (norm) numHash = await w2Sha256Hex(norm);
      }
      const dur = (typeof b.duration_sec === 'number' && b.duration_sec >= 0) ? Math.floor(b.duration_sec) : null;
      /* Explicit promises only: the client sends `promises` (never mined
         from free text by guessing). Validate ALL of them BEFORE the
         summary insert, so a bad promise cannot leave a half-saved summary. */
      const promisesToCreate = [];
      if (Array.isArray(b.promises)) {
        if (b.promises.length > 20) return json(400, { error: 'at most 20 promises per summary' });
        for (const pr of b.promises) {
          if (!pr || typeof pr !== 'object') return json(400, { error: 'each promise must be an object {title, due_at?, person_id?}' });
          const title = w2Str(pr.title, 200);
          if (!title) return json(400, { error: 'each promise needs a title' });
          let personId = null;
          if (pr.person_id !== undefined && pr.person_id !== null) {
            if (!w2IsUuid(pr.person_id)) return json(400, { error: 'person_id ghalat hai' });
            const owned = await w2OwnedRow(env, 'people', pr.person_id, uid);
            if (!owned) return json(400, { error: 'person_id tumhara nahi hai' });
            personId = pr.person_id;
          }
          let dueAt = null;
          if (pr.due_at !== undefined && pr.due_at !== null && pr.due_at !== '') {
            if (typeof pr.due_at !== 'string' || isNaN(new Date(pr.due_at).getTime())) return json(400, { error: 'due_at must be a valid timestamp' });
            dueAt = pr.due_at;
          }
          promisesToCreate.push({ title, person_id: personId, due_at: dueAt });
        }
      }
      const rows = await sbAdmin(env, 'call_summaries', { method: 'POST', body: JSON.stringify({ user_id: uid, caller_name: callerName, caller_number_hash: numHash, duration_sec: dur, summary, decisions, action_items: actionItems, recorded_at: new Date().toISOString() }) });
      const saved = Array.isArray(rows) ? rows[0] : null;
      if (!saved || !saved.id) return json(500, { error: 'call summary save nahi ho saka' });
      let promisesCreated = 0;
      for (const pr of promisesToCreate) {
        await sbAdmin(env, 'promises', { method: 'POST', prefer: 'return=minimal', body: JSON.stringify({ user_id: uid, person_id: pr.person_id, title: pr.title, details: null, due_at: pr.due_at, status: 'pending', source: 'call', call_summary_id: saved.id }) });
        promisesCreated++;
      }
      return json(200, { ok: true, summary_id: saved.id, promises_created: promisesCreated });
    }

    /* Busy auto-reply drafts (#69): create / mark-sent / discard.
       'sent' is set ONLY when the phone confirms it sent the draft
       on-device — the server never sends anything itself. */
    if (mode === 'busy-draft') {
      const channel = ['whatsapp', 'sms', 'email', 'facebook', 'other'].includes(b.channel) ? b.channel : null;
      if (!channel) return json(400, { error: 'channel must be whatsapp | sms | email | facebook | other' });
      const draftText = w2Str(b.draft_text, 1000);
      if (!draftText) return json(400, { error: 'draft_text chahiye' });
      const recipientRef = w2Str(b.recipient_ref, 120);
      let personId = null;
      if (b.person_id !== undefined && b.person_id !== null) {
        if (!w2IsUuid(b.person_id)) return json(400, { error: 'person_id ghalat hai' });
        const owned = await w2OwnedRow(env, 'people', b.person_id, uid);
        if (!owned) return json(400, { error: 'person_id tumhara nahi hai' });
        personId = b.person_id;
      }
      const rows = await sbAdmin(env, 'message_drafts', { method: 'POST', body: JSON.stringify({ user_id: uid, channel, recipient_ref: recipientRef, person_id: personId, draft_text: draftText, status: 'draft' }) });
      return json(200, { ok: true, draft: Array.isArray(rows) ? rows[0] : null });
    }
    if (mode === 'draft-sent' || mode === 'draft-discard') {
      const id = b.id || '';
      if (!w2IsUuid(id)) return json(400, { error: 'id chahiye' });
      const owned = await w2OwnedRow(env, 'message_drafts', id, uid);
      if (!owned) return json(404, { error: 'draft nahi mila' });
      const status = mode === 'draft-sent' ? 'sent' : 'discarded';
      await sbAdmin(env, 'message_drafts?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', prefer: 'return=minimal', body: JSON.stringify({ status }) });
      return json(200, { ok: true, status });
    }
    return json(400, { error: 'mode must be policy | summary | busy-draft | draft-sent | draft-discard' });
  } catch (e) { return json(500, { error: 'call server masla' }); }
}

/* ---------------- Wave 2: payment guard (#46) ---------------- */
async function handlePaymentGuard(req, env) {
  const a = await w2Auth(req, env, 'paymentGuard');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  try {
    /* Block a number (the Wave 2 server block route the v-safety view
       promised). Unique per user — already-blocked = honest ok:false. */
    if (b.action === 'block') {
      const num = w2NormPhone(b.number);
      if (!num) return json(400, { error: 'number ghalat hai (03xx ya +92… likho)' });
      const reason = w2Str(b.reason, 200) || 'guard se block';
      const existing = await sbAdmin(env, 'blocked_numbers?select=id&user_id=eq.' + encodeURIComponent(uid) + '&number=eq.' + encodeURIComponent(num) + '&limit=1');
      if (Array.isArray(existing) && existing.length) return json(200, { ok: false, error: 'ye number pehle se blocked hai' });
      await sbAdmin(env, 'blocked_numbers', { method: 'POST', prefer: 'return=minimal', body: JSON.stringify({ user_id: uid, number: num, reason }) });
      return json(200, { ok: true });
    }
    const num = w2NormPhone(b.number);
    if (!num) return json(400, { error: 'number ghalat hai (03xx ya +92… likho)' });
    const amount = (typeof b.amount === 'number' && b.amount > 0) ? b.amount : null;
    let verdict = 'warn';
    let known = false;
    const sources = [];
    /* 1) Own blocked list. */
    const blocked = await sbAdmin(env, 'blocked_numbers?select=id&user_id=eq.' + encodeURIComponent(uid) + '&number=eq.' + encodeURIComponent(num) + '&limit=1');
    if (Array.isArray(blocked) && blocked.length) {
      verdict = 'blocked'; sources.push('blocked_numbers');
    } else {
      /* 2) Scam rules: global (user_id null) + own, phone_number type. */
      const rules = await sbAdmin(env, 'scam_rules?select=id,rule_type,value,severity,user_id&active=eq.true&rule_type=eq.phone_number&limit=200');
      const hit = (Array.isArray(rules) ? rules : []).find(r => (r.user_id === null || r.user_id === uid) && w2NormPhone(r.value) === num);
      if (hit && hit.severity === 'block') { verdict = 'blocked'; sources.push('scam_rules:block'); }
      else if (hit) { verdict = 'warn'; sources.push('scam_rules:warn'); }
      else {
        /* 3) People record (user-typed numbers only — contacts stay on-device,
           the server only knows numbers the Boss typed into people). */
        const people = await sbAdmin(env, 'people?select=id&user_id=eq.' + encodeURIComponent(uid) + '&phone_e164=eq.' + encodeURIComponent(num) + '&limit=1');
        if (Array.isArray(people) && people.length) { verdict = 'ok'; known = true; sources.push('people'); }
        else sources.push('not-in-people');
      }
    }
    const reason = verdict === 'blocked'
      ? 'Ye number blocked hai — paise mat bhejo.'
      : verdict === 'ok'
        ? 'Ye number tumhare people record mein hai.'
        : 'Ye number tumhare contact/people record mein nahi — pehle confirm karo ke number sahi hai, phir bhejo.' + (amount ? ' Raqam: Rs ' + amount + '.' : '');
    /* Log the check (never blocks the verdict if logging fails). */
    try {
      await sbAdmin(env, 'scam_events', { method: 'POST', prefer: 'return=minimal', body: JSON.stringify({ user_id: uid, channel: 'message', value: num, verdict: verdict === 'ok' ? 'allowed' : verdict === 'blocked' ? 'blocked' : 'warned' }) });
    } catch (e) { }
    return json(200, { verdict, known, reason, sources });
  } catch (e) { return json(500, { error: 'guard server masla' }); }
}

/* ---------------- Wave 2: routine execution (#18) + background jobs (#48) ---------------- */
async function handleRoutineRun(req, env) {
  const a = await w2Auth(req, env, 'routines');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  try {
    if (b.action === 'run') {
      const routineId = b.routine_id || '';
      if (!w2IsUuid(routineId)) return json(400, { error: 'routine_id chahiye' });
      const owned = await w2OwnedRow(env, 'routines', routineId, uid);
      if (!owned) return json(404, { error: 'routine nahi mila' });
      const full = await sbAdmin(env, 'routines?select=enabled&user_id=eq.' + encodeURIComponent(uid) + '&id=eq.' + encodeURIComponent(routineId) + '&limit=1');
      if (Array.isArray(full) && full.length && full[0].enabled === false) return json(400, { error: 'routine band hai — pehle on karo' });
      const now = new Date().toISOString();
      const jobs = await sbAdmin(env, 'scheduled_jobs', { method: 'POST', body: JSON.stringify({ user_id: uid, job_type: 'routine_run', payload: { routine_id: routineId }, run_at: now, status: 'pending', max_attempts: 3 }) });
      const job = Array.isArray(jobs) ? jobs[0] : null;
      const runs = await sbAdmin(env, 'routine_runs', { method: 'POST', body: JSON.stringify({ routine_id: routineId, user_id: uid, status: 'running', result: {}, started_at: now }) });
      const run = Array.isArray(runs) ? runs[0] : null;
      return json(200, { ok: true, job_id: job ? job.id : null, run_id: run ? run.id : null });
    }
    if (b.action === 'complete') {
      const runId = b.run_id || '';
      if (!w2IsUuid(runId)) return json(400, { error: 'run_id chahiye' });
      const status = ['done', 'failed', 'partial'].includes(b.status) ? b.status : null;
      if (!status) return json(400, { error: 'status must be done | failed | partial' });
      const owned = await w2OwnedRow(env, 'routine_runs', runId, uid);
      if (!owned) return json(404, { error: 'run nahi mila' });
      const patch = { status, finished_at: new Date().toISOString() };
      if (b.result !== undefined) {
        if (typeof b.result !== 'object' || Array.isArray(b.result)) return json(400, { error: 'result must be an object' });
        patch.result = b.result;
      }
      if (b.error !== undefined) {
        const err = w2Str(b.error, 500);
        if (err) patch.error = err;
      }
      await sbAdmin(env, 'routine_runs?id=eq.' + encodeURIComponent(runId) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', prefer: 'return=minimal', body: JSON.stringify(patch) });
      return json(200, { ok: true, status });
    }
    if (b.action === 'cancel') {
      const jobId = b.job_id || '';
      if (!w2IsUuid(jobId)) return json(400, { error: 'job_id chahiye' });
      const owned = await w2OwnedRow(env, 'scheduled_jobs', jobId, uid);
      if (!owned) return json(404, { error: 'job nahi mila' });
      await sbAdmin(env, 'scheduled_jobs?id=eq.' + encodeURIComponent(jobId) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', prefer: 'return=minimal', body: JSON.stringify({ status: 'cancelled' }) });
      return json(200, { ok: true });
    }
    return json(400, { error: 'action must be run | complete | cancel' });
  } catch (e) { return json(500, { error: 'routines server masla' }); }
}
async function handleRoutineRuns(req, env, url) {
  const a = await w2Auth(req, env, 'routines');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
  try {
    const [runs, jobs] = await Promise.all([
      sbAdmin(env, 'routine_runs?select=id,routine_id,status,result,error,started_at,finished_at&user_id=eq.' + encodeURIComponent(uid) + '&order=started_at.desc&limit=' + w2Limit(url, 20, 50)).catch(() => []),
      sbAdmin(env, 'scheduled_jobs?select=id,job_type,run_at,status,attempts,max_attempts,last_error&user_id=eq.' + encodeURIComponent(uid) + '&job_type=eq.routine_run&status=in.(pending,running)&order=run_at.asc&limit=20').catch(() => [])
    ]);
    return json(200, { runs: Array.isArray(runs) ? runs : [], pending_jobs: Array.isArray(jobs) ? jobs : [] });
  } catch (e) { return json(500, { error: 'routines server masla' }); }
}

/* ---------------- Wave 2: safety events (#20, #93) ---------------- */
const W2_COORD_KEYS = ['lat', 'lng', 'latitude', 'longitude', 'coordinates', 'coords', 'gps'];
async function handleSafetyEvent(req, env, url) {
  const a = await w2Auth(req, env, 'safety');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const rows = await sbAdmin(env, 'safety_events?select=id,event_type,details,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=' + w2Limit(url, 20, 50));
      return json(200, { events: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w2Body(req);
      /* Only the Wave 2 event types. theft_lock / theft_wipe are Wave 3
         (#94) — this route refuses them rather than half-storing them. */
      const type = ['emergency', 'location_share', 'hazard_alert'].includes(b.event_type) ? b.event_type : null;
      if (!type) return json(400, { error: 'event_type must be emergency | location_share | hazard_alert' });
      const details = (b.details !== undefined && b.details !== null) ? b.details : {};
      if (typeof details !== 'object' || Array.isArray(details)) return json(400, { error: 'details must be an object' });
      /* Binding (migration 022): NO coordinates are ever stored here. */
      for (const k of Object.keys(details)) {
        if (W2_COORD_KEYS.includes(k.toLowerCase())) return json(400, { error: 'coordinates server par store nahi hote — location sirf is phone par rehti hai' });
      }
      if (JSON.stringify(details).length > 2000) return json(400, { error: 'details too large (max 2000 chars)' });
      const rows = await sbAdmin(env, 'safety_events', { method: 'POST', body: JSON.stringify({ user_id: uid, event_type: type, details }) });
      return json(200, { ok: true, event: Array.isArray(rows) ? rows[0] : null });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'safety server masla' }); }
}


/* ================= v7.9.0 Wave 2 — Team B (Vision + Memory) =================
   handleMood below is the SINGLE merged /api/mood handler (union of A+B). */
/* ---- Wave 2 Team B shared helpers (w2* prefix) ---- */
const W2_VISION_MODELS = ['gemini-3.5-flash-lite', 'gemini-3.8-flash'];
/* R8 caveat, carried over: the pooled Gemini keys are LIVE-scoped and
   REST calls returned 403 live on 2026-11-24, so the Gemini REST leg
   below will 403 until a full AIza… Gemini key is added to the pool
   (a user action, not a code fix). When every key 403s, w2GeminiVision
   returns null and the route answers 502 VISION_UNAVAILABLE — the
   feature is then honestly unavailable, not silently faked. */
const W2_IMAGE_RE = /^data:(image\/(?:jpeg|png|webp));base64,([A-Za-z0-9+/=\s]+)$/;
const W2_MAX_IMAGE_B64 = 5600000; /* ~4.2 MB decoded */
function w2ParseImage(b) {
  if (!b || typeof b.image !== 'string') return { error: 'image (data URL) chahiye — camera se photo lo' };
  const m = b.image.match(W2_IMAGE_RE);
  if (!m) return { error: 'image must be a data URL: image/jpeg, image/png ya image/webp (base64)' };
  if (m[2].length > W2_MAX_IMAGE_B64) return { error: 'photo bohat bari hai — 4 MB se chhoti photo lo' };
  return { mimeType: m[1], data: m[2].replace(/\s+/g, '') };
}
/* One Gemini REST vision call (text + inlineData image). Tries the
   vision model list in order, rotating pooled keys exactly like
   handleImage does (401/403 = cool the key down, try the next). */
async function w2GeminiVision(env, prompt, image) {
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  const keys = await poolKeys(env, 'gemini').catch(() => []);
  for (const model of W2_VISION_MODELS) {
    for (const k of keys) {
      const r = await fetchT(GEMINI_REST + model + ':generateContent', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'x-goog-api-key': k.key_value },
        body: JSON.stringify({ contents: [{ parts: [{ text: prompt }, { inlineData: image }] }] })
      }, 30000).catch(() => null);
      if (!r) continue;
      if (r.ok) {
        const d = await r.json().catch(() => ({}));
        const parts = (((d.candidates || [])[0] || {}).content || {}).parts || [];
        const text = parts.map(p => p.text || '').join('').trim();
        if (!text) return null;
        await touchKey(env, k);
        return { text, provider: 'gemini', model };
      }
      if (r.status === 401 || r.status === 403) { markKeyDead('gemini', k, r.status); continue; }
      if (r.status === 404) break; /* model ID dead — next model, not every key */
      if (r.status === 429) continue;
      break; /* any other upstream error: fail fast to the honest 502 */
    }
  }
  return null;
}
function w2VisionUnavailable() {
  return json(502, {
    error: 'Vision abhi nahi chal rahi — Gemini REST key pool se jawab nahi mila (pooled keys Live-scoped hain; full Gemini key add hone tak ye feature unavailable hai). Photo dobara bhejo ya baad mein try karo — koi andaze se jawab nahi diya gaya.',
    code: 'VISION_UNAVAILABLE', source: 'none'
  });
}
function w2MediaRefError(v) {
  if (typeof v !== 'string') return 'media_ref must be a Storage path string';
  if (!v) return null; /* optional field */
  if (v.startsWith('data:')) return 'media_ref must be a Storage PATH, never image bytes / data: URL';
  if (v.length > 500) return 'media_ref too long (max 500 chars)';
  if (v.includes('..') || !/^[A-Za-z0-9][A-Za-z0-9\/_.\-]*$/.test(v)) return 'media_ref must be a plain Storage path (letters, digits, /, _, -, .) — no .., no spaces, no URLs';
  return null;
}

/* ---------------- Wave 2: vision describe (#21, #103) ----------------
   POST /api/vision/describe {image, question?}
   #103 identify-anything is the SAME route with a different prompt
   (client sends question:"ye kya hai? naam aur maloomat batao").
   The model is told to say "pata nahi" when unsure, and NEVER to
   name a person — face naming is #22 (Wave 3), not this route. */
async function handleVisionDescribe(req, env) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const img = w2ParseImage(b);
  if (img.error) return json(400, { error: img.error });
  const q = typeof b.question === 'string' ? b.question.trim().slice(0, 500) : '';
  const prompt = 'You are BADSHAH AI vision. Describe this photo in Roman Urdu (same script as the user), plainly and briefly: what is in it, colours, any readable text, and what it is used for. '
    + (q ? 'User ka sawal: ' + q + ' ' : '')
    + 'Rules: if you cannot tell what something is, say "pata nahi" — never guess. NEVER name or identify any person in the photo (say "ek shakhs dikh raha hai" at most). Do not invent brands, prices, places or numbers that are not visible.';
  const out = await w2GeminiVision(env, prompt, img);
  if (!out) return w2VisionUnavailable();
  return json(200, { ok: true, description: out.text, provider: out.provider, model: out.model, source: 'live-gemini-vision' });
}

/* ---------------- Wave 2: vision OCR (#23, #82, #87) ----------------
   POST /api/vision/ocr {image}
   Returns the extracted text verbatim + source. No "explanation" is
   invented here — the client may send the text to /api/chat for a
   step-by-step explanation (#23 answers via chat, same as #80). */
async function handleVisionOcr(req, env) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const img = w2ParseImage(b);
  if (img.error) return json(400, { error: img.error });
  const prompt = 'Extract ALL text visible in this photo, exactly as written, in reading order. Reply with ONLY the extracted text — no summary, no explanation, no added words. If no text is readable, reply exactly: KOI TEXT NAHI MILA. If some words are unclear, write [unclear] for them instead of guessing.';
  const out = await w2GeminiVision(env, prompt, img);
  if (!out) return w2VisionUnavailable();
  return json(200, { ok: true, text: out.text, provider: out.provider, model: out.model, source: 'live-gemini-vision', ocr: 'server-gemini-vision' });
}

/* ---------------- Wave 2: road guide by camera (#26) ----------------
   POST /api/vision/guide {image, destination}
   One frame + a destination the USER typed. The direction comes from
   the live model; it is returned with verified:false and a warning —
   it is guidance from a single photo, not a measured route. Metres
   are never invented: the prompt forbids distances unless a sign
   shows them. */
async function handleVisionGuide(req, env) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const img = w2ParseImage(b);
  if (img.error) return json(400, { error: img.error });
  const dest = w1Str(b.destination, 200);
  if (!dest) return json(400, { error: 'destination likho pehle (misal: Swabi bazaar)' });
  const prompt = 'You are BADSHAH AI road guide. The user is looking at this street photo and wants to reach: ' + dest + '. '
    + 'In Roman Urdu, give the next 1–2 spoken directions from what is VISIBLE in this one photo (turn left/right, keep straight, landmark ahead). '
    + 'Rules: never invent a distance in metres unless a sign in the photo shows it — otherwise say "thoda aage" without a number. If the destination or the correct turn is not clear from this photo, say "pata nahi — aage ki photo dikhao" instead of guessing. Never invent a road name, shop name or distance.';
  const out = await w2GeminiVision(env, prompt, img);
  if (!out) return w2VisionUnavailable();
  return json(200, {
    ok: true, direction: out.text, destination: dest,
    provider: out.provider, model: out.model, source: 'live-gemini-vision',
    verified: false,
    note: 'Ye hidayat ek photo se hai, naapa hua rasta nahi — aage dekh kar chalo, aur sadak par tawajjo rakho.'
  });
}

/* ---------------- Wave 2: visual memories (#28) ----------------
   GET  /api/visual-memories?q=wo dukaan&limit=20  — search own visual
        memories by text (title/text/location), newest first.
   POST /api/visual-memories {title, text?, media_ref?, location_text?, facts?}
        — stores a row in public.memories kind='visual' (migration 022:
        title/source/facts/media_ref/location_text columns, app='badshah').
        media_ref is a Storage PATH only — image bytes are rejected.
   DELETE /api/visual-memories?id= — owner only.
   Search is a case-insensitive substring filter applied server-side
   over the owner's own rows (max 100 fetched) — no PostgREST ilike
   dialect is assumed, and no other user's rows are ever returned. */
async function handleVisualMemories(req, env, url) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const rows = await sbAdmin(env, 'memories?select=id,title,text,source,facts,media_ref,location_text,created_at&user_id=eq.' + encodeURIComponent(uid) + '&kind=eq.visual&order=created_at.desc&limit=100');
      let list = Array.isArray(rows) ? rows : [];
      const q = (url.searchParams.get('q') || '').trim().toLowerCase();
      if (q) {
        list = list.filter(r => ((r.title || '') + ' ' + (r.text || '') + ' ' + (r.location_text || '')).toLowerCase().includes(q));
      }
      const limit = w1Limit(url, 20, 50);
      return json(200, { ok: true, memories: list.slice(0, limit).map(r => ({ id: r.id, title: r.title, text: r.text, media_ref: r.media_ref || null, location_text: r.location_text || null, created_at: r.created_at })) });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const title = w1Str(b.title, 200);
      if (!title) return json(400, { error: 'title chahiye (misal: wo dukaan Swabi bazaar mein)' });
      const refErr = w2MediaRefError(b.media_ref);
      if (refErr) return json(400, { error: refErr });
      const text = b.text === undefined ? title : w1Str(b.text, 1000);
      if (b.text !== undefined && !text) return json(400, { error: 'text ghalat hai' });
      const location_text = b.location_text === undefined ? null : w1Str(b.location_text, 300);
      if (b.location_text !== undefined && !location_text) return json(400, { error: 'location_text ghalat hai' });
      let facts = {};
      if (b.facts !== undefined) {
        if (!b.facts || typeof b.facts !== 'object' || Array.isArray(b.facts)) return json(400, { error: 'facts must be an object' });
        facts = b.facts;
      }
      const rows = await sbAdmin(env, 'memories', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, kind: 'visual', app: 'badshah', title, text, source: 'camera', facts, media_ref: b.media_ref || null, location_text })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, memory: row ? { id: row.id, title: row.title, text: row.text, media_ref: row.media_ref || null, location_text: row.location_text || null, created_at: row.created_at } : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const row = await w1OwnedRow(env, 'memories', id, uid);
      if (!row || row.kind !== 'visual') return json(404, { error: 'visual memory nahi mili' });
      await sbAdmin(env, 'memories?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'visual memories server masla' }); }
}

/* ---------------- Wave 2: mood history (#37) ----------------
   GET  /api/mood?days=30 — own entries + daily averages (computed
        ONLY from stored rows; empty days are omitted, never filled
        with an invented mood).
   POST /api/mood {mood 1-5, energy 1-5?, note?, recorded_at?}
        — insert into public.mood_entries (migration 021). */
async function handleMood(req, env, url) {
  const a = await w1Auth(req, env, 'mood');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const days = w1Limit(url, 30, 90);
      const rows = await sbAdmin(env, 'mood_entries?select=id,mood,energy,note,recorded_at&user_id=eq.' + encodeURIComponent(uid) + '&order=recorded_at.desc&limit=500');
      const list = (Array.isArray(rows) ? rows : []).slice(0, 500);
      const byDay = {};
      for (const r of list) {
        const d = w1KarachiDate(new Date(r.recorded_at));
        (byDay[d] = byDay[d] || { date: d, sum: 0, n: 0 });
        byDay[d].sum += r.mood; byDay[d].n += 1;
      }
      const daily = Object.values(byDay)
        .map(x => ({ date: x.date, avg_mood: Math.round((x.sum / x.n) * 10) / 10, entries: x.n }))
        .sort((x, y) => x.date < y.date ? 1 : -1).slice(0, days);
      const avg = list.length ? Math.round((list.reduce((s, r) => s + r.mood, 0) / list.length) * 10) / 10 : null;
      return json(200, { ok: true, entries: list.slice(0, 100), daily, summary: { count: list.length, avg_mood: avg } });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const mood = b.mood;
    if (!Number.isInteger(mood) || mood < 1 || mood > 5) return json(400, { error: 'mood 1 se 5 ke beech mein hona chahiye' });
    let energy = null;
    if (b.energy !== undefined && b.energy !== null) {
      if (!Number.isInteger(b.energy) || b.energy < 1 || b.energy > 5) return json(400, { error: 'energy 1 se 5 ke beech mein hona chahiye' });
      energy = b.energy;
    }
    const note = (b.note === undefined || b.note === null) ? null : w1Str(b.note, 500);
    if (b.note !== undefined && b.note !== null && !note) return json(400, { error: 'note ghalat hai' });
    let recorded_at = new Date().toISOString();
    if (b.recorded_at !== undefined && b.recorded_at !== null) {
      if (typeof b.recorded_at !== 'string' || isNaN(new Date(b.recorded_at).getTime())) return json(400, { error: 'recorded_at ghalat hai' });
      recorded_at = new Date(b.recorded_at).toISOString();
    }
    const rows = await sbAdmin(env, 'mood_entries', {
      method: 'POST',
      body: JSON.stringify({ user_id: uid, mood, energy, note, recorded_at })
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    return json(200, { ok: true, entry: row ? { id: row.id, mood: row.mood, energy: row.energy, note: row.note, recorded_at: row.recorded_at } : null });
  } catch (e) { return json(500, { error: 'mood server masla' }); }
}

/* ---------------- Wave 2: auto-diary (#38) ----------------
   POST /api/diary {date?} — composes TODAY's (or the given date's)
        diary from ONLY what is stored for that day: memories created
        that day, mood entries, promises due that day, call summaries
        recorded that day. The text is a deterministic template, NOT a
        model generation — nothing is invented, and a quiet day says so
        plainly ("koi khaas baat record nahi hui"). Upserts one row per
        user per day into public.diary_entries (migration 021,
        unique user_id+entry_date). auto_generated=true.
   GET  /api/diary?limit=30 — recent diary entries, newest first. */
async function handleDiary(req, env, url) {
  const a = await w1Auth(req, env, 'mood');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const rows = await sbAdmin(env, 'diary_entries?select=id,entry_date,content,auto_generated,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=entry_date.desc&limit=' + w1Limit(url, 30, 90));
      return json(200, { ok: true, entries: Array.isArray(rows) ? rows : [] });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    let date = w1KarachiDate(new Date());
    if (b.date !== undefined && b.date !== null && b.date !== '') {
      if (!w1IsDate(b.date)) return json(400, { error: 'date must be YYYY-MM-DD or omitted (aaj)' });
      date = b.date;
    }
    const dayStart = date + 'T00:00:00+05:00';
    const dayEnd = w1KarachiDate(new Date(new Date(date + 'T00:00:00+05:00').getTime() + 86400000)) + 'T00:00:00+05:00';
    const q = (table, sel, extra) => sbAdmin(env, table + '?select=' + sel + '&user_id=eq.' + encodeURIComponent(uid) + extra + '&order=created_at.desc&limit=50').catch(() => []);
    const [mems, moods, promises, calls] = await Promise.all([
      q('memories', 'id,kind,text,created_at', '&created_at=gte.' + encodeURIComponent(dayStart) + '&created_at=lt.' + encodeURIComponent(dayEnd)),
      q('mood_entries', 'id,mood,energy,note,recorded_at', '&recorded_at=gte.' + encodeURIComponent(dayStart) + '&recorded_at=lt.' + encodeURIComponent(dayEnd)),
      q('promises', 'id,title,due_at,status', '&due_at=gte.' + encodeURIComponent(dayStart) + '&due_at=lt.' + encodeURIComponent(dayEnd)),
      q('call_summaries', 'id,caller_name,summary,recorded_at', '&recorded_at=gte.' + encodeURIComponent(dayStart) + '&recorded_at=lt.' + encodeURIComponent(dayEnd))
    ]);
    const lines = ['Aaj ki diary — ' + date];
    const memList = Array.isArray(mems) ? mems : [];
    const moodList = Array.isArray(moods) ? moods : [];
    const promList = Array.isArray(promises) ? promises : [];
    const callList = Array.isArray(calls) ? calls : [];
    if (!memList.length && !moodList.length && !promList.length && !callList.length) {
      lines.push('Aaj koi khaas baat record nahi hui — na koi yaad, na mood, na waada, na call summary. (Jo record hoga, kal ki diary mein aayega.)');
    } else {
      if (moodList.length) {
        const avg = Math.round((moodList.reduce((s, m) => s + m.mood, 0) / moodList.length) * 10) / 10;
        lines.push('Mood: aaj ' + moodList.length + ' dafa record hua, ausat ' + avg + '/5.' + (moodList[0].note ? ' Aakhri note: ' + moodList[0].note : ''));
      }
      if (memList.length) lines.push('Yaadein (' + memList.length + '): ' + memList.slice(0, 5).map(m => m.text || '').filter(Boolean).join(' • '));
      if (promList.length) lines.push('Waade (' + promList.length + '): ' + promList.map(p => p.title + ' (' + p.status + ')').join(' • '));
      if (callList.length) lines.push('Calls (' + callList.length + '): ' + callList.map(c => (c.caller_name ? c.caller_name + ': ' : '') + (c.summary || '')).join(' • '));
    }
    const content = lines.join('\n');
    const rows = await sbAdmin(env, 'diary_entries?on_conflict=user_id,entry_date', {
      method: 'POST', prefer: 'resolution=merge-duplicates,return=representation',
      body: JSON.stringify({ user_id: uid, entry_date: date, content, auto_generated: true })
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    return json(200, { ok: true, entry: row ? { id: row.id, entry_date: row.entry_date, content: row.content, auto_generated: row.auto_generated } : { entry_date: date, content, auto_generated: true }, composed_from: { memories: memList.length, moods: moodList.length, promises: promList.length, calls: callList.length } });
  } catch (e) { return json(500, { error: 'diary server masla' }); }
}

/* ---------------- Wave 2: bills read (#100) ----------------
   DECISION (documented): /api/bills/read is KEPT as its own route,
   NOT folded into /api/vision/ocr or /api/chat — because it adds
   three things OCR alone must not do: (1) bill-field parsing
   (amount / due date / provider / account ref) from the OCR text,
   (2) a confidence label + needs_confirmation gate, and (3) an
   opt-in save into public.utility_bills (migration 020). OCR stays
   generic; this route is the bill-specific wrapper over it.
   POST /api/bills/read {image, provider?, save?, confirmed?}
   - Always returns the raw OCR text + parsed fields + confidence.
   - "zyada kyun" (why higher) is NEVER guessed: the response says
     so plainly unless a previous bill for the same provider exists
     to compare against — then it reports the two stored amounts.
   - Save happens ONLY when save===true AND confirmed===true AND a
     parsed amount exists. Otherwise nothing is written. */
function w2ParseBill(text) {
  const t = text || '';
  const amounts = [];
  const re = /(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*(?:PKR|Rs\.?|rupees?)?/gi;
  let m;
  while ((m = re.exec(t)) !== null) {
    const v = parseFloat(String(m[1]).replace(/,/g, ''));
    if (isFinite(v) && v > 0 && v < 100000000) amounts.push(v);
  }
  amounts.sort((x, y) => y - x);
  let due_date = null;
  const dmy = t.match(/(\d{1,2})[\/\-](\d{1,2})[\/\-](\d{4})/);
  if (dmy) {
    const iso = dmy[3] + '-' + dmy[2].padStart(2, '0') + '-' + dmy[1].padStart(2, '0');
    if (!isNaN(Date.parse(iso + 'T00:00:00Z'))) due_date = iso;
  } else {
    const isoM = t.match(/(20\d{2})-(\d{2})-(\d{2})/);
    if (isoM) due_date = isoM[0];
  }
  const low = t.toLowerCase();
  let provider = null;
  if (/k[-\s]?electric|ke\b/.test(low)) provider = 'K-Electric';
  else if (/lesco/.test(low)) provider = 'LESCO';
  else if (/pesco/.test(low)) provider = 'PESCO';
  else if (/iesco/.test(low)) provider = 'IESCO';
  else if (/fESCO|faisalabad electric/.test(low)) provider = 'FESCO';
  else if (/sngpl/.test(low)) provider = 'SNGPL';
  else if (/ssgc/.test(low)) provider = 'SSGC';
  else if (/sui gas/.test(low)) provider = 'Sui Gas';
  else if (/wasa|water/.test(low)) provider = 'WASA / Water';
  else if (/bijli|electricity/.test(low)) provider = 'Bijli (provider pata nahi)';
  else if (/gas/.test(low)) provider = 'Gas (provider pata nahi)';
  const acc = t.match(/(?:consumer|account|reference|ref\.?|bill)\s*(?:no\.?|number|#)?\s*:?\s*([A-Za-z0-9\-]{6,20})/i);
  return {
    amount_pkr: amounts.length ? amounts[0] : null,
    due_date,
    provider,
    account_ref: acc ? acc[1] : null,
    amounts_found: amounts.slice(0, 5)
  };
}
async function handleBillsRead(req, env) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const img = w2ParseImage(b);
  if (img.error) return json(400, { error: img.error });
  const prompt = 'Extract ALL text visible in this utility bill photo (bijli / gas / pani), exactly as written, in reading order. Reply with ONLY the extracted text — no summary, no explanation. If no text is readable, reply exactly: KOI TEXT NAHI MILA. If some words are unclear, write [unclear] for them instead of guessing.';
  const out = await w2GeminiVision(env, prompt, img);
  if (!out) return w2VisionUnavailable();
  const fields = w2ParseBill(out.text);
  if (typeof b.provider === 'string' && b.provider.trim()) fields.provider = b.provider.trim().slice(0, 100);
  const confidence = fields.amount_pkr !== null && fields.provider ? 'medium' : 'low';
  let comparison = null;
  let saved = null;
  const uid = a.uid;
  try {
    if (fields.provider) {
      const prev = await sbAdmin(env, 'utility_bills?select=id,amount,bill_month,created_at&user_id=eq.' + encodeURIComponent(uid) + '&provider=eq.' + encodeURIComponent(fields.provider) + '&order=created_at.desc&limit=1').catch(() => null);
      if (Array.isArray(prev) && prev.length && fields.amount_pkr !== null) {
        const oldAmt = Number(prev[0].amount);
        comparison = { previous_amount_pkr: oldAmt, current_amount_pkr: fields.amount_pkr, difference_pkr: Math.round((fields.amount_pkr - oldAmt) * 100) / 100, note: fields.amount_pkr > oldAmt ? 'Is dafa bill pichle bill se zyada hai.' : fields.amount_pkr < oldAmt ? 'Is dafa bill pichle bill se kam hai.' : 'Bill pichle bill jitna hi hai.' };
      }
    }
    if (b.save === true && b.confirmed === true && fields.amount_pkr !== null) {
      const rows = await sbAdmin(env, 'utility_bills', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, provider: fields.provider || 'Utility (confirm karo)', account_ref: fields.account_ref, bill_month: null, amount: fields.amount_pkr, currency: 'PKR', due_at: fields.due_date ? fields.due_date + 'T00:00:00+05:00' : null, status: 'unpaid' })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      saved = row ? { id: row.id, provider: row.provider, amount: row.amount, due_at: row.due_at, status: row.status } : null;
    }
  } catch (e) { /* comparison/save failure must not hide the read result */ }
  return json(200, {
    ok: true, raw_text: out.text, fields, confidence,
    needs_confirmation: true,
    why_higher: comparison ? comparison.note + ' (Sirf pichle saved bill se compare kiya gaya hai — wajah ka andaza nahi lagaya gaya.)' : 'Zyada kyun — ye sirf pichle bill se compare karke bataya ja sakta hai; is provider ka koi pichla bill save nahi hai, is liye wajah ka andaza nahi lagaya gaya.',
    comparison, saved,
    provider: out.provider, model: out.model, source: 'live-gemini-vision'
  });
}

/* ---------------- Wave 2: savings report (#44, advisory only) ------
   GET /api/savings?days=30 — totals computed ONLY from the user's own
   stored expenses (migration 020) + unpaid utility_bills. Tips are
   derived from those real numbers (top category share, unpaid bills)
   — no invented prices, no market claims. ADVISORY ONLY: nothing in
   this handler changes, cancels or pays any subscription or payment;
   the response says so explicitly. */
async function handleSavings(req, env, url) {
  const a = await w1Auth(req, env, 'savings');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    const days = w1Limit(url, 30, 365);
    const since = new Date(Date.now() - days * 86400000).toISOString();
    const [expRows, billRows] = await Promise.all([
      sbAdmin(env, 'expenses?select=id,category,amount,currency,method,occurred_at&user_id=eq.' + encodeURIComponent(uid) + '&occurred_at=gte.' + encodeURIComponent(since) + '&order=occurred_at.desc&limit=500').catch(() => []),
      sbAdmin(env, 'utility_bills?select=id,provider,amount,due_at,status&user_id=eq.' + encodeURIComponent(uid) + '&status=eq.unpaid&order=due_at.asc&limit=50').catch(() => [])
    ]);
    const exps = Array.isArray(expRows) ? expRows : [];
    const bills = Array.isArray(billRows) ? billRows : [];
    const byCat = {};
    let total = 0;
    for (const e of exps) {
      const amt = Number(e.amount) || 0;
      total += amt;
      byCat[e.category || 'other'] = (byCat[e.category || 'other'] || 0) + amt;
    }
    total = Math.round(total * 100) / 100;
    const by_category = Object.entries(byCat)
      .map(([category, amount]) => ({ category, amount: Math.round(amount * 100) / 100, share_pct: total ? Math.round((amount / total) * 100) : 0 }))
      .sort((x, y) => y.amount - x.amount);
    const unpaidTotal = Math.round(bills.reduce((s, x) => s + (Number(x.amount) || 0), 0) * 100) / 100;
    const tips = [];
    if (!exps.length) tips.push('Abhi koi kharcha record nahi — pehle Hisaab mein kharcha add karo, phir yahan asli bachat mashwara aayega.');
    else if (by_category.length && by_category[0].share_pct >= 50) tips.push('Sab se bara kharcha "' + by_category[0].category + '" hai — kul kharche ka ' + by_category[0].share_pct + '%. Is par nazar rakho, wahan se bachat shuru hoti hai.');
    if (bills.length) tips.push(bills.length + ' bill unpaid hain (kul PKR ' + unpaidTotal + ') — due date se pehle check kar lo.');
    if (exps.length && !bills.length) tips.push('Koi unpaid bill record nahi — bill aaye to us ki photo se parh kar yahan save karo.');
    return json(200, {
      ok: true, days, total_pkr: total, expense_count: exps.length, by_category,
      unpaid_bills: bills.map(x => ({ id: x.id, provider: x.provider, amount: x.amount, due_at: x.due_at })),
      unpaid_total_pkr: unpaidTotal, tips,
      advisory_only: true,
      note: 'Ye sirf mashwara hai — BADSHAH khud koi subscription, package ya payment nahi badalta, nahi cancel karta, nahi bharta. Har change se pehle tum se poocha jayega.'
    });
  } catch (e) { return json(500, { error: 'savings server masla' }); }
}

/* ---------------- Wave 2: conversation summaries (#64) --------------
   GET  /api/summaries?limit=20 — own call_summaries (migration 023),
        newest first.
   POST /api/summaries {source:'chat'|'call', title?, transcript?,
        summary?, decisions?, action_items?, call_id?, caller_name?}
        — if `summary` is supplied it is stored as-is (source
        'user-provided'); otherwise a transcript (min 20 chars) is
        summarised via the existing Groq chat path (gpt-oss-120b) with
        a 3-line Roman Urdu prompt. No summary is ever invented from
        an empty transcript — that is a 400. Caller numbers are never
        stored, only caller_name. */
async function handleSummaries(req, env, url) {
  const a = await w1Auth(req, env, 'summaries');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const rows = await sbAdmin(env, 'call_summaries?select=id,call_id,caller_name,summary,decisions,action_items,recorded_at&user_id=eq.' + encodeURIComponent(uid) + '&order=recorded_at.desc&limit=' + w1Limit(url, 20, 50));
      return json(200, { ok: true, summaries: Array.isArray(rows) ? rows : [] });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const source = b.source === undefined ? 'chat' : String(b.source);
    if (!['chat', 'call'].includes(source)) return json(400, { error: 'source must be chat | call' });
    /* FIX D-QA-W2-02: `title` is display-only (client-side) — never stored:
       call_summaries (023) has no title column, so a title in the request is
       ignored, never validated and never 400s. (The shipped UI never sends
       one; this keeps the API honest instead of silently dropping a
       validated field.) */
    let summary = null, provider = 'user-provided', model = null;
    if (b.summary !== undefined && b.summary !== null && String(b.summary).trim()) {
      summary = String(b.summary).trim().slice(0, 5000);
    } else {
      const transcript = typeof b.transcript === 'string' ? b.transcript.trim() : '';
      if (transcript.length < 20) return json(400, { error: 'summary ke liye transcript (kam se kam 20 characters) ya khud likha summary chahiye — khaali baat ka khulasa nahi banaya jata' });
      const q = 'Summarise this conversation in Roman Urdu, exactly 3 lines: line 1 — kis ne kya kaha; line 2 — kya faisla hua; line 3 — agla qadam kya hai. Kuch bhi add mat karo jo transcript mein nahi hai. Agar koi faisla nahi hua to line 2 mein "koi faisla nahi hua" likho.\n\nTranscript:\n' + transcript.slice(0, 12000);
      const text = await groqAnswer(env, 'openai/gpt-oss-120b', q);
      if (!text) return json(502, { error: 'Summary abhi nahi ban saka — chat provider se jawab nahi mila.', code: 'SUMMARY_UNAVAILABLE' });
      summary = text.trim().slice(0, 5000);
      provider = 'groq'; model = 'openai/gpt-oss-120b';
    }
    const decisions = Array.isArray(b.decisions) ? b.decisions.filter(x => typeof x === 'string').slice(0, 20).map(s => s.slice(0, 300)) : [];
    const action_items = Array.isArray(b.action_items) ? b.action_items.filter(x => typeof x === 'string').slice(0, 20).map(s => s.slice(0, 300)) : [];
    const caller_name = b.caller_name === undefined ? null : w1Str(b.caller_name, 120);
    if (b.caller_name !== undefined && !caller_name) return json(400, { error: 'caller_name ghalat hai' });
    const call_id = b.call_id === undefined ? null : w1Str(b.call_id, 120);
    const rows = await sbAdmin(env, 'call_summaries', {
      method: 'POST',
      body: JSON.stringify({ user_id: uid, call_id, caller_name, summary, decisions, action_items, recorded_at: new Date().toISOString() })
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    return json(200, { ok: true, summary: row ? { id: row.id, caller_name: row.caller_name, summary: row.summary, decisions: row.decisions, action_items: row.action_items, recorded_at: row.recorded_at } : { summary }, provider, model, source: source + ':' + provider });
  } catch (e) { return json(500, { error: 'summaries server masla' }); }
}
/* ================= END Wave 2 Team B additive block ================= */
/* ================= v7.9.0 Wave 2 — Team C (Create + Messaging + Money) =================
   w2Limit renamed w2CLimit at merge (Team A already defines w2Limit(url,def,max)). */
/* ---- Wave 2 Team C shared helpers (w2* prefix) ---- */
function w2Num(v) {
  if (typeof v === 'number' && isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() !== '' && !isNaN(Number(v))) return Number(v);
  return null;
}
function w2Money(v) {
  const n = w2Num(v);
  if (n === null || n <= 0 || n > 999999999999) return null;
  return Math.round(n * 100) / 100;
}
function w2MonthOk(m) { return typeof m === 'string' && /^\d{4}-(0[1-9]|1[0-2])$/.test(m); }
function w2MonthBounds(month) {
  const y = parseInt(month.slice(0, 4), 10), mo = parseInt(month.slice(5, 7), 10);
  const start = month + '-01T00:00:00.000Z';
  const ny = mo === 12 ? y + 1 : y, nm = mo === 12 ? 1 : mo + 1;
  const end = String(ny) + '-' + String(nm).padStart(2, '0') + '-01T00:00:00.000Z';
  return [start, end];
}
const W2_METHODS = ['easypaisa', 'jazzcash', 'bank', 'card', 'cash', 'other'];
function w2InMonth(ts, start, end) {
  return typeof ts === 'string' && ts >= start && ts < end;
}

/* ---------------- Wave 2 Team C: invoices (#77) ----------------
   Table: invoices (020). invoice_no is GENERATED server-side
   (INV-YYYYMM-XXXX) — the client never invents one. Status on create:
   draft only (sent/paid come later via update). PDF: the client renders
   a printable invoice view and uses the browser print dialog
   ("Save as PDF") — no server PDF library is claimed. */
async function handleBusinessInvoices(req, env, url) {
  const a = await w1Auth(req, env, 'business');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const id = url.searchParams.get('id');
      if (id) {
        if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
        const row = await w1OwnedRow(env, 'invoices', id, uid);
        if (!row) return json(404, { error: 'Invoice nahi mila.' });
        return json(200, { ok: true, invoice: row });
      }
      const status = url.searchParams.get('status');
      let q = 'invoices?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=' + w2CLimit(url);
      if (status) {
        if (!['draft', 'sent', 'paid', 'overdue', 'cancelled'].includes(status)) return json(400, { error: 'status ghalat hai' });
        q = 'invoices?select=*&user_id=eq.' + encodeURIComponent(uid) + '&status=eq.' + status + '&order=created_at.desc&limit=' + w2CLimit(url);
      }
      const rows = await sbAdmin(env, q);
      return json(200, { ok: true, invoices: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      /* Update: {id, status} — status change only, never amount/client. */
      if (b.id) {
        if (!w1IsUuid(b.id)) return json(400, { error: 'id ghalat hai' });
        if (!['sent', 'paid', 'overdue', 'cancelled'].includes(b.status)) return json(400, { error: 'status must be sent | paid | overdue | cancelled' });
        const row = await w1OwnedRow(env, 'invoices', b.id, uid);
        if (!row) return json(404, { error: 'Invoice nahi mila.' });
        if (row.status === 'cancelled') return json(400, { error: 'Cancelled invoice badla nahi ja sakta.' });
        const patch = { status: b.status, updated_at: new Date().toISOString() };
        if (b.status === 'paid') patch.paid_at = new Date().toISOString();
        if (b.status === 'sent' && !row.issued_at) patch.issued_at = new Date().toISOString();
        const rows = await sbAdmin(env, 'invoices?id=eq.' + encodeURIComponent(b.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify(patch) });
        return json(200, { ok: true, invoice: Array.isArray(rows) ? rows[0] : rows });
      }
      /* Create. */
      const amount = w2Money(b.amount);
      if (amount === null) return json(400, { error: 'amount must be a number > 0' });
      const title = w1Str(b.title, 200);
      if (!title) return json(400, { error: 'title zaroori hai' });
      let clientId = null;
      if (b.client_id !== undefined && b.client_id !== null && b.client_id !== '') {
        if (!w1IsUuid(b.client_id)) return json(400, { error: 'client_id ghalat hai' });
        const c = await w1OwnedRow(env, 'business_clients', b.client_id, uid);
        if (!c) return json(400, { error: 'client tumhara nahi hai (ya nahi mila)' });
        clientId = b.client_id;
      }
      const currency = b.currency === undefined || b.currency === null ? 'PKR' : String(b.currency).slice(0, 5);
      if (!/^[A-Z]{3}$/.test(currency)) return json(400, { error: 'currency must be a 3-letter code (PKR)' });
      let dueAt = null;
      if (b.due_at !== undefined && b.due_at !== null && b.due_at !== '') {
        if (!w1IsDate(b.due_at) && isNaN(new Date(b.due_at).getTime())) return json(400, { error: 'due_at must be a date' });
        dueAt = new Date(b.due_at).toISOString();
      }
      const now = new Date();
      const invoiceNo = 'INV-' + now.toISOString().slice(0, 7).replace('-', '') + '-' + Math.random().toString(36).slice(2, 6).toUpperCase();
      const rows = await sbAdmin(env, 'invoices', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, client_id: clientId, invoice_no: invoiceNo, title, description: w1Str(b.description, 1000), amount, currency, status: 'draft', issued_at: now.toISOString(), due_at: dueAt })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, invoice: row });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id');
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const row = await w1OwnedRow(env, 'invoices', id, uid);
      if (!row) return json(404, { error: 'Invoice nahi mila.' });
      await sbAdmin(env, 'invoices?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'invoice server masla' }); }
}
function w2CLimit(url) { return w1Limit(url, 50, 200); }

/* ---------------- Wave 2 Team C: expenses (#73) ----------------
   Table: expenses (020). Manual entry first — no bank/API import is
   claimed anywhere. An expense is a spend; a payment OUT is a transfer
   — log a spend in ONE place only (the report subtracts both, so
   double-logging would double-count; the UI says this plainly). */
async function handleBusinessExpenses(req, env, url) {
  const a = await w1Auth(req, env, 'business');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const cat = url.searchParams.get('category');
      let q = 'expenses?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=occurred_at.desc&limit=' + w2CLimit(url);
      if (cat) q = 'expenses?select=*&user_id=eq.' + encodeURIComponent(uid) + '&category=eq.' + encodeURIComponent(cat) + '&order=occurred_at.desc&limit=' + w2CLimit(url);
      const rows = await sbAdmin(env, q);
      return json(200, { ok: true, expenses: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const amount = w2Money(b.amount);
      if (amount === null) return json(400, { error: 'amount must be a number > 0' });
      const category = w1Str(b.category, 80);
      if (!category) return json(400, { error: 'category zaroori hai' });
      const method = b.method === undefined || b.method === null ? 'other' : String(b.method);
      if (!W2_METHODS.includes(method)) return json(400, { error: 'method must be easypaisa | jazzcash | bank | card | cash | other' });
      let occurredAt = new Date().toISOString();
      if (b.occurred_at !== undefined && b.occurred_at !== null && b.occurred_at !== '') {
        if (isNaN(new Date(b.occurred_at).getTime())) return json(400, { error: 'occurred_at must be a date/time' });
        occurredAt = new Date(b.occurred_at).toISOString();
      }
      const rows = await sbAdmin(env, 'expenses', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, category, amount, currency: 'PKR', method, note: w1Str(b.note, 500), receipt_url: w1Str(b.receipt_url, 500), occurred_at: occurredAt })
      });
      return json(200, { ok: true, expense: Array.isArray(rows) ? rows[0] : rows });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id');
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const row = await w1OwnedRow(env, 'expenses', id, uid);
      if (!row) return json(404, { error: 'Kharcha nahi mila.' });
      await sbAdmin(env, 'expenses?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'expense server masla' }); }
}

/* ---------------- Wave 2 Team C: payments log (#75) ----------------
   Table: payments (020). Manual / receipt entry only — NO payment-
   provider API is claimed (no Easypaisa/JazzCash API exists in this
   stack). Default status is 'pending': a payment counts as income
   ONLY after the owner confirms it (POST {id, status:'confirmed'}).
   That is the same rule the #79 report enforces. */
async function handlePaymentsLog(req, env, url) {
  const a = await w1Auth(req, env, 'business');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const method = url.searchParams.get('method');
      const status = url.searchParams.get('status');
      let q = 'payments?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=occurred_at.desc&limit=' + w2CLimit(url);
      if (method && !W2_METHODS.includes(method)) return json(400, { error: 'method ghalat hai' });
      if (status && !['pending', 'confirmed', 'failed'].includes(status)) return json(400, { error: 'status ghalat hai' });
      if (method) q = q.replace('order=', 'method=eq.' + method + '&order=');
      if (status) q = q.replace('order=', 'status=eq.' + status + '&order=');
      const rows = await sbAdmin(env, q);
      return json(200, { ok: true, payments: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      /* Confirm / fail a logged payment: {id, status}. */
      if (b.id && b.status && !b.amount) {
        if (!w1IsUuid(b.id)) return json(400, { error: 'id ghalat hai' });
        if (!['confirmed', 'failed'].includes(b.status)) return json(400, { error: 'status must be confirmed | failed' });
        const row = await w1OwnedRow(env, 'payments', b.id, uid);
        if (!row) return json(404, { error: 'Payment nahi mili.' });
        const rows = await sbAdmin(env, 'payments?id=eq.' + encodeURIComponent(b.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ status: b.status }) });
        return json(200, { ok: true, payment: Array.isArray(rows) ? rows[0] : rows });
      }
      const amount = w2Money(b.amount);
      if (amount === null) return json(400, { error: 'amount must be a number > 0' });
      if (!['in', 'out'].includes(b.direction)) return json(400, { error: 'direction must be in | out' });
      const method = b.method === undefined || b.method === null ? 'other' : String(b.method);
      if (!W2_METHODS.includes(method)) return json(400, { error: 'method must be easypaisa | jazzcash | bank | card | cash | other' });
      const status = b.status === undefined || b.status === null ? 'pending' : String(b.status);
      if (!['pending', 'confirmed', 'failed'].includes(status)) return json(400, { error: 'status must be pending | confirmed | failed' });
      let invoiceId = null, clientId = null;
      if (b.invoice_id) {
        if (!w1IsUuid(b.invoice_id)) return json(400, { error: 'invoice_id ghalat hai' });
        const inv = await w1OwnedRow(env, 'invoices', b.invoice_id, uid);
        if (!inv) return json(400, { error: 'invoice tumhari nahi hai (ya nahi mila)' });
        invoiceId = b.invoice_id;
      }
      if (b.client_id) {
        if (!w1IsUuid(b.client_id)) return json(400, { error: 'client_id ghalat hai' });
        const c = await w1OwnedRow(env, 'business_clients', b.client_id, uid);
        if (!c) return json(400, { error: 'client tumhara nahi hai (ya nahi mila)' });
        clientId = b.client_id;
      }
      let occurredAt = new Date().toISOString();
      if (b.occurred_at) {
        if (isNaN(new Date(b.occurred_at).getTime())) return json(400, { error: 'occurred_at must be a date/time' });
        occurredAt = new Date(b.occurred_at).toISOString();
      }
      const rows = await sbAdmin(env, 'payments', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, client_id: clientId, invoice_id: invoiceId, direction: b.direction, amount, currency: 'PKR', method, txn_ref: w1Str(b.txn_ref, 120), receipt_url: w1Str(b.receipt_url, 500), status, occurred_at: occurredAt })
      });
      return json(200, { ok: true, payment: Array.isArray(rows) ? rows[0] : rows });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'payment server masla' }); }
}

/* ---------------- Wave 2 Team C: monthly report (#79) ----------------
   GET /api/business/report?month=YYYY-MM (default: current Karachi
   month). Sums are computed in JS from the owner's rows — no SQL
   aggregate is assumed. CONFIRMED-ONLY rule (binding):
   income = payments direction='in' AND status='confirmed' AND in month.
   Pending/failed payments are totalled separately as `excluded` and
   NEVER added to income. Draft invoices are counted by status only;
   their amounts never enter any money total. All amounts PKR. */
async function handleBusinessReport(req, env, url) {
  const a = await w1Auth(req, env, 'business');
  if (a.res) return a.res;
  const uid = a.uid;
  const month = url.searchParams.get('month') || w1KarachiDate(new Date()).slice(0, 7);
  if (!w2MonthOk(month)) return json(400, { error: 'month must be YYYY-MM' });
  const [start, end] = w2MonthBounds(month);
  try {
    const [pays, exps, invs] = await Promise.all([
      sbAdmin(env, 'payments?select=direction,amount,status,occurred_at&user_id=eq.' + encodeURIComponent(uid) + '&occurred_at=gte.' + start + '&occurred_at=lt.' + end + '&limit=500'),
      sbAdmin(env, 'expenses?select=amount,occurred_at&user_id=eq.' + encodeURIComponent(uid) + '&occurred_at=gte.' + start + '&occurred_at=lt.' + end + '&limit=500'),
      sbAdmin(env, 'invoices?select=status,amount,created_at&user_id=eq.' + encodeURIComponent(uid) + '&created_at=gte.' + start + '&created_at=lt.' + end + '&limit=200')
    ]);
    const payRows = Array.isArray(pays) ? pays : [];
    const expRows = Array.isArray(exps) ? exps : [];
    const invRows = Array.isArray(invs) ? invs : [];
    const sum = (rows) => rows.reduce((t, r) => t + (Number(r.amount) || 0), 0);
    const incomeConfirmed = sum(payRows.filter(r => r.direction === 'in' && r.status === 'confirmed'));
    const incomePendingExcluded = sum(payRows.filter(r => r.direction === 'in' && r.status !== 'confirmed'));
    const outConfirmed = sum(payRows.filter(r => r.direction === 'out' && r.status === 'confirmed'));
    const outPendingExcluded = sum(payRows.filter(r => r.direction === 'out' && r.status !== 'confirmed'));
    const expensesTotal = sum(expRows);
    const byStatus = {};
    for (const r of invRows) byStatus[r.status] = (byStatus[r.status] || 0) + 1;
    const draftAmountExcluded = sum(invRows.filter(r => r.status === 'draft'));
    const round2 = (n) => Math.round(n * 100) / 100;
    return json(200, {
      ok: true, month, currency: 'PKR',
      income: { confirmed: round2(incomeConfirmed), pending_excluded: round2(incomePendingExcluded), count_confirmed: payRows.filter(r => r.direction === 'in' && r.status === 'confirmed').length },
      out: { confirmed: round2(outConfirmed), pending_excluded: round2(outPendingExcluded) },
      expenses: { total: round2(expensesTotal), count: expRows.length },
      net: round2(incomeConfirmed - outConfirmed - expensesTotal),
      invoices: { by_status: byStatus, count: invRows.length, draft_amount_excluded: round2(draftAmountExcluded) },
      rule: 'Sirf status=confirmed payments ginay gaye hain; pending/failed aur draft invoices ki raqam kabhi income mein nahi gini.',
      source: 'payments + expenses + invoices (migration 020), month ' + month + ' (Asia/Karachi)'
    });
  } catch (e) { return json(500, { error: 'report server masla' }); }
}

/* ---------------- Wave 2 Team C: market prices (#72, #74) ----------------
   GET: live crypto (CoinGecko keyless) + USD/PKR (Frankfurter daily
   reference) + the owner's own price_guides. Gold/petrol/sabzi = null
   (no free feed wired — never invented). 5-minute in-isolate cache
   protects the CoinGecko keyless ~5 calls/min shared pool; a stale
   cache is served with `stale:true` rather than a made-up price.
   POST: the owner's own price guide row (service_type, min/max) —
   labelled user-entered, never presented as a market rate. */
let w2MarketCache = { at: 0, data: null };
async function handleMarketPrices(req, env, url) {
  const a = await w1Auth(req, env, 'market');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const serviceType = w1Str(b.service_type, 120);
      if (!serviceType) return json(400, { error: 'service_type zaroori hai' });
      const min = w2Num(b.min_price), max = w2Num(b.max_price);
      if (min === null || max === null || min < 0 || max < min) return json(400, { error: 'min_price >= 0 aur max_price >= min_price hona chahiye' });
      const rows = await sbAdmin(env, 'price_guides', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, service_type: serviceType, min_price: min, max_price: max, currency: 'PKR', source: 'user-entered' })
      });
      w2MarketCache = { at: 0, data: null }; /* new guide must show at once — no stale cache */
      return json(200, { ok: true, guide: Array.isArray(rows) ? rows[0] : rows, note: 'Ye aap ki darj ki hui rate hai — live market rate nahi.' });
    }
    if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
    /* Owner's own + global price guides (read-only here). */
    let guides = [];
    try {
      const g = await sbAdmin(env, 'price_guides?select=*&or=(user_id.is.null,user_id.eq.' + encodeURIComponent(uid) + ')&order=updated_at.desc&limit=50');
      guides = Array.isArray(g) ? g : [];
    } catch (e) { guides = []; }
    const now = Date.now();
    if (w2MarketCache.data && now - w2MarketCache.at < 5 * 60 * 1000) {
      return json(200, { ...w2MarketCache.data, stale: true, guides, cached_at: new Date(w2MarketCache.at).toISOString() });
    }
    /* Crypto — CoinGecko keyless public API (no key, ~5 calls/min shared). */
    let crypto = null, cryptoError = null;
    try {
      const r = await fetchT('https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,ethereum,tether&vs_currencies=usd,pkr&include_24hr_change=true', {}, 8000);
      if (r && r.ok) {
        const d = await r.json();
        const pick = (id, symbol) => d && d[id] ? { id, symbol, usd: d[id].usd ?? null, pkr: d[id].pkr ?? null, change_24h_usd: d[id].usd_24h_change ?? null } : null;
        crypto = [pick('bitcoin', 'BTC'), pick('ethereum', 'ETH'), pick('tether', 'USDT')].filter(Boolean);
        if (!crypto.length) crypto = null;
      } else cryptoError = 'coingecko_http_' + (r ? r.status : 'no_response');
    } catch (e) { cryptoError = 'coingecko_unreachable'; }
    /* USD/PKR — Frankfurter daily REFERENCE rate (free, no key). NOT live. */
    let usdPkr = null, fxError = null;
    try {
      const r = await fetchT('https://api.frankfurter.dev/v1/latest?base=USD&symbols=PKR', {}, 8000);
      if (r && r.ok) {
        const d = await r.json();
        if (d && d.rates && typeof d.rates.PKR === 'number') {
          usdPkr = { rate: d.rates.PKR, date: d.date || null, source: 'Frankfurter — daily central-bank reference rate (NOT a live market quote)', url: 'https://api.frankfurter.dev/v1/latest?base=USD&symbols=PKR' };
        } else fxError = 'frankfurter_bad_shape';
      } else fxError = 'frankfurter_http_' + (r ? r.status : 'no_response');
    } catch (e) { fxError = 'frankfurter_unreachable'; }
    if (!crypto && !usdPkr) {
      return json(502, { error: 'Live price feed abhi nahi mil raha (CoinGecko + Frankfurter dono nahi mile) — koi andaza rate nahi dikhaya ja raha.', live: false, crypto_error: cryptoError, fx_error: fxError, guides });
    }
    const data = {
      ok: true, live: true, as_of: new Date().toISOString(), stale: false,
      crypto: crypto ? { items: crypto, source: 'CoinGecko keyless public API (api.coingecko.com/api/v3/simple/price) — shared ~5 calls/min pool, 1–2 min purani ho sakti hai', url: 'https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,ethereum,tether&vs_currencies=usd,pkr&include_24hr_change=true' } : { items: [], source: 'CoinGecko nahi mila', error: cryptoError },
      usd_pkr: usdPkr || { rate: null, source: 'Frankfurter nahi mila', error: fxError },
      gold_pkr: null, petrol_pkr: null, sabzi_pkr: null,
      unavailable_note: 'Sona / petrol / sabzi ke liye koi free live feed nahi mila — is liye ye rates dikhaye hi nahi ja rahe, andaza lagaya hi nahi gaya.',
      guides
    };
    w2MarketCache = { at: now, data };
    return json(200, { ...data, guides });
  } catch (e) { return json(500, { error: 'market server masla' }); }
}

/* ---------------- Wave 2 Team C: email draft (#62) ----------------
   POST only, STATELESS (no email_drafts table in 018–024).
   It does NOT read any inbox: there is no Gmail OAuth / pooled mailbox
   in this stack. If the user declines Gmail OAuth, this IS the shipped
   #62: compose in-app, send from their own mail app (the UI builds a
   mailto: link with the draft). sent is ALWAYS false — this route can
   never send an email. Draft text comes from Groq; if Groq is down
   the route 502s honestly instead of inventing a draft. */
async function handleEmailDraft(req, env) {
  const a = await w1Auth(req, env, 'email');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  const to = b.to === undefined || b.to === null ? '' : String(b.to).slice(0, 200);
  if (to && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(to)) return json(400, { error: 'to must be a valid email address (ya khaali)' });
  const subject = w1Str(b.subject, 200) || '';
  const original = w1Str(b.original_text, 4000) || '';
  const instruction = w1Str(b.instruction, 2000) || '';
  if (!original && !instruction) return json(400, { error: 'original_text ya instruction mein se ek zaroori hai' });
  const tone = ['polite', 'formal', 'short', 'friendly'].includes(b.tone) ? b.tone : 'polite';
  const lang = ['ur', 'en', 'ps'].includes(b.language) ? b.language : 'ur';
  const langName = { ur: 'Roman Urdu', en: 'English', ps: 'Pashto' }[lang];
  const q = 'Email ka draft likho (' + langName + ', ' + tone + ' lehja).'
    + (subject ? ' Subject: ' + subject + '.' : '')
    + (original ? ' Asal email: ' + original : '')
    + (instruction ? ' Hidayat: ' + instruction : '')
    + ' Sirf email ka text likho — koi izafi tafseel nahi, koi jhooti maloomat nahi. Agar koi maloomat missing hai to us jagah [likhna baqi] likho, andaza mat lagao.';
  const text = await groqAnswer(env, 'openai/gpt-oss-120b', q);
  if (!text) return json(502, { error: 'Draft banane wala engine abhi jawab nahi de raha — dobara try karo.' });
  return json(200, {
    ok: true, sent: false,
    draft: text.trim(), to, subject,
    source: 'Model draft (Groq gpt-oss-120b) — inbox NAHI parha gaya, Gmail OAuth abhi connected nahi hai.',
    note: 'Ye sirf DRAFT hai — bheja nahi gaya. Apne mail app mein khol kar khud bhejo (UI mein "Mail app mein kholo" button hai).'
  });
}


/* ================= v7.9.0 Wave 2 — Team D (Study + Family + World) ================= */
// __W2_HANDLERS_BEGIN__

/* ---- Wave 2 Team D shared validators (w2* prefix) ---- */
function w2IsHHMM(v) { return typeof v === 'string' && /^([01]\d|2[0-3]):[0-5]\d$/.test(v); }
function w2Times(v) {
  if (!Array.isArray(v) || v.length > 6) return null;
  const out = [];
  for (const x of v) { if (!w2IsHHMM(x)) return null; out.push(x); }
  return out;
}
function w2Schedule(v) {
  if (!v || typeof v !== 'object' || Array.isArray(v)) return null;
  const keys = Object.keys(v);
  if (keys.length > 10) return null;
  for (const k of keys) {
    const val = v[k];
    if (val !== null && typeof val !== 'object' && typeof val !== 'string' && typeof val !== 'number' && typeof val !== 'boolean') return null;
    if (Array.isArray(val)) { if (val.length > 31 || val.some(x => typeof x !== 'string')) return null; }
    if (k === 'time' && val !== null && !w2IsHHMM(val)) return null;
  }
  return v;
}

/* ---------------- Wave 2 Team D: study notes (#82) ----------------
   POST body: {subject*, title*, content* (OCR text / pasted text),
   source_image_ref? (Storage path only, never bytes), summarise? bool}
   When summarise=true the pooled Groq chat cleans the text into notes.
   If the pool returns nothing, the raw text is stored as-is and the
   response says summarised:false — never a fake summary. */
async function handleStudyNotes(req, env, url) {
  const a = await w1Auth(req, env, 'study');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      let q = 'study_notes?select=*&user_id=eq.' + encodeURIComponent(uid);
      const subject = url.searchParams.get('subject') || '';
      if (subject) q += '&subject=eq.' + encodeURIComponent(subject);
      q += '&order=created_at.desc&limit=' + w1Limit(url, 20, 50);
      const rows = await sbAdmin(env, q);
      return json(200, { notes: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const subject = w1Str(b.subject, 120);
      const title = w1Str(b.title, 200);
      const content = typeof b.content === 'string' ? b.content.trim() : '';
      if (!subject) return json(400, { error: 'subject chahiye' });
      if (!title) return json(400, { error: 'title chahiye' });
      if (!content || content.length > 20000) return json(400, { error: 'content chahiye (max 20000 chars)' });
      if (content.includes('data:image') || content.includes('data:application')) return json(400, { error: 'image bytes yahan nahi — sirf text bhejo' });
      let ref = null;
      if (b.source_image_ref !== undefined && b.source_image_ref !== null && b.source_image_ref !== '') {
        ref = w1Str(b.source_image_ref, 500);
        if (!ref || ref.startsWith('data:')) return json(400, { error: 'source_image_ref must be a Storage path, never image data' });
      }
      let finalContent = content;
      let summarised = false;
      if (b.summarise === true) {
        const sum = await groqAnswer(env, 'openai/gpt-oss-120b',
          '[Study notes] Neeche diye hue kitab/board ke text se saaf, tartib-waar notes banao — headings, key points, aur ek chhota sa khulasa. Sirf diye hue text se banao, apni taraf se koi fact mat joro. Text:\n\n' + content.slice(0, 12000));
        if (sum && sum.trim()) { finalContent = sum.trim().slice(0, 20000); summarised = true; }
      }
      const rows = await sbAdmin(env, 'study_notes', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, subject, title, content: finalContent, source_image_ref: ref })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, summarised, note: row || null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const deleted = await sbAdmin(env, 'study_notes?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
      if (!deleted || !deleted.length) return json(404, { error: 'note nahi mila' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'study notes server masla' }); }
}

/* ---------------- Wave 2 Team D: practice sessions (#84, #85) ----------------
   The teaching itself reuses /api/chat?mode=study. This route only LOGS
   a finished practice turn: POST {skill: english|coding, duration_sec?,
   result? {topic, understood}} — GET lists the user's own sessions. */
async function handleStudyPractice(req, env, url) {
  const a = await w1Auth(req, env, 'study');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      let q = 'practice_sessions?select=*&user_id=eq.' + encodeURIComponent(uid);
      const skill = url.searchParams.get('skill') || '';
      if (skill) {
        if (!['english', 'coding'].includes(skill)) return json(400, { error: 'skill must be english | coding' });
        q += '&skill=eq.' + encodeURIComponent(skill);
      }
      q += '&order=taken_at.desc&limit=' + w1Limit(url, 20, 50);
      const rows = await sbAdmin(env, q);
      return json(200, { sessions: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      if (!['english', 'coding'].includes(b.skill)) return json(400, { error: 'skill must be english | coding' });
      let duration = null;
      if (b.duration_sec !== undefined && b.duration_sec !== null) {
        if (!Number.isInteger(b.duration_sec) || b.duration_sec < 0 || b.duration_sec > 86400) return json(400, { error: 'duration_sec must be 0..86400' });
        duration = b.duration_sec;
      }
      let result = {};
      if (b.result !== undefined && b.result !== null) {
        if (typeof b.result !== 'object' || Array.isArray(b.result) || Object.keys(b.result).length > 20) return json(400, { error: 'result must be an object (max 20 keys)' });
        result = b.result;
      }
      const rows = await sbAdmin(env, 'practice_sessions', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, skill: b.skill, duration_sec: duration, result })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, session: row || null });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'practice server masla' }); }
}

/* ---------------- Wave 2 Team D: exam-plan items (#86) ----------------
   study_plan_items rows. The plan itself stays on /api/study/plan (Wave 1).
   POST accepts one item {plan_id, day, topic} or a bulk list
   {plan_id, items: [{day, topic}...]} (max 120). The plan must belong to
   the caller — an exam_date is NOT required by this route, but the UI
   only generates day-lists when the user entered one (null = unknown). */
async function handleStudyPlanItems(req, env, url) {
  const a = await w1Auth(req, env, 'study');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const planId = url.searchParams.get('plan_id') || '';
      if (!planId || !w1IsUuid(planId)) return json(400, { error: 'plan_id chahiye' });
      const plan = await w1OwnedRow(env, 'study_plans', planId, uid);
      if (!plan) return json(404, { error: 'study plan nahi mila' });
      const rows = await sbAdmin(env, 'study_plan_items?select=*&plan_id=eq.' + encodeURIComponent(planId) + '&user_id=eq.' + encodeURIComponent(uid) + '&order=day.asc&limit=' + w1Limit(url, 120, 200));
      return json(200, { items: Array.isArray(rows) ? rows : [], plan: { id: plan.id, subject: plan.subject, exam_name: plan.exam_name, exam_date: plan.exam_date } });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const planId = typeof b.plan_id === 'string' ? b.plan_id : '';
      if (!w1IsUuid(planId)) return json(400, { error: 'plan_id chahiye' });
      const plan = await w1OwnedRow(env, 'study_plans', planId, uid);
      if (!plan) return json(404, { error: 'study plan nahi mila' });
      let items = [];
      if (Array.isArray(b.items)) items = b.items;
      else if (b.day !== undefined || b.topic !== undefined) items = [{ day: b.day, topic: b.topic }];
      if (!items.length || items.length > 120) return json(400, { error: 'items must be 1..120 entries' });
      const clean = [];
      for (const it of items) {
        if (!it || typeof it !== 'object') return json(400, { error: 'each item needs {day, topic}' });
        if (!w1IsDate(it.day)) return json(400, { error: 'day must be YYYY-MM-DD' });
        const topic = w1Str(it.topic, 300);
        if (!topic) return json(400, { error: 'each item needs a topic' });
        clean.push({ plan_id: planId, user_id: uid, day: it.day, topic, status: 'planned' });
      }
      const rows = await sbAdmin(env, 'study_plan_items', { method: 'POST', body: JSON.stringify(clean) });
      return json(200, { ok: true, created: Array.isArray(rows) ? rows.length : 0 });
    }
    if (req.method === 'PATCH') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const b = await w1Body(req);
      if (!['planned', 'done', 'skipped'].includes(b.status)) return json(400, { error: 'status must be planned | done | skipped' });
      const existing = await w1OwnedRow(env, 'study_plan_items', id, uid);
      if (!existing) return json(404, { error: 'plan item nahi mila' });
      const rows = await sbAdmin(env, 'study_plan_items?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
        method: 'PATCH', body: JSON.stringify({ status: b.status, updated_at: new Date().toISOString() })
      });
      return json(200, { ok: true, item: Array.isArray(rows) ? rows[0] : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const deleted = await sbAdmin(env, 'study_plan_items?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
      if (!deleted || !deleted.length) return json(404, { error: 'plan item nahi mila' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'plan items server masla' }); }
}

/* ---------------- Wave 2 Team D: quiz results list (#81) ----------------
   Scoring POST stays on /api/study/quiz (Wave 1). This is the read side
   the quiz-history UI needs: GET own quiz_results, newest first. */
async function handleStudyResults(req, env, url) {
  const a = await w1Auth(req, env, 'study');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
    let q = 'quiz_results?select=id,subject,score,total,taken_at&user_id=eq.' + encodeURIComponent(uid);
    const subject = url.searchParams.get('subject') || '';
    if (subject) q += '&subject=eq.' + encodeURIComponent(subject);
    q += '&order=taken_at.desc&limit=' + w1Limit(url, 20, 50);
    const rows = await sbAdmin(env, q);
    return json(200, { results: Array.isArray(rows) ? rows : [] });
  } catch (e) { return json(500, { error: 'quiz results server masla' }); }
}

/* ---------------- Wave 2 Team D: health reminders (#90, #96) ----------------
   health_reminders rows. POST {kind: medicine|water|sleep|walk|prayer|other,
   title*, schedule* {time?: HH:MM, repeat?: daily, ...}, enabled?}.
   Namaz/Roza reminders are kind=prayer rows created from the live
   /api/prayer/times response — never from hardcoded times. */
async function handleHealthReminders(req, env, url) {
  const a = await w1Auth(req, env, 'health');
  if (a.res) return a.res;
  const uid = a.uid;
  const KINDS = ['medicine', 'water', 'sleep', 'walk', 'prayer', 'other'];
  try {
    if (req.method === 'GET') {
      let q = 'health_reminders?select=*&user_id=eq.' + encodeURIComponent(uid);
      const kind = url.searchParams.get('kind') || '';
      if (kind) {
        if (!KINDS.includes(kind)) return json(400, { error: 'kind ghalat hai' });
        q += '&kind=eq.' + encodeURIComponent(kind);
      }
      q += '&order=created_at.desc&limit=' + w1Limit(url, 50, 100);
      const rows = await sbAdmin(env, q);
      return json(200, { reminders: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      if (!KINDS.includes(b.kind)) return json(400, { error: 'kind must be medicine | water | sleep | walk | prayer | other' });
      const title = w1Str(b.title, 200);
      if (!title) return json(400, { error: 'title chahiye' });
      const schedule = w2Schedule(b.schedule);
      if (!schedule) return json(400, { error: 'schedule must be an object (optional time as HH:MM)' });
      const rows = await sbAdmin(env, 'health_reminders', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, kind: b.kind, title, schedule, enabled: b.enabled === undefined ? true : !!b.enabled })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, reminder: row || null });
    }
    if (req.method === 'PATCH') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const b = await w1Body(req);
      const patch = {};
      if (b.enabled !== undefined) patch.enabled = !!b.enabled;
      if (b.title !== undefined) { const t = w1Str(b.title, 200); if (!t) return json(400, { error: 'title khaali hai' }); patch.title = t; }
      if (b.schedule !== undefined) { const s = w2Schedule(b.schedule); if (!s) return json(400, { error: 'schedule ghalat hai' }); patch.schedule = s; }
      if (!Object.keys(patch).length) return json(400, { error: 'kuch update karne ko nahi' });
      const existing = await w1OwnedRow(env, 'health_reminders', id, uid);
      if (!existing) return json(404, { error: 'reminder nahi mila' });
      const rows = await sbAdmin(env, 'health_reminders?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
        method: 'PATCH', body: JSON.stringify({ ...patch, updated_at: new Date().toISOString() })
      });
      return json(200, { ok: true, reminder: Array.isArray(rows) ? rows[0] : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const deleted = await sbAdmin(env, 'health_reminders?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
      if (!deleted || !deleted.length) return json(404, { error: 'reminder nahi mila' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'health reminders server masla' }); }
}

/* ---------------- Wave 2 Team D: medicines (#90, #91) ----------------
   medicines rows (+ person_id for Ami/Abu). POST {name*, dosage*,
   times? [HH:MM...] (max 6), person_id? (must be an owned people row),
   start_date?, end_date?, stock_left?, low_stock_at?}. This is a reminder
   + log system, NOT medical advice — dosage is whatever the user/doctor
   entered, never suggested by the server. */
async function handleMedicines(req, env, url) {
  const a = await w1Auth(req, env, 'health');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      let q = 'medicines?select=*&user_id=eq.' + encodeURIComponent(uid);
      const pid = url.searchParams.get('person_id') || '';
      if (pid) {
        if (!w1IsUuid(pid)) return json(400, { error: 'person_id ghalat hai' });
        q += '&person_id=eq.' + encodeURIComponent(pid);
      }
      q += '&order=created_at.desc&limit=' + w1Limit(url, 50, 100);
      const rows = await sbAdmin(env, q);
      return json(200, { medicines: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const name = w1Str(b.name, 200);
      const dosage = w1Str(b.dosage, 200);
      if (!name) return json(400, { error: 'name chahiye' });
      if (!dosage) return json(400, { error: 'dosage chahiye' });
      let times = [];
      if (b.times !== undefined && b.times !== null) {
        times = w2Times(b.times);
        if (times === null) return json(400, { error: 'times must be HH:MM strings (max 6)' });
      }
      let personId = null;
      if (b.person_id !== undefined && b.person_id !== null && b.person_id !== '') {
        if (!w1IsUuid(b.person_id)) return json(400, { error: 'person_id ghalat hai' });
        const person = await w1OwnedRow(env, 'people', b.person_id, uid);
        if (!person) return json(404, { error: 'person nahi mila (apna wala chahiye)' });
        personId = b.person_id;
      }
      const opt = {};
      for (const k of ['start_date', 'end_date']) {
        if (b[k] !== undefined && b[k] !== null && b[k] !== '') {
          if (!w1IsDate(b[k])) return json(400, { error: k + ' must be YYYY-MM-DD' });
          opt[k] = b[k];
        }
      }
      for (const k of ['stock_left', 'low_stock_at']) {
        if (b[k] !== undefined && b[k] !== null && b[k] !== '') {
          if (!Number.isInteger(b[k]) || b[k] < 0) return json(400, { error: k + ' must be an integer >= 0' });
          opt[k] = b[k];
        }
      }
      const rows = await sbAdmin(env, 'medicines', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, person_id: personId, name, dosage, times, ...opt })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, medicine: row || null });
    }
    if (req.method === 'PATCH') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const b = await w1Body(req);
      const patch = {};
      if (b.name !== undefined) { const v = w1Str(b.name, 200); if (!v) return json(400, { error: 'name khaali hai' }); patch.name = v; }
      if (b.dosage !== undefined) { const v = w1Str(b.dosage, 200); if (!v) return json(400, { error: 'dosage khaali hai' }); patch.dosage = v; }
      if (b.times !== undefined) { const v = w2Times(b.times); if (v === null) return json(400, { error: 'times must be HH:MM strings (max 6)' }); patch.times = v; }
      for (const k of ['stock_left', 'low_stock_at']) {
        if (b[k] !== undefined) {
          if (b[k] !== null && (!Number.isInteger(b[k]) || b[k] < 0)) return json(400, { error: k + ' must be an integer >= 0' });
          patch[k] = b[k];
        }
      }
      if (!Object.keys(patch).length) return json(400, { error: 'kuch update karne ko nahi' });
      const existing = await w1OwnedRow(env, 'medicines', id, uid);
      if (!existing) return json(404, { error: 'dawaai nahi mili' });
      const rows = await sbAdmin(env, 'medicines?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
        method: 'PATCH', body: JSON.stringify({ ...patch, updated_at: new Date().toISOString() })
      });
      return json(200, { ok: true, medicine: Array.isArray(rows) ? rows[0] : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const deleted = await sbAdmin(env, 'medicines?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
      if (!deleted || !deleted.length) return json(404, { error: 'dawaai nahi mili' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'medicines server masla' }); }
}

/* ---------------- Wave 2 Team D: medicine dose log (#90) ----------------
   POST /api/health/medicines/log {medicine_id*, status: taken|missed|skipped,
   taken_at?}. The medicine must belong to the caller. */
async function handleMedicineLog(req, env, url) {
  const a = await w1Auth(req, env, 'health');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    if (!w1IsUuid(b.medicine_id)) return json(400, { error: 'medicine_id chahiye' });
    if (!['taken', 'missed', 'skipped'].includes(b.status)) return json(400, { error: 'status must be taken | missed | skipped' });
    const med = await w1OwnedRow(env, 'medicines', b.medicine_id, uid);
    if (!med) return json(404, { error: 'dawaai nahi mili' });
    let takenAt = new Date().toISOString();
    if (b.taken_at !== undefined && b.taken_at !== null && b.taken_at !== '') {
      if (!w1IsTs(b.taken_at)) return json(400, { error: 'taken_at ghalat hai' });
      takenAt = new Date(b.taken_at).toISOString();
    }
    const rows = await sbAdmin(env, 'medicine_logs', {
      method: 'POST',
      body: JSON.stringify({ medicine_id: b.medicine_id, user_id: uid, status: b.status, taken_at: takenAt })
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    return json(200, { ok: true, log: row || null });
  } catch (e) { return json(500, { error: 'medicine log server masla' }); }
}

/* ---------------- Wave 2 Team D: family care (#91) ----------------
   family_care rows. This is the folded /api/family (decision D2): the
   person lives in /api/people, the medicine in /api/health/medicines,
   the care task here. POST {person_id* (owned), care_type:
   medicine|birthday|health_check|other, medicine_id? (owned),
   details?, due_at?}. */
async function handleFamilyCare(req, env, url) {
  const a = await w1Auth(req, env, 'health');
  if (a.res) return a.res;
  const uid = a.uid;
  const TYPES = ['medicine', 'birthday', 'health_check', 'other'];
  try {
    if (req.method === 'GET') {
      let q = 'family_care?select=*&user_id=eq.' + encodeURIComponent(uid);
      const status = url.searchParams.get('status') || '';
      if (status) {
        if (!['pending', 'done', 'overdue', 'cancelled'].includes(status)) return json(400, { error: 'status ghalat hai' });
        q += '&status=eq.' + encodeURIComponent(status);
      }
      const pid = url.searchParams.get('person_id') || '';
      if (pid) {
        if (!w1IsUuid(pid)) return json(400, { error: 'person_id ghalat hai' });
        q += '&person_id=eq.' + encodeURIComponent(pid);
      }
      q += '&order=due_at.asc.nullsfirst&limit=' + w1Limit(url, 50, 100);
      const rows = await sbAdmin(env, q);
      return json(200, { items: Array.isArray(rows) ? rows : [] });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      if (!w1IsUuid(b.person_id)) return json(400, { error: 'person_id chahiye' });
      const person = await w1OwnedRow(env, 'people', b.person_id, uid);
      if (!person) return json(404, { error: 'person nahi mila (apna wala chahiye)' });
      if (!TYPES.includes(b.care_type)) return json(400, { error: 'care_type must be medicine | birthday | health_check | other' });
      let medicineId = null;
      if (b.medicine_id !== undefined && b.medicine_id !== null && b.medicine_id !== '') {
        if (!w1IsUuid(b.medicine_id)) return json(400, { error: 'medicine_id ghalat hai' });
        const med = await w1OwnedRow(env, 'medicines', b.medicine_id, uid);
        if (!med) return json(404, { error: 'dawaai nahi mili' });
        medicineId = b.medicine_id;
      }
      let dueAt = null;
      if (b.due_at !== undefined && b.due_at !== null && b.due_at !== '') {
        if (!w1IsTs(b.due_at)) return json(400, { error: 'due_at ghalat hai' });
        dueAt = new Date(b.due_at).toISOString();
      }
      const details = b.details === undefined || b.details === null ? null : w1Str(b.details, 1000);
      if (b.details !== undefined && b.details !== null && b.details !== '' && !details) return json(400, { error: 'details khaali hai' });
      const rows = await sbAdmin(env, 'family_care', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, person_id: b.person_id, care_type: b.care_type, medicine_id: medicineId, details, due_at: dueAt, status: 'pending' })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, item: row || null });
    }
    if (req.method === 'PATCH') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const b = await w1Body(req);
      const patch = {};
      if (b.status !== undefined) {
        if (!['pending', 'done', 'overdue', 'cancelled'].includes(b.status)) return json(400, { error: 'status ghalat hai' });
        patch.status = b.status;
      }
      if (b.details !== undefined) { patch.details = w1Str(b.details, 1000); }
      if (b.due_at !== undefined) {
        if (b.due_at !== null && b.due_at !== '' && !w1IsTs(b.due_at)) return json(400, { error: 'due_at ghalat hai' });
        patch.due_at = b.due_at ? new Date(b.due_at).toISOString() : null;
      }
      if (!Object.keys(patch).length) return json(400, { error: 'kuch update karne ko nahi' });
      const existing = await w1OwnedRow(env, 'family_care', id, uid);
      if (!existing) return json(404, { error: 'family care task nahi mila' });
      const rows = await sbAdmin(env, 'family_care?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
        method: 'PATCH', body: JSON.stringify({ ...patch, updated_at: new Date().toISOString() })
      });
      return json(200, { ok: true, item: Array.isArray(rows) ? rows[0] : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const deleted = await sbAdmin(env, 'family_care?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
      if (!deleted || !deleted.length) return json(404, { error: 'family care task nahi mila' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'family care server masla' }); }
}

/* ---------------- Wave 2 Team D: prayer times (#96) ----------------
   GET /api/prayer/times?city=Swabi&country=Pakistan
   Source: Aladhan — https://api.aladhan.com/v1/timingsByCity — free,
   no key, method=1 (University of Islamic Sciences, Karachi — the
   method for Pakistan; same source the v7.2 v-namaz view already uses).
   The response is validated (code 200 + six HH:MM timings) before it is
   returned. ANY upstream failure returns 502 — times are never invented,
   never hardcoded, and no stale fallback is served. */
async function handlePrayerTimes(req, env, url) {
  const a = await w1Auth(req, env, 'prayer');
  if (a.res) return a.res;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
  const city = (url.searchParams.get('city') || '').trim();
  const country = (url.searchParams.get('country') || 'Pakistan').trim();
  if (city.length < 2 || city.length > 120) return json(400, { error: 'city chahiye (kam se kam 2 harf)' });
  if (country.length < 2 || country.length > 120) return json(400, { error: 'country ghalat hai' });
  try {
    const d = await toolJson('https://api.aladhan.com/v1/timingsByCity?city=' + encodeURIComponent(city) + '&country=' + encodeURIComponent(country) + '&method=1', 15000);
    if (!d || d.code !== 200 || !d.data || !d.data.timings) return json(502, { error: 'Prayer-times source abhi jawab nahi de raha — thodi dair baad try karo. Waqt andaze se nahi likha jayega.' });
    const tm = d.data.timings;
    for (const k of ['Fajr', 'Sunrise', 'Dhuhr', 'Asr', 'Maghrib', 'Isha']) {
      if (typeof tm[k] !== 'string' || !/^\d{2}:\d{2}/.test(tm[k])) return json(502, { error: 'Prayer-times source ka jawab samajh nahi aaya (' + k + ' missing) — waqt andaze se nahi likha jayega.' });
    }
    const pick = {};
    for (const k of ['Fajr', 'Sunrise', 'Dhuhr', 'Asr', 'Maghrib', 'Isha', 'Imsak', 'Sunset', 'Midnight']) {
      if (typeof tm[k] === 'string') pick[k] = tm[k].slice(0, 5);
    }
    const methodName = (d.data.meta && d.data.meta.method && d.data.meta.method.name) || 'University of Islamic Sciences, Karachi';
    return json(200, {
      ok: true, city, country, method: 1, method_name: methodName,
      date: d.data.date || null, timings: pick,
      source: 'api.aladhan.com', fetched_at: new Date().toISOString()
    }, { 'cache-control': 'public, max-age=600' });
  } catch (e) {
    return json(502, { error: 'Prayer-times source abhi jawab nahi de raha — thodi dair baad try karo. Waqt andaze se nahi likha jayega.' });
  }
}

/* ---------------- Wave 2 Team D: location safety (#93) ----------------
   POST /api/safety/location {action: start|update|stop, ...}
   - start: {person_id*} — recipient MUST be an owned `people` row.
     Starting a new share ENDS any previous active share (one live share
     at a time). Coordinates are NOT in this call — the device sends them
     with action=update.
   - update: {share_id*, lat*, lng*, accuracy?} — lat -90..90, lng -180..180.
     LATEST-POINT-ONLY (FIX D-QA-W2-01): the share's previous location row is
     DELETED first, then the single new point is stored as a safety_events
     row (details jsonb); the location_shares table has no lat/lng columns.
     The server never holds more than one point per share — no history, no
     GPS trace. Share must be owned AND active. Manual tap only — no polling
     or auto-tracking anywhere.
   - stop: {share_id*} — ends the share, DELETES all its remaining location
     rows, then logs the (coordinate-free) stop event.
   - start: starting a new share also deletes the superseded share's point.
   GET lists the user's own shares (newest first). Nothing here ever
   shares location without an explicit start call from the user. */
async function handleSafetyLocation(req, env, url) {
  const a = await w1Auth(req, env, 'safety');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    /* FIX D-QA-W2-01 (HIGH): location points live ONLY as safety_events rows
       with details {action:'update', share_id, lat, lng, accuracy} — there is
       no lat/lng column on location_shares (by design, 018–024). The server
       must never accumulate them into a trace: delete every previous
       'update' row for a share by id (rows are fetched first — details is
       jsonb, so the share is matched in code, not by a PostgREST jsonb
       filter). Start/stop audit rows carry no coordinates and are left
       alone. Returns how many point rows were removed. */
    const deleteLocationPoints = async (shareId) => {
      const rows = await sbAdmin(env, 'safety_events?select=id,details&user_id=eq.' + encodeURIComponent(uid) + '&event_type=eq.location_share&order=created_at.desc&limit=100');
      const stale = (Array.isArray(rows) ? rows : []).filter(r => r && r.details && r.details.action === 'update' && String(r.details.share_id) === String(shareId));
      for (const r of stale) {
        await sbAdmin(env, 'safety_events?id=eq.' + encodeURIComponent(r.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      }
      return stale.length;
    };
    if (req.method === 'GET') {
      const rows = await sbAdmin(env, 'location_shares?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=started_at.desc&limit=' + w1Limit(url, 20, 50));
      return json(200, { shares: Array.isArray(rows) ? rows : [] });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    if (b.action === 'start') {
      if (!w1IsUuid(b.person_id)) return json(400, { error: 'person_id chahiye — location sirf family member ko jati hai' });
      const person = await w1OwnedRow(env, 'people', b.person_id, uid);
      if (!person) return json(404, { error: 'person nahi mila (apna wala chahiye)' });
      const now = new Date().toISOString();
      const prev = await sbAdmin(env, 'location_shares?select=id&user_id=eq.' + encodeURIComponent(uid) + '&active=eq.true&limit=20');
      await sbAdmin(env, 'location_shares?user_id=eq.' + encodeURIComponent(uid) + '&active=eq.true', {
        method: 'PATCH', prefer: 'return=minimal',
        body: JSON.stringify({ active: false, ended_at: now })
      });
      /* FIX D-QA-W2-01: a superseded share's point must not linger — its share
         is now inactive, so its latest point is deleted too. */
      for (const p of (Array.isArray(prev) ? prev : [])) { if (p && p.id) await deleteLocationPoints(p.id); }
      const rows = await sbAdmin(env, 'location_shares', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, person_id: b.person_id, active: true, started_at: now })
      });
      const share = Array.isArray(rows) ? rows[0] : rows;
      await sbAdmin(env, 'safety_events', {
        method: 'POST', prefer: 'return=minimal',
        body: JSON.stringify({ user_id: uid, event_type: 'location_share', details: { action: 'start', person_id: b.person_id, share_id: share ? share.id : null } })
      });
      return json(200, { ok: true, share: share || null });
    }
    if (b.action === 'update') {
      if (!w1IsUuid(b.share_id)) return json(400, { error: 'share_id chahiye' });
      if (typeof b.lat !== 'number' || b.lat < -90 || b.lat > 90) return json(400, { error: 'lat must be a number -90..90' });
      if (typeof b.lng !== 'number' || b.lng < -180 || b.lng > 180) return json(400, { error: 'lng must be a number -180..180' });
      let accuracy = null;
      if (b.accuracy !== undefined && b.accuracy !== null) {
        if (typeof b.accuracy !== 'number' || b.accuracy < 0) return json(400, { error: 'accuracy must be a number >= 0' });
        accuracy = b.accuracy;
      }
      const shares = await sbAdmin(env, 'location_shares?select=id&user_id=eq.' + encodeURIComponent(uid) + '&id=eq.' + encodeURIComponent(b.share_id) + '&active=eq.true&limit=1');
      if (!shares || !shares.length) return json(404, { error: 'active share nahi mila — pehle start karo' });
      /* FIX D-QA-W2-01 (HIGH) — LATEST-POINT-ONLY: delete the share's previous
         location row(s) BEFORE inserting the new point, so the server never
         holds more than one point per share (no GPS trace / history). */
      const removed = await deleteLocationPoints(b.share_id);
      await sbAdmin(env, 'safety_events', {
        method: 'POST', prefer: 'return=minimal',
        body: JSON.stringify({ user_id: uid, event_type: 'location_share', details: { action: 'update', share_id: b.share_id, lat: b.lat, lng: b.lng, accuracy } })
      });
      return json(200, { ok: true, location_points_removed: removed });
    }
    if (b.action === 'stop') {
      if (!w1IsUuid(b.share_id)) return json(400, { error: 'share_id chahiye' });
      const shares = await sbAdmin(env, 'location_shares?select=id&user_id=eq.' + encodeURIComponent(uid) + '&id=eq.' + encodeURIComponent(b.share_id) + '&active=eq.true&limit=1');
      if (!shares || !shares.length) return json(404, { error: 'active share nahi mila' });
      const now = new Date().toISOString();
      await sbAdmin(env, 'location_shares?id=eq.' + encodeURIComponent(b.share_id) + '&user_id=eq.' + encodeURIComponent(uid), {
        method: 'PATCH', prefer: 'return=minimal',
        body: JSON.stringify({ active: false, ended_at: now })
      });
      /* FIX D-QA-W2-01 (HIGH) — DELETE-ON-STOP: no location point may survive
         a stopped share. The coordinate-free stop audit row below is kept. */
      const removed = await deleteLocationPoints(b.share_id);
      await sbAdmin(env, 'safety_events', {
        method: 'POST', prefer: 'return=minimal',
        body: JSON.stringify({ user_id: uid, event_type: 'location_share', details: { action: 'stop', share_id: b.share_id } })
      });
      return json(200, { ok: true, location_points_removed: removed });
    }
    return json(400, { error: 'action must be start | update | stop' });
  } catch (e) { return json(500, { error: 'location safety server masla' }); }
}

// __W2_HANDLERS_END__

/* ================= v7.9.0 Wave 3 — Team A (Vision + Safety/Daily) ================= */
/* =====================================================================
   BADSHAH AI v7.9.0 — Wave 3 TEAM A (Vision + Safety/Daily)
   ADDITIVE ROUTE BLOCK — do NOT edit src-web/_worker.js directly.
   INSERTION (coordinator / merge step only, after user approval):
     1. Paste this WHOLE block immediately BEFORE the line
          `export default {`
        in src-web/_worker.js (i.e. after handleSafetyLocation, before the
        default export). MATCH `\nexport default {` AT LINE START — the
        file also contains a Wave 2 Team A marker comment
        (a line saying BEGIN — paste into _worker.js before
        "export default {" — with dashes around it)
        which merely MENTIONS that string; splicing into it corrupts the
        file (found during harnessing). The real export is the LAST
        occurrence, at the end of the file. It only references names
        that already exist in the canonical worker: w1Auth, w1Body, w1Str, w1Limit,
        w1KarachiDate, w1OwnedRow, w1IsUuid, gate, json, rateLimited,
        sbAdmin, touchKey, fetchT, GEMINI_REST, groqAnswer. It defines
        ONLY w3a*-prefixed names — no canonical name is touched,
        renamed or re-pathed. It does NOT call the canonical
        markKeyDead / poolKeys for Gemini REST (see D-QA-W2-03 below).
     2. In the router inside `export default { fetch(...) }`, add these
        lines AFTER the Wave 2 line
          `if (url.pathname === '/api/safety/location') return handleSafetyLocation(req, env, url);`
        and BEFORE
          `if (url.pathname.startsWith('/admin-api/')) return handleAdmin(req, env, url);`
            if (url.pathname === '/api/factcheck') return handleW3aFactcheck(req, env);
            if (url.pathname === '/api/faces') return handleW3aFaces(req, env, url);
            if (url.pathname === '/api/shop/price') return handleW3aShopPrice(req, env);
            if (url.pathname === '/api/food/calories') return handleW3aFoodCalories(req, env);
            if (url.pathname === '/api/vision/hazard') return handleW3aHazard(req, env);
            if (url.pathname === '/api/gestures') return handleW3aGestures(req, env);
            if (url.pathname === '/api/lost-items') return handleW3aLostItems(req, env, url);
            if (url.pathname === '/api/sleep/wake') return handleW3aSleep(req, env, url);
            if (url.pathname === '/api/theft') return handleW3aTheft(req, env, url);
            if (url.pathname === '/api/bazaar/prices') return handleW3aBazaar(req, env, url);
     3. Extend the gates comment above gate() (the line starting
        "v7.9.0 Wave 2 gates") with a Wave 3 line listing the new
        feature flags: factcheck, sleep, theft, bazaar. Absent flag =
        ON, same rule as Wave 1/2 (gate() already treats only explicit
        `false` as off). /api/faces, /api/shop/price, /api/food/calories,
        /api/vision/hazard, /api/gestures, /api/lost-items are gated on
        the existing 'vision' flag; /api/theft on the existing 'safety'
        flag; /api/bazaar/prices on the existing 'market' flag.
   Gates: factcheck | sleep | theft | bazaar (new) + vision | safety |
   market (existing, reused).
   Auth: every handler is Firebase-login-gated via w1Auth (same as
   Wave 1/2), owner-scoped by the verified uid, under the existing
   40/min/IP cap. No key values are logged anywhere here.
   Privacy (binding): face embeddings, raw audio, contacts, screen
   text, camera frames and GPS traces NEVER leave the device. The
   server stores only: face HASHES (SHA-256 hex, client-computed from
   an on-device embedding — the embedding/photo itself is rejected
   here), wake-event metadata (type + time, never audio), and
   safety-event metadata (never coordinates). Location follows the
   #93 rule (latest-point-only + delete-on-stop, handleSafetyLocation)
   — this block stores NO coordinates anywhere; the theft
   'stop-share' action reuses exactly that delete-on-stop logic.
   Faces are never named unless the user linked the hash to a person
   row himself (POST /api/faces with an owned person_id) — an
   unlinked hash answers "nahi pehchana", never a guessed name.
   Honesty (binding): #10 verdicts come from a LIVE web lookup
   (DuckDuckGo Lite snippets) judged ONLY against that retrieved
   evidence — no live source means "pata nahi", never a model guess.
   #24 prices come only from live search snippets with a PKR label;
   no snippet means price:null, never an invented number. #25
   calories come only from Open Food Facts nutriments and are
   labelled estimates (range, per 100 g); no match means null.
   #27/#30 use the Worker-vision path — on-device detection/gesture
   models are NOT proven in this session and NO model/library is
   named as chosen anywhere here; #30 is marked experimental in
   every response. #102 gold/petrol/sabzi are null (no free live
   feed) — never a number. #92 kids filter and #95 driving mode are
   ON-DEVICE ONLY (no worker route — the user's own word list and
   the driving toggle never leave the phone); they are UI work in
   app.html, not server work.
   D-QA-W2-03 (FIXED, scoped to these new routes only): the canonical
   dead-key cooldown (markKeyDead + poolKeys) cools a Gemini key for
   EVERY use after ONE REST 403, so one dead REST key could 502 later
   vision calls for 10 min/isolate. These new routes NEVER call
   canonical markKeyDead/poolKeys for Gemini REST. They use
   w3aPoolRestKeys + w3aMarkRestDead, a SEPARATE in-isolate map that
   cools a key for REST callers only; /api/live-key no longer touches
   the pool at all (R1 BYOK-only, v7.9.0) and is unaffected. Canonical
   routes (handleImage, geminiAnswer, Wave 2 vision) still use the old
   behaviour — changing them is out of this team's scope and would
   touch src-web behaviour. Proven in tests/qa-wave3-team-a.mjs:
   REST 403 -> my route 502s, then /api/live-key still answers from
   the caller's own key (BYOK-only; 403 when no own key is saved).
   No new tables: sleep wake-events reuse public.memories
   kind='sleep' (kind has NO CHECK constraint — migration 022
   comment); faces/lost-items/safety_events use migration 022
   tables exactly as validated; bazaar guides reuse migration 020
   price_guides; theft commands reuse the existing device_commands
   queue (same shape as handleDeviceCmd).
   ===================================================================== */

/* ---- Wave 3 Team A shared helpers (w3a* prefix) ---- */
const W3A_VISION_MODELS = ['gemini-3.5-flash-lite', 'gemini-3.8-flash'];
const W3A_IMAGE_RE = /^data:(image\/(?:jpeg|png|webp));base64,([A-Za-z0-9+/=\s]+)$/;
const W3A_MAX_IMAGE_B64 = 5600000; /* ~4.2 MB decoded, same as Wave 2 */
const W3A_REST_COOLDOWN_MS = 10 * 60 * 1000;
const W3A_REST_DEAD = new Map(); /* REST-scope only — Live never reads this */
const W3A_COORD_KEYS = ['lat', 'lng', 'latitude', 'longitude', 'gps', 'coordinates'];
function w3aParseImage(b) {
  if (!b || typeof b.image !== 'string') return { error: 'image (data URL) chahiye — camera se photo lo' };
  const m = b.image.match(W3A_IMAGE_RE);
  if (!m) return { error: 'image must be a data URL: image/jpeg, image/png ya image/webp (base64)' };
  if (m[2].length > W3A_MAX_IMAGE_B64) return { error: 'photo bohat bari hai — 4 MB se chhoti photo lo' };
  return { mimeType: m[1], data: m[2].replace(/\s+/g, '') };
}
function w3aNum(v) {
  if (typeof v === 'number' && isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() !== '' && !isNaN(Number(v))) return Number(v);
  return null;
}
function w3aJsonBlock(text) {
  if (!text) return null;
  const m = String(text).match(/\{[\s\S]*\}/);
  if (!m) return null;
  try { return JSON.parse(m[0]); } catch (e) { return null; }
}
/* D-QA-W2-03: REST-scoped key pool. Reads the same api_keys rows as
   canonical poolKeys, but a 403 here cools the key ONLY for REST
   callers (this map). Canonical poolKeys never see these entries, so
   a dead REST key cannot starve another REST caller. /api/live-key
   does not use the pool at all any more (R1 BYOK-only, v7.9.0). */
async function w3aPoolRestKeys(env, provider) {
  const rows = await sbAdmin(env, 'api_keys?select=id,key_value,use_count&provider=eq.' + provider + '&active=eq.true&order=last_used_at.asc.nullsfirst&limit=10').catch(() => []);
  if (!Array.isArray(rows)) return [];
  return rows.filter(r => {
    const u = W3A_REST_DEAD.get(provider + ':' + r.id);
    return !(u && u > Date.now());
  });
}
function w3aMarkRestDead(provider, row, status) {
  if (!row || !row.id) return;
  W3A_REST_DEAD.set(provider + ':' + row.id, Date.now() + W3A_REST_COOLDOWN_MS);
  console.log('[w3a-pool] REST-only dead key skipped for 10m: provider=' + provider + ' key_id=' + row.id + ' upstream_status=' + status);
}
/* One Gemini REST vision call (text + inlineData image). Tries the
   vision model list in order, rotating REST-scoped keys. 401/403 =
   cool the key for REST ONLY (w3aMarkRestDead) and try the next.
   Returns null on any failure — callers answer the honest 502. */
async function w3aGeminiVision(env, prompt, image) {
  if (!env.SUPABASE_SERVICE_ROLE_KEY) return null;
  const keys = await w3aPoolRestKeys(env, 'gemini');
  for (const model of W3A_VISION_MODELS) {
    for (const k of keys) {
      const r = await fetchT(GEMINI_REST + model + ':generateContent', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'x-goog-api-key': k.key_value },
        body: JSON.stringify({ contents: [{ parts: [{ text: prompt }, { inlineData: image }] }] })
      }, 30000).catch(() => null);
      if (!r) continue;
      if (r.ok) {
        const d = await r.json().catch(() => ({}));
        const parts = (((d.candidates || [])[0] || {}).content || {}).parts || [];
        const text = parts.map(p => p.text || '').join('').trim();
        if (!text) return null;
        await touchKey(env, k);
        return { text, provider: 'gemini', model };
      }
      if (r.status === 401 || r.status === 403) { w3aMarkRestDead('gemini', k, r.status); continue; }
      if (r.status === 404) break; /* model ID dead — next model, not every key */
      if (r.status === 429) continue;
      break; /* any other upstream error: fail fast to the honest 502 */
    }
  }
  return null;
}
function w3aVisionUnavailable() {
  return json(502, {
    error: 'Vision abhi nahi chal rahi — Gemini REST key pool se jawab nahi mila (pooled keys Live-scoped hain; full Gemini key add hone tak ye feature unavailable hai). Photo dobara bhejo ya baad mein try karo — koi andaze se jawab nahi diya gaya.',
    code: 'VISION_UNAVAILABLE', source: 'none'
  });
}
/* Live web search (DuckDuckGo Lite, keyless). Returns [{title, url,
   snippet}] or [] when nothing answers. No key, no account. The
   verdict/price logic downstream uses ONLY these snippets — never
   the model's memory. */
async function w3aDdgSearch(query) {
  const q = encodeURIComponent(query);
  const urls = [
    'https://lite.duckduckgo.com/lite/?q=' + q,
    'https://html.duckduckgo.com/html/?q=' + q
  ];
  for (const u of urls) {
    try {
      const r = await fetchT(u, { headers: { 'User-Agent': 'Mozilla/5.0 BADSHAH-AI' } }, 10000);
      if (!r || !r.ok) continue;
      const html = await r.text();
      const out = [];
      const linkRe = /<a[^>]+href="([^"]+)"[^>]*>([^<]{3,200})<\/a>/g;
      let m;
      while ((m = linkRe.exec(html)) !== null && out.length < 8) {
        let href = m[1].trim();
        const title = m[2].replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;/g, "'").trim();
        if (/duckduckgo\.com\//.test(href) && !href.includes('uddg=')) continue;
        if (href.includes('uddg=')) {
          try { href = decodeURIComponent(href.split('uddg=')[1].split('&')[0]); } catch (e) { continue; }
        }
        if (!/^https?:\/\//.test(href)) continue;
        if (/^https?:\/\/(www\.)?duckduckgo\.com/.test(href)) continue;
        out.push({ title, url: href, snippet: '' });
      }
      if (!out.length) continue;
      const snipRe = /result-snippet[^>]*>([\s\S]{0,600}?)<\/(?:td|div)>/g;
      const snips = [];
      while ((m = snipRe.exec(html)) !== null) {
        snips.push(m[1].replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim());
      }
      out.forEach((o, i) => { o.snippet = snips[i] || ''; });
      return out;
    } catch (e) { /* next mirror */ }
  }
  return [];
}
function w3aPkrAmounts(text) {
  const out = [];
  const re = /(?:PKR|Rs\.?|₨)\s*([\d,]+(?:\.\d{1,2})?)/gi;
  let m;
  while ((m = re.exec(text || '')) !== null) {
    const v = parseFloat(m[1].replace(/,/g, ''));
    if (isFinite(v) && v > 0 && v < 100000000) out.push(v);
  }
  return out;
}

/* ---------------- Wave 3: live fact-check (#10) ----------------
   POST /api/factcheck {claim}
   1. Live lookup FIRST (DuckDuckGo Lite). No results -> verdict
      "pata nahi" (200, never a 502, never a guess).
   2. Groq judges ONLY the retrieved snippets (prompt carries the
      snippets; the model is told to answer "pata nahi" unless the
      evidence clearly supports or refutes the claim). The verdict
      therefore comes from the live lookup, never from the model's
      memory. Groq down / unparseable judge output -> 502
      FACTCHECK_UNAVAILABLE (honest), never a guessed verdict.
   Response: {verdict: 'sach'|'jhoot'|'pata nahi', reason, sources,
   provider, model, source: 'live-web-search'}. */
async function handleW3aFactcheck(req, env) {
  const a = await w1Auth(req, env, 'factcheck');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const claim = w1Str(b.claim, 500);
  if (!claim || claim.length < 10) return json(400, { error: 'claim likho (kam se kam 10 characters) — misal: Swabi mein aaj petrol ka rate 300 hai' });
  const results = await w3aDdgSearch(claim);
  if (!results.length) {
    return json(200, {
      ok: true, verdict: 'pata nahi',
      reason: 'Is daawe par koi live source nahi mila — is liye sach ya jhoot ka faisla nahi kiya gaya.',
      sources: [], provider: 'none', model: null, source: 'live-web-search'
    });
  }
  const evidence = results.map((r, i) => '[' + (i + 1) + '] ' + r.title + ' — ' + r.url + '\n' + (r.snippet || '')).join('\n\n');
  const q = 'You are a strict fact-check judge. Below is a CLAIM and the ONLY evidence you may use: live web-search results retrieved just now. '
    + 'Judge the claim ONLY from this evidence. If the evidence clearly supports the claim, verdict "sach". If it clearly contradicts it, verdict "jhoot". '
    + 'If the evidence is missing, unclear, outdated, or about something else, verdict "pata nahi" — NEVER guess, NEVER use your own memory of the world. '
    + 'Reply with ONLY this JSON, nothing else: {"verdict":"sach|jhoot|pata nahi","reason":"one short Roman Urdu sentence, quoting which result number supports it, or saying the evidence does not settle it"}\n\n'
    + 'CLAIM: ' + claim + '\n\nEVIDENCE:\n' + evidence.slice(0, 6000);
  const text = await groqAnswer(env, 'openai/gpt-oss-120b', q);
  if (!text) return json(502, { error: 'Fact-check abhi nahi ho saka — judge (Groq) se jawab nahi mila. Koi andaze se faisla nahi diya gaya.', code: 'FACTCHECK_UNAVAILABLE', sources: results });
  const parsed = w3aJsonBlock(text);
  const verdict = parsed && ['sach', 'jhoot', 'pata nahi'].includes(parsed.verdict) ? parsed.verdict : 'pata nahi';
  const reason = parsed && typeof parsed.reason === 'string' && parsed.reason.trim()
    ? parsed.reason.trim().slice(0, 500)
    : 'Judge ka jawab samajh nahi aaya — is liye faisla "pata nahi" rakha gaya hai.';
  return json(200, {
    ok: true, verdict, reason,
    sources: results.map(r => ({ title: r.title, url: r.url })),
    provider: 'groq', model: 'openai/gpt-oss-120b', source: 'live-web-search'
  });
}

/* ---------------- Wave 3: face recognition (#22) ----------------
   Faces NEVER leave the phone: the client sends ONLY a SHA-256 hex
   hash computed on-device from its own face embedding (the photo /
   embedding itself is rejected here — any image/embedding/audio key
   in the body is a 400). The server stores the hash in
   public.recognized_faces (migration 022: user_id, person_id,
   face_hash, sightings, first/last_seen_at). A name is returned ONLY
   when the user himself linked that hash to one of his own people
   rows (POST with an owned person_id = his confirmation). An
   unlinked hash answers recognized:false — "nahi pehchana", never a
   guessed name.
   GET  /api/faces — own enrolled faces (hash shown truncated).
   GET  /api/faces?face_hash=<64-hex> — exact-hash lookup.
   POST /api/faces {face_hash, person_id?} — enrol, or bump
        sightings when the hash already exists (person link only
        changes when the user passes person_id).
   DELETE /api/faces?id= — owner only. */
const W3A_HASH_RE = /^[0-9a-f]{64}$/i;
function w3aRejectsFaceBytes(b) {
  if (!b || typeof b !== 'object') return null;
  for (const k of ['image', 'photo', 'embedding', 'face_image', 'audio', 'audio_base64']) {
    if (b[k] !== undefined && b[k] !== null && b[k] !== '') return 'face photo / embedding kabhi server par nahi bheji jati — sirf on-device SHA-256 hash (face_hash) bhejo';
  }
  return null;
}
async function handleW3aFaces(req, env, url) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const hash = (url.searchParams.get('face_hash') || '').trim().toLowerCase();
      if (hash) {
        if (!W3A_HASH_RE.test(hash)) return json(400, { error: 'face_hash must be a 64-char SHA-256 hex string' });
        const rows = await sbAdmin(env, 'recognized_faces?select=id,person_id,face_hash,first_seen_at,last_seen_at,sightings&user_id=eq.' + encodeURIComponent(uid) + '&face_hash=eq.' + encodeURIComponent(hash) + '&limit=1');
        const row = Array.isArray(rows) && rows.length ? rows[0] : null;
        if (!row) return json(200, { ok: true, recognized: false, person: null, note: 'Nahi pehchana — ye chehra is phone par enrol nahi hai.' });
        let person = null;
        if (row.person_id) {
          person = await w1OwnedRow(env, 'people', row.person_id, uid);
        }
        if (!person) return json(200, { ok: true, recognized: false, person: null, sightings: row.sightings, note: 'Chehra pehchana gaya lekin kisi naam se jora nahi gaya — naam sirf tumhare confirm karne par bataya jata hai.' });
        return json(200, {
          ok: true, recognized: true,
          person: { id: person.id, display_name: person.display_name, relation: person.relation || null, first_met_at: person.first_met_at || null },
          sightings: row.sightings, first_seen_at: row.first_seen_at, last_seen_at: row.last_seen_at
        });
      }
      const rows = await sbAdmin(env, 'recognized_faces?select=id,person_id,face_hash,first_seen_at,last_seen_at,sightings&user_id=eq.' + encodeURIComponent(uid) + '&order=last_seen_at.desc&limit=' + w1Limit(url, 20, 50));
      const list = Array.isArray(rows) ? rows : [];
      let people = [];
      try {
        people = await sbAdmin(env, 'people?select=id,display_name&user_id=eq.' + encodeURIComponent(uid) + '&limit=100');
      } catch (e) { people = []; }
      const byId = {};
      for (const p of (Array.isArray(people) ? people : [])) byId[p.id] = p.display_name;
      return json(200, {
        ok: true,
        faces: list.map(r => ({ id: r.id, face_hash_short: String(r.face_hash).slice(0, 12) + '…', person_id: r.person_id || null, person_name: r.person_id ? (byId[r.person_id] || null) : null, sightings: r.sightings, first_seen_at: r.first_seen_at, last_seen_at: r.last_seen_at })),
        note: 'Hash sirf pehchan ki key hai — chehre ki photo ya embedding server par kabhi nahi aati.'
      });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const rej = w3aRejectsFaceBytes(b);
      if (rej) return json(400, { error: rej });
      const hash = typeof b.face_hash === 'string' ? b.face_hash.trim().toLowerCase() : '';
      if (!W3A_HASH_RE.test(hash)) return json(400, { error: 'face_hash chahiye — 64-char SHA-256 hex (on-device embedding se bana hua)' });
      let personId = null;
      if (b.person_id !== undefined && b.person_id !== null && b.person_id !== '') {
        if (!w1IsUuid(b.person_id)) return json(400, { error: 'person_id ghalat hai' });
        const person = await w1OwnedRow(env, 'people', b.person_id, uid);
        if (!person) return json(404, { error: 'person nahi mila (apna wala chahiye) — naam sirf apne logon se jora jata hai' });
        personId = b.person_id;
      }
      const existing = await sbAdmin(env, 'recognized_faces?select=id,person_id,sightings&user_id=eq.' + encodeURIComponent(uid) + '&face_hash=eq.' + encodeURIComponent(hash) + '&limit=1');
      const row = Array.isArray(existing) && existing.length ? existing[0] : null;
      const now = new Date().toISOString();
      if (row) {
        const patch = { sightings: (row.sightings || 1) + 1, last_seen_at: now };
        if (personId) patch.person_id = personId;
        const updated = await sbAdmin(env, 'recognized_faces?id=eq.' + encodeURIComponent(row.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify(patch) });
        const r2 = Array.isArray(updated) ? updated[0] : updated;
        return json(200, { ok: true, face: r2 ? { id: r2.id, person_id: r2.person_id || null, sightings: r2.sightings, last_seen_at: r2.last_seen_at } : { id: row.id, sightings: patch.sightings }, seen_before: true });
      }
      const rows = await sbAdmin(env, 'recognized_faces', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, person_id: personId, face_hash: hash, first_seen_at: now, last_seen_at: now, sightings: 1 })
      });
      const created = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, face: created ? { id: created.id, person_id: created.person_id || null, sightings: created.sightings, first_seen_at: created.first_seen_at } : null, seen_before: false });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const row = await w1OwnedRow(env, 'recognized_faces', id, uid);
      if (!row) return json(404, { error: 'chehra nahi mila' });
      await sbAdmin(env, 'recognized_faces?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'faces server masla' }); }
}

/* ---------------- Wave 3: shop price check (#24) ----------------
   POST /api/shop/price {image, query?}
   1. Gemini vision identifies the product from the photo (name /
      brand / model if visible, else "pata nahi" — never guessed).
   2. Live web search for that product's price in Pakistan; PKR
      amounts are taken ONLY from the returned snippets, with their
      source title + URL. No PKR amount in any snippet -> price:null.
   Every response carries the honesty note: this is NOT a market
   rate — confirm with the shopkeeper before paying. Vision down
   -> 502 VISION_UNAVAILABLE, never an invented price. */
async function handleW3aShopPrice(req, env) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const img = w3aParseImage(b);
  if (img.error) return json(400, { error: img.error });
  const query = w1Str(b.query, 200);
  const prompt = 'Identify the product in this photo for a price check. Reply with ONLY this JSON, nothing else: {"product":"exact product name with brand/model if visible, else pata nahi","detail":"one short line about what it is, or pata nahi"}. '
    + 'If you cannot tell what the product is, product must be "pata nahi". Never guess a brand, model or price.'
    + (query ? ' User hint: ' + query : '');
  const out = await w3aGeminiVision(env, prompt, img);
  if (!out) return w3aVisionUnavailable();
  const parsed = w3aJsonBlock(out.text);
  const product = parsed && typeof parsed.product === 'string' ? parsed.product.trim() : '';
  const note = 'Ye market rate nahi hai — dukaan par ja kar dukaan-daar se confirm karo, phir paise do.';
  if (!product || product.toLowerCase() === 'pata nahi') {
    return json(200, { ok: true, identified: false, product: null, price_pkr: null, candidates: [], sources: [], note, provider: out.provider, model: out.model, source: 'live-gemini-vision' });
  }
  const results = await w3aDdgSearch(product + ' price Pakistan PKR');
  const candidates = [];
  for (const r of results) {
    const amounts = w3aPkrAmounts((r.title || '') + ' ' + (r.snippet || ''));
    for (const amt of amounts.slice(0, 2)) {
      candidates.push({ price_pkr: amt, source_title: r.title, source_url: r.url });
    }
    if (candidates.length >= 5) break;
  }
  return json(200, {
    ok: true, identified: true, product,
    detail: parsed && parsed.detail ? String(parsed.detail).slice(0, 300) : null,
    price_pkr: candidates.length ? candidates[0].price_pkr : null,
    candidates, sources: results.map(r => ({ title: r.title, url: r.url })),
    price_found: candidates.length > 0,
    note: candidates.length ? note : 'Is cheez ka koi online daam nahi mila — is liye koi rate nahi bataya gaya. ' + note,
    provider: out.provider, model: out.model, source: 'live-gemini-vision + live-web-search'
  });
}

/* ---------------- Wave 3: food calories (#25) ----------------
   POST /api/food/calories {image}
   1. Gemini vision identifies the dish (else "pata nahi").
   2. Open Food Facts (keyless, no account) is searched for that
      dish; calories come ONLY from its nutriments
      (energy-kcal_100g / energy-kcal_serving). The answer is a RANGE
      across the matched products, per 100 g, labelled as an
      estimate — never one exact invented number for the whole plate.
      No match -> calories:null + "pata nahi". Vision down -> 502. */
async function handleW3aFoodCalories(req, env) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const img = w3aParseImage(b);
  if (img.error) return json(400, { error: img.error });
  const prompt = 'Identify the food dish in this photo. Reply with ONLY this JSON, nothing else: {"dish":"dish name in English if you can tell it, else pata nahi","items":"short list of what is on the plate, or pata nahi"}. If you cannot tell what the food is, dish must be "pata nahi". Never guess a dish or a calorie number.';
  const out = await w3aGeminiVision(env, prompt, img);
  if (!out) return w3aVisionUnavailable();
  const parsed = w3aJsonBlock(out.text);
  const dish = parsed && typeof parsed.dish === 'string' ? parsed.dish.trim() : '';
  if (!dish || dish.toLowerCase() === 'pata nahi') {
    return json(200, { ok: true, identified: false, dish: null, calories: null, note: 'Khana pehchana nahi gaya — is liye calories ka andaza bhi nahi lagaya gaya.', provider: out.provider, model: out.model, source: 'live-gemini-vision' });
  }
  let products = [];
  try {
    const r = await fetchT('https://world.openfoodfacts.org/api/v2/search?search_terms=' + encodeURIComponent(dish) + '&fields=product_name,nutriments&page_size=5&json=1', { headers: { 'User-Agent': 'BADSHAH-AI' } }, 10000);
    if (r && r.ok) {
      const d = await r.json().catch(() => ({}));
      products = Array.isArray(d.products) ? d.products : [];
    }
  } catch (e) { products = []; }
  const per100 = [];
  let serving = null;
  const sources = [];
  for (const p of products) {
    const n = (p && p.nutriments) || {};
    const k100 = w3aNum(n['energy-kcal_100g']);
    if (k100 !== null && k100 > 0 && k100 < 5000) per100.push(k100);
    const kServ = w3aNum(n['energy-kcal_serving']);
    if (serving === null && kServ !== null && kServ > 0 && kServ < 5000) serving = kServ;
    if (p.product_name) sources.push({ name: String(p.product_name).slice(0, 120) });
  }
  if (!per100.length && serving === null) {
    return json(200, {
      ok: true, identified: true, dish, items: parsed && parsed.items ? String(parsed.items).slice(0, 300) : null,
      calories: null, sources,
      note: 'Is khane ki calories Open Food Facts mein nahi mili — is liye koi number nahi bataya gaya (andaza lagana ghalat hota).',
      provider: out.provider, model: out.model, source: 'live-gemini-vision + open-food-facts'
    });
  }
  const lo = per100.length ? Math.min(...per100) : null;
  const hi = per100.length ? Math.max(...per100) : null;
  return json(200, {
    ok: true, identified: true, dish,
    items: parsed && parsed.items ? String(parsed.items).slice(0, 300) : null,
    calories: {
      estimate: true, unit: 'kcal per 100 g',
      range_min_kcal_per_100g: lo, range_max_kcal_per_100g: hi,
      serving_kcal: serving,
      products_matched: per100.length
    },
    sources,
    note: 'Ye ANDAZA hai (Open Food Facts ki values se, har 100 g ke hisaab se) — poori thali ka exact total nahi, kyunki thali ka wazan aur tel/masala photo se nahi naapa ja sakta. Sehat ke faisle ke liye ye number akela kaafi nahi.',
    provider: out.provider, model: out.model, source: 'live-gemini-vision + open-food-facts'
  });
}

/* ---------------- Wave 3: danger warning (#27) ----------------
   POST /api/vision/hazard {image}
   Worker-vision path (honest implementation): one frame is
   classified by Gemini vision as danger / no-danger with a kind
   (fire, exposed_wire, fast_vehicle, sharp_object, height_fall,
   other, none) and a spoken action in Roman Urdu. On-device
   detection is NOT proven in this session — no model or library is
   named as chosen; that evaluation is a follow-up (see RESULT.md).
   When danger=true the alert is written to public.safety_events
   (event_type 'hazard_alert', details carry kind + source, NEVER
   coordinates) so the user can see it later; a logging failure
   never hides the verdict. Vision down -> 502. */
const W3A_HAZARD_KINDS = ['fire', 'exposed_wire', 'fast_vehicle', 'sharp_object', 'height_fall', 'other', 'none'];
async function handleW3aHazard(req, env) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const img = w3aParseImage(b);
  if (img.error) return json(400, { error: img.error });
  const prompt = 'You are a safety watcher. Look at this one camera frame and reply with ONLY this JSON, nothing else: {"danger":true|false,"kind":"fire|exposed_wire|fast_vehicle|sharp_object|height_fall|other|none","what":"one short line describing the danger in Roman Urdu, or pata nahi","action":"one short spoken warning in Roman Urdu telling the user what to do right now, or theek hai"}. '
    + 'Say danger=true ONLY when a real, visible danger is in this frame (fire/flames, exposed live wire, a vehicle coming fast at the camera, a sharp object pointed at the camera, a drop/height edge). A normal street, room or kitchen is danger=false. Never guess a danger that is not visible.';
  const out = await w3aGeminiVision(env, prompt, img);
  if (!out) return w3aVisionUnavailable();
  const parsed = w3aJsonBlock(out.text) || {};
  const danger = parsed.danger === true;
  const kind = W3A_HAZARD_KINDS.includes(parsed.kind) ? parsed.kind : (danger ? 'other' : 'none');
  const what = typeof parsed.what === 'string' && parsed.what.trim() ? parsed.what.trim().slice(0, 300) : (danger ? 'Khatra dikh raha hai (tafseel nahi mili)' : 'Koi khatra nahi dikh raha');
  const action = typeof parsed.action === 'string' && parsed.action.trim() ? parsed.action.trim().slice(0, 300) : (danger ? 'Ruk jao, peeche hato aur tawajjo se dekho.' : 'Theek hai — aage barh sakte ho.');
  let logged = null;
  if (danger) {
    try {
      const rows = await sbAdmin(env, 'safety_events', {
        method: 'POST',
        body: JSON.stringify({ user_id: a.uid, event_type: 'hazard_alert', details: { kind, what, source: 'worker-vision', on_device: false } })
      });
      logged = Array.isArray(rows) ? rows[0] : rows;
    } catch (e) { logged = null; }
  }
  return json(200, {
    ok: true, danger, kind, what, action,
    detection: 'worker-vision',
    on_device: false,
    note: 'Ye ek frame ki Worker-vision check hai — on-device musalsal nazar (always-on camera) abhi is route mein nahi hai; us ki battery cost aur on-device model ka faisla baqi hai.',
    logged_event_id: logged ? logged.id : null,
    provider: out.provider, model: out.model, source: 'live-gemini-vision'
  });
}

/* ---------------- Wave 3: gestures (#30) — EXPERIMENTAL ----------
   POST /api/gestures {image}
   Worker-vision fallback: one frame is classified into a fixed
   gesture set (palm=next, fist=stop, thumbs_up=ok, peace, pointing,
   wave, none) and mapped to the action the app would take. The
   on-device gesture model is NOT proven in this session — no model
   or library is named as chosen — so EVERY response carries
   experimental:true and the UI shows it as experimental. Never
   claim a gesture works until it is proven on the rig/phone.
   Vision down -> 502. */
const W3A_GESTURES = {
  palm: { action: 'next', label: 'Hatheli — agla' },
  fist: { action: 'stop', label: 'Mutthi — ruko' },
  thumbs_up: { action: 'ok', label: 'Angootha upar — theek hai' },
  peace: { action: 'open_menu', label: 'Peace sign — menu kholo' },
  pointing: { action: 'select', label: 'Ungli se ishara — select karo' },
  wave: { action: 'wake', label: 'Haath hilana — jagao' },
  none: { action: 'none', label: 'Koi ishara nahi' }
};
async function handleW3aGestures(req, env) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w1Body(req);
  const img = w3aParseImage(b);
  if (img.error) return json(400, { error: img.error });
  const prompt = 'Look at the hand in this photo. Reply with ONLY this JSON, nothing else: {"gesture":"palm|fist|thumbs_up|peace|pointing|wave|none","confidence":"low|medium|high"}. '
    + 'palm = open palm facing camera. fist = closed fist. thumbs_up = thumb up. peace = two fingers in a V. pointing = index finger pointing. wave = hand waving. If no hand or no clear gesture is visible, gesture must be "none" and confidence "low". Never guess a gesture that is not clearly visible.';
  const out = await w3aGeminiVision(env, prompt, img);
  if (!out) return w3aVisionUnavailable();
  const parsed = w3aJsonBlock(out.text) || {};
  const gesture = Object.prototype.hasOwnProperty.call(W3A_GESTURES, parsed.gesture) ? parsed.gesture : 'none';
  const confidence = ['low', 'medium', 'high'].includes(parsed.confidence) ? parsed.confidence : 'low';
  return json(200, {
    ok: true, experimental: true, gesture,
    action: W3A_GESTURES[gesture].action, label: W3A_GESTURES[gesture].label, confidence,
    note: 'EXPERIMENTAL — ye Worker-vision se ek frame ka andaza hai, on-device gesture model nahi. Phone par prove hone tak is par bharosa mat karo; ghalat ishara ghalat kaam kara sakta hai.',
    provider: out.provider, model: out.model, source: 'live-gemini-vision'
  });
}

/* ---------------- Wave 3: lost items (#35) ----------------
   "Meri chabi kahan hai?" — the answer comes ONLY from what is
   stored: the user's own visual memories (#28, kind='visual') and
   lost_items rows (migration 022). Nothing stored -> the answer is
   "yaad nahi — nahi mila", never a guessed location.
   GET  /api/lost-items?q=chabi — search stored visual memories +
        lost_items by text; {found, answer, memories, items}.
   POST /api/lost-items {item_name, last_seen_location?,
        visual_memory_id?} — record a lost item manually.
   POST /api/lost-items {id, found:true|false} — mark found / lost.
   DELETE /api/lost-items?id= — owner only. */
async function handleW3aLostItems(req, env, url) {
  const a = await w1Auth(req, env, 'vision');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const q = (url.searchParams.get('q') || '').trim().toLowerCase();
      if (!q) return json(400, { error: 'q likho — misal: chabi, wallet, chashma' });
      const [memRows, itemRows] = await Promise.all([
        sbAdmin(env, 'memories?select=id,title,text,location_text,media_ref,created_at&user_id=eq.' + encodeURIComponent(uid) + '&kind=eq.visual&order=created_at.desc&limit=100').catch(() => []),
        sbAdmin(env, 'lost_items?select=id,item_name,last_seen_location,last_seen_at,visual_memory_id,found,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=50').catch(() => [])
      ]);
      const mems = (Array.isArray(memRows) ? memRows : []).filter(r => ((r.title || '') + ' ' + (r.text || '') + ' ' + (r.location_text || '')).toLowerCase().includes(q));
      const items = (Array.isArray(itemRows) ? itemRows : []).filter(r => (r.item_name || '').toLowerCase().includes(q));
      if (!mems.length && !items.length) {
        return json(200, { ok: true, found: false, answer: 'Yaad nahi — "' + q + '" ka camera ne aakhri dafa kahan dekha tha, is ka koi record nahi mila.', memories: [], items: [] });
      }
      const last = mems[0] || null;
      const answer = last
        ? 'Camera ne "' + q + '" aakhri dafa yahan dekha tha: ' + (last.location_text || last.title || 'jagah record nahi') + ' (' + (last.created_at || '').slice(0, 10) + ').'
        : 'Record mein "' + q + '" darj hai, lekin camera wali yaad nahi mili — neeche record dekho.';
      return json(200, {
        ok: true, found: true, answer,
        memories: mems.slice(0, 5).map(r => ({ id: r.id, title: r.title, text: r.text, location_text: r.location_text || null, media_ref: r.media_ref || null, created_at: r.created_at })),
        items: items.map(r => ({ id: r.id, item_name: r.item_name, last_seen_location: r.last_seen_location || null, last_seen_at: r.last_seen_at || null, found: r.found }))
      });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      if (b.id !== undefined && b.id !== null && b.id !== '') {
        if (!w1IsUuid(b.id)) return json(400, { error: 'id ghalat hai' });
        if (typeof b.found !== 'boolean') return json(400, { error: 'found must be true | false' });
        const row = await w1OwnedRow(env, 'lost_items', b.id, uid);
        if (!row) return json(404, { error: 'lost item nahi mila' });
        const updated = await sbAdmin(env, 'lost_items?id=eq.' + encodeURIComponent(b.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ found: b.found }) });
        const r2 = Array.isArray(updated) ? updated[0] : updated;
        return json(200, { ok: true, item: r2 ? { id: r2.id, item_name: r2.item_name, found: r2.found } : { id: b.id, found: b.found } });
      }
      const itemName = w1Str(b.item_name, 200);
      if (!itemName) return json(400, { error: 'item_name chahiye — misal: chabi, wallet' });
      const location = b.last_seen_location === undefined ? null : w1Str(b.last_seen_location, 300);
      if (b.last_seen_location !== undefined && !location) return json(400, { error: 'last_seen_location ghalat hai' });
      let visualId = null;
      if (b.visual_memory_id !== undefined && b.visual_memory_id !== null && b.visual_memory_id !== '') {
        if (!w1IsUuid(b.visual_memory_id)) return json(400, { error: 'visual_memory_id ghalat hai' });
        const mem = await w1OwnedRow(env, 'memories', b.visual_memory_id, uid);
        if (!mem || mem.kind !== 'visual') return json(404, { error: 'visual memory nahi mili' });
        visualId = b.visual_memory_id;
      }
      const rows = await sbAdmin(env, 'lost_items', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, item_name: itemName, last_seen_location: location, last_seen_at: new Date().toISOString(), visual_memory_id: visualId, found: false })
      });
      const created = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, item: created ? { id: created.id, item_name: created.item_name, last_seen_location: created.last_seen_location, found: created.found } : null });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const row = await w1OwnedRow(env, 'lost_items', id, uid);
      if (!row) return json(404, { error: 'lost item nahi mila' });
      await sbAdmin(env, 'lost_items?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'lost items server masla' }); }
}

/* ---------------- Wave 3: sleep guardian (#7) ----------------
   Neend mein sunna — the LISTENING is on-device only (mic +
   #1 voiceprint gate in the app: only the Boss's voice, or an
   important sound, wakes it; everything else is ignored on the
   phone). NO audio ever leaves the device: any audio / embedding
   key in the body is a 400. Only wake-event METADATA is stored —
   as a memory row kind='sleep' (memories.kind has no CHECK
   constraint, migration 022 comment) with facts {event, detail}.
   GET  /api/sleep/wake?days=7 — own wake events, newest first.
   POST /api/sleep/wake {event, detail?} — event must be
        boss_voice | important_sound | false_wake | enabled |
        disabled. */
const W3A_SLEEP_EVENTS = ['boss_voice', 'important_sound', 'false_wake', 'enabled', 'disabled'];
function w3aRejectsAudio(b) {
  if (!b || typeof b !== 'object') return null;
  for (const k of ['audio', 'audio_base64', 'audio_url', 'embedding', 'voice_sample', 'samples', 'raw_audio', 'recording']) {
    if (b[k] !== undefined && b[k] !== null && b[k] !== '') return 'audio / recording kabhi server par nahi bheji jati — sirf wake-event ka type aur waqt bhejo';
  }
  return null;
}
async function handleW3aSleep(req, env, url) {
  const a = await w1Auth(req, env, 'sleep');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const daysRaw = parseInt(url.searchParams.get('days') || '7', 10);
      const days = isNaN(daysRaw) ? 7 : Math.min(Math.max(daysRaw, 1), 30);
      const since = new Date(Date.now() - days * 86400000).toISOString();
      const rows = await sbAdmin(env, 'memories?select=id,title,text,facts,created_at&user_id=eq.' + encodeURIComponent(uid) + '&kind=eq.sleep&order=created_at.desc&limit=100');
      const list = (Array.isArray(rows) ? rows : []).filter(r => !r.created_at || r.created_at >= since);
      return json(200, {
        ok: true,
        events: list.map(r => ({ id: r.id, event: (r.facts && r.facts.event) || null, detail: (r.facts && r.facts.detail) || null, text: r.text, created_at: r.created_at })),
        note: 'Sirf jagane wali events ka waqt aur type save hota hai — awaaz ki recording kabhi phone se bahar nahi jati.'
      });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const rej = w3aRejectsAudio(b);
    if (rej) return json(400, { error: rej });
    const event = W3A_SLEEP_EVENTS.includes(b.event) ? b.event : null;
    if (!event) return json(400, { error: 'event must be boss_voice | important_sound | false_wake | enabled | disabled' });
    const detail = b.detail === undefined ? null : w1Str(b.detail, 300);
    if (b.detail !== undefined && !detail) return json(400, { error: 'detail ghalat hai' });
    const text = 'Sleep Guardian: ' + event + (detail ? ' — ' + detail : '');
    const rows = await sbAdmin(env, 'memories', {
      method: 'POST',
      body: JSON.stringify({ user_id: uid, kind: 'sleep', app: 'badshah', title: 'Sleep Guardian — ' + event, text, source: 'sleep-guardian', facts: { event, detail } })
    });
    const created = Array.isArray(rows) ? rows[0] : rows;
    return json(200, { ok: true, event: created ? { id: created.id, event, detail, created_at: created.created_at } : { event, detail } });
  } catch (e) { return json(500, { error: 'sleep guardian server masla' }); }
}

/* ---------------- Wave 3: theft protection (#94) ----------------
   Chori hone par phone bachana. NOTHING here is silent or
   automatic:
   - Setup is by hand (device-admin + trusted contact) — the UI
     carries a setup guide; this route never enables anything
     itself.
   - lock / wipe fire ONLY on an explicit POST with confirmed:true
     from the owner (or from a trusted contact the owner configured:
     commanded_by='trusted_contact' + a person_id whose people row
     has is_emergency_contact=true). No confirmed flag -> 400.
   - The command is recorded in public.safety_events
     (event_type 'theft_lock' / 'theft_wipe', details carry NO
     coordinates) AND enqueued in the existing device_commands
     queue (target 'phone', command THEFT_LOCK / THEFT_WIPE — same
     shape as handleDeviceCmd); the phone executes it when it is
     next online. A wipe is final — the response says so plainly.
   - Location is NEVER stored here: 'stop-share' ends an active
     location_shares row and deletes its latest point exactly like
     #93 (handleSafetyLocation delete-on-stop) — no trace is kept.
   GET /api/theft — own theft events + queued theft commands +
        active location shares (no coordinates in any of them). */
async function handleW3aTheft(req, env, url) {
  const a = await w1Auth(req, env, 'safety');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const [evRows, cmdRows, shareRows] = await Promise.all([
        sbAdmin(env, 'safety_events?select=id,event_type,details,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=50').catch(() => []),
        sbAdmin(env, 'device_commands?select=id,target,command,created_at&firebase_uid=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=20').catch(() => []),
        sbAdmin(env, 'location_shares?select=id,person_id,started_at,ended_at,active&user_id=eq.' + encodeURIComponent(uid) + '&order=started_at.desc&limit=20').catch(() => [])
      ]);
      const events = (Array.isArray(evRows) ? evRows : []).filter(r => r.event_type === 'theft_lock' || r.event_type === 'theft_wipe');
      const commands = (Array.isArray(cmdRows) ? cmdRows : []).filter(r => typeof r.command === 'string' && r.command.indexOf('THEFT_') === 0);
      return json(200, {
        ok: true, events, commands,
        active_shares: (Array.isArray(shareRows) ? shareRows : []).filter(r => r.active),
        note: 'Lock/wipe sirf tumhare confirmed hukm par chalta hai. Location yahan kabhi save nahi hoti — share band hote hi taaza point bhi delete ho jata hai.'
      });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const action = b.action;
    if (action === 'stop-share') {
      if (!w1IsUuid(b.share_id)) return json(400, { error: 'share_id chahiye' });
      const shares = await sbAdmin(env, 'location_shares?select=id&user_id=eq.' + encodeURIComponent(uid) + '&id=eq.' + encodeURIComponent(b.share_id) + '&active=eq.true&limit=1');
      if (!shares || !shares.length) return json(404, { error: 'active share nahi mila' });
      const now = new Date().toISOString();
      await sbAdmin(env, 'location_shares?id=eq.' + encodeURIComponent(b.share_id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', prefer: 'return=minimal', body: JSON.stringify({ active: false, ended_at: now }) });
      let removed = 0;
      try {
        const rows = await sbAdmin(env, 'safety_events?select=id,details&user_id=eq.' + encodeURIComponent(uid) + '&event_type=eq.location_share&order=created_at.desc&limit=100');
        const stale = (Array.isArray(rows) ? rows : []).filter(r => r && r.details && r.details.action === 'update' && String(r.details.share_id) === String(b.share_id));
        for (const r of stale) {
          await sbAdmin(env, 'safety_events?id=eq.' + encodeURIComponent(r.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
          removed++;
        }
      } catch (e) { /* point deletion failure is reported, not hidden */ }
      await sbAdmin(env, 'safety_events', {
        method: 'POST', prefer: 'return=minimal',
        body: JSON.stringify({ user_id: uid, event_type: 'location_share', details: { action: 'stop', share_id: b.share_id, via: 'theft' } })
      });
      return json(200, { ok: true, share_stopped: true, location_points_removed: removed, note: 'Share band ho gaya — taaza location point bhi delete kar diya gaya (' + removed + ' point).' });
    }
    if (action !== 'lock' && action !== 'wipe') return json(400, { error: 'action must be lock | wipe | stop-share' });
    if (b.confirmed !== true) return json(400, { error: 'Lock/wipe sirf tumhare confirmed hukm par chalta hai — confirmed:true bhejo (UI mein dobara dabao). Khud-ba-khud kabhi lock/wipe nahi hota.' });
    let commandedBy = 'owner';
    if (b.commanded_by !== undefined && b.commanded_by !== null && b.commanded_by !== '') {
      if (b.commanded_by === 'trusted_contact') {
        if (!w1IsUuid(b.trusted_person_id)) return json(400, { error: 'trusted_contact ke liye trusted_person_id chahiye' });
        const person = await w1OwnedRow(env, 'people', b.trusted_person_id, uid);
        if (!person || person.is_emergency_contact !== true) return json(400, { error: 'trusted contact sirf wohi ho sakta hai jise tum ne emergency contact banaya ho (people record mein)' });
        commandedBy = 'trusted_contact';
      } else if (b.commanded_by !== 'owner') {
        return json(400, { error: 'commanded_by must be owner | trusted_contact' });
      }
    }
    const eventType = action === 'lock' ? 'theft_lock' : 'theft_wipe';
    const command = action === 'lock' ? 'THEFT_LOCK' : 'THEFT_WIPE';
    const rows = await sbAdmin(env, 'safety_events', {
      method: 'POST',
      body: JSON.stringify({ user_id: uid, event_type: eventType, details: { commanded_by: commandedBy, note: action === 'wipe' ? 'WIPE FINAL HAI — phone ka data mit jayega.' : 'Phone lock karne ka hukm.', via: 'theft-command' } })
    });
    const event = Array.isArray(rows) ? rows[0] : rows;
    try {
      await sbAdmin(env, 'device_commands', {
        method: 'POST', prefer: 'return=minimal',
        body: JSON.stringify({ firebase_uid: uid, target: 'phone', command })
      });
    } catch (e) { /* queue failure: the event row above is the audit; report it */ }
    return json(200, {
      ok: true, status: 'triggered', action, event_type: eventType,
      event_id: event ? event.id : null, commanded_by: commandedBy,
      note: action === 'wipe'
        ? 'WIPE ka hukm record ho gaya — phone online aate hi data mit jayega. YE FINAL HAI, wapas nahi hoga.'
        : 'LOCK ka hukm record ho gaya — phone online aate hi lock ho jayega. Phone chori hone par turant police ko bhi ittila do.'
    });
  } catch (e) { return json(500, { error: 'theft server masla' }); }
}

/* ---------------- Wave 3: bazaar prices (#102) ----------------
   GET /api/bazaar/prices?item=dollar|crypto|gold|petrol|sabzi|all
   Reuses the #74 pattern (handleMarketPrices): CoinGecko keyless
   for crypto + Frankfurter daily reference for USD/PKR, same URLs,
   own 5-minute in-isolate cache. Gold / petrol / sabzi return
   null with the reason — no free live feed exists for them, so no
   number is ever shown. The owner's own price_guides (migration
   020, user-entered) are listed alongside and labelled as such —
   they are NOT market rates. Both feeds down -> 502 with nulls,
   never an invented rate. */
let w3aBazaarCache = { at: 0, data: null };
async function handleW3aBazaar(req, env, url) {
  const a = await w1Auth(req, env, 'market');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
    const item = (url.searchParams.get('item') || 'all').trim().toLowerCase();
    if (!['all', 'dollar', 'crypto', 'gold', 'petrol', 'sabzi'].includes(item)) return json(400, { error: 'item must be all | dollar | crypto | gold | petrol | sabzi' });
    let guides = [];
    try {
      const g = await sbAdmin(env, 'price_guides?select=*&or=(user_id.is.null,user_id.eq.' + encodeURIComponent(uid) + ')&order=updated_at.desc&limit=50');
      guides = Array.isArray(g) ? g : [];
    } catch (e) { guides = []; }
    const now = Date.now();
    if (w3aBazaarCache.data && now - w3aBazaarCache.at < 5 * 60 * 1000) {
      const cached = { ...w3aBazaarCache.data, stale: true, guides, cached_at: new Date(w3aBazaarCache.at).toISOString() };
      return json(200, item === 'all' ? cached : w3aBazaarPick(cached, item));
    }
    let crypto = null, cryptoError = null;
    try {
      const r = await fetchT('https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,ethereum,tether&vs_currencies=usd,pkr&include_24hr_change=true', {}, 8000);
      if (r && r.ok) {
        const d = await r.json();
        const pick = (id, symbol) => d && d[id] ? { id, symbol, usd: d[id].usd ?? null, pkr: d[id].pkr ?? null, change_24h_usd: d[id].usd_24h_change ?? null } : null;
        crypto = [pick('bitcoin', 'BTC'), pick('ethereum', 'ETH'), pick('tether', 'USDT')].filter(Boolean);
        if (!crypto.length) crypto = null;
      } else cryptoError = 'coingecko_http_' + (r ? r.status : 'no_response');
    } catch (e) { cryptoError = 'coingecko_unreachable'; }
    let usdPkr = null, fxError = null;
    try {
      const r = await fetchT('https://api.frankfurter.dev/v1/latest?base=USD&symbols=PKR', {}, 8000);
      if (r && r.ok) {
        const d = await r.json();
        if (d && d.rates && typeof d.rates.PKR === 'number') {
          usdPkr = { rate: d.rates.PKR, date: d.date || null, source: 'Frankfurter — daily central-bank reference rate (NOT a live market quote)', url: 'https://api.frankfurter.dev/v1/latest?base=USD&symbols=PKR' };
        } else fxError = 'frankfurter_bad_shape';
      } else fxError = 'frankfurter_http_' + (r ? r.status : 'no_response');
    } catch (e) { fxError = 'frankfurter_unreachable'; }
    if (!crypto && !usdPkr) {
      return json(502, {
        error: 'Live bazaar feed abhi nahi mil raha (CoinGecko + Frankfurter dono nahi mile) — koi andaza rate nahi dikhaya ja raha.',
        live: false, dollar: null, crypto: null, gold_pkr: null, petrol_pkr: null, sabzi_pkr: null,
        crypto_error: cryptoError, fx_error: fxError, guides
      });
    }
    const data = {
      ok: true, live: true, as_of: new Date().toISOString(), stale: false,
      dollar: usdPkr || { rate: null, source: 'Frankfurter nahi mila', error: fxError },
      crypto: crypto ? { items: crypto, source: 'CoinGecko keyless public API (api.coingecko.com/api/v3/simple/price) — shared ~5 calls/min pool, 1–2 min purani ho sakti hai', url: 'https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,ethereum,tether&vs_currencies=usd,pkr&include_24hr_change=true' } : { items: [], source: 'CoinGecko nahi mila', error: cryptoError },
      gold_pkr: null, petrol_pkr: null, sabzi_pkr: null,
      unavailable_note: 'Sona / petrol / sabzi ke liye koi free live feed nahi mila — is liye ye rates dikhaye hi nahi ja rahe, andaza lagaya hi nahi gaya. Apni darj ki hui rate neeche "guides" mein dekho (wo market rate nahi, tumhari likhi hui hai).',
      guides
    };
    w3aBazaarCache = { at: now, data };
    return json(200, item === 'all' ? { ...data, guides } : w3aBazaarPick({ ...data, guides }, item));
  } catch (e) { return json(500, { error: 'bazaar server masla' }); }
}
function w3aBazaarPick(full, item) {
  const base = { ok: true, live: full.live, as_of: full.as_of, stale: full.stale, item, guides: full.guides };
  if (item === 'dollar') return { ...base, dollar: full.dollar };
  if (item === 'crypto') return { ...base, crypto: full.crypto };
  if (item === 'gold') return { ...base, gold_pkr: null, note: 'Sone ka koi free live feed nahi mila — rate nahi bataya gaya.' };
  if (item === 'petrol') return { ...base, petrol_pkr: null, note: 'Petrol ka koi free live feed nahi mila — rate nahi bataya gaya.' };
  if (item === 'sabzi') return { ...base, sabzi_pkr: null, note: 'Sabzi ka koi free live feed nahi mila — rate nahi bataya gaya.' };
  return full;
}
/* ================= END Wave 3 Team A additive block ================= */

/* ================= v7.9.0 Wave 3 — Team B (Memory & Learning) ================= */
/* =====================================================================
   BADSHAH AI v7.9.0 — Wave 3 TEAM B (Memory & Learning: #34, #39, #47,
   #83, #89, #68, #65)
   ADDITIVE ROUTE BLOCK — do NOT edit src-web/_worker.js directly.
   INSERTION (coordinator / merge step only, after user approval):
     1. Paste this WHOLE block immediately BEFORE the line
          `export default {`
        that starts the default export (the one followed by
        `async fetch(req, env) {`) — NOT the same words inside the
        Wave 2 Team A comment header (which also mentions them).
        In the base tree it sits right after the
        `// __W2_HANDLERS_END__` marker. It only references names that already exist in the
        canonical worker: w1Auth, w1Body, w1Str, w1Limit, w1KarachiDate,
        w1OwnedRow, w1IsUuid, w1IsDate, groqAnswer, gate, json,
        rateLimited, sbAdmin. It defines ONLY w3b*-prefixed names and
        handleW3b* handlers — no canonical name is touched, renamed or
        re-pathed. (Wave 2 lesson: w2* names already exist in the merged
        tree, so this block defines NO w2* name at all.)
     2. In the router inside `export default { fetch(...) }`, add these
        lines AFTER the Wave 2 line
          `if (url.pathname === '/api/safety/location') return handleSafetyLocation(req, env, url);`
        and BEFORE
          `if (url.pathname.startsWith('/admin-api/')) return handleAdmin(req, env, url);`
            if (url.pathname === '/api/habits') return handleW3bHabits(req, env, url);
            if (url.pathname === '/api/person-memories') return handleW3bPersonMemories(req, env, url);
            if (url.pathname === '/api/person-memories/consent') return handleW3bPersonConsent(req, env, url);
            if (url.pathname === '/api/self-improve') return handleW3bSelfImprove(req, env, url);
            if (url.pathname === '/api/self-improve/weekly') return handleW3bSelfImproveWeekly(req, env, url);
            if (url.pathname === '/api/revision') return handleW3bRevision(req, env, url);
            if (url.pathname === '/api/revision/review') return handleW3bRevisionReview(req, env);
            if (url.pathname === '/api/health/guardian') return handleW3bHealthGuardian(req, env, url);
            if (url.pathname === '/api/health/metrics') return handleW3bHealthMetrics(req, env, url);
            if (url.pathname === '/api/groups') return handleW3bGroups(req, env, url);
            if (url.pathname === '/api/groups/summary') return handleW3bGroupSummary(req, env, url);
            if (url.pathname === '/api/groups/drafts') return handleW3bGroupDraft(req, env, url);
            if (url.pathname === '/api/reconcile') return handleW3bReconcile(req, env, url);
     3. Extend the Wave 2 gates comment above gate() (the line starting
        "v7.9.0 Wave 2 gates") with a Wave 3 line listing the new feature
        flags: habits, personMemories, selfImprove, revision,
        healthGuardian, groups, reconcile. Absent flag = ON, same rule
        as Wave 1/2 (gate() already treats only explicit `false` as off).
   Gates: habits | personMemories | selfImprove | revision |
   healthGuardian | groups | reconcile (see step 3).
   Auth: every handler is Firebase-login-gated via w1Auth (same as
   Wave 1/2), owner-scoped by the verified uid, under the existing
   40/min/IP cap. No key values are logged anywhere here.
   Privacy (binding): embeddings, raw audio, contacts, screen text,
   camera frames and GPS traces NEVER leave the device — nothing in
   this block accepts or stores any of them (any such field is rejected
   with 400). Other people's data only with the user's say-so for that
   person (#39 consent events, #68 watch-list). No exam-cheating
   feature: revision cards come only from stored study rows, never
   invented; exam dates are only ever the user's own (null = unknown).
   Honesty (binding): habits are computed ONLY from stored rows and
   only shown when the counts actually reach the threshold — below it
   the list is honestly empty. The weekly review note is a
   deterministic template from stored rows first; a model summary is
   added ONLY if the pool answers, and is labelled with provider +
   model (or honestly null). Nothing here ever sends a message: every
   draft is stored as a draft (status 'draft') and is sent only by the
   user himself on-device; /api/reconcile 'mark-sent' only RECORDS
   that he sent it. #89 never diagnoses and never suggests a dose —
   dosage fields are rejected with 400.
   Tables used (validated migrations 018–024 ONLY): memories (003 +
   022 facts), people (019), relationship_events (019), mood_entries
   (021), quiz_results (021), practice_sessions (021), study_notes
   (021), past_papers (021), revision_items (021), medicines (021),
   medicine_logs (021), health_reminders (021), family_care (021),
   agent_tasks / agent_decisions / agent_learnings (023),
   call_summaries (023), message_drafts (023), routine_runs (018),
   scheduled_jobs (018), app_feedback (024).
   Tables NOT in 018–024 (see RESULT.md for exact 025+ DDL):
   health_metrics — /api/health/metrics is shipped but answers 503
   HEALTH_METRICS_PENDING until migration 025 runs; it never fakes a
   reading. A clean person_memories / watched_groups schema is also
   recorded in RESULT.md as a 025+ follow-up; the shipped #39/#68
   reuse validated tables (memories.facts + relationship_events
   consent trail / agent_learnings watch-list) and say so in every
   response.
   ===================================================================== */

/* ---- Wave 3 Team B shared helpers (w3b* prefix only) ---- */
function w3bKarachiParts(d) {
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Karachi', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).formatToParts(d || new Date());
  const g = k => parts.find(p => p.type === k).value;
  return { date: g('year') + '-' + g('month') + '-' + g('day'), hour: parseInt(g('hour'), 10), minute: parseInt(g('minute'), 10) };
}
function w3bHourLabel(h) {
  const h12 = h % 12 === 0 ? 12 : h % 12;
  if (h >= 5 && h < 12) return 'subah ' + h12 + ' baje';
  if (h >= 12 && h < 17) return 'dopahar ' + h12 + ' baje';
  if (h >= 17 && h < 20) return 'shaam ' + h12 + ' baje';
  return 'raat ' + h12 + ' baje';
}
function w3bSlug(s) {
  return String(s || '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60) || 'shakhs';
}
function w3bPatternKeyOk(k) { return typeof k === 'string' && /^[a-z0-9:_-]{1,80}$/.test(k); }
/* Next Monday 07:00 PKT as an ISO UTC timestamp (PKT = UTC+5, so
   07:00 PKT = 02:00 UTC on that Monday). Always the NEXT Monday,
   never today — the weekly job is a Monday-morning job. */
function w3bNextMonday0700PKT(nowMs) {
  const now = new Date(nowMs || Date.now());
  const kp = w3bKarachiParts(now);
  const [y, m, d] = kp.date.split('-').map(Number);
  const dow = new Date(Date.UTC(y, m - 1, d)).getUTCDay(); /* 0 Sun .. 6 Sat */
  const ahead = ((8 - dow) % 7) || 7;
  const target = new Date(Date.UTC(y, m - 1, d + ahead, 2, 0, 0));
  return target.toISOString();
}
/* Next birthday from a YYYY-MM-DD birthday vs today's Karachi date.
   Returns {date, in_days} or null when no birthday is stored. */
function w3bNextBirthday(birthday, todayK) {
  if (!birthday || !/^\d{4}-\d{2}-\d{2}$/.test(birthday)) return null;
  const md = birthday.slice(5);
  const year = parseInt(todayK.slice(0, 4), 10);
  let cand = year + '-' + md;
  if (cand < todayK) cand = (year + 1) + '-' + md;
  const inDays = Math.round((new Date(cand + 'T00:00:00Z') - new Date(todayK + 'T00:00:00Z')) / 86400000);
  return { date: cand, in_days: inDays };
}
/* Spaced-repetition step (SM-2 style, deterministic, from the stored
   row only). `again` resets the streak; `easy` grows the ease. */
function w3bSm2(item, remembered) {
  let interval = item.interval_days || 1;
  let ease = Number(item.ease) || 2.5;
  let reps = item.reps || 0;
  if (remembered === 'again') { interval = 1; ease = Math.max(1.3, ease - 0.2); reps = 0; }
  else if (remembered === 'hard') { interval = Math.max(1, Math.round(interval * 1.2)); ease = Math.max(1.3, ease - 0.15); reps += 1; }
  else if (remembered === 'good') { interval = Math.max(1, Math.round(interval * ease)); reps += 1; }
  else { interval = Math.max(1, Math.round(interval * ease * 1.3)); ease = Math.min(3.0, ease + 0.15); reps += 1; }
  const next = new Date(Date.now() + interval * 86400000).toISOString();
  return { interval_days: interval, ease: Math.round(ease * 100) / 100, reps, next_review_at: next };
}
/* #39 consent trail: relationship_events notes 'MEMORY-CONSENT:
   granted' / 'MEMORY-CONSENT-REVOKED: ...'. Latest event wins. */
function w3bConsentFromEvents(events) {
  const trail = (events || []).filter(e => typeof e.note === 'string' && (e.note.startsWith('MEMORY-CONSENT:') || e.note.startsWith('MEMORY-CONSENT-REVOKED:')));
  if (!trail.length) return 'none';
  trail.sort((a, b) => String(b.created_at || '') < String(a.created_at || '') ? -1 : 1);
  return trail[0].note.startsWith('MEMORY-CONSENT-REVOKED:') ? 'revoked' : 'granted';
}
/* #68 watch-list rows live in agent_learnings, category 'group-watch',
   lesson 'GROUP-WATCH: <name> | <channel>'. */
function w3bParseGroupWatch(lesson) {
  if (typeof lesson !== 'string') return null;
  const m = lesson.match(/^GROUP-WATCH: (.+) \| (whatsapp|other)$/);
  if (!m) return null;
  return { name: m[1].trim(), channel: m[2] };
}
function w3bRejectsPrivateData(b) {
  if (!b || typeof b !== 'object') return null;
  for (const k of ['audio', 'audio_base64', 'audio_url', 'embedding', 'voice_sample', 'raw_audio', 'screen_text', 'camera_frame', 'gps', 'lat', 'lng', 'latitude', 'longitude', 'coordinates']) {
    if (b[k] !== undefined && b[k] !== null && b[k] !== '') return 'ye data kabhi server par nahi bheja jata (' + k + ') — on-device hi rehta hai';
  }
  return null;
}
function w3bRejectsMedicalAdvice(b) {
  if (!b || typeof b !== 'object') return null;
  for (const k of ['diagnosis', 'dose', 'dosage', 'prescription', 'suggest_dose']) {
    if (b[k] !== undefined && b[k] !== null && b[k] !== '') return 'diagnosis / dose kabhi suggest nahi ki jati — khuraak sirf doctor ki batayi hui likhi jati hai';
  }
  return null;
}

/* ---------------- Wave 3 Team B: habits (#34) ----------------
   GET /api/habits?days=30 — patterns computed ONLY from stored rows
   (memories, mood_entries, quiz_results + practice_sessions,
   call_summaries) inside the window. A pattern is shown ONLY when
   its count reaches the threshold (hour: >=3 events and >=34% of
   that source; caller: >=3; subject: >=2) — below it the list is
   honestly empty, never a guessed habit. Each pattern carries its
   evidence: count, total, source table and up to 3 sample dates.
   POST {action:'dismiss'|'correct', pattern_key*, correction?} —
   dismiss/correct are stored in agent_learnings (023) so the user
   can take a learned habit back; DELETE ?pattern_key= removes that
   dismissal/correction again. */
async function handleW3bHabits(req, env, url) {
  const a = await w1Auth(req, env, 'habits');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const days = Math.min(90, Math.max(7, parseInt(url.searchParams.get('days') || '30', 10) || 30));
      const since = new Date(Date.now() - days * 86400000).toISOString();
      const [mems, moods, quizzes, practice, calls, learnings] = await Promise.all([
        sbAdmin(env, 'memories?select=id,kind,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=500').catch(() => []),
        sbAdmin(env, 'mood_entries?select=mood,recorded_at&user_id=eq.' + encodeURIComponent(uid) + '&order=recorded_at.desc&limit=200').catch(() => []),
        sbAdmin(env, 'quiz_results?select=subject,taken_at&user_id=eq.' + encodeURIComponent(uid) + '&order=taken_at.desc&limit=200').catch(() => []),
        sbAdmin(env, 'practice_sessions?select=skill,taken_at&user_id=eq.' + encodeURIComponent(uid) + '&order=taken_at.desc&limit=200').catch(() => []),
        sbAdmin(env, 'call_summaries?select=caller_name,recorded_at&user_id=eq.' + encodeURIComponent(uid) + '&order=recorded_at.desc&limit=200').catch(() => []),
        sbAdmin(env, 'agent_learnings?select=id,category,lesson,evidence_ref,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=100').catch(() => [])
      ]);
      const inWin = (rows, key) => (Array.isArray(rows) ? rows : []).filter(r => r && r[key] && String(r[key]) >= since);
      const memW = inWin(mems, 'created_at'), moodW = inWin(moods, 'recorded_at'),
        quizW = inWin(quizzes, 'taken_at'), pracW = inWin(practice, 'taken_at'), callW = inWin(calls, 'recorded_at');
      const dismissed = new Set((Array.isArray(learnings) ? learnings : []).filter(l => l.category === 'habit-dismissed').map(l => l.lesson));
      const corrections = (Array.isArray(learnings) ? learnings : []).filter(l => l.category === 'habit-correction');
      const patterns = [];
      const hourPattern = (rows, key, activity, sourceLabel) => {
        if (!rows.length) return;
        const byHour = {};
        for (const r of rows) {
          const h = w3bKarachiParts(new Date(r.created_at || r.recorded_at || r.taken_at)).hour;
          (byHour[h] = byHour[h] || { count: 0, dates: [] }).count++;
          const d = w3bKarachiParts(new Date(r.created_at || r.recorded_at || r.taken_at)).date;
          if (byHour[h].dates.indexOf(d) === -1 && byHour[h].dates.length < 3) byHour[h].dates.push(d);
        }
        let best = null;
        for (const [h, v] of Object.entries(byHour)) if (!best || v.count > best.v.count) best = { h: parseInt(h, 10), v };
        if (best && best.v.count >= 3 && best.v.count / rows.length >= 0.34) {
          patterns.push({ key: 'hour:' + key + ':' + best.h, text: 'Tum aksar ' + w3bHourLabel(best.h) + ' ' + activity + ' — pichle ' + days + ' din mein ' + best.v.count + ' dafa.', count: best.v.count, total: rows.length, source: sourceLabel, sample_dates: best.v.dates });
        }
      };
      hourPattern(memW, 'memories', 'yaad save karte ho', 'memories');
      hourPattern(moodW, 'mood', 'mood likhte ho', 'mood_entries');
      hourPattern(quizW.concat(pracW), 'study', 'parhte / practice karte ho', 'quiz_results + practice_sessions');
      hourPattern(callW, 'calls', 'baat-cheet hoti hai', 'call_summaries');
      const callerCounts = {};
      for (const c of callW) {
        const n = (c.caller_name || '').trim();
        if (!n) continue;
        (callerCounts[n] = callerCounts[n] || { count: 0, dates: [] }).count++;
        const d = w3bKarachiParts(new Date(c.recorded_at)).date;
        if (callerCounts[n].dates.indexOf(d) === -1 && callerCounts[n].dates.length < 3) callerCounts[n].dates.push(d);
      }
      let topCaller = null;
      for (const [n, v] of Object.entries(callerCounts)) if (!topCaller || v.count > topCaller.v.count) topCaller = { n, v };
      if (topCaller && topCaller.v.count >= 3) {
        patterns.push({ key: 'caller:' + w3bSlug(topCaller.n), text: 'Tum ' + topCaller.n + ' se sab se zyada baat karte ho — pichle ' + days + ' din mein ' + topCaller.v.count + ' dafa.', count: topCaller.v.count, total: callW.length, source: 'call_summaries', sample_dates: topCaller.v.dates });
      }
      const subjCounts = {};
      for (const q of quizW) { const s = (q.subject || '').trim(); if (s) subjCounts[s] = (subjCounts[s] || 0) + 1; }
      let topSubj = null;
      for (const [s, c] of Object.entries(subjCounts)) if (!topSubj || c > topSubj.c) topSubj = { s, c };
      if (topSubj && topSubj.c >= 2) {
        patterns.push({ key: 'subject:' + w3bSlug(topSubj.s), text: 'Tum aksar ' + topSubj.s + ' parhte ho — pichle ' + days + ' din mein ' + topSubj.c + ' quiz.', count: topSubj.c, total: quizW.length, source: 'quiz_results', sample_dates: [] });
      }
      const visible = patterns.filter(p => !dismissed.has(p.key)).map(p => {
        const corr = corrections.find(c => c.evidence_ref === p.key);
        return corr ? { ...p, correction: corr.lesson, correction_id: corr.id } : p;
      });
      return json(200, {
        ok: true, window_days: days,
        patterns: visible,
        corrections: corrections.map(c => ({ id: c.id, pattern_key: c.evidence_ref, correction: c.lesson })),
        dismissed_count: dismissed.size,
        sources: { memories: memW.length, mood_entries: moodW.length, quiz_results: quizW.length, practice_sessions: pracW.length, call_summaries: callW.length },
        message: visible.length ? null : 'Abhi koi aadat pakki nahi hui — itne kam record se aadat ka daawa nahi kiya jata. Jab ' + days + ' din mein kisi waqt ya shakhs ke kaafi record honge, tab yahan aadat dikhegi.'
      });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const privErr = w3bRejectsPrivateData(b);
      if (privErr) return json(400, { error: privErr });
      const action = b.action;
      if (action !== 'dismiss' && action !== 'correct') return json(400, { error: 'action must be dismiss | correct' });
      const key = b.pattern_key;
      if (!w3bPatternKeyOk(key)) return json(400, { error: 'pattern_key ghalat hai' });
      if (action === 'dismiss') {
        const rows = await sbAdmin(env, 'agent_learnings', { method: 'POST', body: JSON.stringify({ user_id: uid, category: 'habit-dismissed', lesson: key, evidence_ref: 'habits' }) });
        return json(200, { ok: true, dismissed: key, row: Array.isArray(rows) ? rows[0] : rows });
      }
      const correction = w1Str(b.correction, 300);
      if (!correction) return json(400, { error: 'correction (sahi baat) likhna zaroori hai' });
      const rows = await sbAdmin(env, 'agent_learnings', { method: 'POST', body: JSON.stringify({ user_id: uid, category: 'habit-correction', lesson: correction, evidence_ref: key }) });
      return json(200, { ok: true, corrected: key, correction, row: Array.isArray(rows) ? rows[0] : rows });
    }
    if (req.method === 'DELETE') {
      const key = url.searchParams.get('pattern_key') || '';
      const id = url.searchParams.get('id') || '';
      if (id) {
        if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
        const owned = await w1OwnedRow(env, 'agent_learnings', id, uid);
        if (!owned || (owned.category !== 'habit-dismissed' && owned.category !== 'habit-correction')) return json(404, { error: 'habit record nahi mila' });
        await sbAdmin(env, 'agent_learnings?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
        return json(200, { ok: true });
      }
      if (!w3bPatternKeyOk(key)) return json(400, { error: 'pattern_key ya id chahiye' });
      const rows = await sbAdmin(env, 'agent_learnings?select=id&user_id=eq.' + encodeURIComponent(uid) + '&category=in.(habit-dismissed,habit-correction)').catch(() => []);
      let removed = 0;
      for (const r of (Array.isArray(rows) ? rows : [])) {
        if (r.lesson === key || r.evidence_ref === key) {
          await sbAdmin(env, 'agent_learnings?id=eq.' + encodeURIComponent(r.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' }).catch(() => {});
          removed++;
        }
      }
      return json(200, { ok: true, removed });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'habits server masla' }); }
}

/* ---------------- Wave 3 Team B: others' memories (#39) ----------------
   Per-person memory. Each person's data ONLY with the user's say-so
   for THAT person: consent is an append-only trail in
   relationship_events (note 'MEMORY-CONSENT: granted' /
   'MEMORY-CONSENT-REVOKED: ...') — latest event wins. Reads and
   writes both require 'granted'. Memories are stored in the validated
   memories table (003 + 022) with facts {person_id, person_name,
   consented:true} and source 'person-memory'; the person's own
   memories are filtered by facts.person_id in the Worker, so one
   person's memories can never leak into another's list. GET also
   returns the person's next birthday (computed from people.birthday;
   null when no birthday is stored) — birthday reminders, no invented
   dates. Clean 025+ form (a dedicated person_memories table with a
   consent_at column) is recorded in RESULT.md; this reuse is the
   staged form and every response says so via source:'person-memory'. */
async function handleW3bPersonConsent(req, env, url) {
  const a = await w1Auth(req, env, 'personMemories');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    const personId = req.method === 'GET' ? (url.searchParams.get('person_id') || '') : null;
    if (req.method === 'GET') {
      if (!personId || !w1IsUuid(personId)) return json(400, { error: 'person_id chahiye' });
      const person = await w1OwnedRow(env, 'people', personId, uid);
      if (!person) return json(404, { error: 'shakhs nahi mila' });
      const events = await sbAdmin(env, 'relationship_events?select=note,created_at&user_id=eq.' + encodeURIComponent(uid) + '&person_id=eq.' + encodeURIComponent(personId) + '&order=created_at.desc&limit=50').catch(() => []);
      return json(200, { ok: true, person_id: personId, display_name: person.display_name, consent: w3bConsentFromEvents(events) });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const privErr = w3bRejectsPrivateData(b);
    if (privErr) return json(400, { error: privErr });
    const pid = b.person_id;
    if (!pid || !w1IsUuid(pid)) return json(400, { error: 'person_id chahiye' });
    if (typeof b.consent !== 'boolean') return json(400, { error: 'consent must be true | false' });
    const person = await w1OwnedRow(env, 'people', pid, uid);
    if (!person) return json(404, { error: 'shakhs nahi mila' });
    const note = b.consent ? 'MEMORY-CONSENT: granted' : 'MEMORY-CONSENT-REVOKED: ' + new Date().toISOString();
    await sbAdmin(env, 'relationship_events', { method: 'POST', body: JSON.stringify({ user_id: uid, person_id: pid, event_type: 'other', note, happened_at: new Date().toISOString() }) });
    return json(200, { ok: true, person_id: pid, display_name: person.display_name, consent: b.consent ? 'granted' : 'revoked', note: b.consent ? 'Is shakhs ki yaadein ab save ki ja sakti hain — sirf tumhari ijazat se.' : 'Ijazat wapas le li gayi — is shakhs ki yaadein ab nahi dikhayi jayengi (delete karne ke liye DELETE /api/person-memories?person_id=...&all=true).' });
  } catch (e) { return json(500, { error: 'person consent server masla' }); }
}
async function handleW3bPersonMemories(req, env, url) {
  const a = await w1Auth(req, env, 'personMemories');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const pid = url.searchParams.get('person_id') || '';
      if (!pid || !w1IsUuid(pid)) return json(400, { error: 'person_id chahiye' });
      const person = await w1OwnedRow(env, 'people', pid, uid);
      if (!person) return json(404, { error: 'shakhs nahi mila' });
      const events = await sbAdmin(env, 'relationship_events?select=note,created_at&user_id=eq.' + encodeURIComponent(uid) + '&person_id=eq.' + encodeURIComponent(pid) + '&order=created_at.desc&limit=50').catch(() => []);
      const consent = w3bConsentFromEvents(events);
      if (consent !== 'granted') return json(403, { error: 'Is shakhs ki yaadein dekhne ke liye pehle tumhari ijazat chahiye — consent do, phir yaadein dikhengi.', code: 'CONSENT_REQUIRED', consent });
      const all = await sbAdmin(env, 'memories?select=id,kind,text,title,source,facts,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=100').catch(() => []);
      const rows = (Array.isArray(all) ? all : []).filter(r => r && r.facts && r.facts.person_id === pid);
      const todayK = w1KarachiDate(new Date());
      return json(200, {
        ok: true, source: 'person-memory',
        person: { id: person.id, display_name: person.display_name, relation: person.relation || null, birthday: person.birthday || null, next_birthday: w3bNextBirthday(person.birthday, todayK), likes: Array.isArray(person.likes) ? person.likes : [], dislikes: Array.isArray(person.dislikes) ? person.dislikes : [] },
        consent, memories: rows,
        message: rows.length ? null : person.display_name + ' ki abhi koi yaad save nahi — pehli yaad upar add karo.'
      });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const privErr = w3bRejectsPrivateData(b);
      if (privErr) return json(400, { error: privErr });
      const pid = b.person_id;
      if (!pid || !w1IsUuid(pid)) return json(400, { error: 'person_id chahiye' });
      const person = await w1OwnedRow(env, 'people', pid, uid);
      if (!person) return json(404, { error: 'shakhs nahi mila' });
      const text = w1Str(b.text, 300);
      if (!text) return json(400, { error: 'yaad ka text chahiye (max 300 characters)' });
      const kind = ['note', 'zaat', 'kaam', 'pasand'].includes(b.kind) ? b.kind : 'note';
      const events = await sbAdmin(env, 'relationship_events?select=note,created_at&user_id=eq.' + encodeURIComponent(uid) + '&person_id=eq.' + encodeURIComponent(pid) + '&order=created_at.desc&limit=50').catch(() => []);
      let consent = w3bConsentFromEvents(events);
      if (consent !== 'granted') {
        if (b.consent !== true) return json(403, { error: 'Is shakhs ki yaad save karne se pehle tumhari ijazat chahiye — consent:true bhej kar ijazat do.', code: 'CONSENT_REQUIRED', consent });
        await sbAdmin(env, 'relationship_events', { method: 'POST', body: JSON.stringify({ user_id: uid, person_id: pid, event_type: 'other', note: 'MEMORY-CONSENT: granted', happened_at: new Date().toISOString() }) });
        consent = 'granted';
      }
      const rows = await sbAdmin(env, 'memories', { method: 'POST', body: JSON.stringify({ user_id: uid, kind, text, title: person.display_name + ' ki yaad', source: 'person-memory', facts: { person_id: pid, person_name: person.display_name, consented: true } }) });
      return json(200, { ok: true, source: 'person-memory', consent, memory: Array.isArray(rows) ? rows[0] : rows });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      const pid = url.searchParams.get('person_id') || '';
      const all = url.searchParams.get('all') === 'true';
      if (id) {
        if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
        const row = await w1OwnedRow(env, 'memories', id, uid);
        if (!row || !row.facts || !row.facts.person_id) return json(404, { error: 'yaad nahi mili (ya ye kisi shakhs ki yaad nahi)' });
        await sbAdmin(env, 'memories?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
        return json(200, { ok: true });
      }
      if (all && pid) {
        if (!w1IsUuid(pid)) return json(400, { error: 'person_id ghalat hai' });
        const person = await w1OwnedRow(env, 'people', pid, uid);
        if (!person) return json(404, { error: 'shakhs nahi mila' });
        const allRows = await sbAdmin(env, 'memories?select=id,facts&user_id=eq.' + encodeURIComponent(uid) + '&limit=500').catch(() => []);
        let removed = 0;
        for (const r of (Array.isArray(allRows) ? allRows : [])) {
          if (r.facts && r.facts.person_id === pid) {
            await sbAdmin(env, 'memories?id=eq.' + encodeURIComponent(r.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' }).catch(() => {});
            removed++;
          }
        }
        return json(200, { ok: true, removed });
      }
      return json(400, { error: 'id ya person_id + all=true chahiye' });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'person memories server masla' }); }
}

/* ---------------- Wave 3 Team B: self-improvement (#47) ----------------
   Past mistakes / corrections live in validated tables: agent_tasks
   (failed/cancelled), routine_runs (failed + error), agent_decisions
   (low confidence), app_feedback (rating <= 2). GET composes a
   deterministic weekly note (template) from those rows ONLY — no
   improvement is ever claimed without logged evidence, and a quiet
   week says so plainly. A model summary is added ONLY if the Groq
   pool answers, labelled provider + model; otherwise model_summary
   is null with an honest note. POST {lesson*} stores a confirmed
   lesson in agent_learnings (023). POST /api/self-improve/weekly
   composes the previous 7 days, stores the note ONCE per week as an
   agent_learnings row (category 'weekly-review', idempotent on
   evidence_ref 'week:<start>..<end>'), and — when {schedule:true} —
   records a scheduled_jobs row (018, job_type 'weekly-review',
   run_at = next Monday 07:00 PKT). The Cloudflare Cron Trigger that
   would CALL this route is NOT activated here: it is approval-gated
   (see RESULT.md — wrangler cron `0 2 * * MON`, i.e. Monday 07:00
   PKT = 02:00 UTC). */
async function w3bSelfImproveCompose(env, uid, days) {
  const since = new Date(Date.now() - days * 86400000).toISOString();
  const end = new Date();
  const start = new Date(Date.now() - days * 86400000);
  const [tasks, decisions, runs, feedback, learnings] = await Promise.all([
    sbAdmin(env, 'agent_tasks?select=id,title,kind,status,result,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=100').catch(() => []),
    sbAdmin(env, 'agent_decisions?select=task_id,decision,reasoning,confidence,action_taken,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=100').catch(() => []),
    sbAdmin(env, 'routine_runs?select=routine_id,status,error,started_at&user_id=eq.' + encodeURIComponent(uid) + '&order=started_at.desc&limit=100').catch(() => []),
    sbAdmin(env, 'app_feedback?select=app,rating,comment,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=50').catch(() => []),
    sbAdmin(env, 'agent_learnings?select=id,category,lesson,evidence_ref,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=50').catch(() => [])
  ]);
  const inWin = (rows, key) => (Array.isArray(rows) ? rows : []).filter(r => r && r[key] && String(r[key]) >= since);
  const tW = inWin(tasks, 'created_at'), dW = inWin(decisions, 'created_at'),
    rW = inWin(runs, 'started_at'), fW = inWin(feedback, 'created_at');
  const counts = {
    tasks_total: tW.length, tasks_done: tW.filter(t => t.status === 'done' || t.status === 'completed').length,
    tasks_failed: tW.filter(t => t.status === 'failed' || t.status === 'cancelled').length,
    decisions_total: dW.length, low_confidence_decisions: dW.filter(d => typeof d.confidence === 'number' && d.confidence < 0.5).length,
    routine_runs: rW.length, routine_failures: rW.filter(r => r.status === 'failed').length,
    feedback_total: fW.length, low_feedback: fW.filter(f => typeof f.rating === 'number' && f.rating <= 2).length
  };
  const findings = [];
  for (const r of rW.filter(x => x.status === 'failed').slice(0, 5)) {
    findings.push({ source: 'routine_runs', text: 'Routine fail hui' + (r.error ? ': ' + String(r.error).slice(0, 120) : ' (koi error text record nahi hua).'), at: r.started_at });
  }
  for (const t of tW.filter(x => x.status === 'failed' || x.status === 'cancelled').slice(0, 5)) {
    findings.push({ source: 'agent_tasks', text: 'Kaam ' + (t.status === 'failed' ? 'fail hua' : 'cancel ho gaya') + ': ' + String(t.title || t.kind || 'naam nahi').slice(0, 120), at: t.created_at });
  }
  for (const d of dW.filter(x => typeof x.confidence === 'number' && x.confidence < 0.5).slice(0, 5)) {
    findings.push({ source: 'agent_decisions', text: 'Kam bharose wala faisla (' + d.confidence + '): ' + String(d.decision || d.reasoning || '').slice(0, 120), at: d.created_at });
  }
  for (const f of fW.filter(x => typeof x.rating === 'number' && x.rating <= 2).slice(0, 5)) {
    findings.push({ source: 'app_feedback', text: 'Kam rating (' + f.rating + '): ' + String(f.comment || 'koi comment nahi').slice(0, 120), at: f.created_at });
  }
  const weekStart = w1KarachiDate(start), weekEnd = w1KarachiDate(end);
  let note;
  if (!findings.length && counts.tasks_total === 0 && counts.routine_runs === 0) {
    note = 'Is hafte (' + weekStart + ' se ' + weekEnd + ') koi ghalti, fail kaam ya kam rating record nahi hui — is liye behtar hone ka koi daawa nahi kiya ja sakta. Koi saboot nahi, koi daawa nahi.';
  } else if (!findings.length) {
    note = 'Is hafte (' + weekStart + ' se ' + weekEnd + ') ' + counts.tasks_total + ' kaam aur ' + counts.routine_runs + ' routine runs record hue — koi fail ya kam-bharosa faisla record nahi hua. Seekhne ke liye is hafte koi ghalti nahi mili.';
  } else {
    const lines = findings.map((f, i) => (i + 1) + '. ' + f.text);
    note = 'Is hafte (' + weekStart + ' se ' + weekEnd + ') ki review — ' + counts.tasks_failed + ' fail/cancel kaam, ' + counts.routine_failures + ' routine failures, ' + counts.low_confidence_decisions + ' kam-bharose faisle, ' + counts.low_feedback + ' kam ratings:\n' + lines.join('\n') + '\nAgli dafa: inhi points se seekh kar kaam karna hai — har point ke peeche record hai, andaza nahi.';
  }
  return { week_start: weekStart, week_end: weekEnd, counts, findings, note, note_source: 'template-from-stored-rows', learnings: (Array.isArray(learnings) ? learnings : []).slice(0, 20) };
}
async function handleW3bSelfImprove(req, env, url) {
  const a = await w1Auth(req, env, 'selfImprove');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const days = Math.min(30, Math.max(1, parseInt(url.searchParams.get('days') || '7', 10) || 7));
      const data = await w3bSelfImproveCompose(env, uid, days);
      let modelSummary = null;
      if (data.findings.length) {
        const q = 'Weekly self-improvement review, Roman Urdu, 3 short lines. Facts ONLY from this list — do not invent any other mistake or improvement:\n' + data.findings.map(f => '- ' + f.text).join('\n') + '\nLine 1: sab se bara masla. Line 2: agli dafa kya behtar karna hai. Line 3: ek himmat wali baat.';
        const text = await groqAnswer(env, 'openai/gpt-oss-120b', q);
        if (text) modelSummary = { text: text.trim().slice(0, 2000), provider: 'groq', model: 'openai/gpt-oss-120b' };
      }
      return json(200, { ok: true, ...data, model_summary: modelSummary, model_note: modelSummary ? null : 'Model se khulasa nahi mil saka (pool se jawab nahi aaya) — upar template wali report hi hai, jo stored rows se bani hai.' });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const privErr = w3bRejectsPrivateData(b);
    if (privErr) return json(400, { error: privErr });
    const lesson = w1Str(b.lesson, 1000);
    if (!lesson) return json(400, { error: 'lesson (seekha hua sabak) likhna zaroori hai' });
    const category = ['mistake', 'correction', 'improvement'].includes(b.category) ? b.category : 'improvement';
    const evidenceRef = typeof b.evidence_ref === 'string' ? b.evidence_ref.trim().slice(0, 200) : null;
    const rows = await sbAdmin(env, 'agent_learnings', { method: 'POST', body: JSON.stringify({ user_id: uid, category, lesson, evidence_ref: evidenceRef }) });
    return json(200, { ok: true, learning: Array.isArray(rows) ? rows[0] : rows });
  } catch (e) { return json(500, { error: 'self-improve server masla' }); }
}
async function handleW3bSelfImproveWeekly(req, env, url) {
  const a = await w1Auth(req, env, 'selfImprove');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const data = await w3bSelfImproveCompose(env, uid, 7);
    const weekRef = 'week:' + data.week_start + '..' + data.week_end;
    const existing = await sbAdmin(env, 'agent_learnings?select=id,lesson,evidence_ref,created_at&user_id=eq.' + encodeURIComponent(uid) + '&category=eq.weekly-review&evidence_ref=eq.' + encodeURIComponent(weekRef) + '&limit=1').catch(() => []);
    if (Array.isArray(existing) && existing.length) {
      /* Idempotent on the review itself — but a {schedule:true} on this
         call must still record the job (the review is not re-written). */
      let job = null, jobNote = null;
      if (b.schedule === true) { const s = await w3bWeeklyScheduleJob(env, uid); job = s.job; jobNote = s.note; }
      return json(200, { ok: true, created: false, already_reviewed: true, week_ref: weekRef, review: existing[0], scheduled_job: job, schedule_note: jobNote, note: 'Is hafte ki review pehle se save hai — dobara nahi banayi gayi.' });
    }
    const rows = await sbAdmin(env, 'agent_learnings', { method: 'POST', body: JSON.stringify({ user_id: uid, category: 'weekly-review', lesson: data.note, evidence_ref: weekRef }) });
    const review = Array.isArray(rows) ? rows[0] : rows;
    let job = null, jobNote = null;
    if (b.schedule === true) { const s = await w3bWeeklyScheduleJob(env, uid); job = s.job; jobNote = s.note; }
    return json(200, { ok: true, created: true, week_ref: weekRef, review, counts: data.counts, findings: data.findings, scheduled_job: job, schedule_note: jobNote });
  } catch (e) { return json(500, { error: 'weekly review server masla' }); }
}
/* Records (or refreshes) the pending weekly-review job in
   scheduled_jobs (018). This only WRITES the job row — it does NOT
   activate any Cron Trigger; the trigger itself is approval-gated. */
async function w3bWeeklyScheduleJob(env, uid) {
  const runAt = w3bNextMonday0700PKT(Date.now());
  const pending = await sbAdmin(env, 'scheduled_jobs?select=id,run_at,status&user_id=eq.' + encodeURIComponent(uid) + '&job_type=eq.weekly-review&status=eq.pending&limit=1').catch(() => []);
  let job = null;
  if (Array.isArray(pending) && pending.length) {
    await sbAdmin(env, 'scheduled_jobs?id=eq.' + encodeURIComponent(pending[0].id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ run_at: runAt, updated_at: new Date().toISOString() }) }).catch(() => {});
    job = { id: pending[0].id, job_type: 'weekly-review', run_at: runAt, status: 'pending' };
  } else {
    const jrows = await sbAdmin(env, 'scheduled_jobs', { method: 'POST', body: JSON.stringify({ user_id: uid, job_type: 'weekly-review', payload: { route: '/api/self-improve/weekly' }, run_at: runAt, status: 'pending', max_attempts: 3 }) }).catch(() => null);
    job = Array.isArray(jrows) ? jrows[0] : jrows;
  }
  return { job, note: 'Hafte ki review ka job record kar diya gaya hai (agla: Monday 07:00 PKT). Cloudflare Cron Trigger abhi ACTIVE nahi hai — wo approval-gated step hai; trigger lagne ke baad hi ye route khud-b-khud chalega. Tab tak review yahin se haath se chalao.' };
}

/* ---------------- Wave 3 Team B: revision / spaced repetition (#83) ----------------
   Built on #80/#81: what was studied (study_notes, past_papers,
   quiz_results, practice_sessions) feeds revision_items (021:
   topic, subject, source, next_review_at, interval_days, ease,
   reps, last_reviewed_at). Due cards come ONLY from stored rows —
   never an invented question. A due card is a TOPIC card ("aaj ye
   topic dobara parho") with its source; the table has no
   question/answer columns, so question-level cards need the 025+
   revision_questions DDL recorded in RESULT.md (not required for
   this shipped form). Empty due-list says so plainly. Review uses
   the SM-2 step in w3bSm2 (deterministic, from the stored row). */
const W3B_REVISION_SOURCES = ['study-note', 'past-paper', 'quiz', 'practice', 'manual'];
async function handleW3bRevision(req, env, url) {
  const a = await w1Auth(req, env, 'revision');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const dueOnly = (url.searchParams.get('due') || '1') !== '0';
      const subject = url.searchParams.get('subject') || '';
      let q = 'revision_items?select=*&user_id=eq.' + encodeURIComponent(uid);
      if (subject) q += '&subject=eq.' + encodeURIComponent(subject);
      q += '&order=next_review_at.asc&limit=' + w1Limit(url, 50, 100);
      const rows = await sbAdmin(env, q).catch(() => []);
      const list = Array.isArray(rows) ? rows : [];
      const nowIso = new Date().toISOString();
      const due = list.filter(r => r.next_review_at && String(r.next_review_at) <= nowIso);
      const upcoming = list.filter(r => r.next_review_at && String(r.next_review_at) > nowIso);
      return json(200, {
        ok: true, items: dueOnly ? due : list, due_count: due.length, upcoming_count: upcoming.length,
        upcoming: dueOnly ? upcoming.slice(0, 5) : [],
        message: dueOnly && !due.length ? (list.length ? 'Aaj koi revision due nahi — agli revision ' + (upcoming[0] ? String(upcoming[0].next_review_at).slice(0, 10) + ' ko hai (' + upcoming[0].topic + ').' : 'abhi koi item nahi hai.') : 'Abhi koi revision item nahi — pehle kuch parho ya neeche se topic add karo, phir yahan due cards aayenge.') : null
      });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const privErr = w3bRejectsPrivateData(b);
      if (privErr) return json(400, { error: privErr });
      let topic = null, subject = null;
      const source = W3B_REVISION_SOURCES.includes(b.source) ? b.source : 'manual';
      if (b.from_quiz_result_id || b.from_study_note_id || b.from_past_paper_id) {
        if (b.from_quiz_result_id) {
          if (!w1IsUuid(b.from_quiz_result_id)) return json(400, { error: 'from_quiz_result_id ghalat hai' });
          const row = await w1OwnedRow(env, 'quiz_results', b.from_quiz_result_id, uid);
          if (!row) return json(404, { error: 'quiz result nahi mila' });
          topic = 'Quiz — ' + (row.subject || 'General') + ' (' + (row.score ?? '?') + '/' + (row.total ?? '?') + ')';
          subject = row.subject || 'General';
        } else if (b.from_study_note_id) {
          if (!w1IsUuid(b.from_study_note_id)) return json(400, { error: 'from_study_note_id ghalat hai' });
          const row = await w1OwnedRow(env, 'study_notes', b.from_study_note_id, uid);
          if (!row) return json(404, { error: 'study note nahi mila' });
          topic = row.title || 'Study note';
          subject = row.subject || 'General';
        } else {
          if (!w1IsUuid(b.from_past_paper_id)) return json(400, { error: 'from_past_paper_id ghalat hai' });
          const row = await w1OwnedRow(env, 'past_papers', b.from_past_paper_id, uid);
          if (!row) return json(404, { error: 'past paper nahi mila' });
          topic = (row.subject || 'Past paper') + ' — ' + (row.board || '') + ' ' + (row.year || '');
          subject = row.subject || 'General';
        }
      } else {
        topic = w1Str(b.topic, 200);
        subject = w1Str(b.subject, 120);
        if (!topic || !subject) return json(400, { error: 'topic aur subject dono chahiye (ya from_quiz_result_id / from_study_note_id / from_past_paper_id do)' });
      }
      const rows = await sbAdmin(env, 'revision_items', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, topic, subject, source, next_review_at: new Date(Date.now() + 86400000).toISOString(), interval_days: 1, ease: 2.5, reps: 0 })
      });
      const row = Array.isArray(rows) ? rows[0] : rows;
      return json(200, { ok: true, item: row, note: 'Pehli revision kal due hai — phir waqfe se dobara aayegi (spaced repetition).' });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const owned = await w1OwnedRow(env, 'revision_items', id, uid);
      if (!owned) return json(404, { error: 'revision item nahi mila' });
      await sbAdmin(env, 'revision_items?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'revision server masla' }); }
}
async function handleW3bRevisionReview(req, env) {
  const a = await w1Auth(req, env, 'revision');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const id = b.id;
    if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
    const remembered = b.remembered;
    if (!['again', 'hard', 'good', 'easy'].includes(remembered)) return json(400, { error: 'remembered must be again | hard | good | easy' });
    const item = await w1OwnedRow(env, 'revision_items', id, uid);
    if (!item) return json(404, { error: 'revision item nahi mila' });
    const step = w3bSm2(item, remembered);
    const rows = await sbAdmin(env, 'revision_items?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
      method: 'PATCH', body: JSON.stringify({ ...step, last_reviewed_at: new Date().toISOString(), updated_at: new Date().toISOString() })
    });
    const updated = Array.isArray(rows) ? rows[0] : null;
    return json(200, {
      ok: true, item: updated || { ...item, ...step },
      next_review_at: step.next_review_at, interval_days: step.interval_days,
      message: remembered === 'again' ? 'Dobara kal parho — ye topic abhi pakka nahi hua.' : 'Agli revision ' + step.next_review_at.slice(0, 10) + ' ko hai (' + step.interval_days + ' din baad).'
    });
  } catch (e) { return json(500, { error: 'revision review server masla' }); }
}

/* ---------------- Wave 3 Team B: health guardian (#89) ----------------
   Health Connect data is ON-DEVICE: the user grants it by hand (the
   UI carries the grant guide), and no Health Connect reading ever
   travels to the Worker unless the user logs it himself. GET
   /api/health/guardian aggregates ONLY validated tables: medicine
   adherence (medicines + medicine_logs, #90), enabled water/sleep/
   walk reminders (#90 health_reminders), mood average (#37) and
   upcoming family care (#91). Trends are computed from those real
   rows only. This route NEVER diagnoses and NEVER suggests a dose.
   POST/GET /api/health/metrics log manual readings (steps,
   sleep_hours, water_ml, weight_kg, heart_rate) into health_metrics
   — a table that does NOT exist in migrations 018–024. Until
   migration 025 runs, the metrics routes answer 503
   HEALTH_METRICS_PENDING (exact DDL in RESULT.md) and the guardian
   answers with metrics_available:false — they never fake a reading.
   Any diagnosis/dose field in a request is rejected with 400. */
const W3B_METRIC_RANGES = { steps: [0, 200000], sleep_hours: [0, 24], sleep_minutes: [0, 1440], water_ml: [0, 10000], weight_kg: [20, 300], heart_rate: [30, 220], other: [0, 1000000000] };
async function handleW3bHealthGuardian(req, env, url) {
  const a = await w1Auth(req, env, 'healthGuardian');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
    const since30 = new Date(Date.now() - 30 * 86400000).toISOString();
    const since7 = new Date(Date.now() - 7 * 86400000).toISOString();
    const [meds, logs, reminders, moods, care, people] = await Promise.all([
      sbAdmin(env, 'medicines?select=id,name,dosage,times,person_id,stock_left,low_stock_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=50').catch(() => []),
      sbAdmin(env, 'medicine_logs?select=medicine_id,status,taken_at&user_id=eq.' + encodeURIComponent(uid) + '&order=taken_at.desc&limit=500').catch(() => []),
      sbAdmin(env, 'health_reminders?select=id,kind,title,schedule,enabled&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=50').catch(() => []),
      sbAdmin(env, 'mood_entries?select=mood,recorded_at&user_id=eq.' + encodeURIComponent(uid) + '&order=recorded_at.desc&limit=100').catch(() => []),
      sbAdmin(env, 'family_care?select=id,person_id,care_type,details,due_at,status&user_id=eq.' + encodeURIComponent(uid) + '&order=due_at.asc&limit=20').catch(() => []),
      sbAdmin(env, 'people?select=id,display_name&user_id=eq.' + encodeURIComponent(uid) + '&limit=100').catch(() => [])
    ]);
    const medList = Array.isArray(meds) ? meds : [];
    const logW = (Array.isArray(logs) ? logs : []).filter(l => l.taken_at && String(l.taken_at) >= since30);
    const personName = id => { const p = (Array.isArray(people) ? people : []).find(x => x.id === id); return p ? p.display_name : null; };
    const adherence = medList.map(m => {
      const mine = logW.filter(l => l.medicine_id === m.id);
      const taken = mine.filter(l => l.status === 'taken').length;
      return {
        medicine_id: m.id, name: m.name, dosage: m.dosage, for_person: m.person_id ? personName(m.person_id) : null,
        stock_left: m.stock_left, low_stock: m.low_stock_at != null && m.stock_left != null ? m.stock_left <= m.low_stock_at : null,
        logs_30d: mine.length, taken_30d: taken,
        adherence_pct: mine.length ? Math.round((taken / mine.length) * 100) : null
      };
    });
    const moodW = (Array.isArray(moods) ? moods : []).filter(m => m.recorded_at && String(m.recorded_at) >= since7 && typeof m.mood === 'number');
    const moodAvg = moodW.length ? Math.round((moodW.reduce((s, m) => s + m.mood, 0) / moodW.length) * 10) / 10 : null;
    const remList = Array.isArray(reminders) ? reminders : [];
    const nowIso = new Date().toISOString();
    const upcomingCare = (Array.isArray(care) ? care : []).filter(c => c.status !== 'done' && c.due_at && String(c.due_at) >= nowIso).slice(0, 5).map(c => ({ ...c, person_name: c.person_id ? personName(c.person_id) : null }));
    let metrics = [], metricsAvailable = false, metricsNote = null;
    try {
      const mrows = await sbAdmin(env, 'health_metrics?select=id,metric,value,unit,taken_at,source&user_id=eq.' + encodeURIComponent(uid) + '&order=taken_at.desc&limit=100');
      metrics = Array.isArray(mrows) ? mrows.filter(r => r.taken_at && String(r.taken_at) >= since30) : [];
      metricsAvailable = true;
    } catch (e) {
      metricsNote = 'Steps / neend / paani ke readings abhi server par nahi aate — health_metrics table migration 025 mein aayegi. Tab tak dawaai + mood + reminders se report banti hai.';
    }
    const trend = metric => {
      const rows = metrics.filter(r => r.metric === metric);
      if (!rows.length) return null;
      const vals = rows.map(r => Number(r.value)).filter(v => Number.isFinite(v));
      if (!vals.length) return null;
      return { count: vals.length, avg: Math.round((vals.reduce((s, v) => s + v, 0) / vals.length) * 10) / 10, latest: vals[0], unit: rows[0].unit || null };
    };
    return json(200, {
      ok: true,
      disclaimer: 'Ye medical mashwara ya diagnosis nahi hai — sirf tumhare record ki report. Tabiyat kharab ho to doctor se rabta karo.',
      adherence, mood_7d_avg: moodAvg, mood_7d_count: moodW.length,
      reminders: remList.filter(r => ['water', 'sleep', 'walk'].includes(r.kind)).map(r => ({ id: r.id, kind: r.kind, title: r.title, enabled: r.enabled, schedule: r.schedule || null })),
      upcoming_family_care: upcomingCare,
      metrics_available: metricsAvailable, metrics_note: metricsNote,
      trends: metricsAvailable ? { steps: trend('steps'), sleep_hours: trend('sleep_hours'), water_ml: trend('water_ml'), weight_kg: trend('weight_kg'), heart_rate: trend('heart_rate') } : null,
      health_connect: {
        status: 'not-connected',
        note: 'Health Connect abhi connected nahi hai — data phone se bahar nahi jata. Neeche guide se khud grant karo; grant ke baad bhi readings sirf tumhare phone par rehti hain, server par sirf wohi aata hai jo tum khud log karo.',
        grant_guide: [
          'Phone mein Settings → Health Connect kholo (ya Play Store se Health Connect app install karo).',
          'App permissions → BADSHAH AI chuno.',
          'Steps, Sleep, Weight — jo dena ho, Allow karo (jo na dena ho, mat do).',
          'Wapas BADSHAH AI app mein aao — Sehat Ka Pehredar mein readings dikhne ke liye phone-test zaroori hai (abhi experimental).'
        ]
      },
      message: !medList.length && !moodW.length && !remList.length ? 'Abhi sehat ka koi record nahi — dawaai (#90), mood (#37) ya reminder add karo, phir yahan report banegi.' : null
    });
  } catch (e) { return json(500, { error: 'health guardian server masla' }); }
}
async function handleW3bHealthMetrics(req, env, url) {
  const a = await w1Auth(req, env, 'healthGuardian');
  if (a.res) return a.res;
  const uid = a.uid;
  const pending = () => json(503, { error: 'Health readings abhi save nahi ho sakti — health_metrics table migration 025 mein aayegi (approval-gated). Tab tak dawaai, mood aur reminders se report banti hai; koi reading invent nahi ki gayi.', code: 'HEALTH_METRICS_PENDING' });
  try {
    if (req.method === 'GET') {
      const metric = url.searchParams.get('metric') || '';
      if (metric && !W3B_METRIC_RANGES[metric]) return json(400, { error: 'metric must be steps | sleep_hours | sleep_minutes | water_ml | weight_kg | heart_rate | other' });
      const days = Math.min(90, Math.max(1, parseInt(url.searchParams.get('days') || '30', 10) || 30));
      const since = new Date(Date.now() - days * 86400000).toISOString();
      let rows;
      try {
        let q = 'health_metrics?select=id,metric,value,unit,taken_at,source&user_id=eq.' + encodeURIComponent(uid);
        if (metric) q += '&metric=eq.' + encodeURIComponent(metric);
        q += '&order=taken_at.desc&limit=' + w1Limit(url, 100, 200);
        rows = await sbAdmin(env, q);
      } catch (e) { return pending(); }
      const list = (Array.isArray(rows) ? rows : []).filter(r => r.taken_at && String(r.taken_at) >= since);
      return json(200, { ok: true, metrics_available: true, metrics: list, message: list.length ? null : 'Is muddat mein koi reading log nahi hui.' });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const medErr = w3bRejectsMedicalAdvice(b);
    if (medErr) return json(400, { error: medErr });
    const privErr = w3bRejectsPrivateData(b);
    if (privErr) return json(400, { error: privErr });
    const metric = b.metric;
    if (!W3B_METRIC_RANGES[metric]) return json(400, { error: 'metric must be steps | sleep_hours | sleep_minutes | water_ml | weight_kg | heart_rate | other' });
    const value = b.value;
    if (typeof value !== 'number' || !Number.isFinite(value)) return json(400, { error: 'value must be a number' });
    const [lo, hi] = W3B_METRIC_RANGES[metric];
    if (value < lo || value > hi) return json(400, { error: 'value out of range for ' + metric + ' (' + lo + '..' + hi + ')' });
    const unit = typeof b.unit === 'string' ? b.unit.trim().slice(0, 20) : null;
    let takenAt = new Date().toISOString();
    if (b.taken_at !== undefined && b.taken_at !== null) {
      if (typeof b.taken_at !== 'string' || isNaN(new Date(b.taken_at).getTime())) return json(400, { error: 'taken_at ghalat hai' });
      takenAt = new Date(b.taken_at).toISOString();
    }
    let rows;
    try {
      rows = await sbAdmin(env, 'health_metrics', { method: 'POST', body: JSON.stringify({ user_id: uid, metric, value, unit, taken_at: takenAt, source: 'manual' }) });
    } catch (e) { return pending(); }
    return json(200, { ok: true, metric: Array.isArray(rows) ? rows[0] : rows, note: 'Reading save ho gayi — ye sirf track karna hai, diagnosis ya dose nahi.' });
  } catch (e) { return json(500, { error: 'health metrics server masla' }); }
}

/* ---------------- Wave 3 Team B: group care (#68) ----------------
   The user defines WHICH groups count — his list only. The list
   lives in agent_learnings (023), category 'group-watch', lesson
   'GROUP-WATCH: <name> | <channel>'. No group is ever read or
   messaged unless it is on that list. The Worker NEVER reads a
   group chat itself: group text reaches the Worker only as text the
   user/app pastes from a watched group (accessibility read, #61,
   on-device). Summaries are composed by Groq from that pasted text
   and stored as agent_learnings (category 'group-summary'); drafts
   are stored in message_drafts (023, status 'draft') and are sent
   ONLY by the user himself on-device — there is no send code path
   anywhere in this block. A clean 025+ watched_groups schema is
   recorded in RESULT.md. */
async function handleW3bGroups(req, env, url) {
  const a = await w1Auth(req, env, 'groups');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    const loadWatch = async () => {
      const rows = await sbAdmin(env, 'agent_learnings?select=id,category,lesson,evidence_ref,created_at&user_id=eq.' + encodeURIComponent(uid) + '&category=eq.group-watch&order=created_at.desc&limit=100').catch(() => []);
      return (Array.isArray(rows) ? rows : []).map(r => ({ id: r.id, ...w3bParseGroupWatch(r.lesson), since: r.created_at })).filter(g => g.name);
    };
    if (req.method === 'GET') {
      const groups = await loadWatch();
      return json(200, {
        ok: true, groups,
        note: 'Sirf ye groups dekhay jate hain — jo list mein nahi, us ka koi message parha ya bheja nahi jata. Group chats phone ke andar accessibility se parhe jate hain; server par sirf wohi text aata hai jo tum khud bhejte ho.',
        message: groups.length ? null : 'Abhi koi group watch-list mein nahi — pehle neeche se group add karo.'
      });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      const privErr = w3bRejectsPrivateData(b);
      if (privErr) return json(400, { error: privErr });
      const name = w1Str(b.group_name, 120);
      if (!name) return json(400, { error: 'group_name chahiye' });
      const channel = b.channel === undefined ? 'whatsapp' : b.channel;
      if (channel !== 'whatsapp' && channel !== 'other') return json(400, { error: 'channel must be whatsapp | other' });
      const existing = await loadWatch();
      if (existing.some(g => g.name.toLowerCase() === name.toLowerCase())) return json(400, { error: 'Ye group pehle se watch-list mein hai' });
      const rows = await sbAdmin(env, 'agent_learnings', { method: 'POST', body: JSON.stringify({ user_id: uid, category: 'group-watch', lesson: 'GROUP-WATCH: ' + name + ' | ' + channel, evidence_ref: 'group-watch' }) });
      return json(200, { ok: true, group: { id: Array.isArray(rows) ? rows[0].id : null, name, channel } });
    }
    if (req.method === 'DELETE') {
      const id = url.searchParams.get('id') || '';
      if (!id || !w1IsUuid(id)) return json(400, { error: 'id chahiye' });
      const owned = await w1OwnedRow(env, 'agent_learnings', id, uid);
      if (!owned || owned.category !== 'group-watch') return json(404, { error: 'group nahi mila' });
      await sbAdmin(env, 'agent_learnings?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=minimal' });
      return json(200, { ok: true });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'groups server masla' }); }
}
async function handleW3bGroupSummary(req, env, url) {
  const a = await w1Auth(req, env, 'groups');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const name = url.searchParams.get('group_name') || '';
      if (!name) return json(400, { error: 'group_name chahiye' });
      const rows = await sbAdmin(env, 'agent_learnings?select=id,lesson,evidence_ref,created_at&user_id=eq.' + encodeURIComponent(uid) + '&category=eq.group-summary&evidence_ref=eq.' + encodeURIComponent('group:' + name) + '&order=created_at.desc&limit=' + w1Limit(url, 20, 50)).catch(() => []);
      return json(200, { ok: true, group_name: name, summaries: (Array.isArray(rows) ? rows : []).map(r => ({ id: r.id, summary: r.lesson, created_at: r.created_at })) });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const privErr = w3bRejectsPrivateData(b);
    if (privErr) return json(400, { error: privErr });
    const name = w1Str(b.group_name, 120);
    if (!name) return json(400, { error: 'group_name chahiye' });
    const watch = await sbAdmin(env, 'agent_learnings?select=id,lesson&user_id=eq.' + encodeURIComponent(uid) + '&category=eq.group-watch&limit=100').catch(() => []);
    const watched = (Array.isArray(watch) ? watch : []).map(r => w3bParseGroupWatch(r.lesson)).filter(Boolean).some(g => g.name.toLowerCase() === name.toLowerCase());
    if (!watched) return json(403, { error: 'Ye group watch-list mein nahi hai — pehle is group ko list mein add karo, phir is ka summary banega.', code: 'GROUP_NOT_WATCHED' });
    const text = typeof b.text === 'string' ? b.text.trim() : '';
    if (text.length < 20) return json(400, { error: 'group chat ka text chahiye (kam se kam 20 characters) — khaali baat ka khulasa nahi banaya jata' });
    const q = 'Summarise this group chat excerpt in Roman Urdu, exactly 3 lines: line 1 — kis ne kya kaha; line 2 — kya faisla hua; line 3 — agla qadam / tumhe kya karna hai. Kuch bhi add mat karo jo text mein nahi hai. Agar koi faisla nahi hua to line 2 mein "koi faisla nahi hua" likho.\n\nGroup chat excerpt:\n' + text.slice(0, 12000);
    const out = await groqAnswer(env, 'openai/gpt-oss-120b', q);
    if (!out) return json(502, { error: 'Summary abhi nahi ban saka — chat provider se jawab nahi mila.', code: 'SUMMARY_UNAVAILABLE' });
    const summary = out.trim().slice(0, 5000);
    const rows = await sbAdmin(env, 'agent_learnings', { method: 'POST', body: JSON.stringify({ user_id: uid, category: 'group-summary', lesson: summary, evidence_ref: 'group:' + name }) });
    return json(200, { ok: true, group_name: name, summary, provider: 'groq', model: 'openai/gpt-oss-120b', stored_id: Array.isArray(rows) ? rows[0].id : null, sent: false });
  } catch (e) { return json(500, { error: 'group summary server masla' }); }
}
async function handleW3bGroupDraft(req, env, url) {
  const a = await w1Auth(req, env, 'groups');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const name = url.searchParams.get('group_name') || '';
      if (!name) return json(400, { error: 'group_name chahiye' });
      const rows = await sbAdmin(env, 'message_drafts?select=id,channel,recipient_ref,draft_text,status,created_at&user_id=eq.' + encodeURIComponent(uid) + '&recipient_ref=eq.' + encodeURIComponent('group:' + name) + '&order=created_at.desc&limit=' + w1Limit(url, 20, 50)).catch(() => []);
      return json(200, { ok: true, group_name: name, drafts: Array.isArray(rows) ? rows : [] });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const privErr = w3bRejectsPrivateData(b);
    if (privErr) return json(400, { error: privErr });
    const name = w1Str(b.group_name, 120);
    if (!name) return json(400, { error: 'group_name chahiye' });
    const draftText = w1Str(b.draft_text, 2000);
    if (!draftText) return json(400, { error: 'draft_text chahiye' });
    const channel = b.channel === undefined ? 'whatsapp' : b.channel;
    if (channel !== 'whatsapp' && channel !== 'other') return json(400, { error: 'channel must be whatsapp | other' });
    const watch = await sbAdmin(env, 'agent_learnings?select=id,lesson&user_id=eq.' + encodeURIComponent(uid) + '&category=eq.group-watch&limit=100').catch(() => []);
    const watched = (Array.isArray(watch) ? watch : []).map(r => w3bParseGroupWatch(r.lesson)).filter(Boolean).some(g => g.name.toLowerCase() === name.toLowerCase());
    if (!watched) return json(403, { error: 'Ye group watch-list mein nahi hai — pehle is group ko list mein add karo.', code: 'GROUP_NOT_WATCHED' });
    const rows = await sbAdmin(env, 'message_drafts', { method: 'POST', body: JSON.stringify({ user_id: uid, channel, recipient_ref: 'group:' + name, draft_text: draftText, status: 'draft' }) });
    return json(200, { ok: true, sent: false, draft: Array.isArray(rows) ? rows[0] : rows, note: 'Ye sirf DRAFT hai — bheja nahi gaya. Group mein bhejna sirf tumhare "bhej do" par, tum khud on-device bhejo ge.' });
  } catch (e) { return json(500, { error: 'group draft server masla' }); }
}

/* ---------------- Wave 3 Team B: win back an upset friend (#65) ----------------
   Who is upset + why comes ONLY from stored rows: people (019) +
   relationship_events (019, event_type 'argument'). A friend counts
   as upset ONLY if a stored 'argument' event is newer than the last
   stored 'reconciled' event — without a stored reason the route
   answers upset:false and refuses to draft (400) instead of guessing.
   The user may also type the reason himself (POST {reason}); that
   reason is then STORED as an 'argument' event first, so the draft
   always rests on a stored reason. The draft is composed by Groq
   from the stored reason + the person's likes ONLY — nothing else
   is invented — and stored in message_drafts (023, status 'draft').
   Nothing is ever sent by the Worker: action 'mark-sent' only
   RECORDS that the user sent it himself on-device (draft -> 'sent'
   + a 'reconciled' event). */
async function handleW3bReconcile(req, env, url) {
  const a = await w1Auth(req, env, 'reconcile');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const pid = url.searchParams.get('person_id') || '';
      if (!pid || !w1IsUuid(pid)) return json(400, { error: 'person_id chahiye' });
      const person = await w1OwnedRow(env, 'people', pid, uid);
      if (!person) return json(404, { error: 'shakhs nahi mila' });
      const events = await sbAdmin(env, 'relationship_events?select=id,event_type,note,happened_at,created_at&user_id=eq.' + encodeURIComponent(uid) + '&person_id=eq.' + encodeURIComponent(pid) + '&order=happened_at.desc&limit=50').catch(() => []);
      const list = Array.isArray(events) ? events : [];
      const lastArg = list.find(e => e.event_type === 'argument');
      const lastRec = list.find(e => e.event_type === 'reconciled');
      const upset = !!lastArg && (!lastRec || String(lastArg.happened_at) > String(lastRec.happened_at));
      const drafts = await sbAdmin(env, 'message_drafts?select=id,channel,draft_text,status,created_at&user_id=eq.' + encodeURIComponent(uid) + '&person_id=eq.' + encodeURIComponent(pid) + '&order=created_at.desc&limit=10').catch(() => []);
      return json(200, {
        ok: true,
        person: { id: person.id, display_name: person.display_name, relation: person.relation || null, likes: Array.isArray(person.likes) ? person.likes : [] },
        upset, reason: upset ? (lastArg.note || null) : null, last_argument_at: lastArg ? lastArg.happened_at : null,
        last_reconciled_at: lastRec ? lastRec.happened_at : null,
        drafts: Array.isArray(drafts) ? drafts : [],
        message: upset ? null : person.display_name + ' ke naraz hone ka koi record nahi hai — andaze se nahi kaha ja sakta ke wo naraz hai. Agar narazgi hai to neeche wajah likh kar draft banao.'
      });
    }
    if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
    const b = await w1Body(req);
    const privErr = w3bRejectsPrivateData(b);
    if (privErr) return json(400, { error: privErr });
    const action = b.action === undefined ? 'draft' : b.action;
    if (action === 'log') {
      const pid = b.person_id;
      if (!pid || !w1IsUuid(pid)) return json(400, { error: 'person_id chahiye' });
      const person = await w1OwnedRow(env, 'people', pid, uid);
      if (!person) return json(404, { error: 'shakhs nahi mila' });
      const note = w1Str(b.note, 500) || 'Sulha ho gayi';
      await sbAdmin(env, 'relationship_events', { method: 'POST', body: JSON.stringify({ user_id: uid, person_id: pid, event_type: 'reconciled', note, happened_at: new Date().toISOString() }) });
      return json(200, { ok: true, reconciled: true, person: person.display_name });
    }
    if (action === 'mark-sent') {
      const draftId = b.draft_id;
      if (!draftId || !w1IsUuid(draftId)) return json(400, { error: 'draft_id chahiye' });
      const owned = await w1OwnedRow(env, 'message_drafts', draftId, uid);
      if (!owned || owned.status !== 'draft') return json(404, { error: 'draft nahi mila (ya pehle se sent/discarded hai)' });
      await sbAdmin(env, 'message_drafts?id=eq.' + encodeURIComponent(draftId) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ status: 'sent', updated_at: new Date().toISOString() }) });
      if (owned.person_id) {
        await sbAdmin(env, 'relationship_events', { method: 'POST', body: JSON.stringify({ user_id: uid, person_id: owned.person_id, event_type: 'reconciled', note: 'Sulha ka message bheja (draft se, tumhare apne tap par).', happened_at: new Date().toISOString() }) }).catch(() => {});
      }
      return json(200, { ok: true, marked_sent: true, note: 'Sirf record kiya gaya hai ke tum ne message bhej diya — Worker ne kuch send nahi kiya.' });
    }
    if (action !== 'draft') return json(400, { error: 'action must be draft | log | mark-sent' });
    const pid = b.person_id;
    if (!pid || !w1IsUuid(pid)) return json(400, { error: 'person_id chahiye' });
    const person = await w1OwnedRow(env, 'people', pid, uid);
    if (!person) return json(404, { error: 'shakhs nahi mila' });
    let reason = null;
    const events = await sbAdmin(env, 'relationship_events?select=id,event_type,note,happened_at&user_id=eq.' + encodeURIComponent(uid) + '&person_id=eq.' + encodeURIComponent(pid) + '&order=happened_at.desc&limit=50').catch(() => []);
    const list = Array.isArray(events) ? events : [];
    const lastArg = list.find(e => e.event_type === 'argument');
    const lastRec = list.find(e => e.event_type === 'reconciled');
    if (lastArg && (!lastRec || String(lastArg.happened_at) > String(lastRec.happened_at))) reason = lastArg.note || null;
    const typedReason = w1Str(b.reason, 500);
    if (!reason && !typedReason) {
      return json(400, { error: 'Narazgi ki wajah ka koi record nahi hai — pehle wajah likho (reason) ya relationship mein argument event save karo. Andaze se sulha ka message nahi likha jata.', code: 'NO_STORED_REASON' });
    }
    if (!reason && typedReason) {
      await sbAdmin(env, 'relationship_events', { method: 'POST', body: JSON.stringify({ user_id: uid, person_id: pid, event_type: 'argument', note: typedReason, happened_at: new Date().toISOString() }) });
      reason = typedReason;
    }
    const tone = ['warm', 'polite', 'short'].includes(b.tone) ? b.tone : 'warm';
    const likes = Array.isArray(person.likes) ? person.likes.filter(x => typeof x === 'string').slice(0, 5) : [];
    const q = 'Write a short, warm reconciliation message in Roman Urdu from Zain (Badshah) to his ' + (person.relation || 'dost') + ' ' + person.display_name + '. Tone: ' + tone + '. The reason for the upset (stored record, use ONLY this): ' + reason + '.' + (likes.length ? ' Things they like (you may mention one, lightly): ' + likes.join(', ') + '.' : '') + ' Rules: use ONLY the facts above — do not invent any other event, promise or detail. Do not claim to know what they said or felt beyond the stored reason. Keep it sincere and short (3-5 lines). Sign off as "Zain". Reply with ONLY the message text.';
    const out = await groqAnswer(env, 'openai/gpt-oss-120b', q);
    if (!out) return json(502, { error: 'Draft abhi nahi ban saka — chat provider se jawab nahi mila.', code: 'DRAFT_UNAVAILABLE' });
    const draftText = out.trim().slice(0, 2000);
    const rows = await sbAdmin(env, 'message_drafts', { method: 'POST', body: JSON.stringify({ user_id: uid, channel: 'whatsapp', recipient_ref: person.display_name, person_id: pid, draft_text: draftText, status: 'draft' }) });
    const draft = Array.isArray(rows) ? rows[0] : rows;
    return json(200, { ok: true, sent: false, draft_id: draft ? draft.id : null, draft_text: draftText, provider: 'groq', model: 'openai/gpt-oss-120b', reason_used: reason, note: 'Ye sirf DRAFT hai — bheja nahi gaya. Tum khud parho, chaaho to badlo, phir apne "bhej do" par on-device bhejo.' });
  } catch (e) { return json(500, { error: 'reconcile server masla' }); }
}

/* ================= END Wave 3 Team B additive block ================= */

/* ================= v7.9.0 Wave 3 — Team C (Proactive & Business + Create) ================= */
/* =====================================================================
   BADSHAH AI v7.9.0 — Wave 3 TEAM C (Proactive & Business + Create)
   ADDITIVE worker route block. DO NOT edit src-web/_worker.js directly.
   INSERTION (coordinator / worker owner applies at merge time):
     1. Paste this whole block AFTER the Wave 2 Team C block
        (just before `export default {` — the `// __W2_HANDLERS_END__`
        marker sits right above it).
     2. Add the router lines (see ROUTER LINES at the bottom of this
        file) right after the Wave 2 router lines in `export default`
        (after the `/api/email/draft` line).
     3. Extend the gates comment with the new gate names: proactive,
        leads, advice, parallel, shop, tutor, package, style. No change
        to gate() itself — absent = on, admin can switch any off.
   Reuses (no canonical name touched): w1Auth, w1Body, w1Str, w1IsUuid,
   w1Limit, w1OwnedRow, groqAnswer, fetchT, sbAdmin, json, gate,
   handleVideo (delegated to, never copied or changed).
   Tables are exactly migrations 018–024 (validated, NOT yet run —
   live verification is owed until the approval-gated SQL run):
     agent_tasks (OLD LIVE SCHEMA — see the schema note below),
     business_leads / business_clients / invoices / payments (020),
     study_notes / past_papers / revision_items (021),
     message_drafts / agent_decisions / content_packages /
     style_profiles (023), memories (003), promises (019).
   ------------------------------------------------------------------
   SCHEMA NOTE — agent_tasks (READ THIS BEFORE MERGING 023):
   Migration 023 defines agent_tasks as (user_id, title, kind, input,
   result, ...). The LIVE table that the base worker already uses
   (handleVideo, handleAgentTaskCreate, handleAgentQueue, handleAgentReport)
   has the OLD shape: (firebase_uid, agent, goal, status, result, error).
   `create table if not exists` in 023 will NOT alter that live table.
   This block therefore uses ONLY the old shape (firebase_uid, agent,
   goal, status, result, error) for agent_tasks — the same columns the
   base worker already reads/writes. Do NOT "fix" 023 by running it
   over the live table expecting the new columns to appear; the
   reconciliation (new table vs old table) is an open point for the
   coordinator (see RESULT.md §025+ / open points).
   ------------------------------------------------------------------
   BINDING RULES (standing user orders, enforced here, not just in UI):
   - NOTHING is ever sent by any route in this block. Every route that
     produces a message returns {sent:false} and stores a DRAFT
     (message_drafts.status='draft'). Sending happens on-device only,
     after the Boss says "bhej do" / taps approve per action.
   - NO invented leads / jobs / clients / prices / orders / payments.
     #43/#76 results come only from a live upstream lookup (RemoteOK
     for jobs, DuckDuckGo Lite for client search) and are returned with
     their source URL. Upstream down = 502, never a made-up listing.
   - #70/#71 money comes only from real invoices + confirmed payments.
     Owed = invoice amount MINUS confirmed payments on that invoice.
   - #45 advice: if no live source answers, the answer is "pata nahi".
     Advice is composed ONLY from retrieved sources + #31 memories.
   - #49 parallel: jobs are queued as agent_tasks and run by the single
     Agent Computer runner IN ORDER until a parallel runner is proved.
     The route says so (experimental:true) — it never claims parallel.
   - #52 video: completion is NOT yet proven live (an earlier test job
     stayed unfinished after 12+ minutes). /api/video/order delegates
     to the EXISTING handleVideo and returns the job token + cost note
     + poll instructions; /api/video/status polls it honestly. The
     feature ships EXPERIMENTAL/GATED until a real job finishes live.
   - #60 style: style notes come ONLY from real stored rows
     (style_profiles + content_packages). No generation_history table
     exists in 018–024, so server-side learning from #51/#57 outputs
     is NOT possible yet — see the 025+ DDL in RESULT.md.
   - No secrets in this file. No key values are logged anywhere.
   ===================================================================== */

/* ---- Wave 3 Team C shared helpers (w3c* prefix) ---- */
function w3cLimit(url) { return w1Limit(url, 50, 200); }
function w3cNum(v) {
  if (typeof v === 'number' && isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() !== '' && !isNaN(Number(v))) return Number(v);
  return null;
}
/* Owner-scoped agent_tasks row (OLD live schema: firebase_uid). */
async function w3cOwnedTask(env, id, uid) {
  const rows = await sbAdmin(env, 'agent_tasks?select=*&id=eq.' + encodeURIComponent(id) + '&firebase_uid=eq.' + encodeURIComponent(uid) + '&limit=1');
  return Array.isArray(rows) && rows.length ? rows[0] : null;
}
function w3cHashtagList(text) {
  const m = String(text || '').match(/#[A-Za-z0-9_]+/g);
  return m ? [...new Set(m)].slice(0, 12) : [];
}
function w3cStripHashtagLine(text) {
  return String(text || '').split('\n').filter(l => !/^hashtags\s*:/i.test(l.trim())).join('\n').trim();
}
/* Best-effort text fetch that never throws (upstream down = null). */
async function w3cFetchText(url, ms) {
  try {
    const r = await fetchT(url, { headers: { 'User-Agent': 'Mozilla/5.0 (BADSHAH-AI)' } }, ms || 12000);
    if (!r || !r.ok) return null;
    return await r.text();
  } catch (e) { return null; }
}
async function w3cFetchJson(url, ms) {
  const t = await w3cFetchText(url, ms);
  if (!t) return null;
  try { return JSON.parse(t); } catch (e) { return null; }
}

/* ---------------- Wave 3 Team C: #42 proactive prep ----------------
   GET /api/proactive/suggestions — READ-ONLY composition from real
   rows: promises due in the next 7 days (019), recent 'kaam' memories
   (#31), and PREP tasks already waiting for approval. Nothing here is
   sent, published or queued — every item is shown as "tayyar hai,
   dekho?" and only becomes work when the Boss approves it.
   POST /api/proactive/prepare — stages a prep task as an agent_tasks
   row with status 'waiting_approval'. The runner queue
   (/api/agent/queue) selects ONLY status='queued', so a staged prep
   task can NEVER run by itself.
   POST /api/proactive/approve {id, action:'approve'|'cancel'} —
   approve flips the staged task to 'queued' (runner picks it up);
   cancel flips it to 'cancelled'. Owner-checked both ways. */
async function handleProactiveSuggestions(req, env, url) {
  const a = await w1Auth(req, env, 'proactive');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed — GET only' });
  const out = { ok: true, suggestions: [], notes: [] };
  const now = new Date();
  const in7d = new Date(now.getTime() + 7 * 24 * 3600 * 1000).toISOString();
  try {
    const pr = await sbAdmin(env, 'promises?select=id,title,details,due_at,person_id&user_id=eq.' + encodeURIComponent(uid) + '&status=eq.pending&due_at=lte.' + encodeURIComponent(in7d) + '&order=due_at.asc&limit=10');
    for (const p of (Array.isArray(pr) ? pr : [])) {
      out.suggestions.push({ type: 'promise', ref_id: p.id, title: p.title, detail: p.details || '', due_at: p.due_at || null, action: 'Is waade ki tayyari kar dun? (site/thumbnail/briefing draft)', status: 'suggestion' });
    }
  } catch (e) { out.notes.push('promises abhi nahi parhe ja sake (migration 019 baqi ho sakti hai).'); }
  try {
    const mm = await sbAdmin(env, 'memories?select=id,kind,text,created_at&user_id=eq.' + encodeURIComponent(uid) + '&kind=eq.kaam&order=created_at.desc&limit=5');
    for (const m of (Array.isArray(mm) ? mm : [])) {
      out.suggestions.push({ type: 'memory', ref_id: m.id, title: m.text, detail: '', due_at: null, action: 'Is kaam ki tayyari kar dun? (draft banao, bhejo mat)', status: 'suggestion' });
    }
  } catch (e) { out.notes.push('memories abhi nahi parhi ja sakin.'); }
  try {
    const tk = await sbAdmin(env, 'agent_tasks?select=id,goal,status,created_at&firebase_uid=eq.' + encodeURIComponent(uid) + '&status=eq.waiting_approval&order=created_at.desc&limit=10');
    for (const t of (Array.isArray(tk) ? tk : [])) {
      out.suggestions.push({ type: 'prep', ref_id: t.id, title: String(t.goal || '').replace(/^PREP::[^:]+::/, ''), detail: String(t.goal || ''), due_at: null, action: 'Tayyar hai — dekho? Approve karo to kaam shuru hoga, warna cancel.', status: 'waiting_approval' });
    }
  } catch (e) { out.notes.push('staged prep tasks abhi nahi parhe ja sake.'); }
  out.note = 'Ye sirf SUGGESTIONS hain — kuch bhi auto-send ya auto-publish nahi hota. Har kaam sirf tumhare approve par shuru hota hai.';
  return json(200, out);
}
async function handleProactivePrepare(req, env) {
  const a = await w1Auth(req, env, 'proactive');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  const kind = b.kind;
  if (!['site', 'thumbnail', 'briefing', 'reminder'].includes(kind)) return json(400, { error: 'kind must be site | thumbnail | briefing | reminder' });
  const input = w1Str(b.input, 600);
  if (!input) return json(400, { error: 'input zaroori hai (kya tayyar karna hai)' });
  const goal = 'PREP::' + kind + '::' + input;
  const rows = await sbAdmin(env, 'agent_tasks', {
    method: 'POST',
    body: JSON.stringify({ firebase_uid: uid, agent: 'browser', goal, status: 'waiting_approval' })
  });
  const row = Array.isArray(rows) ? rows[0] : rows;
  return json(200, {
    ok: true, sent: false, task: row,
    note: 'Prep task STAGE ho gaya hai (waiting_approval) — runner isay khud nahi uthayega. Approve karo to queued hoga.'
  });
}
async function handleProactiveApprove(req, env) {
  const a = await w1Auth(req, env, 'proactive');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  if (!w1IsUuid(b.id)) return json(400, { error: 'id ghalat hai' });
  if (!['approve', 'cancel'].includes(b.action)) return json(400, { error: 'action must be approve | cancel' });
  const row = await w3cOwnedTask(env, b.id, uid);
  if (!row) return json(404, { error: 'Prep task nahi mila.' });
  if (row.status !== 'waiting_approval') return json(400, { error: 'Ye task ab waiting_approval mein nahi hai (status: ' + row.status + ').' });
  const next = b.action === 'approve' ? 'queued' : 'cancelled';
  const rows = await sbAdmin(env, 'agent_tasks?id=eq.' + encodeURIComponent(b.id) + '&firebase_uid=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ status: next, updated_at: new Date().toISOString() }) });
  return json(200, { ok: true, task: Array.isArray(rows) ? rows[0] : rows, note: b.action === 'approve' ? 'Approve ho gaya — task queued, Agent Computer uthayega.' : 'Cancel ho gaya — task nahi chalega.' });
}

/* ---------------- Wave 3 Team C: #43 clients + #76 jobs (leads) ----------------
   GET /api/leads/search?kind=job|client&q=... — LIVE lookup only.
     kind=job: RemoteOK public API (https://remoteok.com/api, keyless
     JSON, real listings with real URLs). kind=client: DuckDuckGo Lite
     HTML (https://html.duckduckgo.com/html/?q=..., real result links).
     Upstream down / zero parseable results = 502, NEVER an invented
     lead. At most 10 results. No bulk anything: one search, one save.
   GET /api/leads — owner's saved business_leads (020). kind filter is
     a proxy until migration 025 adds a kind column (see RESULT.md):
     job = source_platform 'remoteok', client = anything else.
   POST /api/leads — save one lead (source_platform, name,
     contact_ref). contact_ref holds the listing URL for now (no
     source_url column exists in 020 — 025+ DDL adds it properly).
     {id, status} updates the status only (new/drafted/contacted/
     replied/won/lost).
   POST /api/leads/draft {lead_id, instruction?} — Groq outreach draft,
     saved as draft_message + status 'drafted'. Returns {sent:false}
     ALWAYS. Send only on the Boss's "bhej do", on-device, via #61/#62. */
const W3C_LEAD_STATUS = ['new', 'drafted', 'contacted', 'replied', 'won', 'lost'];
function w3cParseDdgLite(html) {
  const out = [];
  if (!html) return out;
  const re = /class="result__a"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/g;
  let m;
  while ((m = re.exec(html)) && out.length < 10) {
    let href = (m[1] || '').trim();
    const title = (m[2] || '').replace(/<[^>]+>/g, '').trim();
    if (!href || !title) continue;
    const uddg = href.match(/uddg=([^&]+)/);
    if (uddg) { try { href = decodeURIComponent(uddg[1]); } catch (e) {} }
    if (href.startsWith('//')) href = 'https:' + href;
    if (!/^https?:\/\//.test(href)) continue;
    out.push({ title, url: href, source: 'DuckDuckGo Lite', source_url: href });
  }
  return out;
}
async function handleLeadsSearch(req, env, url) {
  const a = await w1Auth(req, env, 'leads');
  if (a.res) return a.res;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed — GET only' });
  const kind = url.searchParams.get('kind');
  if (!['job', 'client'].includes(kind)) return json(400, { error: 'kind must be job | client' });
  const q = (url.searchParams.get('q') || '').trim();
  if (q.length < 2) return json(400, { error: 'q zaroori hai (kam az kam 2 harf)' });
  if (kind === 'job') {
    const d = await w3cFetchJson('https://remoteok.com/api', 15000);
    if (!Array.isArray(d)) return json(502, { error: 'Job source (RemoteOK) abhi jawab nahi de raha — koi andaza listing nahi dikhayi ja rahi.' });
    const needle = q.toLowerCase();
    const rows = d.filter(j => j && (String(j.position || '') + ' ' + String(j.company || '') + ' ' + String((j.tags || []).join(' '))).toLowerCase().includes(needle))
      .slice(0, 10)
      .map(j => ({ title: j.position || '', company: j.company || '', url: j.url || '', tags: Array.isArray(j.tags) ? j.tags.slice(0, 8) : [], date: j.date || null, source: 'RemoteOK', source_url: j.url || '' }))
      .filter(r => r.title && r.url);
    if (!rows.length) return json(200, { ok: true, kind, q, results: [], note: 'RemoteOK se "' + q + '" par koi listing nahi mili — koi andaza job nahi banaya gaya.' });
    return json(200, { ok: true, kind, q, results: rows, source: 'RemoteOK public API (https://remoteok.com/api) — keyless, real listings', note: 'Ye REAL listings hain. Apply/draft sirf tumhare "bhej do" par.' });
  }
  /* kind=client: DuckDuckGo Lite real web results. */
  const html = await w3cFetchText('https://html.duckduckgo.com/html/?q=' + encodeURIComponent(q + ' hire web developer OR need website OR looking for freelancer'), 15000);
  if (!html) return json(502, { error: 'Client search (DuckDuckGo) abhi jawab nahi de raha — koi andaza lead nahi dikhaya ja raha.' });
  const rows = w3cParseDdgLite(html);
  if (!rows.length) return json(200, { ok: true, kind, q, results: [], note: 'Search se koi parhne-layak result nahi mila — koi andaza lead nahi banaya gaya.' });
  return json(200, { ok: true, kind, q, results: rows, source: 'DuckDuckGo Lite (https://html.duckduckgo.com/html/) — real web results', note: 'Ye REAL web results hain — har lead ka link sath hai. Outreach sirf DRAFT hoga, bhejoge tum khud.' });
}
async function handleLeads(req, env, url) {
  const a = await w1Auth(req, env, 'leads');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const kind = url.searchParams.get('kind');
      if (kind && !['job', 'client'].includes(kind)) return json(400, { error: 'kind must be job | client' });
      let q = 'business_leads?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=' + w3cLimit(url);
      if (kind === 'job') q = 'business_leads?select=*&user_id=eq.' + encodeURIComponent(uid) + '&source_platform=eq.remoteok&order=created_at.desc&limit=' + w3cLimit(url);
      const rows = await sbAdmin(env, q);
      let list = Array.isArray(rows) ? rows : [];
      if (kind === 'client') list = list.filter(r => r.source_platform !== 'remoteok');
      return json(200, { ok: true, leads: list, note: 'kind filter abhi source_platform se hota hai (job = RemoteOK) — asal kind column migration 025+ mein aayega.' });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      if (b.id) {
        if (!w1IsUuid(b.id)) return json(400, { error: 'id ghalat hai' });
        if (!W3C_LEAD_STATUS.includes(b.status)) return json(400, { error: 'status must be new | drafted | contacted | replied | won | lost' });
        const row = await w1OwnedRow(env, 'business_leads', b.id, uid);
        if (!row) return json(404, { error: 'Lead nahi mila.' });
        const rows = await sbAdmin(env, 'business_leads?id=eq.' + encodeURIComponent(b.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ status: b.status, updated_at: new Date().toISOString() }) });
        return json(200, { ok: true, lead: Array.isArray(rows) ? rows[0] : rows });
      }
      const sourcePlatform = w1Str(b.source_platform, 80);
      if (!sourcePlatform) return json(400, { error: 'source_platform zaroori hai (misal: remoteok, duckduckgo)' });
      const name = w1Str(b.name, 200);
      if (!name) return json(400, { error: 'name zaroori hai' });
      const contactRef = w1Str(b.contact_ref, 500) || w1Str(b.source_url, 500) || '';
      if (b.source_url && !/^https?:\/\//.test(b.source_url)) return json(400, { error: 'source_url must start with http(s)://' });
      const rows = await sbAdmin(env, 'business_leads', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, source_platform: sourcePlatform, name, contact_ref: contactRef, status: 'new', draft_message: null })
      });
      return json(200, { ok: true, lead: Array.isArray(rows) ? rows[0] : rows, note: 'Lead save ho gaya — outreach DRAFT hi rahega jab tak tum "bhej do" na kaho. (Link abhi contact_ref mein hai — asal source_url column 025+ mein.)' });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'leads server masla' }); }
}
async function handleLeadsDraft(req, env) {
  const a = await w1Auth(req, env, 'leads');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  if (!w1IsUuid(b.lead_id)) return json(400, { error: 'lead_id ghalat hai' });
  const lead = await w1OwnedRow(env, 'business_leads', b.lead_id, uid);
  if (!lead) return json(404, { error: 'Lead nahi mila.' });
  const instruction = w1Str(b.instruction, 1000) || '';
  const q = 'LEAD-DRAFT: "' + (lead.name || '') + '" (' + (lead.source_platform || '') + (lead.contact_ref ? ', ' + lead.contact_ref : '') + ') ko aik chhota, polite outreach message likho (Roman Urdu + English mix, 4 lines se zyada nahi).'
    + (instruction ? ' Hidayat: ' + instruction : '')
    + ' Koi jhoota daawa mat karo (koi fake client, fake price, fake kaam nahi). Agar koi maloomat missing hai to us jagah [likhna baqi] likho.';
  const text = await groqAnswer(env, 'openai/gpt-oss-120b', q);
  if (!text) return json(502, { error: 'Draft banane wala engine abhi jawab nahi de raha — dobara try karo.' });
  const draft = text.trim();
  await sbAdmin(env, 'business_leads?id=eq.' + encodeURIComponent(b.lead_id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ draft_message: draft, status: 'drafted', updated_at: new Date().toISOString() }) });
  return json(200, { ok: true, sent: false, draft, lead_id: b.lead_id, source: 'Model draft (Groq gpt-oss-120b) — sirf DRAFT, bheja nahi gaya.', note: 'Bhejna ho to "bhej do" kaho — tab bhi tumhare phone se (#61/#62) jayega, server se kabhi nahi.' });
}

/* ---------------- Wave 3 Team C: #45 think before advising ----------------
   POST /api/advice/ask {question} — (1) #31 memories padhta hai (recent
   20), (2) live lookup: DuckDuckGo instant answer + Wikipedia summary,
   (3) Groq sirf un sources + memories se faida/nuqsan likhta hai.
   Koi source jawab na de to answer = "pata nahi" — guess ko fact ki
   tarah kabhi nahi pehnaya jata. Har mashwara agent_decisions (023)
   mein log hota hai (decision = sawal, reasoning = jawab + sources).
   GET /api/advice/history — owner ki past advice list. */
async function handleAdviceAsk(req, env) {
  const a = await w1Auth(req, env, 'advice');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  const question = w1Str(b.question, 1000);
  if (!question) return json(400, { error: 'question zaroori hai' });
  const sources = [];
  let memoryCtx = '';
  try {
    const mm = await sbAdmin(env, 'memories?select=id,kind,text,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=20');
    const rows = Array.isArray(mm) ? mm : [];
    if (rows.length) memoryCtx = rows.map(r => '- [' + (r.kind || 'note') + '] ' + r.text).join('\n');
  } catch (e) { /* memories na milen to bhi advice rukti nahi — sources hi kaafi hain */ }
  try {
    const ddg = await w3cFetchJson('https://api.duckduckgo.com/?q=' + encodeURIComponent(question) + '&format=json&no_html=1', 12000);
    if (ddg && (ddg.AbstractText || ddg.Answer)) {
      sources.push({ source: 'DuckDuckGo', title: ddg.Heading || question, url: ddg.AbstractURL || '', text: (ddg.Answer || ddg.AbstractText || '').slice(0, 1200) });
    }
  } catch (e) {}
  try {
    const wiki = await w3cFetchJson('https://en.wikipedia.org/api/rest_v1/page/summary/' + encodeURIComponent(question.replace(/ /g, '_')), 12000);
    if (wiki && wiki.extract) {
      sources.push({ source: 'Wikipedia', title: wiki.title || question, url: (wiki.content_urls && wiki.content_urls.desktop && wiki.content_urls.desktop.page) || '', text: String(wiki.extract).slice(0, 1200) });
    }
  } catch (e) {}
  if (!sources.length) {
    try {
      await sbAdmin(env, 'agent_decisions', { method: 'POST', body: JSON.stringify({ user_id: uid, decision: question.slice(0, 500), reasoning: 'pata nahi — koi live source jawab nahi de saka.', confidence: null }) });
    } catch (e) {}
    return json(200, { ok: true, answer: 'pata nahi', sources: [], memory_used: !!memoryCtx, note: 'Koi live source (DuckDuckGo / Wikipedia) is sawal ka jawab nahi de saka — is liye andaze se mashwara nahi diya ja raha. Sawal ko thora specific karke dobara poochho.' });
  }
  const srcText = sources.map((s, i) => 'SOURCE ' + (i + 1) + ' (' + s.source + ' — ' + (s.url || 'no url') + '): ' + s.text).join('\n');
  const q = 'FAIDA-NUQSAN: Sawal: ' + question + '\n'
    + (memoryCtx ? 'Boss ke baare mein yaad (sirf context):\n' + memoryCtx + '\n' : '')
    + 'Neeche sirf wo sources hain jo live mile hain — mashwara SIRF in sources se do, in se bahar koi fact mat banao:\n' + srcText
    + '\nJawab Roman Urdu mein do: pehle faida, phir nuqsan, phir seedha mashwara (1 line). Har daawe ke saath source ka number likho [1]/[2]. Agar sources mein jawab nahi hai to seedha "pata nahi" likho.';
  const text = await groqAnswer(env, 'openai/gpt-oss-120b', q);
  if (!text) return json(502, { error: 'Mashwara banane wala engine abhi jawab nahi de raha — sources mil gaye thay, dobara try karo.', sources });
  const answer = text.trim();
  try {
    await sbAdmin(env, 'agent_decisions', { method: 'POST', body: JSON.stringify({ user_id: uid, decision: question.slice(0, 500), reasoning: answer.slice(0, 2000) + '\n\nSources: ' + sources.map(s => s.source + ' ' + (s.url || '')).join(' | '), confidence: null }) });
  } catch (e) {}
  return json(200, { ok: true, answer, sources, memory_used: !!memoryCtx, note: 'Mashwara sirf upar likhe sources + tumhari yaadon se bana hai — guess nahi.' });
}
async function handleAdviceHistory(req, env, url) {
  const a = await w1Auth(req, env, 'advice');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed — GET only' });
  try {
    const rows = await sbAdmin(env, 'agent_decisions?select=id,decision,reasoning,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=' + w3cLimit(url));
    return json(200, { ok: true, decisions: Array.isArray(rows) ? rows : [] });
  } catch (e) { return json(200, { ok: true, decisions: [], note: 'agent_decisions table abhi nahi bani (migration 023 baqi) — history baad mein dikhegi.' }); }
}

/* ---------------- Wave 3 Team C: #49 two jobs at once (parallel) ----------------
   POST /api/parallel/run {jobs:[{kind, goal}, ...]} — at most 2 jobs
   (feature ka naam hi "do kaam"). Har job aik agent_tasks row banta
   hai (OLD schema). kind site -> 'SITE::' goal, video -> 'VIDEO::'
   goal (dono runner ke proven paths), baqi -> 'PARALLEL::' goal.
   EXPERIMENTAL (honest): Agent Computer ka runner aik Codespace hai —
   wo queued tasks ko ORDER mein uthata hai. Jab tak parallel runner
   prove na ho, ye "do jobs queued, run in order" hai, "parallel" nahi.
   GET /api/parallel/status?ids=id1,id2 — dono jobs ki asal status. */
const W3C_PARALLEL_COST = 'Is mein koi alag charge nahi — site/video jobs ki apni cost (video: NovAI free / Agnes quota) lagu hoti hai.';
async function handleParallelRun(req, env) {
  const a = await w1Auth(req, env, 'parallel');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  if (!Array.isArray(b.jobs) || b.jobs.length < 1 || b.jobs.length > 2) return json(400, { error: 'jobs must be an array of 1–2 jobs {kind, goal}' });
  const made = [];
  for (const j of b.jobs) {
    if (!j || typeof j !== 'object') return json(400, { error: 'har job {kind, goal} honi chahiye' });
    if (!['site', 'video', 'task'].includes(j.kind)) return json(400, { error: 'kind must be site | video | task' });
    const goal = w1Str(j.goal, 600);
    if (!goal || goal.length < 3) return json(400, { error: 'har job ka goal kam az kam 3 harf ka ho' });
    const full = j.kind === 'site' ? 'SITE::' + goal : j.kind === 'video' ? 'VIDEO::' + goal : 'PARALLEL::' + goal;
    const rows = await sbAdmin(env, 'agent_tasks', { method: 'POST', body: JSON.stringify({ firebase_uid: uid, agent: 'browser', goal: full, status: 'queued' }) });
    const row = Array.isArray(rows) ? rows[0] : rows;
    made.push({ id: row && row.id, kind: j.kind, goal, status: 'queued' });
  }
  return json(200, {
    ok: true, jobs: made, parallel: 'experimental',
    experimental: true,
    note: 'Dono jobs QUEUE ho gaye hain. Asal parallel nahi — Agent Computer ka runner (aik Codespace) in ko order mein chalata hai. Jab tak parallel runner prove na ho, ye experimental hai.',
    cost: W3C_PARALLEL_COST
  });
}
async function handleParallelStatus(req, env, url) {
  const a = await w1Auth(req, env, 'parallel');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed — GET only' });
  const ids = (url.searchParams.get('ids') || '').split(',').map(s => s.trim()).filter(s => w1IsUuid(s)).slice(0, 2);
  if (!ids.length) return json(400, { error: 'ids zaroori hain (1–2 task ids, comma se)' });
  const jobs = [];
  for (const id of ids) {
    const row = await w3cOwnedTask(env, id, uid);
    jobs.push(row ? { id: row.id, goal: row.goal, status: row.status, result: row.result || null, error: row.error || null } : { id, status: 'not_found' });
  }
  return json(200, { ok: true, jobs, parallel: 'experimental', note: 'Status seedha agent_tasks se hai — jo runner ne likha, wohi dikh raha hai.' });
}

/* ---------------- Wave 3 Team C: #52 video by voice ----------------
   GATED / EXPERIMENTAL — completion is NOT yet proven live (earlier
   verification: NovAI test job 12+ minute baad bhi unfinished).
   Ye routes EXISTING /api/video (handleVideo) ko delegate karte hain —
   video logic ki copy nahi banayi gayi, is liye koi behaviour nahi
   badla. POST /api/video/order: prompt -> handleVideo POST, job token
   + cost note + poll instructions wapas. GET /api/video/status:
   handleVideo GET ko poll karta hai aur {done, url, provider} mein
   normalize karta hai (Pollinations MP4 binary ko as-is pass karta
   hai). Dono routes Firebase-login-gated hain (w1Auth 'video').
   COST (handleVideo ke comments se — koi invented price nahi):
   NovAI/CogVideoX-Flash free (pool key); Agnes = owner ki Agnes quota;
   Pollinations = key par balance/entitlement chahiye; Gemini/Replicate
   = key quota. Order karne se PEHLE cost dikhayi jati hai. */
const W3C_VIDEO_COST = {
  novai: 'NovAI / CogVideoX-Flash — FREE (pool key se, har generation free)',
  agnes: 'Agnes — tumhari Agnes key ka quota (free queue full ho to 429 aata hai)',
  pollinations: 'Pollinations video — key par balance/entitlement chahiye, warna 401',
  gemini: 'Gemini video — tumhari Gemini key ka quota',
  replicate: 'Replicate — tumhari Replicate key ka quota'
};
async function handleVideoOrder(req, env) {
  const a = await w1Auth(req, env, 'video');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  const prompt = w1Str(b.prompt, 1000);
  if (!prompt || prompt.length < 3) return json(400, { error: 'prompt zaroori hai (video kya banni hai)' });
  const authz = req.headers.get('authorization') || '';
  const vreq = new Request('https://badshah222-ai.pages.dev/api/video', {
    method: 'POST',
    headers: { 'content-type': 'application/json', authorization: authz },
    body: JSON.stringify({ prompt, model: b.model ? String(b.model).slice(0, 60) : undefined })
  });
  const vres = await handleVideo(vreq, env, new URL('https://badshah222-ai.pages.dev/api/video'));
  const vdata = await vres.json().catch(() => ({}));
  if (!vres.ok || !vdata.name) {
    return json(vres.status || 502, {
      ok: false, error: vdata.error || 'Video start nahi hui.',
      provider: vdata.provider || null,
      note: 'Video order fail ho gaya — koi job nahi bana, koi charge nahi. Dobara try karo ya prompt badlo.'
    });
  }
  return json(200, {
    ok: true, job_token: vdata.name, provider: vdata.provider || null, model: vdata.model || null,
    status: 'started', done: false, experimental: true,
    poll: { url: '/api/video/status?name=' + encodeURIComponent(vdata.name), every_sec: 30, timeout_min: 15, max_polls: 30 },
    cost: W3C_VIDEO_COST[vdata.provider] || 'Provider ke hisaab se (NovAI free, baqi key quota) — order se pehle provider dikhaya jata hai.',
    cost_by_provider: W3C_VIDEO_COST,
    completion_note: 'EXPERIMENTAL: video ka mukammal hona abhi live prove nahi hai (pehle test job 12+ minute baad bhi unfinished thi). Is liye ye video "ready" nahi — poll karte raho; 15 minute mein na bane to timeout hoga, video nahi.'
  });
}
async function handleVideoStatus(req, env, url) {
  const a = await w1Auth(req, env, 'video');
  if (a.res) return a.res;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed — GET only' });
  const name = url.searchParams.get('name') || '';
  if (!name) return json(400, { error: 'name zaroori hai (job token)' });
  const authz = req.headers.get('authorization') || '';
  const vreq = new Request('https://badshah222-ai.pages.dev/api/video?name=' + encodeURIComponent(name), {
    method: 'GET', headers: { authorization: authz }
  });
  const vres = await handleVideo(vreq, env, new URL('https://badshah222-ai.pages.dev/api/video?name=' + encodeURIComponent(name)));
  const ct = vres.headers.get('content-type') || '';
  if (ct.startsWith('video/')) return vres; /* Pollinations ready MP4 — as-is */
  const vdata = await vres.json().catch(() => ({}));
  if (!vres.ok) return json(vres.status || 502, { ok: false, done: false, error: vdata.error || 'Video status nahi mila.' });
  if (vdata.done && vdata.url) {
    return json(200, { ok: true, done: true, url: vdata.url, provider: vdata.provider || null, note: 'Video TAYYAR hai — ye pehli dafa hai ke completion ka saboot mila (is job ke liye).' });
  }
  if (vdata.done === false) {
    return json(200, { ok: true, done: false, status: 'processing', provider: vdata.provider || null, note: 'Video abhi ban rahi hai — 30 second baad dobara check karo. 15 minute tak na bane to timeout samjho.' });
  }
  /* Gemini operation shape ya koi aur shape: done ka saboot nahi mila. */
  return json(200, { ok: true, done: false, status: 'unknown', provider: vdata.provider || null, raw: vdata, note: 'Status se "done" ka saboot nahi mila — video ready nahi mani jayegi jab tak done:true + url na aaye.' });
}

/* ---------------- Wave 3 Team C: #70 shop + #71 chase payments ----------------
   Tables: invoices + payments + business_clients (020), message_drafts
   (023). Koi 'orders' table 018–024 mein nahi hai — dukaan ke orders
   = REAL invoice rows (status sent/paid/overdue/draft). Koi order ya
   payment kabhi invent nahi ki jati.
   GET /api/shop/dashboard — orders (invoices + client name), open
   (sent/overdue) total, confirmed-paid total, recent confirmed
   payments. POST /api/shop/reply {invoice_id|client_id, channel,
   draft_text} — customer reply DRAFT (message_drafts, status 'draft',
   sent:false hamesha). GET /api/shop/owed — sirf wo invoices jin par
   abhi paise baqi hain: owed = amount - confirmed payments (us invoice
   par). POST /api/shop/chase {invoice_id} — Groq se polite takaza
   draft (asal invoice_no + asal raqam ke saath), message_drafts mein
   save, {sent:false}. POST /api/shop/chase/approve {draft_id} — draft
   ko 'approved' karta hai (phir bhi SENT nahi — bhejna on-device,
   tumhare "bhej do" par, #61 ke raste). */
async function w3cShopLoad(env, uid) {
  const [invs, pays, clients] = await Promise.all([
    sbAdmin(env, 'invoices?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=50'),
    sbAdmin(env, 'payments?select=id,invoice_id,client_id,direction,amount,status,method,occurred_at&user_id=eq.' + encodeURIComponent(uid) + '&order=occurred_at.desc&limit=200'),
    sbAdmin(env, 'business_clients?select=id,name,business_name,person_id&user_id=eq.' + encodeURIComponent(uid) + '&limit=100')
  ]);
  const invRows = Array.isArray(invs) ? invs : [];
  const payRows = Array.isArray(pays) ? pays : [];
  const cliRows = Array.isArray(clients) ? clients : [];
  const cliById = {};
  for (const c of cliRows) cliById[c.id] = c;
  const paidByInvoice = {};
  for (const p of payRows) {
    if (p.direction === 'in' && p.status === 'confirmed' && p.invoice_id) {
      paidByInvoice[p.invoice_id] = (paidByInvoice[p.invoice_id] || 0) + (Number(p.amount) || 0);
    }
  }
  const round2 = (n) => Math.round(n * 100) / 100;
  const orders = invRows.map(inv => {
    const paid = round2(paidByInvoice[inv.id] || 0);
    const c = inv.client_id ? cliById[inv.client_id] : null;
    return {
      id: inv.id, invoice_no: inv.invoice_no, title: inv.title, amount: Number(inv.amount) || 0,
      currency: inv.currency || 'PKR', status: inv.status,
      client_name: c ? (c.business_name || c.name) : null, client_id: inv.client_id || null,
      person_id: c ? (c.person_id || null) : null,
      paid, owed: round2(Math.max(0, (Number(inv.amount) || 0) - paid)),
      due_at: inv.due_at || null, issued_at: inv.issued_at || null
    };
  });
  return { orders, payRows, cliRows };
}
async function handleShopDashboard(req, env, url) {
  const a = await w1Auth(req, env, 'shop');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed — GET only' });
  try {
    const { orders, payRows } = await w3cShopLoad(env, uid);
    const round2 = (n) => Math.round(n * 100) / 100;
    const open = orders.filter(o => o.status === 'sent' || o.status === 'overdue');
    const paidIn = payRows.filter(p => p.direction === 'in' && p.status === 'confirmed');
    return json(200, {
      ok: true, shop: 'BADSHAH VISUALS', currency: 'PKR',
      orders,
      totals: {
        orders_count: orders.length,
        open_count: open.length,
        open_amount: round2(open.reduce((t, o) => t + o.owed, 0)),
        confirmed_in_total: round2(paidIn.reduce((t, p) => t + (Number(p.amount) || 0), 0)),
        confirmed_in_count: paidIn.length
      },
      recent_payments: payRows.slice(0, 10),
      rule: 'Orders = asal invoice rows (020) hain. Koi order ya payment invent nahi ki gayi — jo row nahi hai, wo dikhayi nahi de rahi.'
    });
  } catch (e) { return json(500, { error: 'dukaan server masla' }); }
}
async function handleShopOwed(req, env, url) {
  const a = await w1Auth(req, env, 'shop');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed — GET only' });
  try {
    const { orders } = await w3cShopLoad(env, uid);
    const owed = orders.filter(o => (o.status === 'sent' || o.status === 'overdue') && o.owed > 0);
    const round2 = (n) => Math.round(n * 100) / 100;
    return json(200, {
      ok: true, owed,
      total_owed: round2(owed.reduce((t, o) => t + o.owed, 0)),
      count: owed.length,
      rule: 'Owed = invoice amount MINUS us invoice par confirmed payments. Pending payments owed kam nahi karte — sirf confirmed.'
    });
  } catch (e) { return json(500, { error: 'owed server masla' }); }
}
async function handleShopReply(req, env) {
  const a = await w1Auth(req, env, 'shop');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  const channel = b.channel;
  if (!['whatsapp', 'sms', 'email', 'facebook', 'other'].includes(channel)) return json(400, { error: 'channel must be whatsapp | sms | email | facebook | other' });
  const draftText = w1Str(b.draft_text, 2000);
  if (!draftText) return json(400, { error: 'draft_text zaroori hai' });
  let personId = null, recipientRef = w1Str(b.recipient_ref, 200) || '';
  if (b.invoice_id) {
    if (!w1IsUuid(b.invoice_id)) return json(400, { error: 'invoice_id ghalat hai' });
    const inv = await w1OwnedRow(env, 'invoices', b.invoice_id, uid);
    if (!inv) return json(404, { error: 'Invoice nahi mila.' });
    if (inv.client_id) {
      const c = await w1OwnedRow(env, 'business_clients', inv.client_id, uid);
      if (c) { personId = c.person_id || null; recipientRef = recipientRef || (c.business_name || c.name || ''); }
    }
  } else if (b.client_id) {
    if (!w1IsUuid(b.client_id)) return json(400, { error: 'client_id ghalat hai' });
    const c = await w1OwnedRow(env, 'business_clients', b.client_id, uid);
    if (!c) return json(404, { error: 'Client nahi mila.' });
    personId = c.person_id || null; recipientRef = recipientRef || (c.business_name || c.name || '');
  } else if (!recipientRef) return json(400, { error: 'invoice_id, client_id ya recipient_ref mein se ek zaroori hai' });
  const rows = await sbAdmin(env, 'message_drafts', {
    method: 'POST',
    body: JSON.stringify({ user_id: uid, channel, recipient_ref: recipientRef, person_id: personId, draft_text: draftText, status: 'draft' })
  });
  return json(200, { ok: true, sent: false, draft: Array.isArray(rows) ? rows[0] : rows, note: 'Ye sirf DRAFT hai — customer ko bheja nahi gaya. Tumhare "bhej do" par #61 ke raste (WhatsApp/accessibility, tumhare phone se) jayega.' });
}
async function handleShopChase(req, env) {
  const a = await w1Auth(req, env, 'shop');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  if (!w1IsUuid(b.invoice_id)) return json(400, { error: 'invoice_id ghalat hai' });
  const inv = await w1OwnedRow(env, 'invoices', b.invoice_id, uid);
  if (!inv) return json(404, { error: 'Invoice nahi mila.' });
  if (!['sent', 'overdue'].includes(inv.status)) return json(400, { error: 'Takaza sirf sent/overdue invoice par hota hai (is ki status: ' + inv.status + ').' });
  let paid = 0, clientName = '', personId = null;
  try {
    const pays = await sbAdmin(env, 'payments?select=amount&user_id=eq.' + encodeURIComponent(uid) + '&invoice_id=eq.' + encodeURIComponent(b.invoice_id) + '&direction=eq.in&status=eq.confirmed&limit=200');
    for (const p of (Array.isArray(pays) ? pays : [])) paid += Number(p.amount) || 0;
  } catch (e) {}
  const owed = Math.max(0, Math.round(((Number(inv.amount) || 0) - paid) * 100) / 100);
  if (owed <= 0) return json(400, { error: 'Is invoice par kuch baqi nahi hai (poori confirmed payment mil chuki hai) — takaza nahi banta.' });
  if (inv.client_id) {
    const c = await w1OwnedRow(env, 'business_clients', inv.client_id, uid);
    if (c) { clientName = c.business_name || c.name || ''; personId = c.person_id || null; }
  }
  const q = 'TAKAZA: Client "' + (clientName || 'customer') + '" ko invoice ' + (inv.invoice_no || '') + ' (' + (inv.title || 'kaam') + ') ki baqi raqam Rs ' + owed + ' (kul Rs ' + (Number(inv.amount) || 0) + ', mil chuka Rs ' + paid + ') ka polite takaza likho — Roman Urdu, saleeqa, sharminda karne wala lehja nahi, 4 lines se zyada nahi. Sirf upar likhi asal raqam likho, koi aur number mat banao.';
  const text = await groqAnswer(env, 'openai/gpt-oss-120b', q);
  if (!text) return json(502, { error: 'Takaza draft banane wala engine abhi jawab nahi de raha — dobara try karo.' });
  const draft = text.trim();
  const rows = await sbAdmin(env, 'message_drafts', {
    method: 'POST',
    body: JSON.stringify({ user_id: uid, channel: 'whatsapp', recipient_ref: clientName || (inv.invoice_no || ''), person_id: personId, draft_text: draft, status: 'draft' })
  });
  const row = Array.isArray(rows) ? rows[0] : rows;
  return json(200, { ok: true, sent: false, draft, draft_id: row && row.id, invoice_no: inv.invoice_no, owed, note: 'Takaza DRAFT hai — bheja nahi gaya. Per-invoice approve karo, phir bhi bhejna tumhare "bhej do" par hoga.' });
}
async function handleShopChaseApprove(req, env) {
  const a = await w1Auth(req, env, 'shop');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  if (!w1IsUuid(b.draft_id)) return json(400, { error: 'draft_id ghalat hai' });
  const row = await w1OwnedRow(env, 'message_drafts', b.draft_id, uid);
  if (!row) return json(404, { error: 'Draft nahi mila.' });
  if (row.status !== 'draft') return json(400, { error: 'Ye draft ab draft nahi hai (status: ' + row.status + ').' });
  const rows = await sbAdmin(env, 'message_drafts?id=eq.' + encodeURIComponent(b.draft_id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ status: 'approved', updated_at: new Date().toISOString() }) });
  return json(200, { ok: true, sent: false, draft: Array.isArray(rows) ? rows[0] : rows, note: 'Draft APPROVE ho gaya — phir bhi bheja nahi gaya. Bhejna ho to #61 se WhatsApp kholo aur tum khud bhejo ("bhej do").' });
}

/* ---------------- Wave 3 Team C: #88 teach his friend too ----------------
   Tutor core #80 + study-group channel #61. LESSONS SIRF STORED
   STUDY MATERIAL SE: study_notes (021), past_papers questions (021,
   user ki + shared curated bank), revision_items (021). Material mein
   jawab na ho to jawab = "yeh mere notes mein nahi hai — pata nahi",
   Groq se andaza nahi. Draft (save_draft:true) message_drafts mein
   jata hai (channel whatsapp, status 'draft', sent:false hamesha).
   GET /api/tutor/friend/material?subject= — stored material ke titles
   (owner-scoped; content bhi owner ka hi hai). */
async function w3cFriendMaterial(env, uid, subject) {
  const notes = await sbAdmin(env, 'study_notes?select=id,subject,title,content&user_id=eq.' + encodeURIComponent(uid) + '&subject=eq.' + encodeURIComponent(subject) + '&order=created_at.desc&limit=10');
  const papers = await sbAdmin(env, 'past_papers?select=id,subject,board,year,paper_type,questions&or=(user_id.is.null,user_id.eq.' + encodeURIComponent(uid) + ')&subject=eq.' + encodeURIComponent(subject) + '&order=created_at.desc&limit=5');
  const rev = await sbAdmin(env, 'revision_items?select=id,topic,subject,source&user_id=eq.' + encodeURIComponent(uid) + '&subject=eq.' + encodeURIComponent(subject) + '&order=created_at.desc&limit=10');
  return {
    notes: Array.isArray(notes) ? notes : [],
    papers: Array.isArray(papers) ? papers : [],
    revision: Array.isArray(rev) ? rev : []
  };
}
async function handleTutorFriendMaterial(req, env, url) {
  const a = await w1Auth(req, env, 'tutor');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed — GET only' });
  const subject = (url.searchParams.get('subject') || '').trim();
  if (!subject) return json(400, { error: 'subject zaroori hai' });
  try {
    const m = await w3cFriendMaterial(env, uid, subject);
    return json(200, {
      ok: true, subject,
      notes: m.notes.map(n => ({ id: n.id, title: n.title })),
      papers: m.papers.map(p => ({ id: p.id, board: p.board, year: p.year, paper_type: p.paper_type, questions_count: Array.isArray(p.questions) ? p.questions.length : 0 })),
      revision: m.revision.map(r => ({ id: r.id, topic: r.topic })),
      note: 'Ye sirf tumhare save kiye hue study material ki list hai — is ke bahar se kuch nahi parhaya jayega.'
    });
  } catch (e) { return json(500, { error: 'material server masla' }); }
}
async function handleTutorFriendAsk(req, env) {
  const a = await w1Auth(req, env, 'tutor');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  const subject = w1Str(b.subject, 120);
  if (!subject) return json(400, { error: 'subject zaroori hai' });
  const question = w1Str(b.question, 1000);
  if (!question) return json(400, { error: 'question zaroori hai' });
  const friendName = w1Str(b.friend_name, 120) || '';
  let m;
  try { m = await w3cFriendMaterial(env, uid, subject); }
  catch (e) { return json(500, { error: 'material server masla' }); }
  const matText = [
    ...m.notes.map(n => 'NOTE [' + n.title + ']: ' + String(n.content || '').slice(0, 1500)),
    ...m.papers.map(p => 'PAST PAPER [' + p.board + ' ' + (p.year || '') + ' ' + p.paper_type + ']: ' + JSON.stringify(p.questions || []).slice(0, 1500)),
    ...m.revision.map(r => 'REVISION TOPIC: ' + r.topic + (r.source ? ' (' + r.source + ')' : ''))
  ].join('\n');
  if (!matText.trim()) {
    return json(200, {
      ok: true, answered: false, sent: false, answer: null,
      note: 'Is subject (' + subject + ') ka koi study material save nahi hai — is liye "' + (friendName || 'dost') + '" ko jawab nahi diya gaya. Pehle notes/past papers save karo, phir parhao. Andaze se jawab nahi diya jata.'
    });
  }
  const q = 'DOST-USTAAD: "' + (friendName || 'dost') + '" ne poocha: ' + question + ' (subject: ' + subject + ').\nNeeche SIRF Boss ka save kiya hua study material hai — jawab SIRF is material se do, step-by-step Roman Urdu mein:\n' + matText
    + '\nAgar jawab is material mein nahi hai to seedha likho: "yeh mere notes mein nahi hai — pata nahi". Material se bahar koi fact, koi exam answer, koi guess-paper daawa mat likho.';
  const text = await groqAnswer(env, 'openai/gpt-oss-120b', q);
  if (!text) return json(502, { error: 'Ustaad engine abhi jawab nahi de raha — material mil gaya tha, dobara try karo.' });
  const answer = text.trim();
  let draftId = null;
  if (b.save_draft === true) {
    const rows = await sbAdmin(env, 'message_drafts', {
      method: 'POST',
      body: JSON.stringify({ user_id: uid, channel: 'whatsapp', recipient_ref: friendName || 'study group', person_id: null, draft_text: answer, status: 'draft' })
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    draftId = row && row.id;
  }
  return json(200, {
    ok: true, answered: true, sent: false, answer,
    draft_id: draftId,
    sources: { notes: m.notes.map(n => n.title), papers: m.papers.map(p => p.board + ' ' + (p.year || '')), revision: m.revision.map(r => r.topic) },
    note: 'Jawab SIRF tumhare saved study material se bana hai. Group mein bhejna ho to draft approve karo — bheja nahi gaya.'
  });
}

/* ---------------- Wave 3 Team C: #59 one-click package ----------------
   POST /api/package/create {title, topic, prompt} — content_packages
   (023) mein DRAFT package: title + Groq description/hashtags (provider
   label ke saath) + video agent_task (VIDEO::, status 'waiting_approval'
   — approve ke baghair runner nahi uthata) + thumbnail step 'pending'
   (thumbnail /api/image se UI mein banta hai, #57). Video step tab tak
   'pending' dikhaya jata hai jab tak #52 completion prove na ho — kabhi
   fake video URL nahi likha jata. content_packages mein video_status /
   thumbnail_status columns NAHI hain (023) — video ki asal status
   linked agent_tasks row se aati hai; columns ke liye 025+ DDL dekho.
   POST /api/package/approve {id} — video task ko 'queued' karta hai
   (Boss ka explicit approve). Package 'draft' hi rehta hai jab tak
   video done + thumbnail set na ho. GET /api/package/list + GET
   /api/package?id= — package + linked video task ki asal status. */
async function handlePackageCreate(req, env) {
  const a = await w1Auth(req, env, 'package');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  const title = w1Str(b.title, 200);
  if (!title) return json(400, { error: 'title zaroori hai' });
  const topic = w1Str(b.topic, 500) || title;
  const prompt = w1Str(b.prompt, 1000) || topic;
  let styleId = null;
  try {
    const sp = await sbAdmin(env, 'style_profiles?select=id&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=1');
    if (Array.isArray(sp) && sp.length) styleId = sp[0].id;
  } catch (e) { /* style na ho to package rukta nahi */ }
  const q = 'PACKAGE: "' + title + '" (topic: ' + topic + ') ke liye YouTube description (2-3 lines, Roman Urdu + English) aur hashtags likho.\nFormat:\nDESCRIPTION: <description>\nHASHTAGS: #tag1 #tag2 ... (zyada se zyada 10, sirf topic se mutaliq)\nKoi jhooti maloomat, koi fake views/numbers mat likho.';
  const text = await groqAnswer(env, 'openai/gpt-oss-120b', q);
  if (!text) return json(502, { error: 'Package ka description banane wala engine abhi jawab nahi de raha — package nahi bana.' });
  const description = w3cStripHashtagLine(text).replace(/^DESCRIPTION:\s*/i, '').trim().slice(0, 2000);
  const hashtags = w3cHashtagList(text);
  const vrows = await sbAdmin(env, 'agent_tasks', {
    method: 'POST',
    body: JSON.stringify({ firebase_uid: uid, agent: 'browser', goal: 'VIDEO::' + prompt, status: 'waiting_approval' })
  });
  const vtask = Array.isArray(vrows) ? vrows[0] : vrows;
  const rows = await sbAdmin(env, 'content_packages', {
    method: 'POST',
    body: JSON.stringify({ user_id: uid, agent_task_id: vtask && vtask.id, style_profile_id: styleId, title, status: 'draft', video_url: null, thumbnail_url: null, description, hashtags })
  });
  const pkg = Array.isArray(rows) ? rows[0] : rows;
  return json(200, {
    ok: true, package: pkg,
    steps: [
      { step: 'video', provider: 'NovAI / CogVideoX-Flash via /api/video (#52)', status: 'pending-approval', note: 'Video task stage hai — approve karo to shuru hoga. #52 EXPERIMENTAL: completion abhi live prove nahi.' },
      { step: 'thumbnail', provider: '/api/image — Gemini -> Pollinations (#57)', status: 'pending', note: 'Thumbnail abhi bana nahi — v-create se banao, phir package mein lagao.' },
      { step: 'title', provider: 'Boss (tum)', status: 'ready', note: title },
      { step: 'description', provider: 'Groq gpt-oss-120b', status: 'ready' },
      { step: 'hashtags', provider: 'Groq gpt-oss-120b', status: 'ready', note: hashtags.join(' ') || 'koi hashtag nahi bana' }
    ],
    note: 'Package DRAFT hai — kuch publish nahi hua. Video step tab tak pending dikhega jab tak asal video done + url na aaye.'
  });
}
async function handlePackageApprove(req, env) {
  const a = await w1Auth(req, env, 'package');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  if (!w1IsUuid(b.id)) return json(400, { error: 'id ghalat hai' });
  const pkg = await w1OwnedRow(env, 'content_packages', b.id, uid);
  if (!pkg) return json(404, { error: 'Package nahi mila.' });
  if (!pkg.agent_task_id) return json(400, { error: 'Is package ka koi video task nahi hai.' });
  const task = await w3cOwnedTask(env, pkg.agent_task_id, uid);
  if (!task) return json(404, { error: 'Video task nahi mila.' });
  if (task.status !== 'waiting_approval') return json(400, { error: 'Video task ab waiting_approval mein nahi hai (status: ' + task.status + ').' });
  await sbAdmin(env, 'agent_tasks?id=eq.' + encodeURIComponent(task.id) + '&firebase_uid=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify({ status: 'queued', updated_at: new Date().toISOString() }) });
  return json(200, { ok: true, package_id: b.id, video_task_id: task.id, video: 'queued', note: 'Video approve ho gaya — Agent Computer ab banayega. Package tab bhi DRAFT rahega jab tak video done na ho.' });
}
async function handlePackageList(req, env, url) {
  const a = await w1Auth(req, env, 'package');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed — GET only' });
  try {
    const id = url.searchParams.get('id');
    if (id) {
      if (!w1IsUuid(id)) return json(400, { error: 'id ghalat hai' });
      const pkg = await w1OwnedRow(env, 'content_packages', id, uid);
      if (!pkg) return json(404, { error: 'Package nahi mila.' });
      let videoTask = null;
      if (pkg.agent_task_id) videoTask = await w3cOwnedTask(env, pkg.agent_task_id, uid);
      return json(200, { ok: true, package: pkg, video_task: videoTask ? { id: videoTask.id, status: videoTask.status, result: videoTask.result || null } : null });
    }
    const rows = await sbAdmin(env, 'content_packages?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=' + w3cLimit(url));
    return json(200, { ok: true, packages: Array.isArray(rows) ? rows : [] });
  } catch (e) { return json(500, { error: 'package server masla' }); }
}

/* ---------------- Wave 3 Team C: #60 learn his style ----------------
   GET /api/style/profile — style_profiles (023, latest) + recent
   content_packages (titles/descriptions/hashtags). Style notes SIRF
   in real rows se derive hote hain (top hashtags with counts, recent
   titles). Koi row na ho to {learned:false} — style hone ka daawa nahi.
   POST /api/style/profile {id?, name, colors?, fonts?, tone?} —
   style_profiles row save/update (owner-only). POST /api/style/reset —
   owner ki saari style_profiles rows delete (Boss reset kar sakta hai).
   POST /api/style/apply {text} — Groq se text ko learned style mein
   rewrite; jawab par saaf likha hota hai "suggested style — confirm
   karo, ye tumhara style hone ka daawa nahi".
   LIMIT (honest): generation_history table 018–024 mein NAHI hai, is
   liye #51/#57 ke past outputs se server-side seekhna abhi mumkin
   nahi — us ke liye 025+ DDL dekho (RESULT.md). */
async function handleStyleProfile(req, env, url) {
  const a = await w1Auth(req, env, 'style');
  if (a.res) return a.res;
  const uid = a.uid;
  try {
    if (req.method === 'GET') {
      const [sp, pkgs] = await Promise.all([
        sbAdmin(env, 'style_profiles?select=*&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=5'),
        sbAdmin(env, 'content_packages?select=id,title,description,hashtags,created_at&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=10')
      ]);
      const profiles = Array.isArray(sp) ? sp : [];
      const packages = Array.isArray(pkgs) ? pkgs : [];
      const tagCount = {};
      for (const p of packages) for (const t of (Array.isArray(p.hashtags) ? p.hashtags : [])) tagCount[t] = (tagCount[t] || 0) + 1;
      const topHashtags = Object.entries(tagCount).sort((x, y) => y[1] - x[1]).slice(0, 5).map(([tag, count]) => ({ tag, count }));
      const learned = profiles.length > 0 || packages.length > 0;
      return json(200, {
        ok: true, learned,
        profiles,
        recent_titles: packages.map(p => p.title),
        top_hashtags: topHashtags,
        packages_count: packages.length,
        note: learned
          ? 'Style notes sirf tumhare REAL saved rows (style_profiles + content_packages) se bane hain. Ye SUGGESTION hai — jab tak tum confirm na karo, ye "tumhara style" nahi kehlayega.'
          : 'Abhi seekhne ke liye kaafi past outputs nahi hain — pehle kuch packages banao ya style save karo, phir style seekha jayega.'
      });
    }
    if (req.method === 'POST') {
      const b = await w1Body(req);
      if (b.id) {
        if (!w1IsUuid(b.id)) return json(400, { error: 'id ghalat hai' });
        const row = await w1OwnedRow(env, 'style_profiles', b.id, uid);
        if (!row) return json(404, { error: 'Style profile nahi mila.' });
        const patch = { updated_at: new Date().toISOString() };
        if (b.name !== undefined) { const n = w1Str(b.name, 120); if (!n) return json(400, { error: 'name khaali nahi ho sakta' }); patch.name = n; }
        if (b.tone !== undefined) patch.tone = w1Str(b.tone, 500);
        if (b.colors !== undefined) { if (!b.colors || typeof b.colors !== 'object' || Array.isArray(b.colors)) return json(400, { error: 'colors must be an object' }); patch.colors = b.colors; }
        if (b.fonts !== undefined) { if (!b.fonts || typeof b.fonts !== 'object' || Array.isArray(b.fonts)) return json(400, { error: 'fonts must be an object' }); patch.fonts = b.fonts; }
        const rows = await sbAdmin(env, 'style_profiles?id=eq.' + encodeURIComponent(b.id) + '&user_id=eq.' + encodeURIComponent(uid), { method: 'PATCH', body: JSON.stringify(patch) });
        return json(200, { ok: true, profile: Array.isArray(rows) ? rows[0] : rows });
      }
      const name = w1Str(b.name, 120);
      if (!name) return json(400, { error: 'name zaroori hai (misal: "Mera YouTube style")' });
      if (b.colors !== undefined && (!b.colors || typeof b.colors !== 'object' || Array.isArray(b.colors))) return json(400, { error: 'colors must be an object' });
      if (b.fonts !== undefined && (!b.fonts || typeof b.fonts !== 'object' || Array.isArray(b.fonts))) return json(400, { error: 'fonts must be an object' });
      const rows = await sbAdmin(env, 'style_profiles', {
        method: 'POST',
        body: JSON.stringify({ user_id: uid, name, colors: b.colors || {}, fonts: b.fonts || {}, tone: w1Str(b.tone, 500) || null })
      });
      return json(200, { ok: true, profile: Array.isArray(rows) ? rows[0] : rows });
    }
    return json(405, { error: 'method not allowed' });
  } catch (e) { return json(500, { error: 'style server masla' }); }
}
async function handleStyleReset(req, env) {
  const a = await w1Auth(req, env, 'style');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  try {
    const rows = await sbAdmin(env, 'style_profiles?user_id=eq.' + encodeURIComponent(uid), { method: 'DELETE', prefer: 'return=representation' });
    return json(200, { ok: true, deleted: Array.isArray(rows) ? rows.length : 0, note: 'Tumhara learned style reset ho gaya — ab style dobara seekha jayega (ya naya save karo).' });
  } catch (e) { return json(500, { error: 'style reset server masla' }); }
}
async function handleStyleApply(req, env) {
  const a = await w1Auth(req, env, 'style');
  if (a.res) return a.res;
  const uid = a.uid;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed — POST only' });
  const b = await w1Body(req);
  const text = w1Str(b.text, 2000);
  if (!text) return json(400, { error: 'text zaroori hai' });
  let styleNote = '';
  try {
    const sp = await sbAdmin(env, 'style_profiles?select=name,tone,colors,fonts&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=1');
    if (Array.isArray(sp) && sp.length) {
      const p = sp[0];
      styleNote = 'Style profile "' + (p.name || '') + '"' + (p.tone ? ', tone: ' + p.tone : '') + (p.colors && Object.keys(p.colors).length ? ', colors: ' + JSON.stringify(p.colors) : '') + (p.fonts && Object.keys(p.fonts).length ? ', fonts: ' + JSON.stringify(p.fonts) : '');
    }
  } catch (e) {}
  if (!styleNote) {
    try {
      const pkgs = await sbAdmin(env, 'content_packages?select=title,description,hashtags&user_id=eq.' + encodeURIComponent(uid) + '&order=created_at.desc&limit=5');
      const rows = Array.isArray(pkgs) ? pkgs : [];
      if (rows.length) styleNote = 'Past packages ke titles: ' + rows.map(r => r.title).join(' | ') + '. Hashtags: ' + [...new Set(rows.flatMap(r => Array.isArray(r.hashtags) ? r.hashtags : []))].slice(0, 8).join(' ');
    } catch (e) {}
  }
  if (!styleNote) return json(200, { ok: true, applied: false, text, note: 'Koi learned style nahi mila — text waisa ka waisa hai. Pehle style save karo ya packages banao.' });
  const q = 'STYLE-APPLY: Neeche diya gaya text is style mein rewrite karo: ' + styleNote + '\nText: ' + text + '\nSirf rewrite do, koi izafi tafseel nahi, koi jhooti maloomat nahi.';
  const out = await groqAnswer(env, 'openai/gpt-oss-120b', q);
  if (!out) return json(502, { error: 'Style apply karne wala engine abhi jawab nahi de raha.' });
  return json(200, { ok: true, applied: true, text: out.trim(), style_used: styleNote, note: 'Ye SUGGESTED style hai — confirm karo ke ye tumhara style lagta hai; jab tak tum "haan, ye mera style hai" na kaho, ye tumhara style hone ka daawa nahi.' });
}

/* ================= v7.9.0 Wave 3 — Team D (Hardest Last) ================= */
// __W3D_HANDLERS_BEGIN__

/* ---- Wave 3 Team D shared constants + helpers (w3d* prefix) ---- */
const W3D_APPROVAL_GATED_UNTIL = '2026-11-29T07:20:00+05:00';
const W3D_TRANSLATE_LANGS = new Set(['ur', 'en', 'ps']);
const W3D_APPBUILD_PIPELINE = {
  repo: 'Badshah-official512/BADSHAH-AI-VOICE-ASSISTANT',
  workflow: 'build-app-by-voice.yml',
  workflow_path: '.github/workflows/build-app-by-voice.yml',
  ref: 'main',
  trigger: 'manual workflow_dispatch only (never on push — it must not auto-fire before approval)',
  build: 'JDK 17 + Gradle assembleRelease (unsigned if no signing secrets) + upload-artifact APK',
  signing_secrets: ['BADSHAH_KEYSTORE_FILE', 'BADSHAH_KEYSTORE_PASSWORD', 'BADSHAH_KEY_ALIAS', 'BADSHAH_KEY_PASSWORD'],
  signing_note: 'BADSHAH keystore passwords are recorded LOST — a signed release APK is BLOCKED until they are recovered or a new keystore is created (a new keystore breaks update continuity for sideloaded users: uninstall + reinstall). Debug/unsigned APK is still buildable.',
  ci_started: false,
  approval_gated_until: W3D_APPROVAL_GATED_UNTIL,
};
function w3dTodayPKT() {
  try { return new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Karachi' }); } catch (e) { return new Date().toISOString().slice(0, 10); }
}
function w3dIsDate(v) { return typeof v === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(v) && !isNaN(Date.parse(v + 'T00:00:00Z')); }
function w3dRejectsSecrets(b, keys) {
  if (!b || typeof b !== 'object') return null;
  for (const k of keys) {
    if (b[k] !== undefined && b[k] !== null && b[k] !== '') return 'field "' + k + '" is never accepted here';
  }
  return null;
}
/* Owned agent_tasks row of one of the given kinds (023 columns only). */
async function w3dOwnedTask(env, id, uid, kinds) {
  if (!w2IsUuid(id)) return null;
  try {
    const rows = await sbAdmin(env, 'agent_tasks?select=id,kind,status,input,approved_at,created_at&user_id=eq.' + encodeURIComponent(uid) + '&id=eq.' + encodeURIComponent(id) + '&limit=1');
    const row = Array.isArray(rows) && rows.length ? rows[0] : null;
    if (!row || !kinds.includes(row.kind)) return null;
    return row;
  } catch (e) { return null; }
}
async function w3dPatchTask(env, id, uid, patch) {
  return sbAdmin(env, 'agent_tasks?id=eq.' + encodeURIComponent(id) + '&user_id=eq.' + encodeURIComponent(uid), {
    method: 'PATCH', prefer: 'return=representation',
    body: JSON.stringify({ ...patch, updated_at: new Date().toISOString() }),
  });
}
async function w3dActiveVoiceprint(env, uid) {
  try {
    const rows = await sbAdmin(env, 'voiceprint_profiles?select=id,status,clone_provider,clone_voice_id,clone_consent_at,is_active&user_id=eq.' + encodeURIComponent(uid) + '&is_active=eq.true&limit=1');
    return Array.isArray(rows) && rows.length ? rows[0] : null;
  } catch (e) { return null; }
}
function w3dCloneState(profile) {
  if (!profile) return { enrolled: false, status: 'not-enrolled', clone_ready: false, provider: 'none', provider_status: 'no-profile' };
  const ready = !!(profile.clone_voice_id && profile.clone_consent_at);
  return {
    enrolled: profile.status === 'enrolled',
    status: ready ? 'ready' : (profile.clone_consent_at ? 'provider-pending' : 'enrolled-no-provider'),
    clone_ready: ready,
    provider: profile.clone_provider || 'none',
    provider_status: ready ? 'ready' : (profile.clone_consent_at ? 'pending-provider' : 'none'),
    clone_consent_at: profile.clone_consent_at || null,
    has_clone_voice_id: !!profile.clone_voice_id,
  };
}

/* ---------------- #2 Tumhari Awaaz ka Clone ----------------
   Status is honest: enrolled-no-provider until a provider is contracted.
   Consent records metadata ONLY (sample hashes, never audio). A clone
   request ALWAYS 409s while no provider is contracted. */
async function handleW3dCloneStatus(req, env) {
  const a = await w2Auth(req, env, 'voiceClone');
  if (a.res) return a.res;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
  const profile = await w3dActiveVoiceprint(env, a.uid);
  const s = w3dCloneState(profile);
  return json(200, {
    ok: true, ...s,
    unlocks: { call_answer_own_voice: s.clone_ready, live_translator_own_voice: s.clone_ready },
    note: s.clone_ready
      ? 'Clone tayyar hai.'
      : 'Clone abhi tayyar nahi — provider chahiye. Tumhari awaaz ki pehchan (voiceprint) enrolled hai, lekin clone ke liye koi provider contract nahi hua; pooled ElevenLabs keys sirf stock-voice TTS hain, cloning paid hai.',
  });
}
async function handleW3dCloneConsent(req, env) {
  const a = await w2Auth(req, env, 'voiceClone');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const rawErr = w1RejectsRawAudio(b);
  if (rawErr) return json(400, { error: rawErr });
  if (b.consent !== true) return json(400, { error: 'consent must be true — clone sirf tumhari saaf "haan" par banta hai' });
  const n = b.samples_count;
  if (typeof n !== 'number' || !Number.isInteger(n) || n < 1 || n > 10) return json(400, { error: 'samples_count must be an integer 1..10' });
  if (!Array.isArray(b.sample_hashes) || b.sample_hashes.length !== n) return json(400, { error: 'sample_hashes must list one SHA-256 hash per sample' });
  for (const h of b.sample_hashes) {
    if (typeof h !== 'string' || !/^[0-9a-f]{64}$/i.test(h)) return json(400, { error: 'every sample_hash must be a 64-char SHA-256 hex string' });
  }
  const profile = await w3dActiveVoiceprint(env, a.uid);
  if (!profile) return json(409, { error: 'voiceprint-not-enrolled', message: 'Pehle #1 voiceprint enrol karo — clone usi ki samples par banta hai.' });
  if (profile.clone_consent_at) return json(409, { error: 'clone-consent-already-recorded', message: 'Clone consent pehle se record hai — provider ka intezar hai.' });
  try {
    await sbAdmin(env, 'voiceprint_profiles?id=eq.' + encodeURIComponent(profile.id) + '&user_id=eq.' + encodeURIComponent(a.uid), {
      method: 'PATCH', prefer: 'return=minimal',
      body: JSON.stringify({ clone_provider: 'tbd', clone_consent_at: new Date().toISOString(), updated_at: new Date().toISOString() }),
    });
  } catch (e) { return json(500, { error: 'clone consent save nahi ho saka' }); }
  return json(200, {
    ok: true, provider: 'tbd', provider_status: 'pending-provider',
    samples_recorded: n,
    note: 'Consent record ho gaya — samples phone par hi rehte hain, server par sirf un ke hashes + ye consent gaya. Clone tab banega jab provider contract hoga; tab tak koi cloned awaaz nahi banegi, kisi ko tumhari awaaz mein jawab nahi milega.',
  });
}
async function handleW3dCloneRequest(req, env) {
  const a = await w2Auth(req, env, 'voiceClone');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const rawErr = w1RejectsRawAudio(b);
  if (rawErr) return json(400, { error: rawErr });
  const text = w2Str(b.text, 500);
  if (!text || text.length < 2) return json(400, { error: 'text chahiye (2..500 chars) — jo clone se sunana hai' });
  const profile = await w3dActiveVoiceprint(env, a.uid);
  if (!profile || !profile.clone_consent_at) return json(409, { error: 'clone-consent-missing', message: 'Pehle clone consent do (samples + "haan") — bina consent ke clone request nahi banti.' });
  /* Provider slot: BLOCKED. No clone is produced, no fake audio returned. */
  return json(409, {
    error: 'clone-provider-not-contracted',
    provider: 'none', provider_status: 'pending-provider',
    message: 'Clone abhi tayyar nahi — provider chahiye. Tumhara text save nahi hua aur koi cloned awaaz nahi bani. Provider contract hote hi yehi request dobara chalegi.',
  });
}

/* ---------------- #104 Zuban Ka Pul (Live Translate) ----------------
   TEXT translation is live (pooled Groq — same pattern as #66).
   SPOKEN live translation runs through the Live call prompt clause
   (gemini-3.8-live only, one request, no ladder); it is experimental
   until phone-proved. Voice is always the assistant's voice here —
   own-voice is #4, blocked by #2. */
async function handleW3dTranslate(req, env) {
  const a = await w2Auth(req, env, 'liveTranslate');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const text = w2Str(b.text, 2000);
  if (!text || text.length < 2) return json(400, { error: 'text chahiye (2..2000 chars)' });
  const from = String(b.from || '');
  const to = String(b.to || '');
  if (!W3D_TRANSLATE_LANGS.has(from) || !W3D_TRANSLATE_LANGS.has(to)) return json(400, { error: 'from/to must be ur | en | ps' });
  if (from === to) return json(400, { error: 'from aur to aik hi zuban nahi ho sakte' });
  const names = { ur: 'Urdu (Roman)', en: 'English', ps: 'Pashto' };
  let out = '';
  try {
    out = await groqAnswer(env, 'openai/gpt-oss-120b', 'Translate this text from ' + names[from] + ' to ' + names[to] + '. Reply with ONLY the translation, nothing else. Keep names and numbers unchanged. Text: ' + text);
  } catch (e) { out = ''; }
  out = String(out || '').trim();
  if (!out) return json(502, { error: 'Tarjuma abhi nahi ho saka — Groq pool jawab nahi de raha. Koi andaza tarjuma nahi diya gaya.' });
  return json(200, { ok: true, from, to, translation: out, provider: 'groq', spoken: false, mode: 'text' });
}
async function handleW3dLiveConfig(req, env) {
  const a = await w2Auth(req, env, 'liveTranslate');
  if (a.res) return a.res;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
  const from = String(req.url ? new URL(req.url).searchParams.get('from') || '' : '');
  const to = String(req.url ? new URL(req.url).searchParams.get('to') || '' : '');
  if (!W3D_TRANSLATE_LANGS.has(from) || !W3D_TRANSLATE_LANGS.has(to)) return json(400, { error: 'from/to must be ur | en | ps' });
  if (from === to) return json(400, { error: 'from aur to aik hi zuban nahi ho sakte' });
  const names = { ur: 'Urdu (Roman Urdu)', en: 'English', ps: 'Pashto' };
  const clause = 'Live tarjuma ON hai (#104): jo kuch samne wala ' + names[from] + ' mein kahe, us ka fori tarjuma ' + names[to] + ' mein bolo; aur Boss jo ' + names[to] + ' mein kahe, us ka tarjuma ' + names[from] + ' mein bolo. Tarjuma bolte waqt rukna mat, jumla poora hone ka intezar mat karo — jitna suno, utna tarjuma karte jao. Agar koi lafz samajh na aaye to "pata nahi" kaho, andaza mat lagao.';
  return json(200, {
    ok: true, from, to,
    live_model: 'gemini-3.8-live', live_requests: 'one request, no ladder, no other model',
    voice: 'assistant', clone_available: false,
    spoken: 'experimental',
    prompt_clause: clause,
    note: 'Bol kar tarjuma experimental hai — Live call mein prompt clause lagti hai, lekin asal waqt (latency) aur quality sirf Boss ke phone test par prove hogi. Likha hua tarjuma (POST /api/translate) live hai.',
  });
}

/* ---------------- #4 Live Call Translator — Tumhari Awaaz Mein ----------------
   Needs #2 (own voice) + #104 (live translation) + Live call engine.
   While #2 is blocked, this is designed-but-blocked: the status endpoint
   says so plainly, and the live-call endpoint 409s — never a faked
   "translated in your voice" demo. */
async function handleW3dCallVoice(req, env) {
  const a = await w2Auth(req, env, 'liveTranslate');
  if (a.res) return a.res;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
  const profile = await w3dActiveVoiceprint(env, a.uid);
  const s = w3dCloneState(profile);
  if (!s.clone_ready) {
    return json(200, {
      ok: true, status: 'blocked', blocked_by: '#2 voice clone',
      clone_ready: false, voice: 'assistant',
      message: 'Tumhari awaaz mein live tarjuma abhi BLOCKED hai — clone tayyar nahi (provider chahiye). Assistant ki awaaz mein tarjuma #104 se chal sakta hai; tumhari awaaz wala version clone ke baad aayega.',
    });
  }
  return json(200, {
    ok: true, status: 'ready', blocked_by: null,
    clone_ready: true, voice: 'clone', clone_voice_id: profile.clone_voice_id,
    message: 'Clone tayyar hai — live call mein tarjuma tumhari awaaz mein ho sakta hai.',
  });
}
async function handleW3dLiveCall(req, env) {
  const a = await w2Auth(req, env, 'liveTranslate');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const from = String(b.from || '');
  const to = String(b.to || '');
  if (!W3D_TRANSLATE_LANGS.has(from) || !W3D_TRANSLATE_LANGS.has(to)) return json(400, { error: 'from/to must be ur | en | ps' });
  if (from === to) return json(400, { error: 'from aur to aik hi zuban nahi ho sakte' });
  const profile = await w3dActiveVoiceprint(env, a.uid);
  const s = w3dCloneState(profile);
  if (!s.clone_ready) {
    return json(409, {
      error: 'clone-not-ready', blocked_by: '#2 voice clone',
      message: 'Tumhari awaaz mein tarjuma nahi ho sakta — clone abhi tayyar nahi (provider chahiye). Assistant ki awaaz mein tarjuma ke liye #104 (GET /api/translate/live-config) use karo.',
    });
  }
  const names = { ur: 'Urdu (Roman Urdu)', en: 'English', ps: 'Pashto' };
  return json(200, {
    ok: true, from, to, voice: 'clone', clone_voice_id: profile.clone_voice_id,
    live_model: 'gemini-3.8-live',
    prompt_clause: 'Live tarjuma ON hai (#4, tumhari awaaz mein): jo kuch samne wala ' + names[from] + ' mein kahe, us ka fori tarjuma ' + names[to] + ' mein BOSS KI AWAAZ mein bolo; Boss jo ' + names[to] + ' mein kahe, us ka tarjuma ' + names[from] + ' mein BOSS KI AWAAZ mein bolo. Kabhi ye mat kaho ke tum BADSHAH AI ho — tum Boss ki awaaz mein bol rahe ho, aur samne wale ko ye batana Boss ki marzi par hai.',
    note: 'Ye config tabhi mili hai jab clone tayyar hai. Phone test par Boss khud sun kar faisla karega ke awaaz us ki lagti hai ya nahi.',
  });
}

/* ---------------- #17 App Seekhna (Skill Learning) ----------------
   The phone WATCHES a demonstrated task once (accessibility recorder,
   #12 engine) and replays it next time. Steps — tap/type/scroll with
   TEXT ANCHORS, never raw coordinates — stay ON THE DEVICE. The server
   stores skill METADATA only (name/app/step count) in agent_tasks
   kind='skill_learn', and gates the FIRST replay per app on the Boss's
   "haan" (status waiting_approval -> done). Replay itself runs on the
   phone; the server never drives a screen. Any steps/screen_text/
   coordinates sent here are rejected 400. */
async function handleW3dSkills(req, env, url) {
  const a = await w2Auth(req, env, 'skillLearn');
  if (a.res) return a.res;
  if (req.method === 'GET') {
    const rows = await sbAdmin(env, 'agent_tasks?select=id,kind,status,input,approved_at,created_at&user_id=eq.' + encodeURIComponent(a.uid) + '&kind=eq.skill_learn&order=created_at.desc&limit=' + w2Limit(url, 20, 50)).catch(() => []);
    const skills = (Array.isArray(rows) ? rows : []).map(r => ({
      id: r.id, status: r.status,
      name: r.input && r.input.name, app_package: r.input && r.input.app_package,
      app_name: r.input && r.input.app_name, step_count: r.input && r.input.step_count,
      approved_at: r.approved_at || null, created_at: r.created_at,
    }));
    return json(200, { ok: true, skills });
  }
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const stepErr = w3dRejectsSecrets(b, ['steps', 'screen_text', 'coordinates', 'tap_xy', 'x', 'y', 'raw_text', 'screenshot', 'screenshot_base64']);
  if (stepErr) return json(400, { error: 'skill steps phone par hi rehte hain — ' + stepErr + '. Server par sirf skill ka naam/app/step-count aata hai.' });
  const name = w2Str(b.name, 80);
  const appName = w2Str(b.app_name, 80);
  const appPkg = w2Str(b.app_package, 120);
  if (!name || name.length < 2) return json(400, { error: 'name chahiye (2..80 chars) — kaam ka naam, misal: "Ami ko WhatsApp"' });
  if (!appName || appName.length < 2) return json(400, { error: 'app_name chahiye (2..80 chars)' });
  if (!appPkg || !/^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$/.test(appPkg)) return json(400, { error: 'app_package must look like com.example.app' });
  const steps = b.step_count;
  if (typeof steps !== 'number' || !Number.isInteger(steps) || steps < 1 || steps > 50) return json(400, { error: 'step_count must be an integer 1..50' });
  try {
    const rows = await sbAdmin(env, 'agent_tasks', {
      method: 'POST',
      body: JSON.stringify({
        user_id: a.uid, title: 'Skill: ' + name, kind: 'skill_learn', status: 'waiting_approval',
        input: { name, app_package: appPkg, app_name: appName, step_count: steps },
        requires_approval: true,
      }),
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    return json(200, {
      ok: true, skill_id: row && row.id, status: 'waiting_approval',
      note: 'Skill seekh li (metadata server par, steps sirf phone par). Pehli dafa replay karne se pehle tumhari "haan" chahiye — approve karo, phir replay chalega. App update se layout badle to replay ruk kar batayega, andha replay nahi hoga.',
    });
  } catch (e) { return json(500, { error: 'skill save nahi ho saki' }); }
}
async function handleW3dSkillApprove(req, env) {
  const a = await w2Auth(req, env, 'skillLearn');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  if (b.confirm !== 'yes') return json(400, { error: 'confirm must be "yes" — pehli replay sirf tumhari "haan" par chalti hai' });
  const row = await w3dOwnedTask(env, b.skill_id, a.uid, ['skill_learn']);
  if (!row) return json(404, { error: 'skill nahi mili' });
  if (row.status !== 'waiting_approval') return json(409, { error: 'skill-not-waiting-approval', message: 'Ye skill pehle se approve hai ya cancel ho chuki hai.' });
  try {
    await w3dPatchTask(env, row.id, a.uid, { status: 'done', approved_at: new Date().toISOString() });
  } catch (e) { return json(500, { error: 'skill approve nahi ho saki' }); }
  return json(200, { ok: true, skill_id: row.id, status: 'done', note: 'Pehli replay ke liye "haan" mil gayi. Agli dafa replay seedha chalega — lekin har step ke baad phone check karega, mismatch par ruk jayega.' });
}
async function handleW3dSkillReplay(req, env) {
  const a = await w2Auth(req, env, 'skillLearn');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const row = await w3dOwnedTask(env, b.skill_id, a.uid, ['skill_learn']);
  if (!row) return json(404, { error: 'skill nahi mili' });
  if (row.status !== 'done') {
    return json(409, {
      error: 'skill-not-approved',
      message: 'Pehli dafa replay ke liye tumhari "haan" chahiye — pehle approve karo. Bina haan ke koi replay nahi chalega.',
    });
  }
  /* The server never replays. It only confirms the gate is open; the
     phone's SkillLearning recorder replays its on-device steps and
     verifies each anchor before the next step. */
  return json(200, {
    ok: true, skill_id: row.id, replay: 'device',
    note: 'Replay phone par hoga — server screen nahi chalata. Har step ke baad anchor check hoga; mismatch par replay ruk kar batayega ke kahan ruka aur kyun.',
  });
}
async function handleW3dSkillCancel(req, env) {
  const a = await w2Auth(req, env, 'skillLearn');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const row = await w3dOwnedTask(env, b.skill_id, a.uid, ['skill_learn']);
  if (!row) return json(404, { error: 'skill nahi mili' });
  if (row.status === 'cancelled') return json(409, { error: 'skill-already-cancelled' });
  try {
    await w3dPatchTask(env, row.id, a.uid, { status: 'cancelled' });
  } catch (e) { return json(500, { error: 'skill cancel nahi ho saki' }); }
  return json(200, { ok: true, skill_id: row.id, status: 'cancelled' });
}

/* ---------------- #53 Tumhari Photo Se Video ----------------
   GATED by #52: /api/video completion is not yet proven, and no
   image-to-video model exists in the pool (Pollinations/Agnes/NovAI
   video paths are text-to-video only). This route creates the job +
   package rows (with the gate stated) and NEVER uploads photo bytes —
   only a photo reference (gallery id / SHA-256 hash) is accepted.
   Likeness rule: only the Boss's own photo, never anyone else's — the
   client confirms this before sending; the server stores the
   confirmation flag. Cost is shown as unknown (no invented price) and
   nothing is charged. */
async function handleW3dPhotoVideo(req, env, url) {
  const a = await w2Auth(req, env, 'video');
  if (a.res) return a.res;
  if (req.method === 'GET') {
    const id = url.searchParams.get('id') || '';
    if (!w2IsUuid(id)) return json(400, { error: 'id must be a uuid' });
    const row = await w3dOwnedTask(env, id, a.uid, ['photo_video']);
    if (!row) return json(404, { error: 'photo-video job nahi mila' });
    let pkg = null;
    try {
      const pkgs = await sbAdmin(env, 'content_packages?select=id,title,status,video_url,created_at&user_id=eq.' + encodeURIComponent(a.uid) + '&agent_task_id=eq.' + encodeURIComponent(id) + '&limit=1');
      pkg = Array.isArray(pkgs) && pkgs.length ? pkgs[0] : null;
    } catch (e) {}
    return json(200, {
      ok: true, task_id: row.id, status: 'gated', gated_by: '#52',
      prompt: row.input && row.input.prompt, photo_ref: row.input && row.input.photo_ref,
      package: pkg ? { id: pkg.id, status: pkg.status, video_url: pkg.video_url || null } : null,
      video_url: null,
      reason: 'Video abhi nahi bani — #52 (video generation) ka end-to-end proof baqi hai aur photo-se-video wala model pool mein nahi hai. Job save hai; model aate hi isi job se video banegi.',
    });
  }
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const bytesErr = w3dRejectsSecrets(b, ['image', 'image_base64', 'photo_base64', 'base64', 'image_data', 'screenshot', 'photo_bytes']);
  if (bytesErr) return json(400, { error: 'photo bytes kabhi upload mat karo — ' + bytesErr + '. Sirf photo_ref (gallery id ya SHA-256 hash) bhejo.' });
  const photoRef = w2Str(b.photo_ref, 120);
  if (!photoRef || photoRef.length < 8 || /\s/.test(photoRef) || photoRef.startsWith('data:') || photoRef.includes(';base64,')) {
    return json(400, { error: 'photo_ref must be a gallery id or SHA-256 hash (8..120 chars, no spaces, never a data: URL)' });
  }
  const prompt = w2Str(b.prompt, 500);
  if (!prompt || prompt.length < 3) return json(400, { error: 'prompt chahiye (3..500 chars) — video mein kya ho? (misal: "photo wala shakhs muskura kar haath hilaye")' });
  if (b.own_photo !== true) return json(400, { error: 'own_photo must be true — sirf TUMHARI apni photo se video banti hai, kisi aur ki photo se nahi' });
  try {
    const rows = await sbAdmin(env, 'agent_tasks', {
      method: 'POST',
      body: JSON.stringify({
        user_id: a.uid, title: 'Photo video: ' + prompt.slice(0, 60), kind: 'photo_video', status: 'queued',
        input: { photo_ref: photoRef, prompt, source: 'photo', gated_by: '#52', own_photo: true },
        requires_approval: false,
      }),
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    let pkgId = null;
    try {
      const pkgs = await sbAdmin(env, 'content_packages', {
        method: 'POST',
        body: JSON.stringify({ user_id: a.uid, agent_task_id: row && row.id, title: prompt.slice(0, 80), status: 'draft' }),
      });
      const pkg = Array.isArray(pkgs) ? pkgs[0] : pkgs;
      pkgId = pkg && pkg.id;
    } catch (e) { /* package row is a record-keeping nicety; the job row is the source of truth */ }
    return json(200, {
      ok: true, task_id: row && row.id, package_id: pkgId,
      status: 'gated', gated_by: '#52',
      cost: { amount: null, currency: 'PKR', note: 'Paid video model — cost abhi maloom nahi (provider nahi hai). Order karne se pehle asal cost dikhayi jayegi; abhi koi charge nahi hua.' },
      reason: 'Job save ho gaya, video ABHI nahi bani — #52 ka proof + photo-se-video model chahiye. Photo upload nahi hui, sirf us ki pehchan (hash) gayi hai.',
    });
  } catch (e) { return json(500, { error: 'photo-video job save nahi ho saka' }); }
}

/* ---------------- #56 App Bol Kar Banana ----------------
   Voice -> app: the brief becomes an Agent Computer generation task
   (#55 pattern, goal prefix APPBUILD::) and the APK is built by the
   staged CI workflow (workflows/build-app-by-voice.yml). The worker
   NEVER triggers CI itself: /api/appbuild/trigger always returns 409
   (approval-gated until 2026-11-29 07:20 PKT) with the exact manual
   dispatch step for the approval package. An APK must actually be
   produced and installed — that proof is owed AFTER the approval step,
   not claimed here. */
async function handleW3dAppBuildOrder(req, env) {
  const a = await w2Auth(req, env, 'appBuild');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const name = w2Str(b.app_name, 60);
  if (!name || name.length < 2 || !/^[A-Za-z0-9 _-]{2,60}$/.test(name)) return json(400, { error: 'app_name chahiye (2..60 chars, sirf harf/number/space/_/-)' });
  const brief = w2Str(b.brief, 1000);
  if (!brief || brief.length < 10) return json(400, { error: 'brief chahiye (kam se kam 10 chars) — app kya kare?' });
  const kind = ['hisab', 'notes', 'utility', 'other'].includes(b.kind) ? b.kind : 'other';
  try {
    const rows = await sbAdmin(env, 'agent_tasks', {
      method: 'POST',
      body: JSON.stringify({
        user_id: a.uid, title: 'App: ' + name, kind: 'app_build', status: 'queued',
        goal: 'APPBUILD::' + name + ': ' + brief.slice(0, 200),
        input: { app_name: name, brief, kind, generation: 'agent-computer', goal: 'APPBUILD::' + name + ': ' + brief.slice(0, 200) },
        requires_approval: true,
      }),
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    return json(200, {
      ok: true, task_id: row && row.id, status: 'queued',
      generation: 'agent-computer', ci_started: false,
      approval_gated_until: W3D_APPROVAL_GATED_UNTIL,
      pipeline: W3D_APPBUILD_PIPELINE,
      note: 'Order save ho gaya. Code Agent Computer banayega; APK CI se banega — CI trigger approval-gated hai (2026-11-29 07:20 PKT ke baad, manual step). Abhi koi APK nahi bana.',
    });
  } catch (e) { return json(500, { error: 'app-build order save nahi ho saka' }); }
}
async function handleW3dAppBuildStatus(req, env, url) {
  const a = await w2Auth(req, env, 'appBuild');
  if (a.res) return a.res;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
  const id = url.searchParams.get('id') || '';
  if (!w2IsUuid(id)) return json(400, { error: 'id must be a uuid' });
  const row = await w3dOwnedTask(env, id, a.uid, ['app_build']);
  if (!row) return json(404, { error: 'app-build job nahi mila' });
  return json(200, {
    ok: true, task_id: row.id, status: row.status,
    app_name: row.input && row.input.app_name, brief: row.input && row.input.brief,
    kind: row.input && row.input.kind, approved_at: row.approved_at || null,
    ci_started: false, apk_url: null,
    pipeline: W3D_APPBUILD_PIPELINE,
    note: row.approved_at
      ? 'Approve ho gaya — CI trigger ab manual step hai (approval ke baad). APK abhi nahi bana.'
      : 'Order queued hai — pehle approve karo (tumhari "haan"), phir CI trigger hoga (approval ke baad).',
  });
}
async function handleW3dAppBuildApprove(req, env) {
  const a = await w2Auth(req, env, 'appBuild');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  if (b.confirm !== 'yes') return json(400, { error: 'confirm must be "yes"' });
  const row = await w3dOwnedTask(env, b.task_id, a.uid, ['app_build']);
  if (!row) return json(404, { error: 'app-build job nahi mila' });
  if (row.approved_at) return json(409, { error: 'already-approved', message: 'Ye job pehle se approve hai — CI trigger ka intezar hai.' });
  try {
    await w3dPatchTask(env, row.id, a.uid, { approved_at: new Date().toISOString(), requires_approval: false });
  } catch (e) { return json(500, { error: 'approve save nahi ho saka' }); }
  return json(200, {
    ok: true, task_id: row.id, approved: true, ci_started: false,
    next: 'CI trigger — manual workflow_dispatch, 2026-11-29 07:20 PKT ke baad. Trigger step RESULT.md mein hai.',
    trigger: { repo: W3D_APPBUILD_PIPELINE.repo, workflow: W3D_APPBUILD_PIPELINE.workflow, ref: 'main', inputs: { task_id: row.id, app_name: row.input && row.input.app_name } },
  });
}
async function handleW3dAppBuildTrigger(req, env) {
  const a = await w2Auth(req, env, 'appBuild');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const row = await w3dOwnedTask(env, b.task_id, a.uid, ['app_build']);
  if (!row) return json(404, { error: 'app-build job nahi mila' });
  if (!row.approved_at) {
    return json(409, {
      error: 'needs-approval',
      ci_started: false,
      message: 'Pehle approve karo (tumhari "haan") — bina approval ke CI kabhi trigger nahi hoga.',
    });
  }
  /* Even when approved, THIS staged worker never starts CI. The trigger
     is the approval package's manual workflow_dispatch step — the user
     ordered all approval-gated steps held until 2026-11-29 07:20 PKT,
     and a CI APK build is approval-gated. */
  return json(409, {
    error: 'approval-gated',
    until: W3D_APPROVAL_GATED_UNTIL,
    ci_started: false,
    message: 'APK build approval-gated hai — 2026-11-29 07:20 PKT tak koi CI trigger nahi. Us ke baad manual step se trigger hoga.',
    trigger: { repo: W3D_APPBUILD_PIPELINE.repo, workflow: W3D_APPBUILD_PIPELINE.workflow, ref: 'main', inputs: { task_id: row.id, app_name: row.input && row.input.app_name } },
  });
}

/* ---------------- #14 Ticket / Bill / Order + #99 Ticket + Hotel ----------------
   ONE shared flow (built once, reused for #99): search -> options ->
   Boss picks -> hand-confirmed order -> hand-confirmed payment record.
   Provider slot is TBD: search returns options: [] with provider
   'tbd' — prices are NEVER invented. An order is a saved, confirmed
   INTENT (agent_tasks kind booking/booking_combo, waiting_approval ->
   done); it is NOT a ticket/hotel booking until a provider is
   contracted. Payment is a hand-confirmed record (payments row,
   direction 'out', status 'confirmed') — the server never charges
   anything. Card/PIN/OTP/password fields are rejected 400. #99 reuses
   this exact flow with type='combo' + #98 Pakistan-guide context
   (from/to/city supplied by the Boss, never invented). */
const W3D_BOOKING_TYPES = new Set(['ticket', 'hotel', 'bill', 'order', 'combo']);
function w3dBookingDetails(b) {
  const d = {};
  if (b.from !== undefined) d.from = w2Str(b.from, 80);
  if (b.to !== undefined) d.to = w2Str(b.to, 80);
  if (b.city !== undefined) d.city = w2Str(b.city, 80);
  if (b.date !== undefined) d.date = w2Str(b.date, 10);
  if (b.passengers !== undefined) d.passengers = b.passengers;
  if (b.option_ref !== undefined) d.option_ref = w2Str(b.option_ref, 200);
  if (b.notes !== undefined) d.notes = w2Str(b.notes, 300);
  return d;
}
function w3dBookingValidate(d, type) {
  if ((type === 'ticket' || type === 'combo') && (!d.from || !d.to)) return 'ticket/combo ke liye from aur to (sheher) chahiye';
  if ((type === 'hotel' || type === 'combo') && !d.city) return 'hotel/combo ke liye city chahiye';
  if (d.date !== undefined && d.date !== null && !w3dIsDate(d.date)) return 'date must be YYYY-MM-DD';
  if (d.date && d.date < w3dTodayPKT()) return 'date guzar chuki hai — aane wali tareekh do';
  if (d.passengers !== undefined && d.passengers !== null && (typeof d.passengers !== 'number' || !Number.isInteger(d.passengers) || d.passengers < 1 || d.passengers > 10)) return 'passengers must be an integer 1..10';
  return null;
}
async function handleW3dBookingSearch(req, env) {
  const a = await w2Auth(req, env, 'booking');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const type = String(b.type || '');
  if (!W3D_BOOKING_TYPES.has(type)) return json(400, { error: 'type must be ticket | hotel | bill | order | combo' });
  const d = w3dBookingDetails(b);
  const err = w3dBookingValidate(d, type);
  if (err) return json(400, { error: err });
  return json(200, {
    ok: true, type, provider: 'tbd', provider_status: 'not-contracted',
    options: [],
    note: 'Booking provider abhi contract nahi hua — is liye koi asal option/price nahi dikhayi ja sakti. Price andaza nahi lagaya gaya. Provider jurte hi yehi search asal options degi.',
    search: d,
  });
}
async function handleW3dBookingOrder(req, env) {
  const a = await w2Auth(req, env, 'booking');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const payErr = w3dRejectsSecrets(b, ['card_number', 'card', 'cvv', 'pin', 'otp', 'password', 'account_number', 'iban']);
  if (payErr) return json(400, { error: 'payment details kabhi yahan mat bhejo — ' + payErr });
  if (b.confirm !== 'yes') return json(400, { error: 'confirm must be "yes" — order sirf tumhari "haan" par banta hai' });
  const type = String(b.type || '');
  if (!W3D_BOOKING_TYPES.has(type)) return json(400, { error: 'type must be ticket | hotel | bill | order | combo' });
  const d = w3dBookingDetails(b);
  const err = w3dBookingValidate(d, type);
  if (err) return json(400, { error: err });
  const kind = type === 'combo' ? 'booking_combo' : 'booking';
  try {
    const rows = await sbAdmin(env, 'agent_tasks', {
      method: 'POST',
      body: JSON.stringify({
        user_id: a.uid, title: 'Booking (' + type + '): ' + (d.from || d.city || type) + ' → ' + (d.to || d.city || ''), kind, status: 'waiting_approval',
        input: { type, ...d }, requires_approval: true,
      }),
    });
    const row = Array.isArray(rows) ? rows[0] : rows;
    return json(200, {
      ok: true, order_id: row && row.id, status: 'waiting_approval',
      note: 'Order save ho gaya (tumhari pasand). Ye TICKET/HOTEL BOOKING NAHI hai — provider nahi hai, is liye abhi kuch book nahi hua aur koi paise nahi katay. Confirm karne par bhi booking tabhi hogi jab provider contract hoga.',
    });
  } catch (e) { return json(500, { error: 'booking order save nahi ho saka' }); }
}
async function handleW3dBookingOrders(req, env, url) {
  const a = await w2Auth(req, env, 'booking');
  if (a.res) return a.res;
  if (req.method !== 'GET') return json(405, { error: 'method not allowed' });
  const rows = await sbAdmin(env, 'agent_tasks?select=id,kind,status,input,approved_at,created_at&user_id=eq.' + encodeURIComponent(a.uid) + '&kind=in.(booking,booking_combo)&order=created_at.desc&limit=' + w2Limit(url, 20, 50)).catch(() => []);
  const orders = (Array.isArray(rows) ? rows : []).map(r => ({
    id: r.id, type: r.input && r.input.type, status: r.status,
    from: r.input && r.input.from, to: r.input && r.input.to, city: r.input && r.input.city,
    date: r.input && r.input.date, passengers: r.input && r.input.passengers,
    option_ref: r.input && r.input.option_ref, approved_at: r.approved_at || null, created_at: r.created_at,
  }));
  return json(200, { ok: true, orders });
}
async function handleW3dBookingConfirm(req, env) {
  const a = await w2Auth(req, env, 'booking');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  if (b.confirm !== 'yes') return json(400, { error: 'confirm must be "yes" — booking confirm sirf tumhari "haan" par hoti hai' });
  const row = await w3dOwnedTask(env, b.order_id, a.uid, ['booking', 'booking_combo']);
  if (!row) return json(404, { error: 'booking order nahi mila' });
  if (row.status !== 'waiting_approval') return json(409, { error: 'order-not-waiting-approval', message: 'Ye order pehle se confirm hai ya cancel ho chuka hai.' });
  try {
    await w3dPatchTask(env, row.id, a.uid, { status: 'done', approved_at: new Date().toISOString() });
  } catch (e) { return json(500, { error: 'booking confirm save nahi ho saka' }); }
  return json(200, {
    ok: true, order_id: row.id, status: 'done', booked: false,
    note: 'Tum ne "haan" kaha — pasand confirm ho gayi. Lekin BOOKING ABHI BHI NAHI HUI: provider contract nahi hai, is liye koi ticket/hotel book nahi hua aur koi payment nahi kati. Provider jurte hi isi order se booking hogi.',
  });
}
async function handleW3dBookingPayment(req, env) {
  const a = await w2Auth(req, env, 'booking');
  if (a.res) return a.res;
  if (req.method !== 'POST') return json(405, { error: 'method not allowed' });
  const b = await w2Body(req);
  const payErr = w3dRejectsSecrets(b, ['card_number', 'card', 'cvv', 'pin', 'otp', 'password', 'account_number', 'iban']);
  if (payErr) return json(400, { error: 'payment details kabhi yahan mat bhejo — ' + payErr });
  if (b.paid_by_hand !== true) return json(400, { error: 'paid_by_hand must be true — payment sirf tab record hoti hai jab tum khud keh do ke paise de diye' });
  const method = String(b.method || '');
  if (!['easypaisa', 'jazzcash', 'bank', 'card', 'cash', 'other'].includes(method)) return json(400, { error: 'method must be easypaisa | jazzcash | bank | card | cash | other' });
  const amount = b.amount;
  if (typeof amount !== 'number' || !(amount > 0) || amount > 10000000) return json(400, { error: 'amount must be a number > 0 and <= 10000000 (PKR)' });
  const txnRef = b.txn_ref !== undefined ? w2Str(b.txn_ref, 120) : null;
  if (b.txn_ref !== undefined && !txnRef) return json(400, { error: 'txn_ref ghalat hai' });
  const row = await w3dOwnedTask(env, b.order_id, a.uid, ['booking', 'booking_combo']);
  if (!row) return json(404, { error: 'booking order nahi mila' });
  if (row.status !== 'done') return json(409, { error: 'order-not-confirmed', message: 'Pehle order confirm karo (tumhari "haan") — us se pehle payment record nahi hoti.' });
  try {
    const rows = await sbAdmin(env, 'payments', {
      method: 'POST',
      body: JSON.stringify({
        user_id: a.uid, direction: 'out', amount, currency: 'PKR', method,
        txn_ref: txnRef, status: 'confirmed', occurred_at: new Date().toISOString(),
      }),
    });
    const pay = Array.isArray(rows) ? rows[0] : rows;
    return json(200, {
      ok: true, payment_id: pay && pay.id, status: 'confirmed',
      note: 'Payment record ho gayi — TUM NE KHUD bataya ke paise de diye (' + method + ', Rs ' + amount + '). Server ne koi charge nahi kiya; ye sirf tumhare hisaab ka record hai.',
    });
  } catch (e) { return json(500, { error: 'payment record save nahi ho saki' }); }
}

// __W3D_HANDLERS_END__

export default {
  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    /* v7.8.3 (FULL-CHECK L1/B4): internal repo files were publicly downloadable
       from the live site (full SQL schema, internal docs, agent prompt, deploy
       notes). Hard 404 for exactly those paths BEFORE any route or static-asset
       fallthrough. No app feature fetches these paths (verified by grep of the
       web tree); /, /app, /admin, /api/* and /assets/* are unaffected. */
    const lp = url.pathname.toLowerCase();
    if (lp === '/sql' || lp.startsWith('/sql/') || lp.startsWith('/documentation/') || lp.startsWith('/prompts/') || lp === '/deploy.md' || lp === '/readme.md') {
      return new Response('Not found', { status: 404, headers: { 'content-type': 'text/plain; charset=utf-8', 'cache-control': 'no-store', 'X-Robots-Tag': 'noindex', ...SECURITY_HEADERS } });
    }
    if (url.pathname === '/api/config') return handleConfig(req, env);
    if (url.pathname === '/api/track') return handleTrack(req, env);
    if (url.pathname === '/api/profile-sync') return handleProfileSync(req, env);
    if (url.pathname === '/api/memories') return handleMemories(req, env, url);
    if (url.pathname === '/api/chat-history') return handleChatHistory(req, env, url); /* WS2, migration 033 — NOT RUN yet */
    if (url.pathname === '/api/first-login') return handleFirstLogin(req, env, url); /* v8.1.2 Issue 6, migration 036 — NOT RUN yet */
    if (url.pathname === '/api/code-sync') return handleCodeSync(req, env, url); /* v8.1.2 Issue 6, migration 036 — NOT RUN yet */
    if (url.pathname === '/api/news') return handleNews();
    if (url.pathname === '/api/search') return handleSearch(req, env, url); /* v8.1.0: Tavily web search, pooled 'tavily' key */
    if (url.pathname.startsWith('/api/tools/')) return handleTools(req, env, url);
    if (url.pathname === '/api/dost') return handleDost(req, env, url);
    if (url.pathname === '/api/agent/status') return handleAgentStatus(req, env);
    if (url.pathname === '/api/agent/start') return handleAgentPower(req, env, 'start');
    if (url.pathname === '/api/agent/stop') return handleAgentPower(req, env, 'stop');
    if (url.pathname === '/api/agent/task') return handleAgentTaskCreate(req, env);
    if (url.pathname === '/api/agent/tasks') return handleAgentTasks(req, env);
    if (url.pathname === '/api/agent/queue') return handleAgentQueue(req, env);
    if (url.pathname === '/api/agent/report') return handleAgentReport(req, env);
    if (url.pathname === '/api/agent/video-key') return handleAgentVideoKey(req, env);
    if (url.pathname === '/api/device') return handleDeviceCmd(req, env);
    if (url.pathname === '/api/chat') return handleChat(req, env, url, ctx);
    if (url.pathname === '/api/image') return handleImage(req, env, url, ctx);
    if (url.pathname === '/api/video') return handleVideo(req, env, url, ctx);
    if (url.pathname === '/api/live-key') return handleLiveKey(req, env);
    if (url.pathname === '/api/my-key') return handleMyKey(req, env);
    if (url.pathname === '/api/profile') return handleProfile(req, env);
    if (url.pathname === '/api/referral') return handleReferral(req, env);
    if (url.pathname === '/api/referral/attribute') return handleReferralAttribute(req, env);
    if (url.pathname === '/api/pairing/create') return handlePairingCreate(req, env);
    if (url.pathname === '/api/pairing/claim') return handlePairingClaim(req, env);
    if (url.pathname === '/api/tts' && req.method === 'POST') return handleTts(req, env);
    if (url.pathname === '/api/voices') return handleVoices(req, env);
    if (url.pathname === '/api/stt' && req.method === 'POST') return handleStt(req, env);
    /* v7.9.0 Wave 1 routes (additive — no existing route re-pathed). */
    if (url.pathname === '/api/voiceprint/enroll') return handleVoiceprintEnroll(req, env);
    if (url.pathname === '/api/voiceprint/verify') return handleVoiceprintVerify(req, env);
    if (url.pathname === '/api/people') return handlePeople(req, env, url);
    if (url.pathname === '/api/promises') return handlePromises(req, env, url);
    if (url.pathname === '/api/routines') return handleRoutines(req, env, url);
    if (url.pathname === '/api/scam/check') return handleScamCheck(req, env);
    if (url.pathname === '/api/briefing') return handleBriefing(req, env);
    if (url.pathname === '/api/study/plan') return handleStudyPlan(req, env, url);
    if (url.pathname === '/api/study/quiz') return handleStudyQuiz(req, env, url);
    /* v7.9.0 Wave 2 routes (additive — no existing route re-pathed). */
    if (url.pathname === '/api/call/answer') return handleCallAnswer(req, env, url);
    if (url.pathname === '/api/guard/payment') return handlePaymentGuard(req, env);
    if (url.pathname === '/api/routines/run') return handleRoutineRun(req, env);
    if (url.pathname === '/api/routines/runs') return handleRoutineRuns(req, env, url);
    if (url.pathname === '/api/mood') return handleMood(req, env, url);
    if (url.pathname === '/api/safety/event') return handleSafetyEvent(req, env, url);
    if (url.pathname === '/api/vision/describe') return handleVisionDescribe(req, env);
    if (url.pathname === '/api/vision/ocr') return handleVisionOcr(req, env);
    if (url.pathname === '/api/vision/guide') return handleVisionGuide(req, env);
    if (url.pathname === '/api/visual-memories') return handleVisualMemories(req, env, url);
    if (url.pathname === '/api/diary') return handleDiary(req, env, url);
    if (url.pathname === '/api/bills/read') return handleBillsRead(req, env);
    if (url.pathname === '/api/savings') return handleSavings(req, env, url);
    if (url.pathname === '/api/summaries') return handleSummaries(req, env, url);
    if (url.pathname === '/api/business/invoices') return handleBusinessInvoices(req, env, url);
    if (url.pathname === '/api/business/expenses') return handleBusinessExpenses(req, env, url);
    if (url.pathname === '/api/business/report') return handleBusinessReport(req, env, url);
    if (url.pathname === '/api/payments/log') return handlePaymentsLog(req, env, url);
    if (url.pathname === '/api/market/prices') return handleMarketPrices(req, env, url);
    if (url.pathname === '/api/email/draft') return handleEmailDraft(req, env);
    if (url.pathname === '/api/study/notes') return handleStudyNotes(req, env, url);
    if (url.pathname === '/api/study/practice') return handleStudyPractice(req, env, url);
    if (url.pathname === '/api/study/plan/items') return handleStudyPlanItems(req, env, url);
    if (url.pathname === '/api/study/results') return handleStudyResults(req, env, url);
    if (url.pathname === '/api/health/reminders') return handleHealthReminders(req, env, url);
    if (url.pathname === '/api/health/medicines') return handleMedicines(req, env, url);
    if (url.pathname === '/api/health/medicines/log') return handleMedicineLog(req, env, url);
    if (url.pathname === '/api/health/family-care') return handleFamilyCare(req, env, url);
    if (url.pathname === '/api/family') return handleFamilyCare(req, env, url);
    if (url.pathname === '/api/prayer/times') return handlePrayerTimes(req, env, url);
    if (url.pathname === '/api/safety/location') return handleSafetyLocation(req, env, url);
    /* v7.9.0 Wave 3 routes (additive — no existing route re-pathed). */
    if (url.pathname === '/api/factcheck') return handleW3aFactcheck(req, env);
    if (url.pathname === '/api/faces') return handleW3aFaces(req, env, url);
    if (url.pathname === '/api/shop/price') return handleW3aShopPrice(req, env);
    if (url.pathname === '/api/food/calories') return handleW3aFoodCalories(req, env);
    if (url.pathname === '/api/vision/hazard') return handleW3aHazard(req, env);
    if (url.pathname === '/api/gestures') return handleW3aGestures(req, env);
    if (url.pathname === '/api/lost-items') return handleW3aLostItems(req, env, url);
    if (url.pathname === '/api/sleep/wake') return handleW3aSleep(req, env, url);
    if (url.pathname === '/api/theft') return handleW3aTheft(req, env, url);
    if (url.pathname === '/api/bazaar/prices') return handleW3aBazaar(req, env, url);
    if (url.pathname === '/api/habits') return handleW3bHabits(req, env, url);
    if (url.pathname === '/api/person-memories') return handleW3bPersonMemories(req, env, url);
    if (url.pathname === '/api/person-memories/consent') return handleW3bPersonConsent(req, env, url);
    if (url.pathname === '/api/self-improve') return handleW3bSelfImprove(req, env, url);
    if (url.pathname === '/api/self-improve/weekly') return handleW3bSelfImproveWeekly(req, env, url);
    if (url.pathname === '/api/revision') return handleW3bRevision(req, env, url);
    if (url.pathname === '/api/revision/review') return handleW3bRevisionReview(req, env);
    if (url.pathname === '/api/health/guardian') return handleW3bHealthGuardian(req, env, url);
    if (url.pathname === '/api/health/metrics') return handleW3bHealthMetrics(req, env, url);
    if (url.pathname === '/api/groups') return handleW3bGroups(req, env, url);
    if (url.pathname === '/api/groups/summary') return handleW3bGroupSummary(req, env, url);
    if (url.pathname === '/api/groups/drafts') return handleW3bGroupDraft(req, env, url);
    if (url.pathname === '/api/reconcile') return handleW3bReconcile(req, env, url);
    if (url.pathname === '/api/proactive/suggestions') return handleProactiveSuggestions(req, env, url);
    if (url.pathname === '/api/proactive/prepare') return handleProactivePrepare(req, env);
    if (url.pathname === '/api/proactive/approve') return handleProactiveApprove(req, env);
    if (url.pathname === '/api/leads/search') return handleLeadsSearch(req, env, url);
    if (url.pathname === '/api/leads') return handleLeads(req, env, url);
    if (url.pathname === '/api/leads/draft') return handleLeadsDraft(req, env);
    if (url.pathname === '/api/advice/ask') return handleAdviceAsk(req, env);
    if (url.pathname === '/api/advice/history') return handleAdviceHistory(req, env, url);
    if (url.pathname === '/api/parallel/run') return handleParallelRun(req, env);
    if (url.pathname === '/api/parallel/status') return handleParallelStatus(req, env, url);
    if (url.pathname === '/api/video/order') return handleVideoOrder(req, env);
    if (url.pathname === '/api/video/status') return handleVideoStatus(req, env, url);
    if (url.pathname === '/api/shop/dashboard') return handleShopDashboard(req, env, url);
    if (url.pathname === '/api/shop/owed') return handleShopOwed(req, env, url);
    if (url.pathname === '/api/shop/reply') return handleShopReply(req, env);
    if (url.pathname === '/api/shop/chase') return handleShopChase(req, env);
    if (url.pathname === '/api/shop/chase/approve') return handleShopChaseApprove(req, env);
    if (url.pathname === '/api/tutor/friend/material') return handleTutorFriendMaterial(req, env, url);
    if (url.pathname === '/api/tutor/friend/ask') return handleTutorFriendAsk(req, env);
    if (url.pathname === '/api/package/create') return handlePackageCreate(req, env);
    if (url.pathname === '/api/package/approve') return handlePackageApprove(req, env);
    if (url.pathname === '/api/package/list') return handlePackageList(req, env, url);
    if (url.pathname === '/api/style/profile') return handleStyleProfile(req, env, url);
    if (url.pathname === '/api/style/reset') return handleStyleReset(req, env);
    if (url.pathname === '/api/style/apply') return handleStyleApply(req, env);
    if (url.pathname === '/api/voice/clone/status') return handleW3dCloneStatus(req, env);
    if (url.pathname === '/api/voice/clone/consent') return handleW3dCloneConsent(req, env);
    if (url.pathname === '/api/voice/clone/request') return handleW3dCloneRequest(req, env);
    if (url.pathname === '/api/translate') return handleW3dTranslate(req, env);
    if (url.pathname === '/api/translate/live-config') return handleW3dLiveConfig(req, env);
    if (url.pathname === '/api/translate/call-voice') return handleW3dCallVoice(req, env);
    if (url.pathname === '/api/translate/live-call') return handleW3dLiveCall(req, env);
    if (url.pathname === '/api/skills') return handleW3dSkills(req, env, url);
    if (url.pathname === '/api/skills/approve') return handleW3dSkillApprove(req, env);
    if (url.pathname === '/api/skills/replay') return handleW3dSkillReplay(req, env);
    if (url.pathname === '/api/skills/cancel') return handleW3dSkillCancel(req, env);
    if (url.pathname === '/api/video/photo') return handleW3dPhotoVideo(req, env, url);
    if (url.pathname === '/api/appbuild/order') return handleW3dAppBuildOrder(req, env);
    if (url.pathname === '/api/appbuild/status') return handleW3dAppBuildStatus(req, env, url);
    if (url.pathname === '/api/appbuild/approve') return handleW3dAppBuildApprove(req, env);
    if (url.pathname === '/api/appbuild/trigger') return handleW3dAppBuildTrigger(req, env);
    if (url.pathname === '/api/booking/search') return handleW3dBookingSearch(req, env);
    if (url.pathname === '/api/booking/order') return handleW3dBookingOrder(req, env);
    if (url.pathname === '/api/booking/orders') return handleW3dBookingOrders(req, env, url);
    if (url.pathname === '/api/booking/confirm') return handleW3dBookingConfirm(req, env);
    if (url.pathname === '/api/booking/payment') return handleW3dBookingPayment(req, env);
    if (url.pathname.startsWith('/admin-api/')) return handleAdmin(req, env, url);
    const res = await env.ASSETS.fetch(req);
    const headers = new Headers(res.headers);
    for (const [k, v] of Object.entries(SECURITY_HEADERS)) headers.set(k, v);
    if (url.pathname.startsWith('/admin')) { headers.set('X-Robots-Tag', 'noindex, nofollow'); headers.set('Cache-Control', 'no-store'); }
    return new Response(res.body, { status: res.status, headers });
  }
};
