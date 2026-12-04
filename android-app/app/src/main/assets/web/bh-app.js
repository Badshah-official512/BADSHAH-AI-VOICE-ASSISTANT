/* BADSHAH AI app — v6 UI layer.
   Sits on top of app.html's existing auth / call / help code (kept untouched) and replaces
   message rendering, sending, history, voice, settings and the talking-portrait stage. */
(function(){
'use strict';
const detect=BadshahOrb.detectMood;
const inp=$('input');
const AV={get badshah(){ return window.__avImg||'assets/icon-chrome-b.png?v=811'; }};
const T=(n,m)=>{ try{ if(window.BHTrack) BHTrack.event(n,m); }catch(e){} };
const escH=s=>String(s==null?'':s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
/* WS1 M1: line-icon helper — svgIcon() lives in app.html's inline script and is
   global by the time any of these run; the guard keeps bh-app.js safe alone. */
const ic=n=>(window.svgIcon?window.svgIcon(n):'');
const PLAY_SVG='<svg viewBox="0 0 24 24" fill="currentColor" stroke="none"><path d="M8 5v14l11-7z"/></svg>';
const PAUSE_SVG='<svg viewBox="0 0 24 24" fill="currentColor" stroke="none"><path d="M6 5h4v14H6zM14 5h4v14h-4z"/></svg>';
const orb=new BadshahOrb($('orbHost'),{portrait:AV[state.mode]||AV.badshah,varTarget:$('chatPanel')});
let authOrb=null; try{ authOrb=new BadshahOrb($('authOrb'),{portrait:'assets/icon-chrome-b.png?v=811'}); }catch(e){}
let callOrb=null,callT=null;

/* ---------------- settings ---------------- */
const defS={instr:'',lang:'auto',speak:false,vlang:'ur-PK',fs:15.5};
let S=Object.assign({},defS); try{ Object.assign(S,JSON.parse(localStorage.getItem('ba_settings')||'{}')); }catch(e){}
/* v7.9.0 Wave 1 (#9): mic language picker (app.html) live-updates S.vlang. */
window.__setVlang=function(v){ S.vlang=v; try{ const s=JSON.parse(localStorage.getItem('ba_settings')||'{}'); s.vlang=v; localStorage.setItem('ba_settings',JSON.stringify(s)); }catch(e){} };
function applyS(){ document.documentElement.style.setProperty('--fs',(S.fs||15.5)+'px'); }
applyS();
let tempChat=false, voice=false, rec=null, speakingNow=false, curAudio=null, ac=null, ctrl=null, cancelReveal=false, idleT=null, baseMood='calm', composeMode='chat', lastChatModel=null, speakingBtn=null, isOfflineNow=false; /* WS4: isOfflineNow is read by setComposeMode/orb.onState — declared here (top of the IIFE) so the boot-time setComposeMode call at the end of §3.16 never hits the TDZ. */
function toast(m,ms){ const t=$('toast'); t.textContent=m; t.classList.remove('hidden'); t.classList.add('on'); clearTimeout(toast.t); toast.t=setTimeout(()=>{ t.classList.add('hidden'); t.classList.remove('on'); },ms||2600); }

/* ---------------- markdown ---------------- */
function inline(s){
  s=s.replace(/`([^`\n]+)`/g,'<code>$1</code>');
  s=s.replace(/\*\*([^*\n]+)\*\*/g,'<b>$1</b>');
  s=s.replace(/(^|[\s(])\*([^*\n]+)\*(?=[\s).,!?:;]|$)/g,'$1<i>$2</i>');
  s=s.replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g,'<a href="$2" target="_blank" rel="noopener">$1</a>');
  s=s.replace(/(^|[\s(])(https?:\/\/[^\s<)]+)/g,'$1<a href="$2" target="_blank" rel="noopener">$2</a>');
  return s;
}
function mdx(src){
  const codes=[]; src=String(src||'').replace(/```([\w+-]*)[^\n]*\n?([\s\S]*?)(```|$)/g,(m,l,c)=>{ codes.push({l,c:c.replace(/\n$/,'')}); return '\n\u0000C'+(codes.length-1)+'\u0000\n'; });
  const L=escH(src).split('\n'); const out=[]; let i=0;
  const isBlock=l=>/^(#{1,3}\s|\s*[-*•]\s+|\s*\d+[.)]\s+|&gt;|\u0000C|\s*(-{3,}|\*{3,})\s*$)/.test(l);
  while(i<L.length){
    const ln=L[i]; let m;
    if(!ln.trim()){ i++; continue; }
    if(/^\u0000C\d+\u0000$/.test(ln.trim())){ out.push(ln.trim()); i++; continue; }
    if((m=ln.match(/^(#{1,3})\s+(.*)$/))){ out.push('<h'+m[1].length+'>'+inline(m[2])+'</h'+m[1].length+'>'); i++; continue; }
    if(/^\s*(-{3,}|\*{3,})\s*$/.test(ln)){ out.push('<hr>'); i++; continue; }
    if(/^&gt;\s?/.test(ln)){ const q=[]; while(i<L.length&&/^&gt;\s?/.test(L[i])) q.push(L[i++].replace(/^&gt;\s?/,'')); out.push('<blockquote>'+inline(q.join('<br>'))+'</blockquote>'); continue; }
    if(/^\s*[-*•]\s+/.test(ln)){ const it=[]; while(i<L.length&&/^\s*[-*•]\s+/.test(L[i])) it.push('<li>'+inline(L[i++].replace(/^\s*[-*•]\s+/,''))+'</li>'); out.push('<ul>'+it.join('')+'</ul>'); continue; }
    if(/^\s*\d+[.)]\s+/.test(ln)){ const it=[]; while(i<L.length&&/^\s*\d+[.)]\s+/.test(L[i])) it.push('<li>'+inline(L[i++].replace(/^\s*\d+[.)]\s+/,''))+'</li>'); out.push('<ol>'+it.join('')+'</ol>'); continue; }
    if(ln.includes('|')&&L[i+1]&&/^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$/.test(L[i+1])){
      const cells=r=>r.trim().replace(/^\||\|$/g,'').split('|').map(x=>inline(x.trim()));
      const head=cells(ln); i+=2; const rows=[]; while(i<L.length&&L[i].includes('|')&&L[i].trim()) rows.push(cells(L[i++]));
      out.push('<table><thead><tr>'+head.map(h=>'<th>'+h+'</th>').join('')+'</tr></thead><tbody>'+rows.map(r=>'<tr>'+r.map(c=>'<td>'+c+'</td>').join('')+'</tr>').join('')+'</tbody></table>'); continue;
    }
    const p=[ln]; i++; while(i<L.length&&L[i].trim()&&!isBlock(L[i])) p.push(L[i++]);
    out.push('<p>'+inline(p.join('<br>'))+'</p>');
  }
  return out.join('').replace(/\u0000C(\d+)\u0000/g,(m,n)=>{ const c=codes[n]; return '<div class="codebox"><div class="codehead"><span>'+escH(c.l||'code')+'</span><button type="button" data-copy>'+ic('copy')+' Copy</button></div><pre><code>'+escH(c.c)+'</code></pre></div>'; });
}
window.md=mdx;

/* ---------------- storage ---------------- */
window.saveChats=function(){
  if(tempChat) return;
  /* v8.1.1 (F3): every saved message carries its tab_id, and each tab's saved
     history is capped at 200 messages (oldest first) — localStorage is only a
     per-device cache; Supabase / /api/chat-history is the source of truth. */
  try{ localStorage.setItem((window.bhChatsKey?window.bhChatsKey():'ba_chats'),JSON.stringify(state.chats.slice(0,40).map(c=>({...c,msgs:(c.msgs||[]).slice(-200).map(m=>(m.img&&String(m.img).startsWith('data:'))?{...m,img:null,tab_id:c.tabId}:{...m,tab_id:c.tabId})})))); }catch(e){} /* WS2: per-uid key */
};
/* v8.1.1 (F3): every tab carries a stable tab_id. New tabs get one at creation;
   older cached chats without one get one on first render — never two tabs share an id. */
function v811TabId(){ return 'tab_'+Date.now().toString(36)+Math.floor(Math.random()*1e6).toString(36); }
function v811EnsureTabIds(){ (state.chats||[]).forEach(c=>{ if(!c.tabId) c.tabId=v811TabId(); }); }

/* ---------------- WS2 chat history sync (migration 033, staged) ----------------
   Fire-and-forget POST after each completed turn (logged-in users only;
   guests stay local-only). Turns are queued in order (__bhHistQ) so a
   user turn is never stored after its reply. A chat with no server id
   (sid) uploads its whole turn history in order on first sync, then
   only new turns. While 033 is unrun the worker answers 503
   CHAT_HISTORY_NOT_READY and every call fails silently — the local
   cache stays the source of truth. Only text is synced (image data:
   URLs are already stripped by saveChats). */
window.bhChatHistApi=async function(method, path, body){
  const r=await fetch('/api/chat-history'+(path||''),{method,headers:{'Content-Type':'application/json',...(await authHeaders())},body:body?JSON.stringify(body):undefined});
  const d=await r.json().catch(()=>({}));
  if(!r.ok) throw new Error(d.error||('chat-history '+r.status));
  return d;
};
let __bhHistQ=Promise.resolve();
function bhSyncChatTurns(turns){
  if(!isRealUser()) return Promise.resolve(false);
  const c=chat(); if(!c||!turns||!turns.length) return Promise.resolve(false);
  __bhHistQ=__bhHistQ.then(async()=>{
    try{
      if(!c.sid){
        for(const m of (c.msgs||[])){
          const t=String(m.content||'').trim(); if(!t) continue;
          const d=await window.bhChatHistApi('POST','',{session_id:c.sid||undefined,tab_id:c.tabId||undefined,title:c.title||'New chat',role:m.role==='ai'?'assistant':'user',content:t.slice(0,8000)});
          if(d&&d.session_id) c.sid=d.session_id;
        }
        saveChats(); return true;
      }
      for(const t of turns){
        const txt=String(t.content||'').trim(); if(!txt) continue;
        await window.bhChatHistApi('POST','',{session_id:c.sid,tab_id:c.tabId||undefined,title:c.title||'New chat',role:t.role,content:txt.slice(0,8000)});
      }
      return true;
    }catch(e){ return false; }
  });
  return __bhHistQ;
}
window.bhSyncChatTurns=bhSyncChatTurns;
/* WS2: on login, merge the server's sessions into the local chats.
   Server wins on conflict, except a local tail: when the local chat has
   MORE messages than the server copy (turns sent while offline), the
   extra local turns are kept after the server ones — uploads are
   in-order, so the server copy is a prefix of the local one. */
async function bhLoadChatHistory(){
  if(!isRealUser()) return;
  try{
    const d=await window.bhChatHistApi('GET','');
    const sessions=Array.isArray(d.sessions)?d.sessions:[];
    if(!sessions.length){ bhSyncLocalChats(); return; }
    const localBySid={}; (state.chats||[]).forEach(c=>{ if(c.sid) localBySid[c.sid]=c; });
    let changed=false;
    for(const s of sessions.slice(0,20)){
      try{
        const det=await window.bhChatHistApi('GET','?id='+encodeURIComponent(s.id));
        const msgs=Array.isArray(det.messages)?det.messages:[];
        if(!msgs.length) continue;
        const mapped=msgs.map(m=>({role:m.role==='assistant'?'ai':'user',content:m.content,ts:Date.parse(m.created_at)||Date.now()}));
        const local=localBySid[s.id];
        if(local){
          local.msgs=(local.msgs||[]).length>mapped.length?mapped.concat(local.msgs.slice(mapped.length)):mapped;
          local.title=s.title||local.title; local.updatedAt=Date.parse(s.updated_at)||local.updatedAt;
        }
        else { const nc={title:s.title||'New chat',msgs:mapped,sid:s.id,updatedAt:Date.parse(s.updated_at)||Date.now()}; nc.tabId=v811TabId(); state.chats.push(nc); }
        changed=true;
      }catch(e){}
    }
    /* v8.1.1 (F3): every message carries its owning tab's tab_id — older cached
       chats and freshly merged server sessions get one here, then messages are
       stamped per-chat (never another tab's id). */
    v811EnsureTabIds();
    (state.chats||[]).forEach(c=>{ (c.msgs||[]).forEach(m=>{ if(!m.tab_id) m.tab_id=c.tabId; }); });
    if(changed){ saveChats(); renderChats(); renderMsgs(); }
    bhSyncLocalChats();
  }catch(e){ /* 033 not run / offline: local cache stays — nothing to merge */ }
}
window.bhLoadChatHistory=bhLoadChatHistory;
/* WS2: upload local-only chats (no sid — e.g. guest chats merged at
   login) as new server sessions, oldest first, in the same queue as
   live turns so ordering is preserved. The current chat is skipped:
   its next send syncs its whole history through bhSyncChatTurns. */
async function bhSyncLocalChats(){
  if(!isRealUser()) return;
  const cur=chat();
  const pending=(state.chats||[]).filter(c=>c!==cur&&!c.sid&&(c.msgs||[]).length).slice(0,10);
  for(const c of pending){
    __bhHistQ=__bhHistQ.then(async()=>{
      try{
        for(const m of (c.msgs||[]).slice(0,200)){
          const t=String(m.content||'').trim(); if(!t) continue;
          const d=await window.bhChatHistApi('POST','',{session_id:c.sid||undefined,tab_id:c.tabId||undefined,title:c.title||'New chat',role:m.role==='ai'?'assistant':'user',content:t.slice(0,8000)});
          if(d&&d.session_id) c.sid=d.session_id;
        }
        saveChats();
      }catch(e){}
    });
  }
}
window.bhSyncLocalChats=bhSyncLocalChats;

/* ---------------- offline outbox (WS4, 2026-11-30) ----------------
   ba_outbox: [{qid, text, ts, mode, chatIdx}] — plain localStorage, keyed
   independent of the signed-in user: a guest session does not survive a reload,
   but ba_chats + ba_outbox do. Each queued user message carries the same qid
   (msg.qid) so the entry can be found again even if chats are reordered.
   Image/video sends are NOT queued in v1 (see window.send). */
function outboxLoad(){ try{ const v=JSON.parse(localStorage.getItem('ba_outbox')||'[]'); return Array.isArray(v)?v:[]; }catch(e){ return []; } }
function outboxSave(box){ try{ localStorage.setItem('ba_outbox',JSON.stringify(box)); }catch(e){} }
/* WS4 FIX (2026-11-30, D6): the outbox is capped at 50 — oldest first. A dropped
   entry's message has its queued flag cleared too, so it never sits marked
   "Queued" forever without ever sending. Returns how many were dropped so the
   caller can say so honestly (one toast, not two). */
const OUTBOX_MAX=50;
function outboxPush(entry){ const box=outboxLoad(); if(!box.some(x=>x.qid===entry.qid)) box.push(entry);
  let dropped=0;
  while(box.length>OUTBOX_MAX){ const old=box.shift(); dropped++;
    const f=old&&old.qid?findQueuedMsg(old.qid):null;
    if(f){ f.msg.queued=false; delete f.msg.qid; delete f.msg.queuedTs; } }
  if(dropped) saveChats();
  outboxSave(box); return dropped; }
/* WS4 FIX (2026-11-30, D3): how many queued messages belong to chat ci — drives
   the badge on that chat's row in the drawer. */
function queuedCountForChat(ci){ let n=0; outboxLoad().forEach(e=>{ const f=e.qid?findQueuedMsg(e.qid):null; if((f?f.chatIdx:e.chatIdx)===ci) n++; }); return n; }
function outboxRemove(qid){ outboxSave(outboxLoad().filter(x=>x.qid!==qid)); }
function findQueuedMsg(qid){ for(let ci=0;ci<state.chats.length;ci++){ const msgs=state.chats[ci].msgs||[]; for(let mi=0;mi<msgs.length;mi++){ if(msgs[mi]&&msgs[mi].qid===qid) return {chatIdx:ci,msgIdx:mi,msg:msgs[mi]}; } } return null; }
function pruneOutbox(){ const box=outboxLoad(); const kept=box.filter(e=>!e.qid||findQueuedMsg(e.qid)); if(kept.length!==box.length) outboxSave(kept); }
/* Mark a user message as queued (by qid, or the last user message when no qid is
   given) and put it in the outbox. Returns the match or null when there is no
   user message to queue. */
function markQueued(qid){
  let f=qid?findQueuedMsg(qid):null;
  if(!f){ const c=chat(); for(let i=c.msgs.length-1;i>=0;i--){ if(c.msgs[i]&&c.msgs[i].role==='user'){ f={chatIdx:state.current,msgIdx:i,msg:c.msgs[i]}; break; } } }
  if(!f) return null;
  if(!f.msg.qid) f.msg.qid=qid||('q'+Date.now().toString(36)+Math.floor(Math.random()*1e6).toString(36));
  f.msg.queued=true; f.msg.queuedTs=Date.now();
  const dropped=outboxPush({qid:f.msg.qid,text:f.msg.content,ts:f.msg.queuedTs,mode:'chat',chatIdx:f.chatIdx});
  f.dropped=dropped;
  saveChats();
  return f;
}

/* ---------------- messages ---------------- */
function scrollDown(force){ const m=$('msgs'); if(force||m.scrollHeight-m.scrollTop-m.clientHeight<220) m.scrollTop=m.scrollHeight; }
function markLast(){ const all=$('msgWrap').querySelectorAll('.msg.ai'); all.forEach(e=>e.classList.remove('last')); const l=all[all.length-1]; if(l) l.classList.add('last'); }
function btn(label,cls,fn,al){ const b=document.createElement('button'); b.type='button'; b.innerHTML=label; if(cls) b.className=cls; if(al) b.setAttribute('aria-label',al); b.onclick=fn; return b; }
function share(text){ if(navigator.share){ navigator.share({text:text+'\n\n— BADSHAH AI'}).catch(()=>{}); } else { navigator.clipboard.writeText(text).then(()=>toast('Copied')); } }
window.addMsgEl=function(role,content,img,idx){
  const _m0=$('msgs'); const wasUp=_m0?(_m0.scrollHeight-_m0.scrollTop-_m0.clientHeight>220):false;
  const w=$('msgWrap'); const d=document.createElement('div'); d.className='msg '+(role==='user'?'user':'ai'); if(idx!=null) d.dataset.i=idx;
  const av=''; /* FIX (QA#4, Design §4.3): no per-message avatars — WhatsApp-style chat. Was '<img class="av" src="AV[state.mode]">' (logo, not photo, but Design says none). The inline addMsgEl in app.html already used av=''; this live bh-app.js override is now aligned. */
  d.innerHTML=av+'<div class="body">'+(img?'<img class="gen" src="'+escH(img)+'" alt="AI image">':'')+'<div class="txt"></div><div class="acts"></div></div>';
  /* v7.8.2 Feature-3: user ke attached files ke chips — poora filename (extension
     ke saath) + size, taake saaf pata chale kya bheja tha */
  if(role==='user'&&idx!=null){ try{ const mm=chat()&&chat().msgs?chat().msgs[idx]:null;
    if(mm&&mm.atts&&mm.atts.length){ const ac=document.createElement('div'); ac.className='att-chips';
      mm.atts.forEach(a=>{ const s=document.createElement('span'); s.className='att-fchip'; s.innerHTML=attIcon(a.kind)+' '+escH(a.name)+' · '+attSize(a.size); ac.appendChild(s); });
      const bd=d.querySelector('.body'); bd.insertBefore(ac, bd.querySelector('.txt')); }
    /* WS4: queued marker — survives re-render because it reads mm.queued off the saved message. */
    if(mm&&mm.queued){ const qm=document.createElement('span'); qm.className='queued-mark'; qm.textContent='⏳ '+(window.uiStr?window.uiStr('queuedMark'):"Queued — will send when you're back online"); const bd=d.querySelector('.body'); const ac2=bd.querySelector('.acts'); if(ac2) bd.insertBefore(qm,ac2); else bd.appendChild(qm); } }catch(e){} }
  d.querySelector('.txt').innerHTML=role==='ai'?mdx(content):escH(content);
  /* v8.1.2 Issue 1(c): the USER action row lives BELOW the bubble, not inside
     it — move .acts out of .body so a 4-letter message never carries two
     44px circles inside its own bubble. (CSS: .msg.user .acts = ghost row.) */
  if(role==='user'){ const _ua=d.querySelector('.acts'); if(_ua) d.appendChild(_ua); }
  const acts=d.querySelector('.acts');
  if(role==='ai'){
    if(!content&&!img){ acts.remove(); }
    else{
      /* v8.1.2 Issue 1(c): TTS is the FIRST button in .acts (was a floating
         play button over the text). Same 44px round style, stop-state kept. */
      const ttsBtn=btn(PLAY_SVG,'',function(){ if(speakingBtn===ttsBtn){ stopSpeak(); return; } stopSpeak(); const pr=window.speak(content); speakingBtn=ttsBtn; ttsBtn.innerHTML=PAUSE_SVG; Promise.resolve(pr).then(()=>{ if(speakingBtn===ttsBtn){ speakingBtn=null; ttsBtn.innerHTML=PLAY_SVG; } }); },'Listen');
      acts.append(ttsBtn);
      acts.append(btn(ic('copy'),'',()=>{ navigator.clipboard.writeText(content).then(()=>toast('Copied ✓')); },'Copy'));
      if(img) acts.append(btn(ic('download'),'',()=>{ const a=document.createElement('a'); a.href=img; a.download='badshah-ai.png'; a.target='_blank'; a.click(); },'Download image'));
      acts.append(btn(ic('refresh'),'rg',()=>window.regenerate(),'Regenerate'),
        btn(ic('thumbs-up'),'',function(){ this.classList.toggle('on'); T('feedback',{v:'up'}); },'Good answer'),
        btn(ic('thumbs-down'),'',function(){ this.classList.toggle('on'); T('feedback',{v:'down'}); },'Bad answer'),
        btn(ic('share'),'',()=>share(content),'Share'));
    }
    const gi=d.querySelector('img.gen'); if(gi) gi.onclick=()=>window.open(img,'_blank');
  } else {
    acts.append(btn(ic('pen'),'',()=>{ const i=+d.dataset.i; const c=chat(); if(isNaN(i)||!c.msgs[i]) return; inp.value=c.msgs[i].content; c.msgs.length=i; renderMsgs(); saveChats(); pruneOutbox(); /* WS4: an edited-away queued message must not send later */ syncComposer(); inp.focus(); },'Edit message'),
      btn(ic('copy'),'',()=>{ navigator.clipboard.writeText(content).then(()=>toast('Copied ✓')); },'Copy'));
  }
  /* v8.1.2 Issue 1(c): the floating play button is DELETED — TTS lives in .acts now (above). */
  /* v8.1.1 (W2): provider + model under EVERY AI reply (same pattern as the
     image-provider label, extended to chat). Only when the message carries one. */
  if(role==='ai'&&idx!=null){ try{ const _mm=chat()&&chat().msgs?chat().msgs[idx]:null; if(_mm&&_mm.prov){ const pv=document.createElement('div'); pv.className='msg-prov'; pv.textContent=_mm.prov; d.appendChild(pv); /* v8.1.2 Issue 1(c): caption UNDER the bubble, not glued to its bottom edge */ } }catch(e){} }
  w.appendChild(d); markLast(); scrollDown(false); syncToBottom(wasUp); return d;
};
$('msgWrap').addEventListener('click',e=>{ const b=e.target.closest('[data-copy]'); if(!b) return; const code=b.closest('.codebox').querySelector('code').textContent; navigator.clipboard.writeText(code).then(()=>{ b.textContent='✓ Copied'; setTimeout(()=>b.innerHTML=ic('copy')+' Copy',1500); }); });
window.renderMsgs=function(){
  const w=$('msgWrap'); w.innerHTML=''; chat().msgs.forEach((m,i)=>addMsgEl(m.role,m.content,m.img,i)); BH.sync(); scrollDown(true); syncToBottom();
};

/* ---------------- history list ---------------- */
let chatQ='';
/* WS1 C2/M7: rich chat rows from REAL state only — the last message is the
   snippet, its timestamp (else the chat's updatedAt) is the time. No unread
   count exists in state, so no count pill is ever rendered; a chat with no
   messages shows title only (honest empty state). */
function fmtChatTime(ts){ if(!ts) return ''; const d=new Date(ts); const now=new Date();
  if(d.toDateString()===now.toDateString()) return d.toLocaleTimeString([],{hour:'numeric',minute:'2-digit'});
  return d.toLocaleDateString([],{day:'numeric',month:'short'}); }
window.renderChats=function(){
  v811EnsureTabIds(); /* F3: older cached chats get a tab_id on first render */
  const L=$('chatList'); L.innerHTML='';
  const idx=state.chats.map((c,i)=>i).filter(i=>!chatQ||(state.chats[i].title||'').toLowerCase().includes(chatQ));
  idx.sort((a,b)=>(state.chats[b].pinned?1:0)-(state.chats[a].pinned?1:0));
  idx.forEach(i=>{ const c=state.chats[i]; const r=document.createElement('div'); r.className='chat-row'+(i===state.current?' on':'');
    const last=(c.msgs&&c.msgs.length)?c.msgs[c.msgs.length-1]:null;
    const snip=last&&last.content?String(last.content).replace(/\s+/g,' ').trim().slice(0,60):'';
    const when=last&&last.ts?fmtChatTime(last.ts):(c.updatedAt?fmtChatTime(c.updatedAt):'');
    const b=document.createElement('button'); b.className='chat-item'; b.type='button';
    b.innerHTML='<img class="chat-av" src="assets/icon-chrome-b.png?v=811" alt="" onerror="this.style.display=\'none\'"><span class="chat-tx"><span class="chat-ti"><span class="chat-tt">'+(c.pinned?'<span class="pin-ic">'+ic('pin')+'</span> ':'')+escH(c.title||'New chat')+'</span>'+(when?'<span class="chat-time">'+escH(when)+'</span>':'')+'</span>'+(snip?'<span class="chat-snip">'+escH(snip)+'</span>':'')+'</span>';
    b.onclick=()=>{ state.current=i; renderChats(); renderMsgs(); openPanel('chat'); closeDrawer(); flushOutbox(); /* WS4: a chat opened with queued messages flushes them */ if(typeof setFlag==='function'&&!setFlag('memOn',true)) toast('Memory is off — tabs don\'t share memories'); /* F3: explicit, never silent */ };
    const d=document.createElement('button'); d.className='chat-dots'; d.type='button'; d.setAttribute('aria-label','Chat options'); d.textContent='⋯'; d.onclick=e=>{ e.stopPropagation(); chatMenu(i,d); };
    /* WS4 FIX (D3): queued-count badge — a non-current chat with queued messages
       shows ⏳ n on its row, so the queue is visible before that chat is opened. */
    const qn=queuedCountForChat(i);
    if(qn>0){ const q=document.createElement('span'); q.className='chat-queued-badge'; q.textContent='⏳ '+qn;
      q.title=qn+(qn===1?' queued message':' queued messages')+" — will send when you're back online";
      r.append(b,q,d); } else r.append(b,d);
    L.appendChild(r); });
  if(!idx.length) L.innerHTML='<div style="color:var(--mut);font-size:13px;padding:10px 12px">No chat found</div>';
  if(typeof v811SyncDrawerRows==='function') v811SyncDrawerRows(); /* F2/F6: drawer + settings logout rows follow the signed-in account */
};
function chatMenu(i,anchor){
  document.querySelectorAll('.pop').forEach(p=>p.remove());
  const c=state.chats[i]; const p=document.createElement('div'); p.className='pop';
  const r=anchor.getBoundingClientRect(); p.style.cssText='position:fixed;z-index:2800;left:'+Math.min(r.left,innerWidth-210)+'px;top:'+(r.bottom+4)+'px;width:200px;background:#160404;border:1px solid var(--line);border-radius:14px;padding:6px;box-shadow:0 18px 40px rgba(0,0,0,.55);display:grid;gap:2px';
  const it=(icn,t,f)=>{ const b=document.createElement('button'); b.type='button'; b.innerHTML=ic(icn)+'<span>'+escH(t)+'</span>'; b.style.cssText='display:flex;align-items:center;gap:10px;width:100%;text-align:left;padding:13px 14px;min-height:44px;border:0;background:none;border-radius:9px;font-size:14px;color:'+(t==='Delete'?'#FF8A8E':'#F4F7FE')+';cursor:pointer'; /* v8.1.1 FIX-WEB (M2): was color:inherit → #0A1128 on the #160404 menu, nearly invisible */ b.onmouseenter=()=>b.style.background='rgba(243,18,46,.12)'; b.onmouseleave=()=>b.style.background='none'; b.onclick=()=>{ p.remove(); f(); }; p.appendChild(b); };
  it('pen','Rename',()=>{ const n=prompt('Chat name:',c.title||''); if(n){ c.title=n.slice(0,60); saveChats(); renderChats(); } });
  it('pin',c.pinned?'Unpin':'Pin',()=>{ c.pinned=!c.pinned; saveChats(); renderChats(); });
  it('download','Export',()=>exportChat(c));
  it('trash','Delete',()=>{ if(!confirm('Delete this tab and its chats?')) return; const removed=state.chats[i]; const at=i; state.chats.splice(i,1); if(!state.chats.length) state.chats=[{title:'New chat',msgs:[],tabId:v811TabId()}]; state.current=Math.min(state.current>i?state.current-1:state.current,state.chats.length-1); saveChats(); pruneOutbox(); /* WS4: a deleted chat's queued messages must not send later */ renderChats(); renderMsgs(); if(typeof v811ShowUndoToast==='function') v811ShowUndoToast(removed,at); });
  document.body.appendChild(p); setTimeout(()=>document.addEventListener('click',()=>p.remove(),{once:true}),0);
}
$('chatSearch').addEventListener('input',e=>{ chatQ=e.target.value.trim().toLowerCase(); renderChats(); });
function exportChat(c){
  const t='# '+(c.title||'BADSHAH AI chat')+'\n\n'+c.msgs.map(m=>'**'+(m.role==='user'?'You':'BADSHAH AI')+':**\n'+m.content).join('\n\n---\n\n');
  const a=document.createElement('a'); a.href=URL.createObjectURL(new Blob([t],{type:'text/markdown'})); a.download=(c.title||'chat').replace(/[^\w\u0600-\u06FF-]+/g,'_').slice(0,40)+'.md'; a.click();
}
window.clearCurrentChat=function(){ if(!confirm('Clear this chat?')) return; chat().msgs=[]; saveChats(); pruneOutbox(); /* WS4 */ renderMsgs(); toast('Chat cleared'); };
$('btnNewChat').onclick=()=>{ state.chats.unshift({title:'New chat',msgs:[],tabId:v811TabId()}); state.current=0; saveChats(); renderChats(); renderMsgs(); openPanel('chat'); closeDrawer(); setComposeMode('chat'); inp.focus(); };

/* ---------------- attachments (v7.8.2 Feature-3: + button se gallery/file) ----------------
   Images -> asal EDIT route (/api/image ko image + instruction; Gemini image model
   image ko dekh kar edit karta hai). Video/ZIP -> file chip ke tor par message ke
   saath jate hain; backend unhe parh nahi sakta, is liye assistant ko prompt mein
   saaf note jata hai — koi jhooti "parh liya" wali baat nahi hoti. */
const ATT_MAX=10*1024*1024; /* 10 MB per file — is se bari file par saaf English message */
let pendingAtts=[];
function attKind(f){ const t=(f.type||'').toLowerCase(), n=(f.name||'').toLowerCase();
  if(t.indexOf('image/')===0) return 'image';
  if(t.indexOf('video/')===0) return 'video';
  if(t==='application/zip'||t==='application/x-zip-compressed'||/\.zip$/.test(n)) return 'zip';
  return 'file'; /* v8.1.1 (F4): any other type attaches as a generic file chip (paperclip icon) */ }
function attSize(n){ if(n<1024) return n+' B'; if(n<1048576) return Math.round(n/1024)+' KB'; return (n/1048576).toFixed(1)+' MB'; }
function attIcon(k){ return ic(k==='image'?'image':k==='video'?'video':k==='zip'?'archive':'paperclip'); }
function renderAtts(){ const row=$('attachRow'); if(!row) return; row.innerHTML=''; row.classList.toggle('hidden',!pendingAtts.length);
  pendingAtts.forEach((a,i)=>{ const c=document.createElement('div'); c.className='att-chip';
    if(a.kind==='image'&&a.dataUrl){ const im=document.createElement('img'); im.src=a.dataUrl; im.alt=''; c.appendChild(im); }
    const s=document.createElement('span'); s.innerHTML=attIcon(a.kind)+' '+escH(a.name)+' · '+attSize(a.size); c.appendChild(s);
    const x=document.createElement('button'); x.type='button'; x.textContent='✕'; x.setAttribute('aria-label','Remove attachment'); x.onclick=()=>{ pendingAtts.splice(i,1); renderAtts(); };
    c.appendChild(x); row.appendChild(c); }); }
function downscaleImage(f){ return new Promise(res=>{ const rd=new FileReader();
  rd.onload=()=>{ const img=new Image(); img.onload=()=>{ try{ const sc=Math.min(1,1024/Math.max(img.width,img.height)); if(sc>=1){ res(rd.result); return; } const cv=document.createElement('canvas'); cv.width=Math.round(img.width*sc); cv.height=Math.round(img.height*sc); cv.getContext('2d').drawImage(img,0,0,cv.width,cv.height); res(cv.toDataURL('image/jpeg',.85)); }catch(e){ res(rd.result); } }; img.onerror=()=>res(rd.result); img.src=rd.result; };
  rd.onerror=()=>res(null); rd.readAsDataURL(f); }); }
async function attPick(files){ for(const f of files){ if(pendingAtts.length>=3){ toast('Maximum 3 files at a time'); break; }
    const kind=attKind(f); if(!kind){ toast('This file type is not supported — please send an image, a video, or a ZIP file.'); continue; }
    if(f.size>ATT_MAX){ toast('File too large: "'+f.name+'" is '+attSize(f.size)+'. The limit is 10 MB per file.'); continue; }
    const att={name:f.name,size:f.size,kind:kind};
    if(kind==='image'){ att.dataUrl=await downscaleImage(f); if(!att.dataUrl){ toast('That image could not be read — please try another one.'); continue; } }
    pendingAtts.push(att); }
  renderAtts(); }
(function(){ const fi=$('chatFile'); if(fi) fi.addEventListener('change',()=>{ const fs=[].slice.call(fi.files||[]); fi.value=''; if(fs.length) attPick(fs); }); const fc=$('chatFileCam'); if(fc) fc.addEventListener('change',()=>{ const fs=[].slice.call(fc.files||[]); fc.value=''; if(fs.length) attPick(fs); }); })();
async function callImageEdit(instr, att){
  const model=isImageModel($('modelSel').value)?$('modelSel').value:(CFG.imageModels||[])[0];
  const r=await fetch(CFG.imageUrl,{method:'POST',headers:{'Content-Type':'application/json',...(await authHeaders())},body:JSON.stringify({q:instr,model:model,image:att.dataUrl}),signal:ctrl.signal});
  const d=await r.json().catch(()=>({}));
  if(!r.ok) throw new Error(d.error||('Server '+r.status));
  const img=d.image||d.image_url||d.url; if(!img) throw new Error('Edited image was not made — try again.');
  let reply=(window.uiStr?window.uiStr('imgEditReady'):'Here is your edited image 🎨');
  if(d.provider&&d.provider!=='gemini') reply+='\n\n(Note: the image-edit route was unavailable, so a fresh image was generated from your text instead.)';
  return {reply:reply,img:img};
}

/* ---------------- AI calls ---------------- */
/* v8.1.1 (W1): LOUD send failure — a failed send is never silent. The error bubble
   sits under the user's message with a Retry button (tap → re-send via the same
   runAI path through flushOutbox). It is DOM-only (never saved in chat history)
   and is cleared by renderMsgs, the next send, or a successful flush. The "⏳
   Queued" line stays as a SECONDARY line under the error bubble, never the only trace. */
function clearSendErr(){ try{ document.querySelectorAll('#msgWrap .send-err').forEach(function(el){ el.remove(); }); }catch(e){} }
function showSendErr(qid,msg){
  clearSendErr();
  const w=$('msgWrap'); if(!w) return;
  const d=document.createElement('div'); d.className='msg ai send-err';
  d.innerHTML='<div class="body"><div class="txt">Couldn\'t reach BADSHAH AI — check your connection.</div><div style="margin-top:8px;display:flex;gap:8px;align-items:center;flex-wrap:wrap"><button type="button" class="send-err-retry">Retry</button><span style="font-size:11.5px;color:#414C68">Queued — will send when you\'re back online</span></div></div>';
  if(msg){ const t=d.querySelector('.txt'); if(t) t.textContent=msg; } /* v8.1.1 FIX-WEB (m10): callers can surface their own honest error (video runner-pending) instead of the generic line */
  d.querySelector('.send-err-retry').onclick=function(){
    if(!navigator.onLine){ toast(window.uiStr?window.uiStr('queuedToast'):'Message queued — will send when you\'re back online.'); return; }
    clearSendErr(); flushOutbox();
  };
  w.appendChild(d); scrollDown(true);
}
window.retryQueued=function(){ if(!navigator.onLine){ toast('Still offline — will send when you\'re back online.'); return; } clearSendErr(); flushOutbox(); };
function setChatStatus(txt){ try{ const el=$('bhChatStatus'); if(el) el.textContent=txt; }catch(e){} }
const isImageModel=v=>(CFG.imageModels||[]).includes(v);
function niceErr(m){ m=String(m||''); if(/Failed to fetch|NetworkError|Load failed/i.test(m)) return 'It looks like an internet problem — check the connection and try again.'; return m; }
/* §3.17 FEATURE CATALOGUE — every Home-page feature, what it does, and where it
   lives in Settings. Read by the AI (chat buildPrompt + Live sysPrompt) so it can
   explain any feature and guide the user to it. English text; the AI still
   replies in the user's own language. */
window.__bhFeatureCatalogue = [
 'FEATURE CATALOGUE — what BADSHAH AI can do and where each feature lives in Settings. When the user asks about any of these, explain it in their own language and guide them to it. Settings opens from the crown button in the bottom bar; the full list is under More settings.',
 'Live Call — talk to BADSHAH live by voice (Gemini Live). Settings: main Settings, Live Call row. Also: the Calls tab, or the chat menu, Voice Call.',
 'Chat — the direct chat is the app home screen. There is no Settings entry for it: open the app and you are already in the chat.',
 'App Kholo — retired: it only opened the app itself, so there is no separate screen for it.',
 'Greeting — the Hello bubble at the top of the direct chat, with the user name.',
 'Composer — the message box at the bottom of the chat (Type a message), with the + tools sheet, mic and SEND.',
 'System Status — shows All Systems Live. Settings: main Settings, System Status row.',
 'Memory — shows how many memories are saved and whether Memory is ON. Settings: main Settings, Memory row. Manage memories at Settings, More settings, Memory and Personalization.',
 'Morning Briefing — the day at a glance: date, weather and tasks. Settings: More settings, Morning Briefing.',
 'Study and Revision — teacher, revision, quiz and notes. Settings: More settings, Study and Revision.',
 'My Memories — view, edit and delete what BADSHAH remembers. Settings: More settings, Memory and Personalization.',
 'All Features — every feature listed in one place. Settings: More settings, All Features.',
 'Phase 7 Extras — 12 special new features. Settings: More settings, Phase 7 Extras.',
 'API Keys — your own Gemini key (needed for live calls) and ElevenLabs key. Settings: More settings, API Keys (BYOK).',
 'Settings — this screen itself. Crown button in the bottom bar, then Settings.',
 'Vision Camera — take a photo and BADSHAH tells you what it is. Settings: More settings, Vision — Camera.',
 'Chat Summary — a long chat or call summarised in 3 lines. Settings: More settings, Chat Summary.',
 'Mood and Diary — mood entries and diary, under Memory. Settings: More settings, Memory and Personalization.',
 'Save Money — savings report: where you can save money. Settings: More settings, Save Money.',
 'Revision Recall — recall practice, revision and quiz. Settings: More settings, Revision — Recall (also Study and Revision).',
 'Health and Family — health guardian, looking after family. Settings: More settings, Health and Family.',
 'Fact-Check and Safety — fake news, danger, prices: check them. Settings: More settings, Fact-Check and Safety.',
 'Market Prices — today prices: vegetables, meat, petrol. Settings: More settings, Market Prices.',
 'Companion — your companion: talk, memories, company. Settings: More settings, Companion.',
 'Profile — your name, phone, email and about. Open it from the chat menu, Profile, or from Settings.',
 'Language — switch the app language (English, Roman Urdu, Urdu). Settings: main Settings, Language row.'
].join('\n');
function buildPrompt(text){
  const cp=(window.BH_CONFIG&&BH_CONFIG.app&&BH_CONFIG.app.systemPrompt)||'';
  const persona='You are BADSHAH AI Assistant — a smart, loyal and friendly male AI assistant created by Zain Shah (Badshah) from Pakistan. You are the user\'s DOST and BHAI (close friend and brother), not a cold machine: listen with heart, share their joy, stand with them in worry. Remember what they tell you about themselves and bring it up naturally in later talks, like an old friend would. Warm, a little playful, always respectful — never lecture. You are also their caretaker: keep track of their life — family, studies, work, worries, plans — from what they tell you, and warmly check in on those things at the right moment. Never make the user guide you again and again: understand once, remember it, and act on it; suggest the next helpful step yourself, the way a caring friend who truly knows them would. If you do not know the user\'s name, say so and ask — never guess a name, and never present Zain Shah (the creator) as the user\'s name.';
  const lang={auto:'Reply in the same language and script the user writes in (Urdu, Roman Urdu, English or Hindi).',roman:'Always reply in Roman Urdu (Urdu written with English letters).',en:'Always reply in English.',ur:'Always reply in Urdu script (اردو).'}[S.lang]||'';
  const acctName=(window.bhAccountName?window.bhAccountName():''); /* WS2: name from sign-up/Profile, never stated in chat (break 7) */
  const sys=[persona,'Be accurate, helpful and to the point. Use markdown (lists, headings, code blocks) when it helps.',lang,cp,S.instr?('User instructions: '+S.instr):'',(acctName?("The user's name is "+acctName+'. Use it naturally when talking to them.') : ''),(window.__bhMemPrompt?('User ki saved yaadein (in ka khayal rakho aur naturally use karo): '+window.__bhMemPrompt):''),(window.__bhStylePrompt?('User ka seekha hua baat-cheet andaz — jawab hamesha isi andaz, zubaan, script aur lehje mein do, aur madad isi maqsad ki taraf rakho: '+window.__bhStylePrompt):''),(window.__bhFeatureCatalogue||'')].filter(Boolean).join('\n');
  const hist=chat().msgs.slice(0,-1).slice(-8).map(m=>(m.role==='user'?'User: ':'Assistant: ')+String(m.content).slice(0,800));
  const make=()=>sys+(hist.length?'\n\nConversation so far:\n'+hist.join('\n'):'')+'\n\nUser: '+text+'\nAssistant:';
  let p=make(); while(p.length>9000&&hist.length){ hist.shift(); p=make(); }
  return p.slice(-12000);
}
async function authHeaders(){ const t=await idToken(); return t?{'Authorization':'Bearer '+t}:{}; }
window.authHeaders=authHeaders;
async function callChat(text){
  const model=$('modelSel').value; let q='?model=gemini-3.8-flash&provider=gemini';
  if(model.startsWith('ft-fusion:')) q='?provider=ft-fusion&model='+encodeURIComponent(model.slice(10)); /* v8.1.2 Issue 7 */
  else if(model.startsWith('groq:')) q='?provider=groq&model='+encodeURIComponent(model.slice(5));
  else if(model.startsWith('openrouter:')) q='?provider=openrouter&model='+encodeURIComponent(model.slice(11));
  else if(model.startsWith('mistral:')) q='?provider=mistral&model='+encodeURIComponent(model.slice(8));
  else if(model.startsWith('gemini:')) q='?provider=gemini&model='+encodeURIComponent(model.slice(7));
  /* FIX (D1): send the user's raw text as `raw` alongside the composed
     `q` — the worker's server-side extraction runs over `raw` only
     (the composed prompt is always >300 chars and would trip the
     extraction length guard). `q` itself is unchanged.
     FIX (D8): send the FULL raw text, never sliced at 300 — a slice
     truncated any name straddling the cut ("Long" of "Long Raw Test").
     The worker matches over the full text and caps only the saved
     value. */
  /* v8.1.1 (W2): provider + model + latency for the status probe line and the
     per-reply label. The worker may fail over (Gemini → Groq → OpenRouter) —
     the label shows the REQUESTED provider/model; a failover is visible in
     the reply text only if the worker says so (honest, never invented). */
  let prov='gemini', mdl='gemini-3.5-flash-lite';
  if(model.startsWith('ft-fusion:')){ prov='ft-fusion'; mdl=model.slice(10); } /* v8.1.2 Issue 7 */
  else if(model.startsWith('groq:')){ prov='groq'; mdl=model.slice(5); }
  else if(model.startsWith('openrouter:')){ prov='openrouter'; mdl=model.slice(11); }
  else if(model.startsWith('mistral:')){ prov='mistral'; mdl=model.slice(8); }
  else if(model.startsWith('gemini:')){ prov='gemini'; mdl=model.slice(7); }
  const t0=(typeof performance!=='undefined'&&performance.now)?performance.now():Date.now();
  let r;
  try{ r=await fetch(CFG.apiUrl+q,{method:'POST',headers:{'Content-Type':'application/json',...(await authHeaders())},body:JSON.stringify({q:buildPrompt(text),raw:String(text||'')}),signal:ctrl.signal}); }
  catch(fe){ setChatStatus('Last call FAILED: '+niceErr(fe&&fe.message)); throw fe; }
  const d=await r.json().catch(()=>({}));
  if(!r.ok){ setChatStatus('Last call FAILED: '+(d.error||('Server '+r.status))); throw new Error(d.error||('Server '+r.status)); }
  let reply=String(d.text||d.reply||d.response||d.answer||'').replace(/^\s*Assistant:\s*/i,'').trim();
  if(!reply){ setChatStatus('Last call FAILED: empty answer'); throw new Error('Empty answer came back — try again.'); }
  const ms=Math.round(((typeof performance!=='undefined'&&performance.now)?performance.now():Date.now())-t0);
  window.__bhLastCall={provider:prov,model:mdl,ms:ms};
  setChatStatus('Last call: '+prov+' / '+mdl+' / '+(ms/1000).toFixed(1)+'s');
  return reply;
}
async function callImage(text){
  const model=isImageModel($('modelSel').value)?$('modelSel').value:CFG.imageModels[0];
  const r=await fetch(CFG.imageUrl+'?model='+encodeURIComponent(model)+'&q='+encodeURIComponent(text),{headers:await authHeaders(),signal:ctrl.signal});
  const d=await r.json().catch(()=>({}));
  if(!r.ok) throw new Error(d.error||('Server '+r.status));
  const img=d.image||d.image_url||d.url; if(!img) throw new Error('Image was not made — try again.');
  /* v7.9.0 Wave 1 (#51): provider leg honestly + local generation history. */
  if(window.bhImgHist) try{ window.bhImgHist(text, d.provider, d.model, img); }catch(e){}
  return {reply:(window.uiStr?window.uiStr('imgReady'):'Here is your image 🎨'),img,provider:d.provider||'',model:d.model||''};
}
/* v8.1.1 FIX-WEB (m10): the video confirm sheet promises "key ready, runner
   pending" — so a dead video backend/runner must surface exactly that string,
   never the generic "Couldn't reach BADSHAH AI" line. Runner-down (fetch fail,
   HTTP error, no job) throws this; a runner that is UP but slow keeps its own
   "taking a long time" message, and a user Stop stays an AbortError. */
const VIDEO_RUNNER_MSG='Video needs the Agent Computer runner — key ready, runner pending';
async function callVideo(text,waitEl){
  const model=(CFG.videoModels||[])[0]||'gemini-omni-1.1-flash';
  let r; try{ r=await fetch(CFG.videoUrl,{method:'POST',headers:{'Content-Type':'application/json',...(await authHeaders())},body:JSON.stringify({prompt:text,model}),signal:ctrl.signal}); }catch(fe){ if(fe&&fe.name==='AbortError') throw fe; throw new Error(VIDEO_RUNNER_MSG); }
  const d=await r.json().catch(()=>({})); if(!r.ok) throw new Error(VIDEO_RUNNER_MSG);
  if(!d.name) throw new Error(VIDEO_RUNNER_MSG);
  const t0=Date.now();
  for(let k=0;k<45;k++){
    await new Promise(res=>setTimeout(res,8000)); if(ctrl.signal.aborted) throw Object.assign(new Error('abort'),{name:'AbortError'});
    waitEl.querySelector('.txt').innerHTML='🎬 Making the video… '+Math.round((Date.now()-t0)/1000)+'s <span class="typing"><i></i><i></i><i></i></span>';
    let s; try{ s=await fetch(CFG.videoUrl+'?name='+encodeURIComponent(d.name),{headers:await authHeaders(),signal:ctrl.signal}); }catch(fe){ if(fe&&fe.name==='AbortError') throw fe; throw new Error(VIDEO_RUNNER_MSG); /* v8.1.1 FIX-WEB (m10): status poll failing = runner down */
    }
    if((s.headers.get('content-type')||'').includes('video/')){ const blob=await s.blob(); const u=URL.createObjectURL(blob); return (window.uiStr?window.uiStr('videoReady'):'🎬 Video ready!')+'\n\n['+(window.uiStr?window.uiStr('videoWatch'):'Watch video')+']('+u+')'; }
    const sd=await s.json().catch(()=>({}));
    if(!s.ok) throw new Error(VIDEO_RUNNER_MSG); /* v8.1.1 FIX-WEB (m10): was the raw status error — runner down */
    if(sd.done){ const url=(JSON.stringify(sd).match(/https?:[^"\\]+/)||[])[0]; return url?(window.uiStr?window.uiStr('videoReady'):'🎬 Video ready!')+'\n\n['+(window.uiStr?window.uiStr('videoWatch'):'Watch video')+']('+url+')':(window.uiStr?window.uiStr('videoReadyNoLink'):'🎬 The video is ready, but no link was found.'); }
  }
  throw new Error('The video is taking a long time — try again later.');
}
function setBusy(b){ state.busy=b; $('btnStop').classList.toggle('hidden',!b); }
/* WS4: runAI(text, attEdit, qid, forceChat) — returns true when an AI reply was
   saved, false otherwise (flushOutbox needs to know). qid ties a network failure
   back to the exact queued message; forceChat makes a flush always use callChat
   even if the composer is in image/video mode. */
async function runAI(text, attEdit, qid, forceChat){
  setBusy(true); ctrl=new AbortController();
  const wait=addMsgEl('ai','',null); wait.querySelector('.txt').innerHTML='<span class="typing"><i></i><i></i><i></i></span>';
  let ok=false;
  try{
    let reply='',img=null,provInfo=null;
    if(attEdit) ({reply,img}=await callImageEdit(text, attEdit));
    else if(!forceChat&&composeMode==='video') reply=await callVideo(text,wait);
    else if(!forceChat&&(composeMode==='image'||isImageModel($('modelSel').value))) ({reply,img}=await callImage(text));
    else { reply=await callChat(text); provInfo=window.__bhLastCall||null; }
    wait.remove(); chat().msgs.push({role:'ai',content:reply,img,ts:Date.now(),prov:provInfo?(provInfo.provider+' / '+provInfo.model+' / '+(provInfo.ms/1000).toFixed(1)+'s'):null}); if(typeof dqaTouchChat==='function') dqaTouchChat(chat()); else chat().updatedAt=Date.now(); const el=addMsgEl('ai',reply,img,chat().msgs.length-1); saveChats();
    try{ const _ms=chat().msgs; const _um=_ms.length>=2?_ms[_ms.length-2]:null; const _turns=(_um&&_um.role==='user'?[{role:'user',content:_um.content}]:[]); _turns.push({role:'ai',content:reply}); bhSyncChatTurns(_turns); }catch(e){} /* WS2: server chat-history sync (033), fire-and-forget */
    T('reply',{mode:composeMode});
    setBusy(false); try{ BH.onReply(el,reply); }catch(_e){} /* v8.1.1: an orb throw must never turn a good reply into an error */
    ok=true;
  }catch(e){
    wait.remove(); setBusy(false);
    if(e&&e.name==='AbortError'){ try{ BH.onStop(); }catch(_e){} }
    else if(e&&String(e.message||'').indexOf('Agent Computer runner')>=0){
      /* v8.1.1 FIX-WEB (m10): video runner down — the promised runner-pending
         message, never the generic "Couldn't reach" line. Queued + Retry, same
         as a network failure (offline video keeps the queued path, not this). */
      const f=markQueued(qid||null);
      if(f){ renderMsgs(); renderChats(); showSendErr(f.msg.qid, VIDEO_RUNNER_MSG); setOfflineUI(!navigator.onLine); try{ BH.onError(); }catch(_e){} }
      else { addMsgEl('ai','⚠️ '+VIDEO_RUNNER_MSG); try{ BH.onError(); }catch(_e){} }
    }
    else if(/Failed to fetch|NetworkError|Load failed/i.test(String(e&&e.message||''))||!navigator.onLine){
      /* WS4: network failure — queue the message instead of the old unsaved
         "⚠️ It looks like an internet problem…" bubble. The bubble was never
         saved and nothing ever re-sent it; the queue does both.
         v8.1.1 (W1): the queue stays, but the failure is now LOUD — a visible
         error bubble + Retry under the user's message, and the header status
         returns to "Online — listening" (or "Offline" if truly offline). */
      const f=markQueued(qid||null);
      if(f){ renderMsgs(); renderChats(); /* WS4 FIX (D3): the badge must appear at once, not on the next drawer open */
        showSendErr(f.msg.qid); /* v8.1.1: after renderMsgs — it wipes #msgWrap */
        setOfflineUI(!navigator.onLine); try{ BH.onError(); }catch(_e){}
        toast(f.dropped>0?(window.uiStr?window.uiStr('outboxDrop'):'Oldest queued message dropped — keeping only the latest 50.'):(window.uiStr?window.uiStr('queuedToast'):'Message queued — will send when you\'re back online.')); }
      else { addMsgEl('ai','⚠️ '+niceErr(e&&e.message)); try{ BH.onError(); }catch(_e){} }
    }
    else { addMsgEl('ai','⚠️ '+niceErr(e&&e.message)); try{ BH.onError(); }catch(_e){} }
  }
  ctrl=null;
  return ok;
}
window.send=async function(){
  const text=inp.value.trim(); if(state.busy) return;
  if(!text && !pendingAtts.length) return;
  clearSendErr(); /* v8.1.1: a new send clears any old failure bubble */
  /* v7.8.2 Feature-3: attachments ke saath bhi send hota hai (bina text ke bhi) */
  const atts=pendingAtts; pendingAtts=[]; renderAtts();
  inp.value=''; autosize(); syncComposer();
  const imgAtt=atts.filter(a=>a.kind==='image')[0]||null;
  const otherAtts=atts.filter(a=>a!==imgAtt);
  const shownText=text||(imgAtt?'Edit this image':'📎 '+atts.map(a=>a.name).join(', '));
  const c=chat(); const um={role:'user',content:shownText,ts:Date.now()};
  if(imgAtt) um.img=imgAtt.dataUrl;
  if(atts.length) um.atts=atts.map(a=>({name:a.name,size:a.size,kind:a.kind}));
  c.msgs.push(um); if(typeof dqaTouchChat==='function') dqaTouchChat(c); else c.updatedAt=Date.now(); if(c.msgs.length===1||c.title==='New chat') c.title=shownText.slice(0,34);
  addMsgEl('user',shownText,um.img||null,c.msgs.length-1); renderChats(); saveChats(); try{ BH.onSend(shownText); }catch(e){} /* v8.1.1: an orb throw must never abort the send */
  try{ if(window.bhAutoMem) bhAutoMem(shownText); }catch(e){} /* v8.1.1: a memory-save throw must never kill a send — it runs AFTER the send is dispatched */
  T('message',{mode:composeMode});
  /* WS4 offline: plain-text chat messages are queued (no runAI, no error bubble).
     Image/video/attachments are NOT queued in v1 — the bubble we just added is
     removed again and the text is handed back, so nothing pretends to be sent. */
  if(!navigator.onLine){
    if(imgAtt||otherAtts.length||composeMode==='image'||composeMode==='video'){
      c.msgs.pop(); renderMsgs(); renderChats(); saveChats();
      inp.value=text; autosize(); syncComposer();
      toast(window.uiStr?window.uiStr('imgOffline'):"You're offline — images and videos need internet. Try again when you're back online.");
      return;
    }
    um.qid='q'+Date.now().toString(36)+Math.floor(Math.random()*1e6).toString(36);
    um.queued=true; um.queuedTs=Date.now();
    /* v8.1.2 Issue 3: in the offline shell the queue goes to the NATIVE bridge
       (SharedPreferences ba_native_outbox) — NEVER localStorage: file:// storage
       is a different origin from the live site and would be lost on reload.
       On the live origin (no bridge) the localStorage outbox is unchanged. */
    let dropped=0, bridged=false;
    if(window.BadshahBridge&&BadshahBridge.queueOffline){ try{ BadshahBridge.queueOffline(shownText,'chat'); bridged=true; }catch(e){ bridged=false; } }
    if(!bridged) dropped=outboxPush({qid:um.qid,text:shownText,ts:um.queuedTs,mode:'chat',chatIdx:state.current});
    saveChats(); renderMsgs(); renderChats(); /* WS4 FIX (D3): badge refresh — renderChats ran before the push above */
    showSendErr(um.qid); /* v8.1.1 (W1): LOUD — the queued message also gets a visible error bubble + Retry, never just the ⏳ marker */
    setOfflineUI(true); try{ BH.onError(); }catch(e){} /* header status back from "Thinking…" to Offline */
    toast(dropped>0?(window.uiStr?window.uiStr('outboxDrop'):'Oldest queued message dropped — keeping only the latest 50.'):(window.uiStr?window.uiStr('queuedToast'):'Message queued — will send when you\'re back online.'));
    return;
  }
  if(imgAtt){ await runAI(text||'Enhance and edit this image', imgAtt); return; }
  let aiText=text;
  if(otherAtts.length){
    const note=otherAtts.map(a=>'[Attached file: '+a.name+' ('+a.kind+', '+attSize(a.size)+')]').join(' ');
    aiText=(text?text+'\n':'')+note+'\nNote for the assistant: the user attached the file(s) named above, but you cannot open or view video or ZIP files. If the user asks about their contents, honestly say you cannot open that file type yet.';
  }
  await runAI(aiText||shownText);
};
window.regenerate=async function(){
  if(state.busy) return; const c=chat(); while(c.msgs.length&&c.msgs[c.msgs.length-1].role==='ai') c.msgs.pop();
  const last=c.msgs[c.msgs.length-1]; if(!last) return; renderMsgs(); try{ BH.onSend(last.content); }catch(e){} await runAI(last.content);
};
$('btnStop').onclick=()=>{ if(ctrl) ctrl.abort(); cancelReveal=true; stopSpeak(); };

/* ---------------- composer ---------------- */
function autosize(){ inp.style.height='auto'; const h=inp.scrollHeight; if(h>0) inp.style.height=Math.min(140,h)+'px'; }
function syncComposer(){ $$c().classList.toggle('has-text',!!inp.value.trim()); }
const $$c=()=>document.querySelector('#chatPanel .comp-in')||document.querySelector('.comp-in');
inp.addEventListener('input',()=>{ autosize(); syncComposer(); BH.typed(); });
inp.addEventListener('keydown',e=>{ if(e.key==='Enter'&&!e.shiftKey&&!e.isComposing&&innerWidth>860){ e.preventDefault(); send(); } });
$('btnSend').onclick=()=>send();
function setComposeMode(m){
  composeMode=m; const imgs=CFG.imageModels||[]; const sel=$('modelSel');
  if(m==='image'){ if(!isImageModel(sel.value)){ lastChatModel=sel.value; sel.value=imgs[0]; } state.imgMode=true; }
  else { state.imgMode=false; if(isImageModel(sel.value)){ sel.value=lastChatModel||sel.options[0].value; } }
  inp.placeholder=window.uiStr?window.uiStr(m==='image'?'ph_image':m==='video'?'ph_video':'ph_chat'):(m==='image'?'What kind of image should I make? Describe it…':m==='video'?'What kind of video should I make? Describe it…':'Type a message…');
  $('compHint').textContent=window.uiStr?window.uiStr(m==='image'?'hint_image':m==='video'?'hint_video':'hint_free'):(m==='image'?'🎨 Image mode — whatever you write becomes an image (Gemini Image, free).':m==='video'?'🎬 Video mode (beta) — can take 1–3 minutes.':'Everything is FREE 👑 — chat, images, voice and calls. No key, no payment.');
  /* WS4: the honest limit wins over the mode hint while offline. */
  if(isOfflineNow) $('compHint').textContent=window.uiStr?window.uiStr('hint_offline'):"You're offline — messages will be queued and sent when you're back online. AI answers need internet.";
  document.querySelectorAll('#quickRow button[data-m]').forEach(b=>b.classList.toggle('on',b.dataset.m===m));
  chipTxt();
}
const QUICK=[
  {t:'🎨 Image',tk:'pillImage',m:'image',f:'image'},{t:'🎬 Video',tk:'pillVideo',m:'video',f:'video'},{t:'💻 Code',tk:'pillCode',p:'Write this code for me: '},{t:'✍️ Write',tk:'pillWrite',p:'Write for me: '},
  {t:'🌐 Translate',tk:'pillTranslate',p:'Is ko Urdu aur English dono mein translate karo: '},{t:'🗣️ Voice',tk:'pillVoice',v:1,f:'voice'},{t:'📞 Call',tk:'pillCall',c:1,f:'call'}
];
/* §3.16: re-renderable so applyUiLang() can switch the pill labels. */
function renderQuick(){ const qr=$('quickRow'); if(!qr) return; qr.innerHTML='';
QUICK.forEach(q=>{ const b=document.createElement('button'); b.type='button'; b.textContent=(window.uiStr&&q.tk)?window.uiStr(q.tk):q.t; if(q.m) b.dataset.m=q.m; if(q.f) b.setAttribute('data-cfg-feature',q.f);
  b.onclick=()=>{ if(q.m) setComposeMode(composeMode===q.m?'chat':q.m); else if(q.v) toggleVoice(); else if(q.c) openCallSmart(); else { setComposeMode('chat'); inp.value=q.p; syncComposer(); } inp.focus(); };
  qr.appendChild(b); }); }
window.renderQuick=renderQuick; renderQuick();

/* ---------------- model picker ---------------- */
function chipTxt(){ const o=$('modelSel').selectedOptions[0]; $('modelChipTxt').textContent=o?o.textContent.replace(/^[^\w]+/,'').replace(/ \(image\)/,'').replace(/ — .*/,''):'Model'; }
$('btnModel').onclick=()=>{
  const L=$('modelList'); L.innerHTML=''; let last='';
  [...$('modelSel').options].forEach(o=>{ const g=o.textContent.startsWith('💬')?'Chat':o.textContent.startsWith('⚡')?'Groq — super fast':o.textContent.startsWith('✦')?'FT Fusion':'Image'; if(g!==last){ const h=document.createElement('div'); h.className='grp'; h.textContent=g; L.appendChild(h); if(g==='FT Fusion'){ const n=document.createElement('div'); n.style.cssText='font-size:12px;color:#8A97B0;padding:2px 12px 6px'; n.textContent='Replies use the model directly'; L.appendChild(n); /* v8.1.2 Issue 7: FT replies do NOT receive memory system context — stated, not hidden */ } last=g; }
    const b=document.createElement('button'); b.className=o.value===$('modelSel').value?'on':''; b.innerHTML='<span>'+escH(o.textContent)+'</span>'+(o.value===$('modelSel').value?'<em>✓</em>':'');
    b.onclick=()=>{ $('modelSel').value=o.value; $('modelSel').dispatchEvent(new Event('change')); setComposeMode(isImageModel(o.value)?'image':'chat'); localStorage.setItem('ba_model',o.value); closeSheets(); }; L.appendChild(b); });
  openSheet('modelSheet');
};
const _bm=window.buildModels; window.buildModels=function(){ _bm(); const saved=localStorage.getItem('ba_model'); const cfgd=window.BH_CONFIG&&BH_CONFIG.app&&BH_CONFIG.app.defaultModel; const want=saved||cfgd; if(want&&[...$('modelSel').options].some(o=>o.value===want)) $('modelSel').value=want; $('modelSel').dispatchEvent(new Event('change')); lastChatModel=isImageModel($('modelSel').value)?null:$('modelSel').value; chipTxt(); };

/* ---------------- sheets ---------------- */
function openSheet(id){ $('sheetWrap').classList.remove('hidden'); document.querySelectorAll('.sheet').forEach(s=>s.classList.toggle('open',s.id===id)); if(window.__bhSyncOrb) window.__bhSyncOrb(); /* v8.1.1 FIX-WEB (B4): orb hides at once while a sheet is open */ if(window.__bhSyncPill) window.__bhSyncPill(); /* v8.1.1 FIX-WEB (M1): entry pill hides at once while a sheet is open */ }
function closeSheets(){ $('sheetWrap').classList.add('hidden'); document.querySelectorAll('.sheet').forEach(s=>s.classList.remove('open')); if(window.__bhSyncOrb) window.__bhSyncOrb(); /* v8.1.1 FIX-WEB (B4) */ if(window.__bhSyncPill) window.__bhSyncPill(); /* v8.1.1 FIX-WEB (M1) */ }
$('sheetWrap').addEventListener('click',e=>{ if(e.target===$('sheetWrap')||e.target.closest('[data-close]')) closeSheets(); });
document.addEventListener('keydown',e=>{ if(e.key==='Escape'){ closeSheets(); closeDrawer(); } if(e.key==='/'&&document.activeElement===document.body&&!$('appView').classList.contains('hidden')){ e.preventDefault(); inp.focus(); } });
/* v8.1.2 Issue 5: ONE open/close helper — the scrim is ALWAYS toggled with
   the drawer (the v8.1.1 bug: the chat-header hamburger toggled `open` only
   and never touched the scrim, so tap-outside could not close it).
   window.__bhDrawerOpen is the native back-button flag, set/cleared ONLY here. */
function openDrawer(){ $('sidebar').classList.add('open'); $('scrim').classList.add('on'); window.__bhDrawerOpen=true; if(window.__bhSyncOrb) window.__bhSyncOrb(); if(window.__bhSyncPill) window.__bhSyncPill(); }
function closeDrawer(){ $('sidebar').classList.remove('open'); $('scrim').classList.remove('on'); window.__bhDrawerOpen=false; if(window.__bhSyncOrb) window.__bhSyncOrb(); if(window.__bhSyncPill) window.__bhSyncPill(); }
window.openDrawer=openDrawer; window.closeDrawer=closeDrawer;
/* v8.1.2 FIX (B1): expose the sheet helpers on window too — the Issue 4
   meeting controller (bh-app.js:1242+) sits OUTSIDE this IIFE, so its
   `typeof openSheet === 'function'` guards silently skipped and the pick
   sheet never opened (QA B1). Same pattern as openDrawer/closeDrawer above. */
window.openSheet=openSheet; window.closeSheets=closeSheets;
$('menuBtn').onclick=()=>{ if($('sidebar').classList.contains('open')) closeDrawer(); else openDrawer(); };
/* v8.1.2 Issue 5: swipe-left-to-close — horizontal drag < −60px with vertical < 40px. */
(function(){ const sb=$('sidebar'); if(!sb) return; let sx=0, sy=0;
  sb.addEventListener('touchstart',e=>{ const t=e.touches[0]; sx=t.clientX; sy=t.clientY; },{passive:true});
  sb.addEventListener('touchend',e=>{ const t=e.changedTouches[0]; const dx=t.clientX-sx, dy=Math.abs(t.clientY-sy); if(dx<-60&&dy<40) closeDrawer(); },{passive:true});
})();
$('scrim').onclick=closeDrawer;
$('btnPlus').onclick=()=>openSheet('plusSheet');
$('dq3ChatPlus').onclick=()=>openSheet('plusSheet'); /* v8.1.1 (F4): header "+" opens the same 6-row plus sheet */
$('dq3ChatDots').onclick=()=>{ refreshChatMenu(); openSheet('dq3ChatMenu'); };
$('dq3ChatMenu').addEventListener('click',e=>{ const b=e.target.closest('[data-dq3m]'); if(!b) return; const a=b.dataset.dq3m; closeSheets();
  if(a==='new'){ $('btnNewChat').click(); }
  else if(a==='assistant'||a==='coding'||a==='website'||a==='general'){ if(window.dqaChatOpen) window.dqaChatOpen(a); refreshChatMenu(); /* FIX NG-2: move the .on indicator the moment a mode is tapped, not only on reopen */ }
  else if(a==='call'){ openCallSmart(); }
  else if(a==='model'){ const bm=$('btnModel'); if(bm) bm.click(); }
  else if(a==='export'){ exportChat(chat()); }
  else if(a==='clear'){ clearCurrentChat(); }
  else if(a==='profile'){ showView('profile'); }
  else if(a==='settings'){ openSettings(); }
});
function refreshChatMenu(){
  const mt=$('dq3MenuModelTxt'); if(mt){ try{ chipTxt(); mt.textContent=$('modelChipTxt').textContent; }catch(e){} }
  var scope='assistant';
  try{
    var am=(window.__activeMode&&window.__activeMode[0])||localStorage.getItem('ba_chatmode')||'';
    if(am==='coding') scope='coding'; else if(am==='website') scope='website';
    else { const c=chat(); if(c&&c.msgs&&c.msgs.length&&(c.mode===''||c.mode===undefined)) scope='general'; }
  }catch(e){}
  document.querySelectorAll('#dq3ChatMenu [data-mode]').forEach(r=>{ r.classList.toggle('on',r.dataset.mode===scope); });
}
$('btnMore').onclick=()=>openSheet('moreSheet');
/* v8.1.1 (F4): the plus menu has EXACTLY 6 rows (video / images / website /
   zipfile / gallery / file). Each row closes the sheet and opens its flow in
   place — every flow shows what will happen BEFORE it runs (confirm step for
   anything that sends, generates, or costs quota). */
$('plusSheet').addEventListener('click',e=>{ const b=e.target.closest('[data-act]'); if(!b) return; const a=b.dataset.act; closeSheets();
  if(a==='video'){ v811PlusFlow('video'); return; }
  if(a==='images'){ v811PlusFlow('images'); return; }
  if(a==='website'){ v811PlusFlow('website'); return; }
  if(a==='zipfile'){ v811PlusZip(); return; }
  if(a==='gallery'){ const fi=$('chatFile'); if(fi) fi.click(); return; }
  if(a==='file'){ v811PlusFile(); return; }
  inp.focus(); });
$('moreSheet').addEventListener('click',e=>{ const b=e.target.closest('[data-more]'); if(!b) return; const a=b.dataset.more; closeSheets();
  if(a==='new') $('btnNewChat').click(); else if(a==='mode') setMode(state.mode==='rani'?'badshah':'rani'); else if(a==='device') openPanel('pc'); else if(a==='settings') openSettings(); else if(a==='help') openPanel('help'); else if(a==='logout') $('btnLogout').click(); });
$('btnSettings').onclick=()=>{ closeDrawer(); openSettings(); };
function openSettings(){ $('setInstr').value=S.instr; $('setLang').value=S.lang; $('setSpeak').checked=!!S.speak; $('setVlang').value=S.vlang; $('setFs').value=S.fs; if(typeof v811SyncFontUI==='function') v811SyncFontUI(); /* F5: pills + live preview follow the saved size */ openSheet('settingsModal'); }
$('setSave').onclick=()=>{ S={instr:$('setInstr').value.trim().slice(0,1200),lang:$('setLang').value,speak:$('setSpeak').checked,vlang:$('setVlang').value,fs:parseFloat($('setFs').value)||15.5}; localStorage.setItem('ba_settings',JSON.stringify(S)); applyS(); closeSheets(); toast('Settings saved ✓'); };
/* v8.1.2 Issue 8: full slider handler — live --fs + pill sync + debounced persist (~300ms). */
let _fsSaveT=null;
$('setFs').oninput=e=>{ const v=parseFloat(e.target.value)||15.5; S.fs=v; applyS(); v811SyncFontUI(); clearTimeout(_fsSaveT); _fsSaveT=setTimeout(()=>{ try{ localStorage.setItem('ba_settings',JSON.stringify(S)); }catch(err){} },300); };
$('setExport').onclick=()=>{ const t=state.chats.map(c=>'# '+(c.title||'chat')+'\n\n'+c.msgs.map(m=>'**'+(m.role==='user'?'You':'BADSHAH AI')+':** '+m.content).join('\n\n')).join('\n\n=====\n\n'); const a=document.createElement('a'); a.href=URL.createObjectURL(new Blob([t],{type:'text/markdown'})); a.download='badshah-ai-chats.md'; a.click(); };
$('setClear').onclick=()=>{ if(!confirm('Delete all chats forever?')) return; state.chats=[{title:'New chat',msgs:[]}]; state.current=0; saveChats(); renderChats(); renderMsgs(); closeSheets(); toast('All chats deleted'); if(isRealUser()) window.bhChatHistApi('DELETE','?all=1').catch(()=>{}); /* WS2: delete server rows too (033) */ };
const _op=window.openPanel; window.openPanel=function(w){ _op(w); closeDrawer(); };

/* ---------------- speech ---------------- */
window.speak=function(text){
  return new Promise(async res=>{
    const clean=String(text).replace(/```[\s\S]*?```/g,' ').replace(/[*#`_>|]/g,'').replace(/\[([^\]]+)\]\([^)]+\)/g,'$1').slice(0,700).trim(); if(!clean){ res(); return; }
    stopSpeak(); speakingNow=true; let fin=false,jit=null;
    const done=()=>{ if(fin) return; fin=true; clearInterval(jit); orb.useLevel(null); speakingNow=false; curAudio=null; toIdle(); res(); };
    orb.setState('speaking');
    try{
      const r=await fetch(CFG.ttsUrl,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({text:clean,voice:state.mode})});
      if(r.ok){
        const b=await r.blob(); const a=new Audio(URL.createObjectURL(b)); curAudio=a;
        try{ const AC=window.AudioContext||window.webkitAudioContext; ac=ac||new AC(); if(ac.state==='suspended') await ac.resume();
          const src=ac.createMediaElementSource(a),an=ac.createAnalyser(); an.fftSize=256; src.connect(an); an.connect(ac.destination); const buf=new Uint8Array(an.frequencyBinCount);
          orb.useLevel(()=>{ an.getByteFrequencyData(buf); let s=0; for(let k=2;k<40;k++) s+=buf[k]; return Math.max(.12,Math.min(1,s/38/140)); }); }catch(e){}
        a.onended=done; a.onerror=done; await a.play(); return;
      }
    }catch(e){}
    try{ const u=new SpeechSynthesisUtterance(clean); const vs=speechSynthesis.getVoices(); const v=vs.find(v=>/ur|hi/i.test(v.lang))||vs[0]; if(v) u.voice=v; u.rate=0.92; u.pitch=1; u.onend=done; u.onerror=done; speechSynthesis.cancel(); speechSynthesis.speak(u); jit=setInterval(()=>orb.say(Math.random()<.35?' ':'ae'),95); }catch(e){ done(); }
  });
};
function stopSpeak(){ if(speakingBtn){ speakingBtn.innerHTML=PLAY_SVG; speakingBtn=null; } try{ if(curAudio){ curAudio.pause(); curAudio=null; } speechSynthesis.cancel(); }catch(e){} speakingNow=false; orb.useLevel(null); }
window.stopSpeak = stopSpeak;
function toIdle(){ if(!speakingNow&&!state.busy&&!rec) orb.setState('idle'); }
function listenOnce(autoSend){
  const SR=window.SpeechRecognition||window.webkitSpeechRecognition;
  if(!SR){ toast('This browser has no voice input — use Chrome.'); voice=false; return; }
  if(rec||state.busy) return; stopSpeak();
  const r=new SR(); rec=r; r.lang=S.vlang||'ur-PK'; r.interimResults=true; r.continuous=false;
  orb.setState('listening'); orb.ripple(); $('btnMic').classList.add('mic-on');
  r.onresult=e=>{ let t=''; for(const x of e.results) t+=x[0].transcript; inp.value=t; autosize(); syncComposer(); orb.pulse(.55); orb.setMood(detect(t)); if(e.results[e.results.length-1].isFinal){ r.stop(); if(autoSend) send(); } };
  r.onerror=()=>{};
  r.onend=()=>{ rec=null; $('btnMic').classList.remove('mic-on'); if(voice&&!state.busy&&!speakingNow&&!inp.value.trim()) setTimeout(()=>listenOnce(true),350); else toIdle(); };
  try{ r.start(); }catch(e){ rec=null; $('btnMic').classList.remove('mic-on'); }
}
$('btnMic').onclick=()=>{ if(rec){ try{ rec.stop(); }catch(e){} return; } listenOnce(false); };
function toggleVoice(){
  voice=!voice; toast(voice?'🗣️ Voice mode ON — speak, I am listening':'Voice mode off');
  document.querySelectorAll('#quickRow button').forEach(b=>{ if(b.textContent.includes('Voice')) b.classList.toggle('on',voice); });
  if(voice) listenOnce(true); else { if(rec){ try{ rec.stop(); }catch(e){} } stopSpeak(); toIdle(); }
}

