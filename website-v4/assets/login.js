/* BADSHAH AI v9.0 — Login page (#58, /login) behaviour.
   Design: apk/design/LOGIN-DESIGN.md §2-§5. Auth calls are the SAME as live
   website-v4/app.html: Firebase compat SDK 10.12.2 + site-root config.js
   (window.CFG.firebase), signInWithEmailAndPassword /
   createUserWithEmailAndPassword + updateProfile / signInWithPopup(Google) /
   sendPasswordResetEmail. On this staged preview there is no config.js, so
   Firebase is never initialised and the page says so honestly (#configNote)
   instead of pretending to sign in. On success the auth-state listener
   sends the user to /app.html. No data is sent anywhere while unconfigured.
   "Remember Me" (LOGIN-DESIGN.md O-2): the box renders checked, as in the
   pin. Firebase JS SDK persistence is LOCAL (same as live app.html), so a
   checked box matches real behaviour. An UNCHECKED box has no "forget on
   close" behaviour in this build — the box must not be presented as doing
   something it does not. English-only UI. No blur. */
(function () {
  'use strict';
  var $ = function (id) { return document.getElementById(id); };
  var form = $('loginForm');
  var emailEl = $('loginEmail');
  var passEl = $('loginPass');
  var nameEl = $('loginName');
  var nameWrap = $('nameFieldWrap');
  var emailWrap = $('emailFieldWrap');
  var passWrap = $('passFieldWrap');
  var msgEl = $('loginMsg');
  var msgText = $('loginMsgText');
  var loginBtn = $('loginBtn');
  var loginBtnLabel = $('loginBtnLabel');
  var loginSpinner = $('loginSpinner');
  var googleBtn = $('googleBtn');
  var modeToggle = $('modeToggle');
  var signupPrompt = $('signupPrompt');
  var forgotLink = $('forgotLink');
  var eyeBtn = $('eyeBtn');
  var themeToggle = $('themeToggle');
  var configNote = $('configNote');
  var isSignup = false;
  var loading = false;
  var auth = null;

  /* ---------- Dark-mode toggle (light default; choice persists) ---------- */
  var THEME_KEY = 'ba_login_theme';
  function applyTheme(theme) {
    document.documentElement.setAttribute('data-theme', theme);
    themeToggle.setAttribute(
      'aria-label',
      theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'
    );
    try { localStorage.setItem(THEME_KEY, theme); } catch (e) {}
  }
  try {
    var savedTheme = localStorage.getItem(THEME_KEY);
    if (savedTheme === 'dark' || savedTheme === 'light') applyTheme(savedTheme);
  } catch (e) {}
  themeToggle.addEventListener('click', function () {
    var next = document.documentElement.getAttribute('data-theme') === 'dark' ? 'light' : 'dark';
    applyTheme(next);
  });

  /* ---------- Messages (error text stays navy; icon carries the red) ------ */
  function showMsg(text, kind) {
    msgText.textContent = text || '';
    msgEl.classList.toggle('is-error', kind === 'error');
    msgEl.classList.toggle('is-info', kind === 'info');
    msgEl.querySelector('.msg-icon').textContent = kind === 'info' ? '✓' : '!';
  }
  function clearMsg() { showMsg('', ''); }
  function friendly(err) {
    if (!err) return 'Something went wrong. Please try again.';
    var code = err.code || '';
    if (code === 'auth/invalid-credential' || code === 'auth/wrong-password' || code === 'auth/user-not-found') return 'Wrong email or password.';
    if (code === 'auth/email-already-in-use') return 'This email already has an account. Sign in instead.';
    if (code === 'auth/weak-password') return 'Choose a stronger password (at least 6 characters).';
    if (code === 'auth/invalid-email') return 'That email address does not look right.';
    if (code === 'auth/user-disabled') return 'This account has been disabled.';
    if (code === 'auth/too-many-requests') return 'Too many attempts. Wait a few minutes and try again.';
    if (code === 'auth/network-request-failed') return 'No internet connection.';
    if (code === 'auth/popup-closed-by-user') return 'Google sign-in was cancelled.';
    return err.message || 'Something went wrong. Please try again.';
  }

  /* ---------- Firebase init (same guard as live app.html) ---------------- */
  function firebaseReady() {
    try {
      var cfg = window.CFG && window.CFG.firebase;
      return !!(cfg && cfg.apiKey && String(cfg.apiKey).indexOf('PASTE') !== 0 &&
        typeof firebase !== 'undefined' && firebase.apps);
    } catch (e) { return false; }
  }
  if (firebaseReady()) {
    try {
      if (!firebase.apps.length) firebase.initializeApp(window.CFG.firebase);
      auth = firebase.auth();
      try { auth.setPersistence(firebase.auth.Auth.Persistence.LOCAL); } catch (e) {}
      auth.onAuthStateChanged(function (user) {
        if (user) window.location.href = '/app.html';
      });
    } catch (e) { auth = null; }
  }
  if (!auth) configNote.classList.remove('hidden');

  /* ---------- Form state: Login enabled only when email set + pw >= 6 ---- */
  function refreshSubmit() {
    var ok = emailEl.value.trim() !== '' && passEl.value.length >= 6;
    loginBtn.disabled = loading || !ok;
  }
  function clearFieldErrors() {
    emailWrap.classList.remove('field-error');
    passWrap.classList.remove('field-error');
  }
  emailEl.addEventListener('input', function () { clearFieldErrors(); refreshSubmit(); });
  passEl.addEventListener('input', function () { clearFieldErrors(); refreshSubmit(); });
  passEl.addEventListener('keydown', function (e) {
    if (e.key === 'Enter' && !loginBtn.disabled) form.requestSubmit();
  });

  /* ---------- Password eye toggle ---------------------------------------- */
  eyeBtn.addEventListener('click', function () {
    var show = passEl.type === 'password';
    passEl.type = show ? 'text' : 'password';
    eyeBtn.classList.toggle('showing', show);
    eyeBtn.setAttribute('aria-label', show ? 'Hide password' : 'Show password');
    passEl.focus();
  });

  /* ---------- Sign-in / sign-up mode toggle ------------------------------ */
  modeToggle.addEventListener('click', function () {
    isSignup = !isSignup;
    clearMsg();
    nameWrap.hidden = !isSignup;
    form.classList.toggle('signup', isSignup);
    loginBtnLabel.textContent = isSignup ? 'Create account' : 'Login';
    signupPrompt.textContent = isSignup ? 'Already have an account?' : "Don't have an account?";
    modeToggle.textContent = isSignup ? 'Sign in' : 'Create an account';
    forgotLink.style.visibility = isSignup ? 'hidden' : 'visible';
    nameEl.required = isSignup;
    refreshSubmit();
  });

  /* ---------- Loading state (spinner replaces the arrow; same size) ------ */
  function setLoading(on) {
    loading = on;
    loginSpinner.classList.toggle('hidden', !on);
    emailEl.disabled = on;
    passEl.disabled = on;
    nameEl.disabled = on;
    googleBtn.disabled = on;
    refreshSubmit();
  }

  function needAuth() {
    showMsg('Sign-in is not configured on this preview yet — the live app signs in from the app page.', 'error');
    return false;
  }

  /* ---------- Submit ------------------------------------------------------ */
  form.addEventListener('submit', function (e) {
    e.preventDefault();
    if (loading || loginBtn.disabled) return;
    clearMsg();
    if (!auth) return needAuth();
    var email = emailEl.value.trim();
    var pw = passEl.value;
    setLoading(true);
    var done = isSignup
      ? auth.createUserWithEmailAndPassword(email, pw).then(function (cred) {
          var n = nameEl.value.trim();
          if (n && cred.user) return cred.user.updateProfile({ displayName: n });
        })
      : auth.signInWithEmailAndPassword(email, pw);
    done.then(function () {
      /* onAuthStateChanged redirects to /app.html. */
    }).catch(function (err) {
      showMsg(friendly(err), 'error');
      if (err && (err.code === 'auth/invalid-credential' || err.code === 'auth/wrong-password' || err.code === 'auth/user-not-found')) {
        passWrap.classList.add('field-error');
      } else if (err && err.code === 'auth/invalid-email') {
        emailWrap.classList.add('field-error');
      }
    }).finally(function () { setLoading(false); });
  });

  /* ---------- Forgot Password? (O-5: sendPasswordResetEmail) ------------- */
  forgotLink.addEventListener('click', function () {
    clearMsg();
    if (!auth) return needAuth();
    var email = emailEl.value.trim();
    if (!email) {
      showMsg('Enter your email first, then tap Forgot Password?', 'error');
      emailEl.focus();
      return;
    }
    auth.sendPasswordResetEmail(email).then(function () {
      showMsg('Password reset email sent (if the account exists).', 'info');
    }).catch(function (err) { showMsg(friendly(err), 'error'); });
  });

  /* ---------- Google tile -------------------------------------------------- */
  googleBtn.addEventListener('click', function () {
    clearMsg();
    if (!auth) return needAuth();
    if (loading) return;
    setLoading(true);
    auth.signInWithPopup(new firebase.auth.GoogleAuthProvider()).catch(function (err) {
      showMsg(friendly(err), 'error');
    }).finally(function () { setLoading(false); });
  });

  refreshSubmit();
})();
