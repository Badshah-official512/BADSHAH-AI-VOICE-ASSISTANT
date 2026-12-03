/* ==========================================================================
   BADSHAH AI v9.0 — Shared JS (staging)
   No framework. Vanilla JS only. All features degrade gracefully (no-JS
   still shows content — entrance animations default to visible).
   ========================================================================== */
(function () {
  'use strict';

  /* Mobile nav toggle */
  var burger = document.querySelector('[data-nav-burger]');
  var mobileNav = document.querySelector('[data-nav-mobile]');
  if (burger && mobileNav) {
    burger.addEventListener('click', function () {
      mobileNav.classList.toggle('open');
    });
  }

  /* Accordion (FAQ, tutorial, legal nav) — one open at a time per group */
  document.querySelectorAll('[data-acc]').forEach(function (acc) {
    var head = acc.querySelector('.acc-head');
    if (!head) return;
    head.addEventListener('click', function () {
      var group = acc.closest('[data-acc-group]');
      if (group) {
        group.querySelectorAll('.acc.open').forEach(function (other) {
          if (other !== acc) other.classList.remove('open');
        });
      }
      acc.classList.toggle('open');
    });
  });

  /* Scroll reveal */
  var revealEls = document.querySelectorAll('.scroll-reveal');
  if ('IntersectionObserver' in window && revealEls.length) {
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (e) {
        if (e.isIntersecting) { e.target.classList.add('in'); io.unobserve(e.target); }
      });
    }, { threshold: 0.12 });
    revealEls.forEach(function (el) { io.observe(el); });
  } else {
    revealEls.forEach(function (el) { el.classList.add('in'); });
  }

  /* Stat count-up */
  var counters = document.querySelectorAll('[data-countup]');
  function animateCount(el) {
    var target = parseFloat(el.getAttribute('data-countup'));
    if (isNaN(target)) return;
    var suffix = el.getAttribute('data-suffix') || '';
    var dur = 900, start = null;
    function step(ts) {
      if (!start) start = ts;
      var p = Math.min((ts - start) / dur, 1);
      var val = Math.round(target * (1 - Math.pow(1 - p, 3)));
      el.textContent = val.toLocaleString('en-US') + suffix;
      if (p < 1) requestAnimationFrame(step);
    }
    requestAnimationFrame(step);
  }
  if ('IntersectionObserver' in window && counters.length) {
    var cio = new IntersectionObserver(function (entries) {
      entries.forEach(function (e) {
        if (e.isIntersecting) { animateCount(e.target); cio.unobserve(e.target); }
      });
    }, { threshold: 0.4 });
    counters.forEach(function (el) { cio.observe(el); });
  }

  /* Toast */
  window.bhToast = function (msg) {
    var t = document.querySelector('[data-toast]');
    if (!t) {
      t = document.createElement('div');
      t.className = 'toast'; t.setAttribute('data-toast', '');
      document.body.appendChild(t);
    }
    t.textContent = msg;
    t.classList.add('show');
    clearTimeout(t._timer);
    t._timer = setTimeout(function () { t.classList.remove('show'); }, 4000);
  };

  /* Copy to clipboard (referral code, links) */
  document.querySelectorAll('[data-copy]').forEach(function (btn) {
    btn.addEventListener('click', function () {
      var text = btn.getAttribute('data-copy');
      var done = function () { window.bhToast('Copied'); };
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text).then(done, function () { window.bhToast('Copy failed — long-press to copy'); });
      } else {
        var ta = document.createElement('textarea');
        ta.value = text; document.body.appendChild(ta); ta.select();
        try { document.execCommand('copy'); done(); } catch (e) { window.bhToast('Copy failed — long-press to copy'); }
        document.body.removeChild(ta);
      }
    });
  });

  /* Back to top */
  var backTop = document.querySelector('[data-back-top]');
  if (backTop) {
    window.addEventListener('scroll', function () {
      backTop.classList.toggle('show', window.scrollY > 600);
    }, { passive: true });
    backTop.addEventListener('click', function () {
      window.scrollTo({ top: 0, behavior: 'smooth' });
    });
  }

  /* Wave 2 (W4 + W6): hide the back-to-top button and the sticky Download
     CTA while the footer is in view, so neither can cover the footer
     social links on a phone (measured at 390px: the button overlapped
     Facebook + WhatsApp). CSS (v9.css §23) hides both under
     body.footer-in-view; mid-page they behave exactly as before.
     Guarded: if IntersectionObserver is missing, nothing is hidden and
     the old behaviour stands. */
  var footerEl = document.querySelector('.footer');
  if (footerEl && 'IntersectionObserver' in window) {
    var footerIO = new IntersectionObserver(function (entries) {
      document.body.classList.toggle('footer-in-view', entries[0].isIntersecting);
    }, { threshold: 0 });
    footerIO.observe(footerEl);
  }

  /* Filter chips — generic: [data-filter-group] contains chips [data-filter="x"]
     and items [data-cat="x"]; "all" shows everything. */
  document.querySelectorAll('[data-filter-group]').forEach(function (group) {
    var chips = group.querySelectorAll('[data-filter]');
    var scope = group.getAttribute('data-filter-scope') || document;
    var items = (scope === document ? document : document.querySelector(scope))
      .querySelectorAll('[data-cat]');
    chips.forEach(function (chip) {
      chip.addEventListener('click', function () {
        chips.forEach(function (c) { c.classList.remove('active'); });
        chip.classList.add('active');
        var f = chip.getAttribute('data-filter');
        items.forEach(function (it) {
          var show = (f === 'all') || (it.getAttribute('data-cat') === f);
          it.style.display = show ? '' : 'none';
          if (show) { it.style.animation = 'fadeSlide .3s ease'; }
        });
      });
    });
  });

  /* Live search filter — [data-search-input] filters [data-search-item] by text */
  document.querySelectorAll('[data-search-input]').forEach(function (input) {
    var target = document.querySelector(input.getAttribute('data-search-input'));
    if (!target) return;
    var items = target.querySelectorAll('[data-search-item]');
    input.addEventListener('input', function () {
      var q = input.value.trim().toLowerCase();
      items.forEach(function (it) {
        var text = (it.textContent || '').toLowerCase();
        it.style.display = (!q || text.indexOf(q) !== -1) ? '' : 'none';
      });
    });
  });

  /* Toggles (admin / settings rows) — visual only in staging; real behaviour
     is wired by the app. Tapping toggles the .on class. */
  document.querySelectorAll('.toggle[data-toggle]').forEach(function (t) {
    t.addEventListener('click', function () { t.classList.toggle('on'); });
  });

  /* Legal scroll-spy */
  var spyLinks = document.querySelectorAll('.legal-nav a');
  var spySections = [];
  spyLinks.forEach(function (a) {
    var id = a.getAttribute('href');
    if (id && id.charAt(0) === '#') {
      var sec = document.querySelector(id);
      if (sec) spySections.push({ a: a, sec: sec });
    }
  });
  if (spySections.length && 'IntersectionObserver' in window) {
    var sio = new IntersectionObserver(function (entries) {
      entries.forEach(function (e) {
        if (e.isIntersecting) {
          spyLinks.forEach(function (a) { a.classList.remove('active'); });
          var found = spySections.find(function (s) { return s.sec === e.target; });
          if (found) found.a.classList.add('active');
        }
      });
    }, { rootMargin: '-20% 0px -70% 0px' });
    spySections.forEach(function (s) { sio.observe(s.sec); });
  }

  /* FIX-1: delegated handlers replacing all inline onclick/onsubmit.
     [data-toast-msg] fires a toast; [data-feedback-tab] switches the
     Feedback forms; [data-vote] counts a vote up once; forms with
     [data-form-toast] show a toast on submit (and reset if asked). */
  window.bhTabs = function (which) {
    var feat = document.getElementById('form-feature');
    var bug = document.getElementById('form-bug');
    var tf = document.getElementById('tab-feature');
    var tb = document.getElementById('tab-bug');
    if (!feat || !bug || !tf || !tb) return;
    var showBug = (which === 'bug');
    bug.style.display = showBug ? '' : 'none';
    feat.style.display = showBug ? 'none' : '';
    bug.classList.toggle('hidden', !showBug);
    feat.classList.toggle('hidden', showBug);
    tb.classList.toggle('btn-primary', showBug);
    tb.classList.toggle('btn-ghost', !showBug);
    tf.classList.toggle('btn-primary', !showBug);
    tf.classList.toggle('btn-ghost', showBug);
  };
  window.bhVote = function (btn) {
    var c = btn.querySelector('b');
    if (c) c.textContent = parseInt(c.textContent, 10) + 1;
    btn.classList.add('btn-primary');
  };
  document.querySelectorAll('[data-toast-msg]').forEach(function (el) {
    el.addEventListener('click', function () { window.bhToast(el.getAttribute('data-toast-msg')); });
  });
  document.querySelectorAll('[data-feedback-tab]').forEach(function (el) {
    el.addEventListener('click', function () { window.bhTabs(el.getAttribute('data-feedback-tab')); });
  });
  document.querySelectorAll('[data-vote]').forEach(function (el) {
    el.addEventListener('click', function () { window.bhVote(el); });
  });
  /* FIX-2: Tools Hub tap-to-open detail sheet (D1). Cards carry
     [data-tool-open] + name/desc/icon; the overlay [data-tool-sheet] is
     display:none until opened, so it occupies no frame height. */
  document.querySelectorAll('[data-tool-open]').forEach(function (card) {
    var open = function () {
      var sheet = document.querySelector('[data-tool-sheet]');
      if (!sheet) return;
      var title = sheet.querySelector('[data-tool-title]');
      var desc = sheet.querySelector('[data-tool-desc]');
      var icon = sheet.querySelector('[data-tool-icon]');
      if (title) title.textContent = card.getAttribute('data-tool-name') || 'Tool';
      if (desc) desc.textContent = card.getAttribute('data-tool-desc') || '';
      if (icon) icon.textContent = card.getAttribute('data-tool-icon') || '';
      sheet.classList.add('open');
      sheet.setAttribute('aria-hidden', 'false');
    };
    card.addEventListener('click', open);
    card.addEventListener('keydown', function (e) {
      if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); open(); }
    });
  });
  var closeToolSheet = function () {
    var sheet = document.querySelector('[data-tool-sheet]');
    if (sheet) { sheet.classList.remove('open'); sheet.setAttribute('aria-hidden', 'true'); }
  };
  document.querySelectorAll('[data-tool-close]').forEach(function (btn) {
    btn.addEventListener('click', closeToolSheet);
  });
  document.querySelectorAll('[data-tool-sheet]').forEach(function (sheet) {
    sheet.addEventListener('click', function (e) { if (e.target === sheet) closeToolSheet(); });
  });
  document.querySelectorAll('[data-tool-try]').forEach(function (btn) {
    btn.addEventListener('click', function () { window.bhToast('Try it opens in the app — download the APK to try it'); });
  });

  /* Dark-mode toggle (DESIGN-SYSTEM-V2 §1.2): derived inversion, NOT in the
     pin — Boss confirms against one dark mock (O-1). The pin's crescent
     toggle is injected into the nav (top-right of the bar) on every page
     that loads v9.js; the login page owns its own toggle (login agent).
     Choice persists in localStorage ('badshah-theme': 'dark' | 'light'). */
  var rootEl = document.documentElement;
  var metaTheme = document.querySelector('meta[name="theme-color"]');
  function applyTheme(mode) {
    var dark = mode === 'dark';
    if (dark) rootEl.setAttribute('data-theme', 'dark');
    else rootEl.removeAttribute('data-theme');
    if (metaTheme) metaTheme.setAttribute('content', dark ? '#0A1128' : '#E8EEFA');
    document.querySelectorAll('[data-theme-toggle]').forEach(function (b) {
      b.setAttribute('aria-pressed', dark ? 'true' : 'false');
      b.textContent = dark ? '☀' : '☾';
    });
    try { localStorage.setItem('badshah-theme', dark ? 'dark' : 'light'); } catch (e) {}
  }
  function flipTheme() {
    applyTheme(rootEl.getAttribute('data-theme') === 'dark' ? 'light' : 'dark');
  }
  var savedTheme = null;
  try { savedTheme = localStorage.getItem('badshah-theme'); } catch (e) {}
  applyTheme(savedTheme === 'dark' ? 'dark' : 'light');
  var navInner = document.querySelector('.nav-inner');
  var burgerBtn = document.querySelector('[data-nav-burger]');
  if (navInner && !document.querySelector('[data-theme-toggle]')) {
    var tgl = document.createElement('button');
    tgl.type = 'button';
    tgl.className = 'theme-toggle';
    tgl.setAttribute('data-theme-toggle', '');
    tgl.setAttribute('aria-label', 'Toggle dark mode');
    tgl.addEventListener('click', flipTheme);
    tgl.__bhThemeBound = true;
    if (burgerBtn) navInner.insertBefore(tgl, burgerBtn);
    else navInner.appendChild(tgl);
    applyTheme(savedTheme === 'dark' ? 'dark' : 'light');
  }
  document.querySelectorAll('[data-theme-toggle]').forEach(function (b) {
    if (b.__bhThemeBound) return;
    b.__bhThemeBound = true;
    b.addEventListener('click', flipTheme);
  });

  /* Earth-globe orb loader: every page already loads v9.js, and every page
     with a `.orb` gets the procedural Canvas globe (assets/earth-orb.js).
     The loader derives the orb script URL from this script's own src, so
     it works at any page depth; pages that include earth-orb.js directly
     (index, app/call) are left alone (the module guards double-init). */
  if (!window.__bhEarthOrbLoader && document.querySelector('.orb')) {
    window.__bhEarthOrbLoader = true;
    var thisSrc = document.currentScript && document.currentScript.getAttribute('src');
    if (thisSrc && thisSrc.indexOf('v9.js') !== -1 &&
        !document.querySelector('script[src*="earth-orb.js"]')) {
      var orbScript = document.createElement('script');
      orbScript.src = thisSrc.replace('v9.js', 'earth-orb.js');
      orbScript.defer = true;
      document.body.appendChild(orbScript);
    }
  }
})();

  /* Antigravity — hero parallax (Wave 2, §5: 0.3x scroll speed, hero
     visuals only, clamped). Elements with [data-ag-parallax] drift toward
     the viewport centre at 0.3x as you scroll. Skipped entirely under
     prefers-reduced-motion. Never combine with an ag-* float class on the
     same element (the CSS animation would override the inline transform). */
  var pxEls = document.querySelectorAll('[data-ag-parallax]');
  if (pxEls.length && !window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    var pxTicking = false;
    function applyParallax() {
      pxTicking = false;
      var vh = window.innerHeight;
      pxEls.forEach(function (el) {
        var r = el.getBoundingClientRect();
        var centre = r.top + r.height / 2;
        var off = (vh / 2 - centre) * 0.3;
        if (off > 60) off = 60;
        if (off < -60) off = -60;
        el.style.transform = 'translateY(' + off.toFixed(1) + 'px)';
      });
    }
    function onPxScroll() {
      if (!pxTicking) { pxTicking = true; requestAnimationFrame(applyParallax); }
    }
    window.addEventListener('scroll', onPxScroll, { passive: true });
    window.addEventListener('resize', onPxScroll);
    applyParallax();
  }