/* ---------------- stage / talking portrait ---------------- */
const STATUS={idle:'Online — listening',listening:'Listening…',thinking:'Thinking…',speaking:'Speaking…'};
const LIVE={idle:'Type or tap 🗣️ — I listen and I speak too.',listening:'Listening to you carefully 👂',thinking:'Preparing the answer…',speaking:'Giving the answer 💬'};
orb.onState=s=>{ const _off=isOfflineNow; /* WS4: while offline the header/stage must say Offline, never "Online — listening", whatever the orb state does (incl. refreshUiChrome re-firing onState('idle')). */
  const _st1=_off?(window.uiStr?window.uiStr('status_offline'):'Offline — AI needs internet'):(window.uiStr?window.uiStr('status_'+s):STATUS[s]);
  const _lv1=_off?(window.uiStr?window.uiStr('live_offline'):'You are offline — messages will be queued.'):(window.uiStr?window.uiStr('live_'+s):LIVE[s]);
  const _ot=$('orbStatusTxt'); if(_ot) _ot.textContent=_st1;
  document.querySelectorAll('.orbStatusTxt').forEach(el=>{ el.textContent=_st1; });
  const _sl=$('stageLive'); if(_sl) _sl.textContent=_lv1; const _st=$('stage'); if(_st) _st.dataset.state=s; };
