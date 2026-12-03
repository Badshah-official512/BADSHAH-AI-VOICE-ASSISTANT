/* BADSHAH AI — Creator 3D viewer (Route B, stylised procedural avatar)
 * Three.js r160 (pinned) vendored locally: assets/three.module.min.js +
 * assets/three-addons/controls/OrbitControls.js (the jsDelivr CDN is
 * reachable by curl but NOT from this VM's Chromium — proxy tunnel fails —
 * so the viewer self-hosts the pinned build; no hotlinked CDN). No blur.
 * Lazy: Three.js is only imported when #creator-3d scrolls into view.
 * The full-body cutout poster shows first; the canvas fades in once ready.
 * Honest label: this is a STYLISED 3D avatar, not a photo-real likeness.
 */
(function () {
  'use strict';

  var stage = document.getElementById('creator-3d');
  if (!stage) return;

  var poster = document.getElementById('creator-3d-poster');
  var statusEl = document.getElementById('creator-3d-status');
  var canvasWrap = document.getElementById('creator-3d-canvas');
  var reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  var THREE = null;
  var OrbitControls = null;
  var renderer = null;
  var scene = null;
  var camera = null;
  var controls = null;
  var avatar = null;
  var started = false;
  var ready = false;
  var autoRotateOn = !reduceMotion;
  var resumeTimer = null;
  var rafId = 0;

  var CAM_START = { x: 0, y: 1.95, z: 5.4 };
  var TARGET = { x: 0, y: 1.72, z: 0 };

  function setStatus(msg) { if (statusEl) statusEl.textContent = msg; }

  function mat(color, opts) {
    var o = Object.assign({ color: color, roughness: 0.85, metalness: 0.0 }, opts || {});
    return new THREE.MeshStandardMaterial(o);
  }
  function mesh(geo, material, x, y, z) {
    var m = new THREE.Mesh(geo, material);
    m.position.set(x || 0, y || 0, z || 0);
    m.castShadow = false;
    return m;
  }

  /* ---------- avatar: stylised BADSHAH, white shalwar kameez + topi ---------- */
  function buildAvatar() {
    var g = new THREE.Group();

    var skin = mat(0xC98F66, { roughness: 0.65 });
    var skinDark = mat(0xB57E58, { roughness: 0.7 });
    var hairMat = mat(0x17100D, { roughness: 0.55 });
    var kameez = mat(0xF2F0FA, { roughness: 0.9 });      /* white, lavender tint */
    var kameezShade = mat(0xE3E0F2, { roughness: 0.9 }); /* drape / sash */
    var topiMat = mat(0xEFEAF8, { roughness: 0.85 });
    var gold = mat(0xF6C445, { roughness: 0.35, metalness: 0.55 });
    var red = mat(0xF3122E, { roughness: 0.5 });
    var shoeMat = mat(0x14100F, { roughness: 0.35, metalness: 0.25 });
    var dark = mat(0x1A1210, { roughness: 0.6 });
    var mouthMat = mat(0x8A4A3C, { roughness: 0.7 });

    /* --- shoes (black, as in the 3D reference sheet) --- */
    [-0.18, 0.18].forEach(function (x) {
      var shoe = new THREE.Group();
      shoe.add(mesh(new THREE.BoxGeometry(0.21, 0.11, 0.40), shoeMat, 0, 0.055, 0.04));
      shoe.add(mesh(new THREE.SphereGeometry(0.105, 16, 12), shoeMat, 0, 0.06, 0.22));
      shoe.scale.set(1, 1, 1);
      shoe.children[1].scale.set(1, 0.55, 1);
      shoe.position.set(x, 0, 0);
      g.add(shoe);
      /* sole */
      g.add(mesh(new THREE.BoxGeometry(0.22, 0.03, 0.44), mat(0x2A2320, { roughness: 0.9 }), x, 0.015, 0.04));
    });

    /* --- shalwar (loose trousers) --- */
    [-0.18, 0.18].forEach(function (x) {
      var leg = mesh(new THREE.CylinderGeometry(0.155, 0.105, 0.92, 20), kameez, x, 0.60, 0);
      g.add(leg);
      g.add(mesh(new THREE.CylinderGeometry(0.115, 0.10, 0.10, 20), kameezShade, x, 0.17, 0));
    });

    /* --- kurta (long tunic) --- */
    g.add(mesh(new THREE.CylinderGeometry(0.40, 0.52, 1.22, 32), kameez, 0, 1.56, 0));
    g.add(mesh(new THREE.CylinderGeometry(0.52, 0.56, 0.16, 32), kameezShade, 0, 1.00, 0));
    /* shoulders */
    var shoulders = mesh(new THREE.SphereGeometry(0.40, 24, 16), kameez, 0, 2.10, 0);
    shoulders.scale.set(1.08, 0.55, 0.82);
    g.add(shoulders);
    /* collar (band collar) + placket + gold buttons */
    var collar = mesh(new THREE.TorusGeometry(0.155, 0.032, 12, 24), kameezShade, 0, 2.20, 0);
    collar.rotation.x = Math.PI / 2;
    g.add(collar);
    g.add(mesh(new THREE.BoxGeometry(0.10, 0.34, 0.025), kameezShade, 0, 2.02, 0.395));
    [2.16, 2.04, 1.92].forEach(function (y) {
      g.add(mesh(new THREE.SphereGeometry(0.018, 10, 8), gold, 0, y, 0.41));
    });
    /* red-gold trim at the hem */
    var hemRing = mesh(new THREE.TorusGeometry(0.545, 0.012, 8, 48), red, 0, 0.94, 0);
    hemRing.rotation.x = Math.PI / 2;
    g.add(hemRing);
    /* draped sash across the chest (as in the reference sheet) — kept short
       so its ends stay inside the kurta silhouette */
    var sash = mesh(new THREE.BoxGeometry(0.22, 0.82, 0.03), kameezShade, -0.08, 1.58, 0.435);
    sash.rotation.z = 0.55;
    sash.rotation.x = -0.06;
    g.add(sash);
    var sashEdge = mesh(new THREE.BoxGeometry(0.018, 0.82, 0.032), gold, 0.03, 1.58, 0.435);
    sashEdge.rotation.z = 0.55;
    sashEdge.rotation.x = -0.06;
    g.add(sashEdge);

    /* --- arms: relaxed open-presenting pose (echoes the full-body photo) --- */
    function arm(side) { /* side: -1 = avatar right, +1 = avatar left */
      var pivot = new THREE.Group();
      pivot.position.set(0.44 * side, 2.08, 0);
      var upper = mesh(new THREE.CylinderGeometry(0.105, 0.09, 0.55, 16), kameez, 0, -0.27, 0);
      pivot.add(upper);
      var elbow = new THREE.Group();
      elbow.position.set(0, -0.55, 0);
      elbow.add(mesh(new THREE.CylinderGeometry(0.09, 0.078, 0.48, 16), kameez, 0, -0.24, 0));
      /* cuff */
      var cuff = mesh(new THREE.TorusGeometry(0.085, 0.014, 8, 20), gold, 0, -0.46, 0);
      cuff.rotation.x = Math.PI / 2;
      elbow.add(cuff);
      /* hand, palm up */
      var hand = mesh(new THREE.SphereGeometry(0.085, 16, 12), skin, 0, -0.55, 0.01);
      hand.scale.set(0.85, 1.25, 0.45);
      elbow.add(hand);
      pivot.add(elbow);
      /* pose: out to the side, slightly forward, elbow a little bent
         (rotation.z sign: + swings the avatar's left arm out to +x) */
      pivot.rotation.z = side * 0.95;
      pivot.rotation.x = -0.35;
      elbow.rotation.x = -0.5;
      elbow.rotation.z = side * 0.15;
      g.add(pivot);
      return elbow;
    }
    var leftElbow = arm(1);
    arm(-1);
    /* black watch on the avatar's left wrist (as in the portrait) */
    var watch = mesh(new THREE.TorusGeometry(0.088, 0.018, 8, 20), shoeMat, 0, -0.44, 0);
    watch.rotation.x = Math.PI / 2;
    leftElbow.add(watch);
    var watchFace = mesh(new THREE.CylinderGeometry(0.035, 0.035, 0.012, 16), gold, 0, -0.44, 0.085);
    watchFace.rotation.x = Math.PI / 2;
    leftElbow.add(watchFace);

    /* --- neck + head --- */
    g.add(mesh(new THREE.CylinderGeometry(0.105, 0.12, 0.20, 16), skin, 0, 2.28, 0));
    var head = mesh(new THREE.SphereGeometry(0.26, 32, 24), skin, 0, 2.62, 0);
    head.scale.set(0.94, 1.10, 0.96);
    g.add(head);
    /* chin / jaw */
    var chin = mesh(new THREE.SphereGeometry(0.13, 16, 12), skin, 0, 2.40, 0.10);
    chin.scale.set(1, 0.7, 0.8);
    g.add(chin);
    /* ears */
    [-0.245, 0.245].forEach(function (x) {
      var ear = mesh(new THREE.SphereGeometry(0.05, 12, 10), skinDark, x, 2.62, 0);
      ear.scale.set(0.5, 1, 0.8);
      g.add(ear);
    });

    /* --- hair: dark, wavy, under the topi --- */
    var hairTop = mesh(new THREE.SphereGeometry(0.265, 24, 16), hairMat, 0, 2.72, -0.03);
    hairTop.scale.set(1.0, 0.82, 1.0);
    g.add(hairTop);
    var hairBack = mesh(new THREE.SphereGeometry(0.24, 20, 14), hairMat, 0, 2.56, -0.10);
    hairBack.scale.set(0.95, 0.95, 0.8);
    g.add(hairBack);
    [-0.23, 0.23].forEach(function (x) {
      g.add(mesh(new THREE.SphereGeometry(0.07, 12, 10), hairMat, x, 2.64, 0.03));
    });
    /* sideburns */
    [-0.225, 0.225].forEach(function (x) {
      var sb = mesh(new THREE.BoxGeometry(0.025, 0.12, 0.03), hairMat, x, 2.58, 0.12);
      g.add(sb);
    });

    /* --- topi: white embroidered cap --- */
    g.add(mesh(new THREE.CylinderGeometry(0.235, 0.265, 0.15, 28), topiMat, 0, 2.90, -0.01));
    var dome = mesh(new THREE.SphereGeometry(0.235, 24, 12), topiMat, 0, 2.97, -0.01);
    dome.scale.set(1, 0.45, 1);
    g.add(dome);
    /* gold band at the base of the topi */
    var band = mesh(new THREE.TorusGeometry(0.262, 0.011, 8, 40), gold, 0, 2.83, -0.01);
    band.rotation.x = Math.PI / 2;
    g.add(band);
    /* embroidery suggestion: small gold studs around the cap + red stitch dots */
    for (var i = 0; i < 10; i++) {
      var a = (i / 10) * Math.PI * 2;
      var stud = mesh(new THREE.OctahedronGeometry(0.014), gold,
        Math.cos(a) * 0.252, 2.90, -0.01 + Math.sin(a) * 0.252);
      g.add(stud);
    }
    for (var j = 0; j < 8; j++) {
      var b = (j / 8) * Math.PI * 2 + 0.4;
      var dot = mesh(new THREE.SphereGeometry(0.011, 8, 6), red,
        Math.cos(b) * 0.13, 3.045, -0.01 + Math.sin(b) * 0.13);
      g.add(dot);
    }

    /* --- face: clean stylised features + moustache --- */
    /* eyes */
    [-0.093, 0.093].forEach(function (x) {
      var eye = mesh(new THREE.SphereGeometry(0.028, 12, 10), dark, x, 2.66, 0.225);
      eye.scale.set(1, 1.35, 0.45);
      g.add(eye);
    });
    /* eyebrows: thick, straight (as in the portrait) */
    [-0.093, 0.093].forEach(function (x, idx) {
      var brow = mesh(new THREE.BoxGeometry(0.115, 0.02, 0.02), hairMat, x, 2.735, 0.232);
      brow.rotation.z = idx === 0 ? 0.10 : -0.10;
      g.add(brow);
    });
    /* nose */
    var nose = mesh(new THREE.BoxGeometry(0.05, 0.13, 0.055), skinDark, 0, 2.57, 0.245);
    nose.rotation.x = 0.25;
    g.add(nose);
    /* moustache: two angled halves */
    [-1, 1].forEach(function (s) {
      var half = mesh(new THREE.CylinderGeometry(0.02, 0.02, 0.10, 8), hairMat, 0.055 * s, 2.475, 0.235);
      half.rotation.z = s * 1.25;
      half.rotation.x = 0.35;
      g.add(half);
    });
    g.add(mesh(new THREE.SphereGeometry(0.018, 8, 8), hairMat, 0, 2.475, 0.24));
    /* mouth + light soul patch below the lip */
    g.add(mesh(new THREE.BoxGeometry(0.105, 0.014, 0.014), mouthMat, 0, 2.425, 0.235));
    var patch = mesh(new THREE.SphereGeometry(0.014, 8, 8), hairMat, 0, 2.385, 0.225);
    patch.scale.set(1, 1.4, 0.5);
    g.add(patch);
    /* light beard stubble along the jaw */
    var stubble = mesh(new THREE.SphereGeometry(0.20, 20, 12), mat(0x2E2019, { roughness: 0.9, transparent: true, opacity: 0.20 }), 0, 2.45, 0.05);
    stubble.scale.set(0.9, 0.45, 0.8);
    g.add(stubble);

    return g;
  }

  function buildStage() {
    /* ground disc + blue/gold ring (white/blue stage, #E8EEFA — Wave 2
       judgement call, 2026-12-03: the Royal Red stage is recoloured to the
       white/black/blue palette; the thin gold ring stays as the one gold
       accent, echoing the avatar's gold trim. Avatar clothing colours are
       NOT touched — they come from Boss's reference sheet.) */
    var disc = mesh(new THREE.CircleGeometry(1.7, 48), mat(0xEDF2FC, { roughness: 0.95 }), 0, 0.001, 0);
    disc.rotation.x = -Math.PI / 2;
    scene.add(disc);
    var ring = mesh(new THREE.TorusGeometry(1.15, 0.022, 10, 72), mat(0x1D5DDF, { roughness: 0.4, emissive: 0x1D5DDF, emissiveIntensity: 0.55 }), 0, 0.02, 0);
    ring.rotation.x = Math.PI / 2;
    scene.add(ring);
    var ringGold = mesh(new THREE.TorusGeometry(1.02, 0.008, 8, 72), mat(0xF6C445, { roughness: 0.35, metalness: 0.5, emissive: 0xF6C445, emissiveIntensity: 0.25 }), 0, 0.02, 0);
    ringGold.rotation.x = Math.PI / 2;
    scene.add(ringGold);
  }

  function init() {
    if (started) return;
    started = true;
    setStatus('Loading 3D avatar…');
    var pThree = import('three');
    var pControls = import('three/addons/controls/OrbitControls.js');
    Promise.all([pThree, pControls]).then(function (mods) {
      THREE = mods[0];
      OrbitControls = mods[1].OrbitControls;
      startViewer();
    }).catch(function (err) {
      setStatus('3D view could not load — showing the photo instead.');
      if (poster) poster.classList.remove('c3d-poster-hidden');
      window.__creator3d = { ready: false, error: String(err && err.message || err) };
    });
  }

  function startViewer() {
    var w = stage.clientWidth || 640;
    var h = stage.clientHeight || 520;

    renderer = new THREE.WebGLRenderer({ antialias: true, alpha: false });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    renderer.setSize(w, h);
    renderer.setClearColor(0xE8EEFA, 1);
    renderer.domElement.setAttribute('role', 'img');
    renderer.domElement.setAttribute('aria-label', '3D avatar of BADSHAH, white shalwar kameez and topi');
    renderer.domElement.className = 'c3d-canvas';
    canvasWrap.appendChild(renderer.domElement);

    scene = new THREE.Scene();
    scene.background = new THREE.Color(0xE8EEFA);

    camera = new THREE.PerspectiveCamera(38, w / h, 0.1, 100);
    camera.position.set(CAM_START.x, CAM_START.y, CAM_START.z);

    /* lights: white key + blue rim (white/black/blue — Wave 2 judgement
       call, 2026-12-03; was gold key + red rim, Royal Red). A gold key
       would cast the whole model amber on a light stage; the gold stays
       only in the thin stage ring + the avatar's own trim. */
    scene.add(new THREE.AmbientLight(0xF4F7FE, 0.65));
    var key = new THREE.DirectionalLight(0xFFFFFF, 1.7);
    key.position.set(2.5, 4.5, 3.5);
    scene.add(key);
    var rim = new THREE.DirectionalLight(0x1D5DDF, 1.8);
    rim.position.set(-3, 2.5, -3.5);
    scene.add(rim);
    var fill = new THREE.PointLight(0xF4F7FE, 0.5, 12);
    fill.position.set(-2, 1.5, 3);
    scene.add(fill);

    buildStage();
    avatar = buildAvatar();
    scene.add(avatar);

    controls = new OrbitControls(camera, renderer.domElement);
    controls.target.set(TARGET.x, TARGET.y, TARGET.z);
    controls.enableDamping = true;
    controls.dampingFactor = 0.08;
    controls.enablePan = false;
    controls.minDistance = 2.6;
    controls.maxDistance = 8;
    controls.maxPolarAngle = Math.PI * 0.55;
    controls.minPolarAngle = Math.PI * 0.12;
    controls.autoRotate = autoRotateOn;
    controls.autoRotateSpeed = 1.1;
    controls.update();

    /* pause auto-rotate while the visitor drags, resume when idle */
    renderer.domElement.addEventListener('pointerdown', function () {
      controls.autoRotate = false;
      if (resumeTimer) clearTimeout(resumeTimer);
    });
    renderer.domElement.addEventListener('pointerup', function () {
      if (resumeTimer) clearTimeout(resumeTimer);
      resumeTimer = setTimeout(function () {
        if (autoRotateOn) controls.autoRotate = true;
      }, 3500);
    });

    window.addEventListener('resize', onResize);
    if ('ResizeObserver' in window) {
      new ResizeObserver(onResize).observe(stage);
    }

    ready = true;
    if (poster) poster.classList.add('c3d-poster-hidden');
    canvasWrap.classList.add('c3d-canvas-ready');
    setStatus('3D avatar ready — drag to rotate, scroll to zoom.');
    animate();

    window.__creator3d = {
      ready: true,
      rotateBy: rotateBy,
      zoomBy: zoomBy,
      resetView: resetView,
      setAutoRotate: setAutoRotate
    };
  }

  function onResize() {
    if (!renderer || !camera) return;
    var w = stage.clientWidth || 640;
    var h = stage.clientHeight || 520;
    camera.aspect = w / h;
    camera.updateProjectionMatrix();
    renderer.setSize(w, h);
  }

  function animate() {
    rafId = requestAnimationFrame(animate);
    if (controls) controls.update();
    if (renderer && scene && camera) renderer.render(scene, camera);
  }

  /* --- keyboard / button controls --- */
  function rotateBy(dAz) {
    if (!controls || !camera) return;
    var off = camera.position.clone().sub(controls.target);
    var sph = new THREE.Spherical().setFromVector3(off);
    sph.theta += dAz;
    off.setFromSpherical(sph);
    camera.position.copy(controls.target).add(off);
    controls.update();
  }
  function zoomBy(factor) {
    if (!controls || !camera) return;
    var off = camera.position.clone().sub(controls.target);
    var len = Math.max(controls.minDistance, Math.min(controls.maxDistance, off.length() * factor));
    off.setLength(len);
    camera.position.copy(controls.target).add(off);
    controls.update();
  }
  function resetView() {
    if (!controls || !camera) return;
    camera.position.set(CAM_START.x, CAM_START.y, CAM_START.z);
    controls.target.set(TARGET.x, TARGET.y, TARGET.z);
    controls.update();
  }
  function setAutoRotate(on) {
    autoRotateOn = on;
    if (controls) controls.autoRotate = on;
    var btn = document.getElementById('creator-3d-rotate-toggle');
    if (btn) {
      btn.setAttribute('aria-pressed', on ? 'true' : 'false');
      btn.textContent = on ? 'Pause rotation' : 'Auto-rotate';
    }
  }

  function bindButtons() {
    function on(id, fn) {
      var el = document.getElementById(id);
      if (el) el.addEventListener('click', fn);
    }
    on('creator-3d-left', function () { rotateBy(0.5); });
    on('creator-3d-right', function () { rotateBy(-0.5); });
    on('creator-3d-zoom-in', function () { zoomBy(0.82); });
    on('creator-3d-zoom-out', function () { zoomBy(1.22); });
    on('creator-3d-reset', resetView);
    on('creator-3d-rotate-toggle', function () { setAutoRotate(!autoRotateOn); });
  }
  bindButtons();

  /* --- lazy-load: only start when the section scrolls into view --- */
  if ('IntersectionObserver' in window) {
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (e) {
        if (e.isIntersecting) { init(); io.disconnect(); }
      });
    }, { rootMargin: '200px', threshold: 0.1 });
    io.observe(stage);
  } else {
    init();
  }
})();
