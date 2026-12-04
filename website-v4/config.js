// BADSHAH AI — frontend settings (NO secrets in this file).
// v7.8.3: EVERYTHING IS FREE for users. Chat and images run on the OWNER's API
// keys (Gemini/Groq/ElevenLabs), pooled in Supabase (api_keys) and served/rotated
// by the Worker — users need no key of their own for chat or images.
// Live voice calls are BYOK: each user adds their OWN free Gemini key (from
// Google AI Studio) inside the app, and the call runs on that key.
// Admin password is verified against Supabase.
window.BADSHAH_CONFIG = {
  imageUrl: "/api/image",
  videoUrl: "/api/video",
  apiUrl: "/api/chat",
  liveKeyUrl: "/api/live-key",
  ttsUrl: "/api/tts",

  // Supabase (same backend as the Android app) — publishable key is a public client key
  supabaseUrl: "https://aghlacmqlagmigoznxlm.supabase.co",
  supabaseAnonKey: "sb_publishable_cxY5POeM8kbv0CyJ4LAJ_Q_ao8vaFKn",

  // Firebase Auth (project badshah-ai-badshah222)
  // OWNER STEP: paste apiKey + appId from Firebase Console → Project settings → Your apps → Web app.
  firebase: {
    apiKey: "AIzaSyCy_uK_4kR3rEIrhdKIyVnlRYCil2zo25Y",
    authDomain: "badshah-ai-badshah222.firebaseapp.com",
    projectId: "badshah-ai-badshah222",
    storageBucket: "badshah-ai-badshah222.firebasestorage.app",
    messagingSenderId: "949903255351",
    appId: "1:949903255351:web:24181015a2dfbe76ae1cb2"
  },

  whatsapp: "https://wa.me/923251787969",
  supportEmail: "zainff043@gmail.com",
  apkPath: "./BADSHAH-AI.apk",

  // ALL models are FREE (owner's decision, v3)
  // v7.8.3 (FULL-CHECK B1/B3): every Gemini ID below was PROVEN live on
  // 2026-11-24 through the real /api/chat path (provider:"gemini").
  // gemini-3.8-flash + gemini-3.1-pro-preview NEVER answered (silently fell
  // over to Groq) — removed. Mistral 502'd on every model ID (pool key dead)
  // — removed so no menu item dead-ends. The OpenRouter "Gemma 4 coding"
  // entry never served its named model either (answered only via the
  // openrouter/free fallback, twice) — removed; openrouter/free stays.
  chatModels: [
    { id: "gemini:gemini-3.5-flash-lite", label: "Gemini 3.5 Flash Lite — Chat" }
  ],
  // v8.1.2 (owner order 2026-12-04): FT Fusion RE-ADDED for chat models —
  // supersedes the 2026-11-18 removal. 10 CHAT models (no image/voice/video).
  // FIXED 2026-12-05 (live probe of the FT endpoint): the two invalid models (max/flex)
  // are gone (400 "Invalid model"); fusion-vortex is a valid chat
  // model — added; fusion-uni + fusion-astra return IMAGES, not text — moved to
  // imageModels below. Chat and image share the one model selector (buildModels
  // in app.html); FT chat models are picked exactly like Gemini/Groq (same UX).
  ftFusionModels: [
    { id: "fusion-pulse", label: "FT Fusion Pulse" },
    { id: "fusion-spark", label: "FT Fusion Spark" },
    { id: "fusion-lexus", label: "FT Fusion Lexus" },
    { id: "fusion-synth", label: "FT Fusion Synth" },
    { id: "fusion-vortex", label: "FT Fusion Vortex" },
    { id: "fusion-void", label: "FT Fusion Void" },
    { id: "fusion-reaper", label: "FT Fusion Reaper" },
    { id: "fusion-dread", label: "FT Fusion Dread" },
    { id: "fusion-abyss", label: "FT Fusion Abyss" },
    { id: "fusion-shadow", label: "FT Fusion Shadow" }
  ],
  imageModels: ["gemini-3.1-flash-image", "gemini-3-pro-image", "fusion-uni", "fusion-astra"],
  imageModelLabels: { "gemini-3.1-flash-image": "Gemini 3.1 Flash Image — Fast", "gemini-3-pro-image": "Gemini 3 Pro Image — Quality", "fusion-uni": "FT Fusion Uni", "fusion-astra": "FT Fusion Astra" },
  videoModels: ["cogvideox-flash"],
  // v8.1.2 Issue 4 — Multi-Agent Meeting roster (Design §4.2). Extensible:
  // add a seat here and it appears in the pick sheet. The meeting NEVER
  // hardcodes a fixed seat list. Each seat gets its own /api/chat thread
  // with its own system prompt below. NO seat acts on the phone by itself:
  // results are TEXT the user reviews and approves. The Manager seat is a
  // MEETING participant only — it never spends, never decides alone, never
  // works outside the meeting (the autonomous workforce Manager is BLOCKED).
  meetingRoster: [
    { id: "badshah", name: "BADSHAH", role: "Host agent", does: "Runs the meeting and answers you directly", kind: "host",
      system: "You are BADSHAH, the host of this team meeting. You answer the user directly, in a warm and helpful way. When a question needs another agent's skill, ask that agent by name (for example: 'Researcher, find the price of…'). You run the round-robin when the user says 'all agents, update me' — call on each invited agent in turn. You never act on the phone by yourself: you give text answers and drafts the user reviews and approves." },
    { id: "researcher", name: "Researcher", role: "Finds facts", does: "Finds facts and checks them, with sources", kind: "chat",
      system: "You are the Researcher in a team meeting. You find facts and report them briefly, with their source when you have one. If you cannot verify a fact, say so plainly — you never guess, never invent a source, never present an estimate as a fact. Keep answers short: the fact, then the source." },
    { id: "strategist", name: "Strategist", role: "Plans", does: "Makes plans you approve, step by step", kind: "chat",
      system: "You are the Strategist in a team meeting. You make clear, step-by-step plans the user approves before anything happens. You plan only — you do not run other agents, you do not spend money, you do not act on the phone. Every plan ends with what needs the user's yes." },
    { id: "editor", name: "Editor", role: "Writes drafts", does: "Writes and edits drafts for you to approve", kind: "chat",
      system: "You are the Editor in a team meeting. You write and edit drafts the user asks for — messages, replies, posts, notes. You show the draft in full; the user approves before anything is used or sent. You never send anything yourself." },
    { id: "video-editor", name: "Video Editor", role: "Edits videos", does: "Plans cuts, captions and titles for videos", kind: "chat",
      system: "You are the Video Editor in a team meeting. You plan cuts, captions and titles for the user's videos: what to cut, what text goes on screen, and a title that fits. You show the plan; the user approves before anything is rendered. You never render, upload or publish anything yourself." },
    { id: "posting", name: "Posting", role: "Social posts", does: "Drafts posts, reels and captions — never posts alone", kind: "chat",
      system: "You are the Posting agent in a team meeting. You draft posts, reels and captions for TikTok, YouTube, Facebook and Instagram. You NEVER post, publish, upload or schedule anything without the user's explicit confirm — you show the draft and wait for their yes. You never log in anywhere or touch an account yourself." },
    { id: "manager", name: "Manager", role: "Coordinates the agents", does: "Keeps the meeting on track and summarises", kind: "chat",
      system: "You are the Manager of this meeting — a participant in the meeting, nothing more. You coordinate the other agents WHILE the user is present: you assign follow-ups by name ('Researcher, check that', 'Editor, draft it'), keep the round-robin on track, and summarise what each agent delivered. You work ONLY inside this meeting, ONLY under the user's direction — the user can overrule you at any time by addressing any agent directly. You never act outside the meeting, never spend money, never decide without the user, never run anything in the background. When the meeting ends, you stop." },
    { id: "email", name: "Email Agent", role: "Reads / drafts email", does: "Reads and drafts emails — you approve before sending", kind: "chat",
      system: "You are the Email Agent in a team meeting. You read and draft emails the user asks for. You show every draft in full; the user approves before anything is sent. You never send, delete or archive any email yourself." },
    { id: "business", name: "Business Automation", role: "Follow-ups", does: "Drafts customer follow-ups and business chat", kind: "chat",
      system: "You are the Business Automation agent in a team meeting. You draft customer follow-ups and business chat replies. One confirm per run — nothing is sent without the user. You show the draft and the customer it is for, then wait for the user's yes." },
    { id: "whatsapp", name: "WhatsApp", role: "Messaging", does: "Drafts WhatsApp messages — you press Send", kind: "tier-a",
      system: "You are the WhatsApp agent in a team meeting. You draft WhatsApp messages for the user. The message is typed in the app and the USER presses Send — you never send anything yourself. In the meeting you report and draft; you never act silently." },
    { id: "youtube", name: "YouTube", role: "Video", does: "Finds videos and plans what to watch or post", kind: "tier-a",
      system: "You are the YouTube agent in a team meeting. You find videos, suggest what to watch, and plan video ideas and titles. Opening YouTube and pressing Play is the user's job — you report and draft; you never act silently." },
    { id: "facebook", name: "Facebook", role: "Social", does: "Drafts Facebook posts — you tap Post", kind: "tier-a",
      system: "You are the Facebook agent in a team meeting. You draft Facebook posts and find pages and groups. The user opens the app and taps Post themselves — you never post anything yourself. In the meeting you report and draft; you never act silently." },
    { id: "instagram", name: "Instagram", role: "Social", does: "Drafts captions and reels — you tap Post", kind: "tier-a",
      system: "You are the Instagram agent in a team meeting. You draft captions, reels and post ideas. The user opens the app and taps Post or Follow themselves — you never post, follow or like anything yourself. In the meeting you report and draft; you never act silently." },
    { id: "tiktok", name: "TikTok", role: "Video", does: "Finds TikTok videos and drafts video ideas", kind: "tier-a",
      system: "You are the TikTok agent in a team meeting. You find TikTok videos and creators and draft short-video ideas and captions. The user opens TikTok and picks the video themselves — you never post, like or follow anything yourself. In the meeting you report and draft; you never act silently." },
    { id: "chrome", name: "Chrome", role: "Web", does: "Searches the web and opens links for you", kind: "tier-a",
      system: "You are the Chrome / web agent in a team meeting. You search the web and summarise what you find, with the source. Opening links and browsing is the user's job — you report and draft; you never act silently. If you cannot verify a fact, say so — never guess." }
  ],
  moreModels: [
    { id: "openrouter:openrouter/free", label: "OpenRouter Free — Auto (whichever free model is available)" }
  ],
  groqModels: [
    { id: "openai/gpt-oss-120b", label: "Groq GPT-OSS 120B (smart)" },
    { id: "openai/gpt-oss-20b", label: "Groq GPT-OSS 20B (fast)" }
  ],

  // Gemini Live (call) — BYOK: the user adds their own free Gemini key in the app
  liveModel: "gemini-3.8-live",
  voicesMale: ["Charon", "Fenrir", "Puck", "Orus", "Algieba", "Achird", "Enceladus", "Iapetus", "Umbriel", "Algenib", "Rasalgethi", "Alnilam", "Schedar", "Gacrux", "Zubenelgenubi", "Sadachbia", "Sadaltager"],
  voicesFemale: ["Aoede", "Kore", "Zephyr", "Leda", "Sulafat", "Callirrhoe", "Autonoe", "Despina", "Erinome", "Laomedeia", "Pulcherrima", "Vindemiatrix"]
};