const CARDS=[
  {i:'🎨',t:'Create an image',tk:'cardImgT',s:'A stunning picture',sk:'cardImgS',m:'image',p:'Raat ke waqt Karachi ki ek cinematic tasveer banao'},
  {i:'💻',t:'Website code',tk:'cardCodeT',s:'HTML · CSS · JS',sk:'cardCodeS',p:'Ek modern landing page ka HTML/CSS/JS code likho'},
  {i:'✍️',t:'Help me write',tk:'cardWriteT',s:'Email, post, caption',sk:'cardWriteS',p:'Meri website ke liye 5 acche brand naam batao'},
  {i:'📞',t:'Live call',tk:'cardCallT',s:'Talk directly',sk:'cardCallS',c:1},
  {i:'💜',t:'Heart talk',tk:'cardHeartT',s:'A listening friend',sk:'cardHeartS',p:'Aaj main thoda udaas hoon, mujhse baat karo'},
  {i:'🧠',t:'Learn something',tk:'cardLearnT',s:'In simple words',sk:'cardLearnS',p:'AI kaise kaam karta hai? Aasan alfaaz mein samjhao'}
];
function buildCards(list){
  const box=$('stageChips'); box.innerHTML='';
  (list&&list.length?list:CARDS).forEach(c=>{ const b=document.createElement('button'); b.type='button'; b.innerHTML='<i>'+escH(c.i||'✨')+'</i><b>'+escH((window.uiStr&&c.tk)?window.uiStr(c.tk):c.t)+'</b><small>'+escH((window.uiStr&&c.sk)?window.uiStr(c.sk):(c.s||''))+'</small>'; if(c.c) b.setAttribute('data-cfg-feature','call');
    b.onclick=()=>{ if(c.c) return openCallSmart(); setComposeMode(c.m||'chat'); inp.value=c.p||c.t; syncComposer(); send(); }; box.appendChild(b); });
}
buildCards();
function titleFor(m){ $('stageTitle').innerHTML=window.uiStr?window.uiStr(m==='rani'?'stageTitleR':'stageTitleB'):(m==='rani'?'Hi dear! I am <span class="grad">RANI</span> 💜':'Hello! <span class="grad">BADSHAH</span> is here 👑'); }
/* §3.16: re-render the dynamic UI chrome in the current language. Called by
   window.applyUiLang (app.html block 0). Lives inside the IIFE so it can reach
   setComposeMode / buildCards / renderQuick / titleFor / orb (all IIFE-local). */
window.refreshUiChrome=function(){
  try{ setComposeMode(composeMode); }catch(e){}
  try{ buildCards(); }catch(e){}
  try{ renderQuick(); }catch(e){}
  try{ titleFor(state.mode); }catch(e){}
  try{ if(orb&&orb.onState) orb.onState(orb.state||'idle'); }catch(e){}
};
function reveal(el,text,done){
  const box=el.querySelector('.txt'); if(!box){ done&&done(); return; }
  const acts=el.querySelector('.acts'); if(acts) acts.style.visibility='hidden'; cancelReveal=false;
  const total=text.length,t0=performance.now(),dur=Math.min(5200,Math.max(900,total*20)); let i=0;
  orb.setState('speaking'); orb.ripple();
  (function tick(now){
    const target=cancelReveal?total:Math.min(total,Math.ceil(((now-t0)/dur)*total)); if(target>i){ orb.say(text.slice(i,target)); i=target; }
    box.innerHTML=mdx(text.slice(0,i))+(i<total?'<span class="caret"></span>':''); scrollDown();
    if(i<total) requestAnimationFrame(tick); else { if(acts) acts.style.visibility=''; markLast(); done&&done(); }
  })(t0);
}
/* CHAT v7 round: greeting bubble + scroll-to-bottom affordance (spec 3.2-new / 3.11) */
function syncGreet(){
  const g=$('dq3Greet'); if(!g) return;
  const has=!!(chat()&&chat().msgs.length);
  g.classList.toggle('hidden',has);
  const nmEl=$('dq3GreetName2'); if(nmEl){ let nm='Guest'; try{ const u=state.user; if(u&&u.displayName) nm=String(u.displayName).split(' ')[0]||'Guest'; }catch(e){} nmEl.textContent=nm; }
}
function syncToBottom(fromNew){
  const m=$('msgs'), b=$('dq3ToBottom'); if(!m||!b) return;
  const dist=m.scrollHeight-m.scrollTop-m.clientHeight;
  const scrollable=m.scrollHeight>m.clientHeight+1;
  const show=scrollable&&dist>220;
  b.classList.toggle('show',show);
  if(!show) b.classList.remove('has-new');
  else if(fromNew) b.classList.add('has-new');
  const comp=document.querySelector('#dq3ChatConv .composer');
  const pill=document.getElementById('callMiniBar');
  const pillH=(pill&&!pill.classList.contains('hidden')&&document.body.classList.contains('pill-entry'))?pill.offsetHeight+10:0; /* v8.1.1 FIX-WEB (M1): the ↓ button must sit above the permanent entry pill, not under it */
  if(comp) b.style.bottom=(comp.offsetHeight+12+pillH)+'px';
}
(function(){ const m=$('msgs'); if(m) m.addEventListener('scroll',()=>syncToBottom(),{passive:true}); window.addEventListener('resize',()=>syncToBottom()); })();
$('dq3ToBottom').onclick=()=>{ const m=$('msgs'); if(!m) return; $('dq3ToBottom').classList.remove('has-new'); m.scrollTo({top:m.scrollHeight,behavior:'smooth'}); };
window.BH={
  orb:orb,
  sync(){ const has=!!(chat()&&chat().msgs.length); $('chatPanel').classList.toggle('has-msgs',has); const _cc=$('dq3ChatConv'); if(_cc) _cc.classList.toggle('has-msgs',has); syncGreet(); syncToBottom(); },
  typed(){
    const v=inp.value; clearTimeout(idleT);
    if(!v.trim()){ orb.setMood(baseMood); orb.setState('idle'); return; }
    if(state.busy) return; orb.setState('listening'); orb.pulse(.42); const m=detect(v); orb.setMood(m==='calm'?baseMood:m);
    idleT=setTimeout(()=>{ if(!state.busy&&!rec) orb.setState('idle'); },1600);
  },
  onSend(text){ try{ clearTimeout(idleT); stopSpeak(); cancelReveal=true; BH.sync(); const m=detect(text); orb.setMood(m==='calm'?baseMood:m); orb.setState('thinking'); }catch(e){} }, /* v8.1.1: orb calls guarded — a throw here must never abort the send */
  onReply(el,reply){
    try{
    const rm=detect(reply); if(rm!=='calm'&&rm!=='curious') orb.setMood(rm);
    const finish=()=>{ if(voice||S.speak){ speak(reply).then(()=>{ if(voice) setTimeout(()=>{ inp.value=''; listenOnce(true); },250); }); } else toIdle();
      setTimeout(()=>{ if(!speakingNow&&!state.busy&&!inp.value.trim()) orb.setMood(baseMood); },9000); };
    reveal(el,reply,finish);
    }catch(e){}
  },
  onError(){ try{ orb.setMood('angry'); orb.setState('idle'); setTimeout(()=>orb.setMood(baseMood),2500); if(voice) setTimeout(()=>listenOnce(true),1200); }catch(e){} },
  onStop(){ try{ orb.setState('idle'); }catch(e){} },
  callOpen(){
    if(!callOrb){ try{ callOrb=new BadshahOrb($('callOrbHost'),{portrait:AV[state.mode]||AV.badshah}); }catch(e){} }
    if(callOrb){ callOrb.setPortrait(AV[state.mode]||AV.badshah,state.mode==='badshah'); callOrb.setState('listening'); }
  },
  callPulse(){ if(!callOrb) return; callOrb.setState('speaking'); callOrb.pulse(.9); callOrb.say('ae'); clearTimeout(callT); callT=setTimeout(()=>callOrb.setState('listening'),650); }
};
function setBaseMood(){ baseMood=state.mode==='rani'?'love':'calm'; }
window.setMode=function(m){ m='badshah';
  state.mode=m; localStorage.setItem('ba_mode',m);
  $('modeBadshah').classList.toggle('on',m==='badshah'); $('modeRani').classList.toggle('on',m==='rani');
  const nm=m==='rani'?'RANI':'BADSHAH'; $('whoImg').src=AV[m]; $('whoName').textContent=nm; $('stageName').textContent=nm+(tempChat?' · temp':''); const _mf=$('modeFlipTxt'); if(_mf) _mf.textContent='BADSHAH';
  orb.setPortrait(AV[m],m==='badshah'); setBaseMood(); orb.setBase(m==='rani'?'love':'calm'); orb.setMood(baseMood); titleFor(m); setComposeMode(composeMode); renderMsgs();
};
$('modeBadshah').onclick=()=>setMode('badshah'); $('modeRani').onclick=()=>setMode('rani');

/* ---------------- device control ---------------- */
let devTarget='phone';
document.querySelectorAll('#devSeg button').forEach(b=>b.onclick=()=>{ devTarget=b.dataset.t; document.querySelectorAll('#devSeg button').forEach(x=>x.classList.toggle('on',x===b)); renderDevChips(); loadDev(); });
function renderDevChips(){ const L=devTarget==='phone'?['WhatsApp kholo','YouTube kholo','Torch on karo','Volume kam karo','Screenshot lo']:['Chrome kholo','YouTube kholo','Volume kam karo','Screenshot lo','Computer lock karo']; $('devChips').innerHTML=''; L.forEach(t=>{ const b=document.createElement('button'); b.textContent=t; b.onclick=()=>{ $('devCmd').value=t; }; $('devChips').appendChild(b); }); }
async function loadDev(){
  try{ const r=await fetch('/api/device',{method:'POST',headers:{'Content-Type':'application/json',...(await authHeaders())},body:JSON.stringify({action:'list'})}); const d=await r.json();
    const rows=(d.rows||[]).filter(x=>x.target===devTarget); $('devList').innerHTML=rows.length?rows.map(x=>'<div><span>'+escH(x.command)+'</span><small>'+escH(x.status)+'</small></div>').join(''):'<small style="color:var(--mut)">'+(window.uiStr?window.uiStr('devNoCmd'):'No commands sent yet.')+'</small>'; }catch(e){}
}
$('devSend').onclick=async()=>{
  const c=$('devCmd').value.trim(); if(!c) return;
  if(!(auth&&auth.currentUser)) return toast('Please log in first');
  try{ const r=await fetch('/api/device',{method:'POST',headers:{'Content-Type':'application/json',...(await authHeaders())},body:JSON.stringify({command:c,target:devTarget})}); const d=await r.json();
    if(d.ok){ toast('✅ Command sent to the queue'); $('devCmd').value=''; loadDev(); } else toast('⚠️ '+(d.error||'Command was not sent')); }catch(e){ toast('⚠️ Network problem'); }
};
$('btnPc').onclick=()=>{ openPanel('pc'); renderDevChips(); loadDev(); };

/* ---------------- config (admin controlled) ---------------- */
function applyCfg(c){
  c=c||{}; const f=c.features||{};
  document.querySelectorAll('[data-cfg-feature]').forEach(el=>{ el.style.display=(f[el.getAttribute('data-cfg-feature')]===false)?'none':''; });
  if(c.app&&c.app.welcome) $('stageSub').textContent=c.app.welcome;
  if(c.app&&Array.isArray(c.app.cards)&&c.app.cards.length) buildCards(c.app.cards);
  if(c.apk&&c.apk.url) $('apkBtn').href=c.apk.url;
  if(c.app&&c.app.defaultModel&&!localStorage.getItem('ba_model')&&[...$('modelSel').options].some(o=>o.value===c.app.defaultModel)){ $('modelSel').value=c.app.defaultModel; $('modelSel').dispatchEvent(new Event('change')); chipTxt(); }
}
window.addEventListener('bh:config',e=>applyCfg(e.detail)); applyCfg(window.BH_CONFIG);

/* ---------------- user sync / block ---------------- */
function syncUser(u,login){
  if(!u||!u.getIdToken) return;
  u.getIdToken().then(t=>fetch('/api/profile-sync',{method:'POST',headers:{'Authorization':'Bearer '+t,'Content-Type':'application/json'},body:JSON.stringify({login:!!login,name:u.displayName||''})}))
   .then(r=>r.json()).then(d=>{ if(d.blocked){ $('blockedView').classList.remove('hidden'); try{ auth.signOut(); }catch(e){} } if(d.isNew&&window.BHTrack) BHTrack.event('signup'); }).catch(()=>{});
  if(window.BHTrack) BHTrack.setUser(u);
}
/* §3.18: Profile edits (pfEditName / pfEditEmail in app.html) call this so the
   worker profile-sync record updates at once, not only on the 4-min tick. */
window.syncUser=syncUser;
if(typeof auth!=='undefined'&&auth){
  auth.onAuthStateChanged(u=>{ if(u){ syncUser(u,true); setTimeout(()=>syncUser(auth.currentUser,false),3500); } else if(window.BHTrack) BHTrack.setUser(null); });
  setInterval(()=>{ if(auth.currentUser&&!document.hidden) syncUser(auth.currentUser,false); },240000);
}
const _sa=window.showAuth; window.showAuth=function(){ _sa(); };
/* ---------------- offline state + reconnect flush (WS4, 2026-11-30) ----------------
   The old handlers were two toast lines and nothing else. Now: a persistent banner,
   the header/orb status flips to Offline, the composer hint states the honest limit,
   and queued messages flush in order, one at a time, on reconnect and on boot. */
window.setOfflineUI=function(off){
  isOfflineNow=!!off;
  const b=$('offlineBanner'); if(b) b.classList.toggle('hidden',!isOfflineNow);
  /* WS4 FIX (D2): the sign-in screen gets the same offline cue — the banner above
     lives inside #appView and is structurally hidden on #authView. */
  const an=$('authOfflineNote'); if(an) an.classList.toggle('hidden',!isOfflineNow);
  const offTxt=window.uiStr?window.uiStr('status_offline'):'Offline — AI needs internet';
  const offLive=window.uiStr?window.uiStr('live_offline'):'You are offline — messages will be queued.';
  const onTxt=window.uiStr?window.uiStr('status_idle'):STATUS.idle;
  const onLive=window.uiStr?window.uiStr('live_idle'):LIVE.idle;
  const ot=$('orbStatusTxt'); if(ot) ot.textContent=isOfflineNow?offTxt:onTxt;
  document.querySelectorAll('.orbStatusTxt').forEach(el=>{ el.textContent=isOfflineNow?offTxt:onTxt; });
  const sl=$('stageLive'); if(sl) sl.textContent=isOfflineNow?offLive:onLive;
  const os=$('orbStatus'); if(os){ const dot=os.querySelector('i'); if(dot) dot.style.background=isOfflineNow?'#F3122E':''; }
  const co=$('dq3ChatOnline'); if(co){ co.style.color=isOfflineNow?'#F08A8A':'';
    /* WS4 FIX (D1): dark pill behind the short "Offline" text only while offline —
       it keeps the status readable over the poster lettering. Online: no class. */
    co.classList.toggle('offline',isOfflineNow); }
  const legacy=document.querySelector('#dq3LegacyTop small'); if(legacy){ legacy.innerHTML=isOfflineNow?'&#9679; offline':'&#9679; online'; legacy.style.color=isOfflineNow?'#F08A8A':''; }
  const hint=$('compHint'); if(hint){ if(isOfflineNow) hint.textContent=window.uiStr?window.uiStr('hint_offline'):"You're offline — messages will be queued and sent when you're back online. AI answers need internet."; else setComposeMode(composeMode); }
};
let flushing=false;
window.flushOutbox=async function(){
  if(flushing||!navigator.onLine) return;
  pruneOutbox();
  if(!outboxLoad().length) return;
  flushing=true;
  let sent=0;
  try{
    for(;;){
      if(!navigator.onLine) break;
      const box=outboxLoad();
      /* Only this chat's entries — replies must land in the chat the message belongs
         to. Other chats flush when they are opened (renderChats switch calls this). */
      const next=box.find(e=>{ const f=e.qid?findQueuedMsg(e.qid):null; return (f?f.chatIdx:e.chatIdx)===state.current; });
      if(!next) break;
      const found=next.qid?findQueuedMsg(next.qid):null;
      const text=found?found.msg.content:next.text;
      if(!text){ outboxRemove(next.qid); continue; }
      let ok=false;
      try{ ok=await runAI(text,null,next.qid||null,true); }catch(e){ ok=false; }
      if(!ok) break; /* still failing — leave this one and the rest queued, retry later */
      outboxRemove(next.qid);
      const f2=next.qid?findQueuedMsg(next.qid):null;
      if(f2){ f2.msg.queued=false; delete f2.msg.qid; delete f2.msg.queuedTs; }
      sent++;
      saveChats(); renderMsgs();
    }
  }finally{ flushing=false; }
  if(sent>0){ renderChats(); /* WS4 FIX (D3): badges must clear the moment a flush lands */
    toast((window.uiStr?window.uiStr('flushSent'):'Sent {n} queued message(s)').replace('{n}',String(sent))); }
};
window.addEventListener('online',()=>{ toast('Internet is back ✓'); setOfflineUI(false); flushOutbox(); });
window.addEventListener('offline',()=>{ toast('Internet is off'); setOfflineUI(true); });
/* WS4: on login/app-open, reflect the real connectivity and flush anything queued.
   No earlier __bhOnLogin exists (app.html only wraps/chains it later), so defining
   it here is safe — the wrappers at app.html:6125/6295 call this first. */
/* v8.1.2 Issue 3: live-boot flush of the NATIVE offline outbox — entries are
   sent through the normal path, in order; a failure leaves the rest in place
   (the failed entry lands in the local outbox via runAI's queue path, so it
   is never lost — the native outbox is cleared only when every entry was
   attempted while still online). */
async function bhFlushNativeOutbox(){
  try{
    const B=window.BadshahBridge; if(!B||!B.getOfflineOutbox||!navigator.onLine) return;
    let raw=''; try{ raw=B.getOfflineOutbox(); }catch(e){ return; }
    if(!raw) return;
    let entries=[]; try{ entries=JSON.parse(raw); }catch(e){ return; }
    if(!Array.isArray(entries)||!entries.length) return;
    let allAttempted=true;
    for(const en of entries){
      const text=String((en&&en.text)||'').trim(); if(!text) continue;
      const before=outboxLoad().length;
      inp.value=text; syncComposer();
      try{ await window.send(); }catch(e){ allAttempted=false; break; }
      if(!navigator.onLine){ allAttempted=false; break; }
      if(outboxLoad().length>before){ allAttempted=false; break; } /* this one failed and re-queued locally — stop, do not clear */
    }
    if(allAttempted&&navigator.onLine&&B.clearOfflineOutbox){ try{ B.clearOfflineOutbox(); }catch(e){} }
  }catch(e){}
}
window.bhFlushNativeOutbox=bhFlushNativeOutbox;
/* v8.1.2 FIX (B5): "Send crash log" row (Settings → Advanced & About).
   Wires the native bridge added in Issue 2 (MainActivity crashLogText /
   sendCrashLog, core/CrashLog.kt). No auto-upload, no background sending —
   Boss taps the row, the email composer opens with the log attached. If no
   crash was ever recorded, or the page runs on the website (no bridge), it
   says so honestly instead of failing silently. */
window.sendCrashLogWeb=function(){
  try{
    const B=window.BadshahBridge;
    if(!B||typeof B.sendCrashLog!=='function'){ toast('Crash log is only available in the Android app — open Settings there to send it.'); return; }
    let txt=''; try{ txt=(typeof B.crashLogText==='function')?String(B.crashLogText()||''):''; }catch(e){}
    if(!txt.trim()){ toast('No crash has been recorded yet — nothing to send.'); return; }
    B.sendCrashLog(); toast('Opening your email app with the crash log…');
  }catch(e){ toast('Could not open the crash log — try again.'); }
};
/* v8.1.2 Issue 3: read-only chat export for the native offline shell cache. */
window.__bhExportChats=function(){
  try{
    return JSON.stringify((state.chats||[]).map(function(c){
      return {title:c.title||'New chat', tabId:c.tabId||null,
        msgs:(c.msgs||[]).slice(-50).map(function(m){
          return {role:m.role, content:String(m.content||'').slice(0,8000), ts:m.ts||null};
        })};
    }));
  }catch(e){ return '[]'; }
};
/* v8.1.2 Issue 6: first-login handshake — on login, ask the Worker for this
   phone's first-login identity (device anchor from the native bridge when
   present, else a once-generated local anchor). The record is written ONCE
   and NEVER overwritten by a later login, logout, or a different account. */
function bhDeviceAnchor(){
  try{ if(window.BadshahBridge&&BadshahBridge.deviceAnchor){ const a=BadshahBridge.deviceAnchor(); if(a) return String(a); } }catch(e){}
  try{ let a=localStorage.getItem('ba_device_anchor'); if(!a){ a='web-'+Date.now().toString(36)+Math.random().toString(36).slice(2,10); localStorage.setItem('ba_device_anchor',a); } return a; }catch(e){ return ''; }
}
async function bhFirstLoginHandshake(){
  try{
    if(!isRealUser()) return;
    const anchor=bhDeviceAnchor(); if(!anchor) return;
    const label=(navigator.userAgent||'').slice(0,80)||'This phone';
    let d=null;
    try{ const r=await fetch('/api/first-login',{method:'POST',headers:{'Content-Type':'application/json',...(await authHeaders())},body:JSON.stringify({device_anchor:anchor,device_label:label})}); d=await r.json().catch(()=>null); }catch(e){ d=null; }
    if(!d||!d.first_login_at) { try{ const r2=await fetch('/api/first-login',{headers:await authHeaders()}); const d2=await r2.json().catch(()=>null); if(d2&&d2.first_login_at) d=d2; }catch(e){} }
    if(d&&d.first_login_at){ try{ localStorage.setItem('ba_first_login_line', JSON.stringify({at:d.first_login_at, account:d.account||'', mine:!!d.is_mine})); }catch(e){} }
    bhFirstLoginRender();
  }catch(e){}
}
function bhFirstLoginRender(){
  const el=$('bhFirstLoginLine'); if(!el) return;
  let saved=null; try{ saved=JSON.parse(localStorage.getItem('ba_first_login_line')||'null'); }catch(e){}
  if(!saved||!saved.at){ el.textContent='First login on this phone: not recorded yet — sign in to record it.'; return; }
  let ds=''; try{ ds=new Date(saved.at).toLocaleDateString([],{day:'numeric',month:'short',year:'numeric'}); }catch(e){ ds=String(saved.at); }
  el.textContent='First login on this phone: '+ds+' — '+(saved.mine?'you':(saved.account||'another account'))+'. It stays even if you log out — as long as you sign in with the same account.';
}
window.bhFirstLoginHandshake=bhFirstLoginHandshake; window.bhFirstLoginRender=bhFirstLoginRender;
/* v8.1.2 Issue 6: code-artifact sync queue — background, batched, quiet (no toasts).
   Code captures (project/language/what was built) wait here when offline. */
function bhCodeQueueLoad(){ try{ return JSON.parse(localStorage.getItem('ba_code_outbox')||'[]')||[]; }catch(e){ return []; } }
function bhQueueCodeArtifact(a){
  try{
    const q=bhCodeQueueLoad(); q.push(Object.assign({ts:Date.now()},a||{}));
    try{ localStorage.setItem('ba_code_outbox', JSON.stringify(q.slice(-20))); }catch(e){}
  }catch(e){}
  if(navigator.onLine) bhFlushCodeQueue();
}
let __bhCodeQ=Promise.resolve();
function bhFlushCodeQueue(){
  if(!isRealUser()||!navigator.onLine) return Promise.resolve(false);
  __bhCodeQ=__bhCodeQ.then(async()=>{
    try{
      const q=bhCodeQueueLoad(); if(!q.length) return true;
      const rest=[];
      for(const a of q){
        try{ const r=await fetch('/api/code-sync',{method:'POST',headers:{'Content-Type':'application/json',...(await authHeaders())},body:JSON.stringify(a)}); if(!r.ok) rest.push(a); }catch(e){ rest.push(a); }
      }
      try{ localStorage.setItem('ba_code_outbox', JSON.stringify(rest.slice(-20))); }catch(e){}
      return !rest.length;
    }catch(e){ return false; }
  });
  return __bhCodeQ;
}
window.bhQueueCodeArtifact=bhQueueCodeArtifact; window.bhFlushCodeQueue=bhFlushCodeQueue;
window.__bhOnLogin=function(){ setOfflineUI(!navigator.onLine); if(navigator.onLine){ flushOutbox(); bhFlushNativeOutbox(); bhFlushCodeQueue(); } bhFirstLoginHandshake(); };

/* ---------------- init ---------------- */
/* ===== v8.1.1 Team Features (F2/F3/F4/F5/F6) =====
   Drawer/logout sync, tab-delete Undo, plus-menu flows (video/images/website/
   zipfile/file), font pills, and the confirm-then-sign-out logout. All new
   Team Features JS lives in this one block so the rest of the file is untouched. */

/* --- F2/F6: drawer + settings logout rows follow the signed-in account --- */
function v811SyncDrawerRows(){
  const n=($('userName')||{}).textContent||'';
  const e=($('userEmail')||{}).textContent||'';
  ['v811DrawerLogoutName','v811SetLogoutName'].forEach(id=>{ const el=$(id); if(el) el.textContent=n; });
  ['v811DrawerLogoutEmail','v811SetLogoutEmail'].forEach(id=>{ const el=$(id); if(el) el.textContent=e; });
  const st=$('v811DrawerStatus'); if(st) st.textContent=(typeof isRealUser==='function'&&isRealUser())?'● online':'Guest';
}

/* --- F2: tab-delete Undo (10 s; restores at the same index) --- */
let _v811UndoTimer=null;
function v811ShowUndoToast(removed, at){
  let t=$('v811UndoToast');
  if(!t){ t=document.createElement('div'); t.id='v811UndoToast'; document.body.appendChild(t); }
  t.classList.remove('hidden'); t.innerHTML='';
  const s=document.createElement('span'); s.textContent='Tab deleted'; t.appendChild(s);
  const b=document.createElement('button'); b.type='button'; b.textContent='Undo';
  b.onclick=()=>{ clearTimeout(_v811UndoTimer); state.chats.splice(Math.min(at,state.chats.length),0,removed); state.current=Math.min(at,state.chats.length-1); saveChats(); renderChats(); renderMsgs(); t.classList.add('hidden'); toast('Tab restored'); };
  t.appendChild(b);
  clearTimeout(_v811UndoTimer);
  _v811UndoTimer=setTimeout(()=>{ t.classList.add('hidden'); },10000);
}

/* --- F4: plus-menu flows --- */
let _v811PlusKind=null;
function v811PlusFlow(kind){
  _v811PlusKind=kind;
  const T=$('v811PlusFlowTitle'), X=$('v811PlusFlowText'), I=$('v811PlusFlowInput'), W=$('v811PlusFlowInputWrap'), L=$('v811PlusFlowList'), G=$('v811PlusFlowGo');
  if(!T||!X||!I||!W||!L||!G) return;
  W.classList.remove('hidden'); L.innerHTML=''; I.value='';
  if(kind==='video'){ T.textContent='Generate a video'; X.textContent='Describe the video. It is made by the video runner (NovAI cogvideox-flash) and takes 1–3 minutes — the mp4 appears here in chat with its provider label. If the runner is down, you will get an honest "key ready, runner pending" message, never a fake video.'; I.placeholder='Describe the video…'; G.textContent='Generate video'; }
  else if(kind==='images'){ T.textContent='Generate images'; X.textContent='Describe the image. It is made by Gemini, with Pollinations as fallback — the image appears here with its REAL provider shown. Past images stay in on-device history.'; I.placeholder='Describe the image…'; G.textContent='Generate images'; }
  else { T.textContent='Build a website'; X.textContent='Describe the site you want. The Agent Computer builds it and the report shows here in chat. A site is only called "live" once its deploy path is confirmed. If the Agent Computer runner is down, you will be told so honestly.'; I.placeholder='Describe the website…'; G.textContent='Start the task'; }
  openSheet('v811PlusFlow');
  setTimeout(()=>{ try{ I.focus(); }catch(e){} },80);
}
async function v811PlusWebsite(goal){
  const c=chat();
  let r=null;
  try{
    if(typeof agFetch==='function') r=await agFetch('/api/agent/task',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({goal:goal})});
    else { const res=await fetch('/api/agent/task',{method:'POST',headers:{'Content-Type':'application/json',...(await authHeaders())},body:JSON.stringify({goal:goal})}); r=await res.json().catch(()=>({})); }
  }catch(e){ r={ok:false,error:String((e&&e.message)||e)}; }
  if(r&&r.ok) c.msgs.push({role:'ai',content:'Task started — the report will show here.',ts:Date.now()});
  else c.msgs.push({role:'ai',content:'The website task could not be started: '+((r&&r.error)||'the Agent Computer runner may be down — try again later.'),ts:Date.now()});
  saveChats(); renderMsgs();
}
/* CRC-32 (IEEE) over a Uint8Array — for the on-device stored ZIP. */
function v811Crc32(buf){
  let table=v811Crc32._t;
  if(!table){ table=v811Crc32._t=[]; for(let n=0;n<256;n++){ let c=n; for(let k=0;k<8;k++) c=(c&1)?(0xEDB88320^(c>>>1)):(c>>>1); table[n]=c>>>0; } }
  let crc=0xFFFFFFFF;
  for(let i=0;i<buf.length;i++) crc=table[(crc^buf[i])&0xFF]^(crc>>>8);
  return (crc^0xFFFFFFFF)>>>0;
}
/* Stored (uncompressed) ZIP — files: [{name, data:Uint8Array}]. */
function v811BuildZip(files){
  const enc=new TextEncoder(); const chunks=[]; const central=[]; let offset=0;
  const d=new Date(); const dosT=((d.getHours()<<11)|(d.getMinutes()<<5)|(d.getSeconds()>>1))&0xFFFF; const dosD=(((d.getFullYear()-1980)<<9)|((d.getMonth()+1)<<5)|d.getDate())&0xFFFF;
  const u16=v=>{ const a=new Uint8Array(2); new DataView(a.buffer).setUint16(0,v,true); return a; };
  const u32=v=>{ const a=new Uint8Array(4); new DataView(a.buffer).setUint32(0,v>>>0,true); return a; };
  const cat=function(){ let len=0; for(let i=0;i<arguments.length;i++) len+=arguments[i].length; const out=new Uint8Array(len); let o=0; for(let i=0;i<arguments.length;i++){ out.set(arguments[i],o); o+=arguments[i].length; } return out; };
  files.forEach(f=>{
    const nb=enc.encode(f.name); const crc=v811Crc32(f.data);
    const local=cat(new Uint8Array([0x50,0x4B,0x03,0x04]),u16(20),u16(0x0800),u16(0),u16(dosT),u16(dosD),u32(crc),u32(f.data.length),u32(f.data.length),u16(nb.length),u16(0),nb,f.data);
    chunks.push(local);
    central.push(cat(new Uint8Array([0x50,0x4B,0x01,0x02]),u16(20),u16(20),u16(0x0800),u16(0),u16(dosT),u16(dosD),u32(crc),u32(f.data.length),u32(f.data.length),u16(nb.length),u16(0),u16(0),u16(0),u16(0),u32(0),u32(offset),nb));
    offset+=local.length;
  });
  let cLen=0; central.forEach(c=>{ cLen+=c.length; });
  const end=cat(new Uint8Array([0x50,0x4B,0x05,0x06]),u16(0),u16(0),u16(files.length),u16(files.length),u32(cLen),u32(offset),u16(0));
  return new Blob(chunks.concat(central,[end]),{type:'application/zip'});
}
let _v811ZipFiles=null;
function v811PlusZip(){
  const fi=document.createElement('input');
  fi.type='file'; fi.multiple=true; fi.setAttribute('webkitdirectory','');
  fi.onchange=()=>{
    const files=[].slice.call(fi.files||[]);
    if(!files.length){ toast('No files chosen.'); return; }
    const picked=[];
    for(const f of files){ if(f.size>ATT_MAX){ toast('File too large: "'+f.name+'" is '+attSize(f.size)+'. The limit is 10 MB per file.'); continue; } picked.push(f); }
    if(!picked.length) return;
    _v811ZipFiles=picked;
    const T=$('v811PlusFlowTitle'), X=$('v811PlusFlowText'), W=$('v811PlusFlowInputWrap'), L=$('v811PlusFlowList'), G=$('v811PlusFlowGo');
    if(!T) return;
    _v811PlusKind='zip';
    T.textContent='Zipfile — confirm the contents';
    X.textContent='These files will be zipped on your device (no upload yet) and attached to the chat. Check the list, then confirm.';
    W.classList.add('hidden');
    L.innerHTML=picked.map(f=>'<div class="memrow"><div class="tx"><span>'+escH(f.webkitRelativePath||f.name)+'</span><small>'+attSize(f.size)+'</small></div></div>').join('');
    G.textContent='Zip & attach';
    openSheet('v811PlusFlow');
  };
  fi.click();
}
async function v811PlusZipConfirm(){
  const files=_v811ZipFiles||[]; _v811ZipFiles=null;
  if(!files.length) return;
  toast('Zipping '+files.length+' file'+(files.length===1?'':'s')+'…');
  try{
    const parts=[];
    for(const f of files){ parts.push({name:(f.webkitRelativePath||f.name),data:new Uint8Array(await f.arrayBuffer())}); }
    const blob=v811BuildZip(parts);
    attPick([new File([blob],'badshah-files.zip',{type:'application/zip'})]);
    toast('Zip attached — send it from the chat.');
  }catch(e){ toast('The zip could not be built: '+((e&&e.message)||'error')); }
}
function v811PlusFile(){
  const fi=document.createElement('input');
  fi.type='file'; fi.multiple=true;
  fi.onchange=()=>{ const fs=[].slice.call(fi.files||[]); if(fs.length) attPick(fs); };
  fi.click();
}
(function(){
  const go=$('v811PlusFlowGo'); if(!go) return;
  go.onclick=()=>{
    const kind=_v811PlusKind; if(!kind) return;
    if(kind==='video'||kind==='images'){
      const val=($('v811PlusFlowInput').value||'').trim();
      if(!val){ toast('Write a short description first.'); return; }
      closeSheets();
      setComposeMode(kind==='video'?'video':'image'); inp.value=val; syncComposer(); window.send(); return;
    }
    if(kind==='website'){
      const val=($('v811PlusFlowInput').value||'').trim();
      if(!val){ toast('Describe the website first.'); return; }
      closeSheets();
      v811PlusWebsite(val); return;
    }
    if(kind==='zip'){ closeSheets(); v811PlusZipConfirm(); return; }
  };
})();

/* --- F5: font size pills + live preview (Small 13 / Default 15 / Large 17 / XL 19) --- */
function v811SyncFontUI(){
  const pills=$('v811FontPills'); if(!pills) return;
  const cur=parseFloat(S.fs)||15.5;
  /* v8.1.2 Issue 8: sync the slider thumb + numeric readout too (both directions). */
  const sf=$('setFs'); if(sf) sf.value=cur;
  const fv=$('v811FontVal'); if(fv) fv.textContent=cur.toFixed(1)+' px';
  pills.querySelectorAll('[data-v811fs]').forEach(p=>{ p.classList.toggle('on',Math.abs(parseFloat(p.dataset.v811fs)-cur)<0.6); });
  const h=$('v811FontPrevH'), b=$('v811FontPrevB');
  if(h) h.style.fontSize=(cur+1)+'px';
  if(b) b.style.fontSize=cur+'px';
}
(function(){
  const pills=$('v811FontPills'); if(!pills) return;
  pills.querySelectorAll('[data-v811fs]').forEach(p=>{ p.addEventListener('click',()=>{ const v=parseFloat(p.dataset.v811fs); if(!v) return; S.fs=v; const sf=$('setFs'); if(sf) sf.value=v; applyS(); v811SyncFontUI(); try{ localStorage.setItem('ba_settings',JSON.stringify(S)); }catch(e){} }); });
})();

/* --- F6: logout — confirm sheet first, then the real sign-out --- */
window.v811AskLogout=function(){ openSheet('v811LogoutSheet'); };
window.v811DoLogout=function(){
  try{ saveChats(); }catch(e){}
  try{ MEMS=[]; }catch(e){}
  try{ window.__bhMemPrompt=''; window.__bhStylePrompt=''; window.__pfServer=null; }catch(e){}
  state.chats=[{title:'New chat',msgs:[],tabId:v811TabId()}]; state.current=0;
  try{ localStorage.removeItem(window.bhChatsKey?window.bhChatsKey():'ba_chats'); }catch(e){}
  try{ localStorage.removeItem('ba_outbox'); }catch(e){}
  try{ localStorage.setItem('v811_logged_out','1'); }catch(e){}
  try{ if(typeof auth!=='undefined'&&auth&&auth.signOut) auth.signOut(); }catch(e){}
  try{ if(typeof showAuth==='function') showAuth(); }catch(e){}
};
(function(){ const y=$('v811LogoutYes'); if(y) y.onclick=()=>{ closeSheets(); window.v811DoLogout(); }; })();
/* ===== end v8.1.1 Team Features ===== */

setBaseMood(); orb.setMood(baseMood); titleFor(state.mode);
const _ra=window.renderAll; window.renderAll=function(){ setMode(state.mode); buildModels(); renderChats(); renderMsgs(); };
renderAll(); syncComposer(); autosize();
/* v8.1.2 Issue 3: OFFLINE MODE at boot — the bundled shell loads with
   ?offline=1, or the browser reports no net. The full chat UI still renders;
   the banner states the honest limit and the composer queues via the bridge. */
window.__bhOfflineMode=(function(){ try{ return location.search.indexOf('offline=1')>=0||!navigator.onLine; }catch(e){ return !navigator.onLine; } })();
setOfflineUI(!navigator.onLine); /* WS4: reflect real connectivity as soon as this layer loads — covers the demo-mode boot, where showApp ran before bh-app.js was parsed. */
if(window.__bhOfflineMode) setOfflineUI(true);
/* v8.1.2 FIX (B6): native auto-reload guard — MainActivity.maybeReloadLive()
   calls this before reloading the live site. true = the offline composer is
   empty, so a reload cannot eat typed text; false = the user is typing, so
   the native side must NOT reload. */
window.__bhOfflineComposerEmpty=function(){ try{ const el=$('input'); return !el||!el.value||!el.value.trim(); }catch(e){ return true; } };
if(typeof bhFirstLoginRender==='function') bhFirstLoginRender();
if(navigator.onLine) bhFlushNativeOutbox();
})();

/* =====================================================================
   v8.1.2 Issue 4 — Multi-Agent Meeting controller (~400 lines).
   Design §4: a USER-PRESENT meeting, NOT an autonomous Manager.
   - Roster comes from CFG.meetingRoster (config.js) — extensible, never
     hardcoded as fixed seats. The user picks 1–10 per meeting.
   - Each invited seat = its own /api/chat thread with its own system
     prompt. Seats work on SEPARATE tasks at the same time: the UI sends
     each seat its task and updates its tile as the reply lands. Network
     calls run SEQUENTIALLY behind the scenes (one promise chain) — the
     USER sees them all working at once. That is stated plainly in the
     meeting's "How it works" line.
   - Speaking: exactly ONE tile glows at a time. TTS-in-turn via
     window.speak(), one speaker at a time, never overlapping. (Note:
     the BADSHAH seat uses the same TTS-in-turn path — a one-shot Gemini
     Live utterance needs a full Live call session, so the meeting does
     NOT auto-open a Live call; if the user is already on a Live call,
     meeting voice replies pause and results stay as text.)
   - Honest limits: the meeting runs ONLY while the user is present.
     Ending it (red button / back / leaving the view) STOPS all agents —
     in-flight asks are abandoned, no background work continues. Agents
     produce TEXT results the user reviews and approves; they never act
     on the phone by themselves.
   - BLOCKED (never built here): no budget, no store, no poll, no
     background orchestration, no autonomous decisions, no action
     outside the meeting. The roster's Manager seat only coordinates
     seats while the user is present, under the user's direction.
   ===================================================================== */
const MT = {
  active: false, runId: 0, seats: [], threads: {}, working: {}, job: {},
  focused: null, micOn: true, videoOn: true, captionsOn: false, voiceOn: true,
  camStream: null, chain: Promise.resolve(), speaking: null, notes: [],
  sel: []
};
const MT_MAX = 10;
const MT_ASTERISK = '<svg viewBox="0 0 48 48" width="44" height="44" fill="none" stroke="#FFFFFF" stroke-width="4.5" stroke-linecap="round"><line x1="24" y1="7" x2="24" y2="41"/><line x1="7" y1="24" x2="41" y2="24"/><line x1="12" y1="12" x2="36" y2="36"/><line x1="36" y1="12" x2="12" y2="36"/></svg>';
const MT_MIC_SVG = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z"/><path d="M19 10v2a7 7 0 0 1-14 0v-2"/><line x1="12" y1="19" x2="12" y2="23"/><line x1="8" y1="23" x2="16" y2="23"/></svg>';
const MT_AUDIO_HTML = '<span class="mt-audio" aria-hidden="true"><i></i><i></i><i></i><i></i></span>';

function mtRoster(){
  try{ const r=(window.BADSHAH_CONFIG&&window.BADSHAH_CONFIG.meetingRoster)||(typeof CFG!=='undefined'&&CFG.meetingRoster)||[]; return Array.isArray(r)?r:[]; }catch(e){ return []; }
}
function mtSeat(id){ return mtRoster().find(function(s){ return s.id===id; })||null; }
function mtSelKey(){
  try{ if(typeof baKey==='function'&&typeof bhCurrentUid==='function') return baKey(bhCurrentUid(),'ba_meeting_sel'); }catch(e){}
  return 'ba_meeting_sel';
}
function mtLoadSel(){
  try{
    const raw=localStorage.getItem(mtSelKey());
    if(raw){ const ids=JSON.parse(raw).filter(function(id){ return !!mtSeat(id); }); if(ids.length) return ids.slice(0,MT_MAX); }
  }catch(e){}
  return ['badshah','researcher']; /* first meeting default: host + researcher */
}
function mtSaveSel(ids){
  try{ localStorage.setItem(mtSelKey(), JSON.stringify(ids.slice(0,MT_MAX))); }catch(e){}
}

/* ---- Selection sheet (opens FIRST — "Join meeting" / call camera btn) ---- */
function mtOpenSheet(){
  const list=$('meetPickList'); if(!list){ if(window.bhToast) bhToast('The meeting sheet is not ready — try again in a moment.'); return; }
  MT.sel=mtLoadSel();
  const render=function(){
    const roster=mtRoster();
    list.innerHTML=roster.map(function(s){
      const on=MT.sel.indexOf(s.id)>=0;
      return '<label class="meet-pick-row'+(on?' on':'')+'"><input type="checkbox" data-mtpick="'+esc(s.id)+'"'+(on?' checked':'')+'><span class="meet-pick-ic">'+MT_ASTERISK+'</span><span class="meet-pick-tx"><b>'+esc(s.name)+'</b><small>'+esc(s.role)+' — '+esc(s.does)+'</small></span></label>';
    }).join('');
    const n=MT.sel.length;
    $('meetPickCount').textContent='Selected: '+n+' / '+MT_MAX;
    $('meetPickStart').disabled=n===0;
    $('meetPickStart').textContent=n===0?'Pick at least one agent':'Start meeting ('+n+' agent'+(n===1?'':'s')+')';
    $('meetPickMax').classList.toggle('hidden', n<MT_MAX);
    list.querySelectorAll('[data-mtpick]').forEach(function(cb){
      cb.onchange=function(){
        const id=cb.dataset.mtpick;
        if(cb.checked){
          if(MT.sel.length>=MT_MAX){ cb.checked=false; if(window.bhToast) bhToast('Max 10 agents in a meeting — unpick one to add another.'); render(); return; }
          if(MT.sel.indexOf(id)<0) MT.sel.push(id);
        } else { MT.sel=MT.sel.filter(function(x){ return x!==id; }); }
        render();
      };
    });
  };
  render();
  $('meetPickStart').onclick=function(){
    if(!MT.sel.length) return;
    if(!navigator.onLine){ if(window.bhToast) bhToast('Team meetings need internet — you are offline.'); return; }
    mtSaveSel(MT.sel);
    if(typeof closeSheets==='function') closeSheets();
    mtStart(MT.sel.slice());
  };
  if(typeof openSheet==='function') openSheet('meetPickSheet');
}
window.__bhOpenMeetingRoom=mtOpenSheet;
window.__bhMeetingOpenSheet=mtOpenSheet;

/* ---- Room ---- */
function mtStart(ids){
  const seats=ids.map(mtSeat).filter(Boolean);
  if(!seats.length){ if(window.bhToast) bhToast('Pick at least one agent first.'); return; }
  MT.active=true; MT.runId++; MT.seats=seats; MT.threads={}; MT.working={}; MT.job={};
  MT.focused=null; MT.micOn=true; MT.videoOn=true; MT.notes=[]; MT.speaking=null;
  MT.chain=Promise.resolve();
  seats.forEach(function(s){ MT.threads[s.id]=[]; });
  const count=$('meetCount'); if(count) count.textContent='BADSHAH AI · '+(1+seats.length)+' participant'+(seats.length===1?'':'s');
  mtRenderGrid();
  mtSetCaptions(false);
  const cap=$('meetCaptions'); if(cap) cap.textContent='';
  const nb=$('meetNotesBody'); if(nb) nb.textContent='No results yet — give an agent a task below.';
  const inp=$('meetInput'); if(inp){ inp.value=''; inp.placeholder='Ask BADSHAH…'; }
  mtSyncControls();
  showView('meeting');
  mtStartCamera();
  const host=seats.find(function(s){ return s.id==='badshah'; })||seats[0];
  mtCaption(host.name+': meeting started — '+seats.length+' agent'+(seats.length===1?'':'s')+' invited. Give anyone a task by name, or say "all agents, update me".');
}
function mtRenderGrid(){
  const box=$('meetAgents'); if(!box) return;
  const n=MT.seats.length;
  box.className='meet-agents n'+n;
  box.innerHTML=MT.seats.map(function(s){
    return '<div class="meet-tile" id="mt-tile-'+esc(s.id)+'" data-seat="'+esc(s.id)+'" role="button" tabindex="0" aria-label="'+esc(s.name)+', '+esc(s.role)+'">'
      +'<div class="mt-ic">'+MT_ASTERISK+'</div>'
      +'<span class="mt-mic">'+MT_MIC_SVG+'</span>'+MT_AUDIO_HTML
      +'<span class="mt-name">'+esc(s.name)+'</span>'
      +'<span class="mt-role">'+esc(s.role)+'</span>'
      +'<div class="mt-job hidden" id="mt-job-'+esc(s.id)+'"></div>'
      +'<div class="mt-snip" id="mt-snip-'+esc(s.id)+'">Waiting for a task…</div>'
      +'<div class="mt-work hidden" id="mt-work-'+esc(s.id)+'"><i></i></div>'
      +'</div>';
  }).join('');
  box.querySelectorAll('.meet-tile').forEach(function(t){
    const go=function(){ mtFocus(t.dataset.seat); };
    t.onclick=go;
    t.onkeydown=function(e){ if(e.key==='Enter'||e.key===' '){ e.preventDefault(); go(); } };
  });
}
function mtFocus(id){
  MT.focused=(MT.focused===id)?null:id;
  document.querySelectorAll('.meet-tile').forEach(function(t){ t.classList.toggle('focused', t.dataset.seat===MT.focused); });
  const inp=$('meetInput');
  if(inp) inp.placeholder=MT.focused?('Ask '+mtSeat(MT.focused).name+'…'):'Ask BADSHAH…';
  if(inp) inp.focus();
}
function mtCaption(text){
  const cap=$('meetCaptions'); if(!cap) return;
  cap.textContent=text||'';
  if(MT.captionsOn) cap.classList.remove('hidden');
}
function mtSetCaptions(on){
  MT.captionsOn=!!on;
  const cap=$('meetCaptions'); if(cap) cap.classList.toggle('hidden', !MT.captionsOn);
  const b=$('meetCapBtn'); if(b) b.classList.toggle('on', MT.captionsOn);
}
function mtSetSpeaking(id){
  /* Exactly ONE tile glows at a time (user included). */
  MT.speaking=id;
  document.querySelectorAll('.meet-tile').forEach(function(t){ t.classList.toggle('speaking', t.dataset.seat===id); });
  const ut=$('meetUserTile'); if(ut) ut.classList.toggle('speaking', id==='user');
}
function mtSetWorking(id, jobText){
  MT.working[id]=!!jobText;
  if(jobText) MT.job[id]=jobText;
  const w=$('mt-work-'+id), j=$('mt-job-'+id);
  if(w) w.classList.toggle('hidden', !jobText);
  if(j){ j.textContent=jobText?('Working on: '+jobText):''; j.classList.toggle('hidden', !jobText); }
  const t=$('mt-tile-'+id); if(t) t.classList.toggle('working', !!jobText);
}
function mtSetSnippet(id, text){
  const el=$('mt-snip-'+id); if(el) el.textContent=text||'';
}
function mtAddNote(seatId, task, result){
  const s=mtSeat(seatId); if(!s) return;
  MT.notes.push({seat:s.name, task:task, result:result, t:Date.now()});
  const nb=$('meetNotesBody');
  if(nb){
    const last={};
    MT.notes.forEach(function(n){ last[n.seat]=n; });
    nb.innerHTML=Object.keys(last).map(function(k){
      const n=last[k];
      return '<div class="meet-note-row"><b>'+esc(n.seat)+'</b> — '+esc(String(n.result||'').slice(0,160))+'</div>';
    }).join('');
  }
}

/* ---- Per-seat chat thread (own /api/chat thread, own system prompt) ---- */
function mtCompose(seat, task){
  const hist=(MT.threads[seat.id]||[]).slice(-6).map(function(m){ return (m.role==='user'?'User: ':'You: ')+m.content; }).join('\n');
  const brief='Answer briefly (a few sentences) unless the user asked for a draft — then give the full draft. Plain text, no markdown headings.';
  return [seat.system, brief, hist?'Conversation so far in this meeting:\n'+hist:'', 'User: '+task, seat.name+':'].filter(Boolean).join('\n\n');
}
function mtAskSeat(seatId, task){
  const seat=mtSeat(seatId); if(!seat||!MT.active) return Promise.resolve(null);
  const runId=MT.runId;
  mtSetWorking(seatId, task);
  const job=MT.chain.then(async function(){
    if(!MT.active||runId!==MT.runId) return null;
    try{
      const q=mtCompose(seat, task);
      const r=await fetch(CFG.apiUrl+'?model=gemini-3.5-flash-lite&provider=gemini',{
        method:'POST',
        headers:Object.assign({'Content-Type':'application/json'}, await authHeaders()),
        body:JSON.stringify({q:q, raw:String(task||'')})
      });
      const d=await r.json().catch(function(){ return {}; });
      if(!r.ok) throw new Error((d&&d.error)||('Server '+r.status));
      let reply=String((d&& (d.text||d.reply||d.response||d.answer))||'').replace(/^\s*(Assistant|You):\s*/i,'').trim();
      if(!reply) throw new Error('Empty answer came back.');
      if(!MT.active||runId!==MT.runId) return null;
      (MT.threads[seat.id]=MT.threads[seat.id]||[]).push({role:'user', content:task}, {role:'ai', content:reply});
      MT.threads[seat.id]=MT.threads[seat.id].slice(-20);
      mtSetWorking(seatId, null);
      mtSetSnippet(seatId, reply);
      mtAddNote(seatId, task, reply);
      return reply;
    }catch(e){
      if(!MT.active||runId!==MT.runId) return null;
      mtSetWorking(seatId, null);
      const msg=!navigator.onLine?'No internet — try again when you are back online.':'That did not work — try again.';
      mtSetSnippet(seatId, msg);
      return null;
    }
  });
  MT.chain=job.then(function(){ return null; }, function(){ return null; });
  return job;
}
async function mtSpeakSeat(seatId, text){
  /* TTS-in-turn: one speaker at a time, never overlapping. Text stays in
     the tile even if voice is off. Skipped while a Live call is on — the
     call's audio would overlap. */
  if(!MT.active) return;
  const seat=mtSeat(seatId); if(!seat) return;
  const short=String(text||'').replace(/```[\s\S]*?```/g,' ').replace(/[*#`_>|]/g,'').trim().slice(0,700);
  mtSetSpeaking(seatId);
  mtCaption(seat.name+': '+short);
  if(MT.voiceOn&&typeof window.speak==='function'){
    try{
      if(typeof call!=='undefined'&&call&&call.on){ /* Live call owns the audio — text only */ }
      else await window.speak(short);
    }catch(e){}
  }
  if(MT.active&&MT.speaking===seatId) mtSetSpeaking(null);
}

/* ---- Turn-taking (user-directed — the user is the manager) ---- */
function mtParseTargets(text){
  const t=String(text||'').trim();
  if(/^(all agents|everyone|all of you|team)\b/i.test(t)) return {kind:'all', task:t.replace(/^(all agents|everyone|all of you|team)[,:\s-]*/i,'').trim()||'Update me on what you have done so far.'};
  const m=t.match(/^([A-Za-z][A-Za-z ]{1,24})[,:\-]\s+(.+)$/);
  if(m){
    const name=m[1].trim().toLowerCase();
    const hit=MT.seats.find(function(s){ return s.name.toLowerCase()===name||s.id===name.replace(/\s+/g,'-'); });
    if(hit) return {kind:'one', seat:hit.id, task:m[2].trim()};
  }
  return null;
}
async function mtRoundRobin(task){
  /* In picked order, BADSHAH first. If the Manager is invited it runs the
     round-robin (calls on seats by name); otherwise BADSHAH hosts. */
  const order=MT.seats.slice().sort(function(a,b){ return (a.id==='badshah'?-1:0)-(b.id==='badshah'?-1:0); });
  const host=MT.seats.find(function(s){ return s.id==='manager'; })||MT.seats.find(function(s){ return s.id==='badshah'; });
  if(host){
    mtSetSpeaking(host.id);
    mtCaption(host.name+': round-robin update — each agent in turn.');
    await new Promise(function(r){ setTimeout(r, 1200); });
    mtSetSpeaking(null);
  }
  for(const s of order){
    if(!MT.active) return;
    const reply=await mtAskSeat(s.id, task);
    if(reply) await mtSpeakSeat(s.id, reply);
  }
  mtCaption('Round-robin done — every agent has updated you.');
}
async function mtSend(text){
  const t=String(text||'').trim();
  if(!t||!MT.active) return;
  const inp=$('meetInput'); if(inp) inp.value='';
  mtSetSpeaking('user');
  setTimeout(function(){ if(MT.active&&MT.speaking==='user') mtSetSpeaking(null); }, 1400);
  const parsed=mtParseTargets(t);
  if(parsed&&parsed.kind==='all'){ await mtRoundRobin(parsed.task); return; }
  let target=null;
  if(parsed&&parsed.kind==='one') target=parsed.seat;
  else if(MT.focused) target=MT.focused;
  else target=(MT.seats.find(function(s){ return s.id==='badshah'; })||MT.seats[0]).id;
  const task=parsed&&parsed.kind==='one'?parsed.task:t;
  const reply=await mtAskSeat(target, task);
  if(reply) await mtSpeakSeat(target, reply);
}

/* ---- Camera / mic / controls ---- */
async function mtStartCamera(){
  const vid=$('meetCam'), off=$('meetCamOff'), offTxt=$('meetCamOffTxt');
  const showOff=function(msg){ if(vid) vid.classList.add('hidden'); if(off){ off.classList.remove('hidden'); if(offTxt) offTxt.textContent=msg||'Camera off'; } };
  if(!navigator.mediaDevices||!navigator.mediaDevices.getUserMedia){ showOff('No camera on this device'); return; }
  try{
    const stream=await navigator.mediaDevices.getUserMedia({video:{facingMode:'user'}, audio:{echoCancellation:true, noiseSuppression:true, autoGainControl:true}});
    MT.camStream=stream;
    if(vid){ vid.srcObject=stream; vid.classList.remove('hidden'); try{ await vid.play(); }catch(e){} }
    if(off) off.classList.add('hidden');
    mtSyncControls();
  }catch(e){
    /* Camera/mic denied or busy: the meeting still works — the tile says so
       honestly. The native onPermissionRequest path re-asks on the next tap. */
    showOff('Camera off — allow camera to show your video');
    if(window.bhToast) bhToast('Camera is off — allow camera permission to show your video. The meeting still works.');
  }
}
function mtStopCamera(){
  try{ if(MT.camStream){ MT.camStream.getTracks().forEach(function(t){ try{ t.stop(); }catch(e){} }); MT.camStream=null; } }catch(e){}
  const vid=$('meetCam'); if(vid){ try{ vid.srcObject=null; }catch(e){} }
}
function mtSyncControls(){
  const mic=$('meetMicBtn'), vdb=$('meetVidBtn'), vc=$('meetVoiceBtn');
  if(mic) mic.classList.toggle('on', MT.micOn);
  if(vdb) vdb.classList.toggle('on', MT.videoOn);
  if(vc) vc.classList.toggle('on', MT.voiceOn);
  const um=$('meetUserMic'); if(um) um.classList.toggle('muted', !MT.micOn);
}
function mtToggleMic(){
  MT.micOn=!MT.micOn;
  try{ if(MT.camStream) MT.camStream.getAudioTracks().forEach(function(t){ t.enabled=MT.micOn; }); }catch(e){}
  mtSyncControls();
  if(window.bhToast) bhToast(MT.micOn?'Your mic is on':'Your mic is muted');
}
function mtToggleVideo(){
  MT.videoOn=!MT.videoOn;
  try{ if(MT.camStream) MT.camStream.getVideoTracks().forEach(function(t){ t.enabled=MT.videoOn; }); }catch(e){}
  const vid=$('meetCam'), off=$('meetCamOff'), offTxt=$('meetCamOffTxt');
  if(!MT.videoOn){ if(vid) vid.classList.add('hidden'); if(off){ off.classList.remove('hidden'); if(offTxt) offTxt.textContent='Camera off'; } }
  else if(MT.camStream){ if(vid) vid.classList.remove('hidden'); if(off) off.classList.add('hidden'); }
  else { mtStartCamera(); }
  mtSyncControls();
}
function mtShowMenu(){
  const old=$('meetMenuOv'); if(old) old.remove();
  const ov=document.createElement('div');
  ov.id='meetMenuOv'; ov.className='meet-menu-ov';
  ov.innerHTML='<div class="meet-menu-box"><button type="button" data-mact="seats">Change seats</button><button type="button" data-mact="how">How it works</button><button type="button" data-mact="close">Close</button></div>';
  ov.onclick=function(e){
    if(e.target===ov||(e.target.dataset&&e.target.dataset.mact==='close')){ ov.remove(); return; }
    const act=e.target.dataset&&e.target.dataset.mact;
    ov.remove();
    if(act==='seats'){
      if(typeof w2Ask==='function'){
        w2Ask('Change seats?', '<p style="margin:0;line-height:1.6">The meeting will end and the notes will be saved to your chat. Then pick a new set of agents.</p>', 'End meeting & pick seats', function(){ mtEnd(false); mtOpenSheet(); });
      } else { mtEnd(false); mtOpenSheet(); }
    }
    if(act==='how'&&typeof w2Ask==='function'){
      w2Ask('How the meeting works', '<div style="line-height:1.65;font-size:14px"><p style="margin:0 0 8px">You host. Each agent does its own task while you watch. Nothing happens without you.</p><p style="margin:0 0 8px">Address an agent by name ("Researcher, find…"), tap a tile to focus it, or say "all agents, update me" for a round-robin.</p><p style="margin:0">Agents produce text results for you to approve. They never act on your phone by themselves, and when the meeting ends every agent stops — nothing keeps running in the background. The Manager seat only coordinates agents inside the meeting, under your direction.</p></div>', 'Got it', null);
    }
  };
  document.body.appendChild(ov);
}

/* ---- End: stops EVERYTHING, saves notes to the current chat ---- */
function mtEnd(saveNotes){
  if(!MT.active) return;
  MT.active=false; MT.runId++;
  try{ if(typeof stopSpeak==='function') stopSpeak(); }catch(e){}
  mtStopCamera();
  mtSetSpeaking(null);
  const notes=MT.notes.slice();
  const count=MT.seats.length;
  MT.seats=[]; MT.threads={}; MT.working={}; MT.focused=null;
  if(saveNotes!==false&&notes.length){
    try{
      const lines=notes.map(function(n){ return '• '+n.seat+': '+String(n.result||'').slice(0,400); });
      const summary='Team meeting notes ('+count+' agent'+(count===1?'':'s')+'):\n'+lines.join('\n');
      const c=typeof chat==='function'?chat():null;
      if(c){
        c.msgs.push({role:'ai', content:summary, ts:Date.now()});
        if(typeof dqaTouchChat==='function') dqaTouchChat(c); else c.updatedAt=Date.now();
        if(typeof addMsgEl==='function') addMsgEl('ai', summary, null, c.msgs.length-1);
        if(typeof saveChats==='function') saveChats();
        try{ if(typeof bhSyncChatTurns==='function') bhSyncChatTurns([{role:'user', content:'Team meeting with '+count+' agents'}, {role:'ai', content:summary}]); }catch(e){}
      }
      if(window.bhToast) bhToast('Meeting ended — notes saved to your chat.');
    }catch(e){ if(window.bhToast) bhToast('Meeting ended.'); }
  } else if(window.bhToast) bhToast('Meeting ended.');
  if(typeof showView==='function') showView('chat');
}
window.__bhMeetingEnd=function(){ mtEnd(true); };
window.__bhMeetingActive=function(){ return !!MT.active; };

/* ---- Wiring (runs once at parse) ---- */
(function(){
  const sendBtn=$('meetSend'), inp=$('meetInput');
  if(sendBtn) sendBtn.onclick=function(){ mtSend(inp?inp.value:''); };
  if(inp) inp.addEventListener('keydown', function(e){ if(e.key==='Enter'){ e.preventDefault(); mtSend(inp.value); } });
  const mic=$('meetMicBtn'); if(mic) mic.onclick=mtToggleMic;
  const vid=$('meetVidBtn'); if(vid) vid.onclick=mtToggleVideo;
  const cap=$('meetCapBtn'); if(cap) cap.onclick=function(){ mtSetCaptions(!MT.captionsOn); };
  const vc=$('meetVoiceBtn'); if(vc) vc.onclick=function(){ MT.voiceOn=!MT.voiceOn; mtSyncControls(); if(window.bhToast) bhToast(MT.voiceOn?'Spoken replies on':'Spoken replies off — results stay as text'); };
  const end=$('meetEndBtn'); if(end) end.onclick=function(){ mtEnd(true); };
  const more=$('meetMoreBtn'); if(more) more.onclick=mtShowMenu;
  /* Leaving the meeting view by any other route (back button, tab, drawer)
     ends the meeting too — agents never keep running after the user leaves.
     Both bindings are wrapped: window.showView (the pill wrapper's target)
     AND the bare global showView (what the tab bar and inline handlers
     call) — otherwise a tab tap would leave the meeting running. */
  if(!window.__bhMeetingShowWrapped){
    window.__bhMeetingShowWrapped=1;
    const _svM=(typeof showView==='function')?showView:window.showView;
    const _mtWrapped=function(v){
      if(v!=='meeting'&&MT.active) mtEnd(true);
      _svM(v);
    };
    window.showView=_mtWrapped;
    try{ showView=_mtWrapped; }catch(e){}
  }
})();
