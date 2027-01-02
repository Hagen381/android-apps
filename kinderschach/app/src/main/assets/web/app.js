/* Hermines Schach – Oberfläche, Brett mit Animationen, Spielabläufe. */
(() => {
'use strict';
const R = regelnBauen(), L = lehrerBauen(R);
const { Stellung, feldName: FN, feldIndex: FI, farbeVon, gegner, WERT } = R;
const $ = (s, e = document) => e.querySelector(s);
const warte = ms => new Promise(r => setTimeout(r, ms));
const zufall = a => a[Math.floor(Math.random() * a.length)];

/* ================= Speicher ================= */
const KEY = 'hermine-schach-v1';
const D = Object.assign({ name: 'Hermine', mitspieler: 'Papa', stimme: true, ton: true, lernhilfe: true, planeten: {}, lektionen: {}, aufgaben: {},
  stats: { partien: 0, siege: 0, rochaden: 0, matts: 0, zweier: 0, tipps: 0 }, erfolge: {} }, (() => { try { return JSON.parse(localStorage.getItem(KEY)) || {}; } catch (e) { return {}; } })());
D.stats = Object.assign({ partien: 0, siege: 0, rochaden: 0, matts: 0, zweier: 0, tipps: 0 }, D.stats);
const speichern = () => { try { localStorage.setItem(KEY, JSON.stringify(D)); } catch (e) {} };
const P = t => String(t).replace(/Hermine/g, D.name || 'Hermine');

/* ================= Denker (Computer im Hintergrund) ================= */
const Denker = (() => {
  let w = null, id = 0, offen = {}, E = null;
  const sofort = m => { if (!E) E = engineBauen(R); return m.art === 'zug' ? { zug: E.computerZug(m.fen, m.stufe) } : { liste: E.besteZuege(m.fen, m.tiefe, m.zeit) }; };
  try {
    const src = regelnBauen.toString() + '\n' + engineBauen.toString() +
      '\nlet E=null;self.onmessage=e=>{const m=e.data;if(!E)E=engineBauen(regelnBauen());' +
      'if(m.art==="zug")self.postMessage({id:m.id,zug:E.computerZug(m.fen,m.stufe)});' +
      'else self.postMessage({id:m.id,liste:E.besteZuege(m.fen,m.tiefe,m.zeit).slice(0,8)});};';
    w = new Worker(URL.createObjectURL(new Blob([src], { type: 'text/javascript' })));
    w.onmessage = e => { const o = offen[e.data.id]; if (o) { delete offen[e.data.id]; o.res(e.data); } };
    w.onerror = () => { w = null; Object.values(offen).forEach(o => o.res(sofort(o.m))); offen = {}; };
  } catch (e) { w = null; }
  const frage = m => new Promise(res => {
    if (w) {
      m.id = ++id; offen[m.id] = { res, m }; w.postMessage(m);
      const meinId = m.id;
      setTimeout(() => { const o = offen[meinId]; if (o) { delete offen[meinId]; w = null; o.res(sofort(o.m)); } }, 9000);
    }
    else setTimeout(() => res(sofort(m)), 20);
  });
  return {
    zug: (fen, stufe) => frage({ art: 'zug', fen, stufe }).then(r => r.zug),
    beste: (fen, tiefe, zeit) => frage({ art: 'beste', fen, tiefe, zeit }).then(r => r.liste)
  };
})();

/* ================= Stimme & Klang ================= */
const Stimme = {
  sag(t) {
    if (!D.stimme || !t) return;
    t = String(t).replace(/[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}\u{FE0F}\u{2190}-\u{21FF}]/gu, '').replace(/\s+/g, ' ').trim();
    t = t.replace(/\b([a-h])([1-8])\b/g, (m, b, z) => b.toUpperCase() + ' ' + z);
    this.stop();
    Bit.redet(true);
    if (window.Sprecher && Sprecher.sag) { Sprecher.sag(t); setTimeout(() => Bit.redet(false), Math.min(9000, 380 + t.length * 60)); return; }
    if ('speechSynthesis' in window) {
      const u = new SpeechSynthesisUtterance(t); u.lang = 'de-DE'; u.rate = .95; u.pitch = 1.1;
      const v = speechSynthesis.getVoices().find(v => v.lang && v.lang.startsWith('de')); if (v) u.voice = v;
      u.onend = () => Bit.redet(false); speechSynthesis.speak(u);
    } else setTimeout(() => Bit.redet(false), 1500);
  },
  stop() { if (window.Sprecher && Sprecher.stop) Sprecher.stop(); else if ('speechSynthesis' in window) speechSynthesis.cancel(); Bit.redet(false); }
};
window.sprecherFertig = () => Bit.redet(false);
if (D.stimmName && window.Sprecher && Sprecher.stimme) Sprecher.stimme(D.stimmName);
const stimmenListe = () => { try { return JSON.parse(Sprecher.stimmen()); } catch (e) { return []; } };

const Klang = (() => {
  let ctx = null;
  const ac = () => { if (!ctx) { try { ctx = new (window.AudioContext || window.webkitAudioContext)(); } catch (e) {} } if (ctx && ctx.state === 'suspended') ctx.resume(); return ctx; };
  function ton(f, dauer, typ = 'sine', laut = .18, start = 0, glide) {
    const c = ac(); if (!c || !D.ton) return;
    const t = c.currentTime + start, o = c.createOscillator(), g = c.createGain();
    o.type = typ; o.frequency.setValueAtTime(f, t); if (glide) o.frequency.exponentialRampToValueAtTime(glide, t + dauer);
    g.gain.setValueAtTime(0, t); g.gain.linearRampToValueAtTime(laut, t + .012); g.gain.exponentialRampToValueAtTime(.0008, t + dauer);
    o.connect(g).connect(c.destination); o.start(t); o.stop(t + dauer + .02);
  }
  function rauschen(dauer, laut = .12) {
    const c = ac(); if (!c || !D.ton) return;
    const b = c.createBuffer(1, c.sampleRate * dauer, c.sampleRate), d = b.getChannelData(0);
    for (let i = 0; i < d.length; i++) d[i] = (Math.random() * 2 - 1) * Math.pow(1 - i / d.length, 3);
    const s = c.createBufferSource(), g = c.createGain(), f = c.createBiquadFilter();
    f.type = 'bandpass'; f.frequency.value = 900; s.buffer = b; g.gain.value = laut; s.connect(f).connect(g).connect(c.destination); s.start();
  }
  const vib = ms => { try { navigator.vibrate && navigator.vibrate(ms); } catch (e) {} };
  return {
    auf: () => ton(520, .08, 'triangle', .12),
    zug: () => { ton(180, .09, 'triangle', .22); rauschen(.06, .08); vib(12); },
    schlag: () => { ton(260, .22, 'square', .09, 0, 90); rauschen(.25, .2); vib([20, 30, 25]); },
    schach: () => { ton(880, .12, 'sawtooth', .07); ton(660, .18, 'sawtooth', .07, .12); vib([40, 40, 40]); },
    gut: () => { [660, 880, 1320].forEach((f, i) => ton(f, .16, 'sine', .14, i * .08)); },
    fehler: () => { ton(300, .14, 'triangle', .14); ton(220, .22, 'triangle', .14, .12); vib(60); },
    sieg: () => { [523, 659, 784, 1046, 1318].forEach((f, i) => ton(f, .3, 'triangle', .14, i * .11)); },
    stern: i => ton(880 + i * 220, .25, 'sine', .15),
    klick: () => ton(1200, .03, 'sine', .06),
    wusch: () => ton(300, .35, 'sine', .08, 0, 1400)
  };
})();

/* ================= Sternenhimmel ================= */
const Himmel = (() => {
  const c = $('#himmel'), g = c.getContext('2d');
  let sterne = [], schnuppe = null, w = 0, h = 0, t0 = performance.now(), tempo = 1;
  function groesse() {
    const d = Math.min(2, devicePixelRatio || 1); w = innerWidth; h = innerHeight; c.width = w * d; c.height = h * d; g.setTransform(d, 0, 0, d, 0, 0);
    sterne = Array.from({ length: Math.round(w * h / 2600) }, () => ({ x: Math.random() * w, y: Math.random() * h, r: Math.random() * 1.4 + .3, p: Math.random() * 6.3, s: Math.random() * .6 + .15, f: Math.random() < .15 ? '#bff4e6' : (Math.random() < .2 ? '#ffd9e1' : '#ffffff') }));
  }
  function bild(t) {
    const dt = (t - t0) / 1000; t0 = t;
    g.clearRect(0, 0, w, h);
    for (const s of sterne) {
      s.y += s.s * 6 * dt * tempo; if (s.y > h) { s.y = 0; s.x = Math.random() * w; }
      const a = .45 + .55 * Math.sin(t / 900 * s.s * 3 + s.p);
      g.globalAlpha = a; g.fillStyle = s.f; g.beginPath(); g.arc(s.x, s.y, s.r, 0, 6.283); g.fill();
    }
    if (!schnuppe && Math.random() < dt / 7) schnuppe = { x: Math.random() * w * .8 + w * .2, y: Math.random() * h * .4, l: 0 };
    if (schnuppe) {
      schnuppe.l += dt * 1.6;
      const x = schnuppe.x - schnuppe.l * 380, y = schnuppe.y + schnuppe.l * 190, gr = g.createLinearGradient(x, y, x + 90, y - 45);
      gr.addColorStop(0, 'rgba(255,255,255,.9)'); gr.addColorStop(1, 'rgba(255,255,255,0)');
      g.globalAlpha = Math.max(0, 1 - schnuppe.l); g.strokeStyle = gr; g.lineWidth = 2; g.beginPath(); g.moveTo(x, y); g.lineTo(x + 90, y - 45); g.stroke();
      if (schnuppe.l > 1) schnuppe = null;
    }
    g.globalAlpha = 1;
    requestAnimationFrame(bild);
  }
  addEventListener('resize', groesse); groesse(); requestAnimationFrame(bild);
  return { tempo: v => { tempo = v; } };
})();

/* ================= Feuerwerk ================= */
const Feuerwerk = (() => {
  const c = $('#feuerwerk'), g = c.getContext('2d'); let teile = [], laeuft = false;
  const FARBEN = ['#3ef0b5', '#ff6b8b', '#ffd36b', '#4a7bff', '#b890ff', '#ffffff'];
  function los(x, y, n = 70, kraft = 1) {
    const d = Math.min(2, devicePixelRatio || 1); c.width = innerWidth * d; c.height = innerHeight * d; g.setTransform(d, 0, 0, d, 0, 0);
    x = x ?? innerWidth / 2; y = y ?? innerHeight / 2.6;
    for (let i = 0; i < n; i++) { const a = Math.random() * 6.283, v = (2 + Math.random() * 6) * kraft; teile.push({ x, y, vx: Math.cos(a) * v, vy: Math.sin(a) * v - 2, l: 1, f: zufall(FARBEN), s: Math.random() < .5 ? 'stern' : 'q', r: 3 + Math.random() * 4, w: Math.random() * 6 }); }
    if (!laeuft) { laeuft = true; requestAnimationFrame(bild); }
  }
  function stern(x, y, r, w) { g.beginPath(); for (let i = 0; i < 10; i++) { const rr = i % 2 ? r * .45 : r, a = w + i * Math.PI / 5; g.lineTo(x + Math.cos(a) * rr, y + Math.sin(a) * rr); } g.closePath(); g.fill(); }
  function bild() {
    g.clearRect(0, 0, c.width, c.height);
    teile = teile.filter(t => t.l > 0);
    for (const t of teile) { t.x += t.vx; t.y += t.vy; t.vy += .12; t.vx *= .985; t.l -= .011; t.w += .1; g.globalAlpha = Math.max(0, t.l); g.fillStyle = t.f; if (t.s === 'stern') stern(t.x, t.y, t.r, t.w); else g.fillRect(t.x, t.y, t.r, t.r * .6); }
    g.globalAlpha = 1;
    if (teile.length) requestAnimationFrame(bild); else { laeuft = false; g.clearRect(0, 0, c.width, c.height); }
  }
  return { los, gross() { los(innerWidth * .3, innerHeight * .3, 80); setTimeout(() => los(innerWidth * .7, innerHeight * .25, 80), 350); setTimeout(() => los(innerWidth * .5, innerHeight * .4, 110, 1.2), 750); } };
})();

/* ================= Symbole ================= */
const ICO = {
  spielen: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 2c2.5 2 4 5 4 8.5 0 1.6-.3 3-.9 4.2l2.4 2.3-1 3-2.7-1.7c-.5.4-1.1.7-1.8.7s-1.3-.3-1.8-.7L7.5 20l-1-3 2.4-2.3c-.6-1.2-.9-2.6-.9-4.2C8 7 9.5 4 12 2zm0 6.2a1.8 1.8 0 1 0 0 3.6 1.8 1.8 0 0 0 0-3.6z"/></svg>',
  lernen: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 3 1 8l11 5 9-4.1V15h2V8zM5 12.5V17c0 1.7 3.1 3 7 3s7-1.3 7-3v-4.5l-7 3.2z"/></svg>',
  aufgaben: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M20 11h-1V7a2 2 0 0 0-2-2h-4V4a2 2 0 1 0-4 0v1H5a2 2 0 0 0-2 2v4h1a2 2 0 1 1 0 4H3v4a2 2 0 0 0 2 2h4v-1a2 2 0 1 1 4 0v1h4a2 2 0 0 0 2-2v-4h1a2 2 0 1 0 0-4z"/></svg>',
  erfolge: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M17 3V2H7v1H3v4a4 4 0 0 0 4 4h.3A5 5 0 0 0 11 14v3H8v3h8v-3h-3v-3a5 5 0 0 0 3.7-3H17a4 4 0 0 0 4-4V3zM5 7V5h2v4a2 2 0 0 1-2-2zm14 0a2 2 0 0 1-2 2V5h2z"/></svg>',
  zurueck: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M15 5l-7 7 7 7"/></svg>',
  mehr: '<svg viewBox="0 0 24 24" fill="currentColor"><circle cx="5" cy="12" r="2"/><circle cx="12" cy="12" r="2"/><circle cx="19" cy="12" r="2"/></svg>',
  laut: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M4 9v6h4l5 4V5L8 9zm12.5 3a4.5 4.5 0 0 0-2.5-4v8a4.5 4.5 0 0 0 2.5-4zM14 3.2v2.1a7 7 0 0 1 0 13.4v2.1a9 9 0 0 0 0-17.6z"/></svg>',
  zahnrad: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M19.4 13a7.5 7.5 0 0 0 0-2l2.1-1.6-2-3.5-2.5 1a7.6 7.6 0 0 0-1.7-1L15 3.3h-4l-.4 2.6a7.6 7.6 0 0 0-1.7 1l-2.5-1-2 3.5L6.6 11a7.5 7.5 0 0 0 0 2l-2.1 1.6 2 3.5 2.5-1c.5.4 1.1.7 1.7 1l.3 2.6h4l.4-2.6c.6-.3 1.2-.6 1.7-1l2.5 1 2-3.5zM13 15.5a3.5 3.5 0 1 1 0-7 3.5 3.5 0 0 1 0 7z" transform="translate(-1 0)"/></svg>'
};
const BIT = `<svg class="bit" viewBox="0 0 64 64"><line x1="32" y1="6" x2="32" y2="15" stroke="#9aa6ff" stroke-width="3"/><circle class="antenne" cx="32" cy="6" r="4" fill="#3ef0b5"/>
  <rect x="10" y="15" width="44" height="36" rx="12" fill="#e8ebff"/><rect x="16" y="22" width="32" height="18" rx="8" fill="#0d0f2e"/>
  <circle class="auge" cx="25" cy="31" r="4" fill="#3ef0b5"/><circle class="auge" cx="39" cy="31" r="4" fill="#3ef0b5"/>
  <path class="froh" d="M21 32q4-6 8 0M35 32q4-6 8 0" stroke="#3ef0b5" stroke-width="3" fill="none" stroke-linecap="round"/>
  <rect x="6" y="28" width="5" height="10" rx="2" fill="#9aa6ff"/><rect x="53" y="28" width="5" height="10" rx="2" fill="#9aa6ff"/>
  <rect class="mund" x="26" y="44" width="12" height="3" rx="1.5" fill="#9aa6ff"/><rect x="20" y="53" width="24" height="8" rx="4" fill="#9aa6ff"/></svg>`;
const RAKETE = `<svg class="rakete" viewBox="0 0 64 64"><path d="M32 4c9 8 13 18 13 30l-6 8H25l-6-8C19 22 23 12 32 4z" fill="#e8ebff"/><circle cx="32" cy="24" r="6" fill="#4a7bff" stroke="#0d0f2e" stroke-width="2"/>
  <path d="M19 34l-9 10 11-2zM45 34l9 10-11-2z" fill="#ff6b8b"/><path d="M26 42h12l-6 16z" fill="#ffd36b"/></svg>`;
const figSvg = id => `<svg viewBox="0 0 40 40"><use href="#${id}"/></svg>`;
const figId = p => (p === p.toUpperCase() ? 'w' : 'b') + p.toLowerCase();

const Bit = {
  redet(an) { document.querySelectorAll('.mentor .bit').forEach(b => b.classList.toggle('redet', an)); },
  laune(l) { document.querySelectorAll('.mentor .bit').forEach(b => { b.classList.toggle('froh', l === 'froh'); b.classList.toggle('sorge', l === 'sorge'); }); }
};

/* ================= Planeten ================= */
const PLANETEN = [
  { n: 'Mondkiesel', f: ['#e3e7f5', '#8089ad'], text: 'Ein kleiner Mond. Er kennt die Regeln, macht aber noch viele Fehler.' },
  { n: 'Rostia', f: ['#ffb38a', '#b64a30'], text: 'Der rote Wüstenplanet. Er schnappt gern Figuren, passt aber selten auf.' },
  { n: 'Nebula', f: ['#e0b8ff', '#6f45c9'], text: 'Ein Nebelplanet. Er schaut schon einen Zug voraus.' },
  { n: 'Eisring', f: ['#c8f7ff', '#3f97c9'], ring: 1, text: 'Kalt und genau. Er verschenkt nur selten etwas.' },
  { n: 'Kristallis', f: ['#a8f7dc', '#168a72'], text: 'Der Kristallmond rechnet schon ziemlich weit.' },
  { n: 'Sturmriese', f: ['#ffe4a0', '#c67a24'], ring: 1, text: 'Ein riesiger Gasplanet. Er macht kaum noch Fehler.' },
  { n: 'Vulkanos', f: ['#ffa494', '#a11e2a'], text: 'Heiß und gefährlich. Ein richtig starker Gegner.' },
  { n: 'Nova', f: ['#fff7cc', '#ff8a3d'], text: 'Der hellste Stern im All. Der stärkste Gegner von allen.' }
];
const planetStil = p => `background: radial-gradient(circle at 32% 30%, ${p.f[0]}, ${p.f[1]} 70%), repeating-linear-gradient(90deg, rgba(255,255,255,.08) 0 10px, rgba(0,0,0,.08) 10px 22px); background-blend-mode: overlay;`;
const planetHtml = (p, kl = '') => `<div class="planet ${kl}"><div class="kugel" style="${planetStil(p)}"></div>${p.ring ? '<div class="ring"></div>' : ''}</div>`;
const freigeschaltet = i => i === 0 || (D.planeten[i - 1] || 0) > 0;
const sterneText = n => '★★★'.slice(0, n) + '☆☆☆'.slice(0, 3 - n);

/* ================= Erfolge ================= */
const ERFOLGE = [
  { id: 'erstsieg', ico: '🚀', n: 'Erste Mission', t: 'Gewinne dein erstes Spiel', ok: () => D.stats.siege >= 1 },
  { id: 'matt', ico: '👑', n: 'Schachmatt!', t: 'Setze einen Gegner matt', ok: () => D.stats.matts >= 1 },
  { id: 'regeln', ico: '📜', n: 'Regelkennerin', t: 'Lerne die goldenen Regeln', ok: () => !!D.lektionen.regeln },
  { id: 'eroeffnung', ico: '🎓', n: 'Eröffnungsprofi', t: 'Schaffe alle Eröffnungen', ok: () => L.LEKTIONEN.every(l => D.lektionen[l.id]) },
  { id: 'raetsel', ico: '🧩', n: 'Rätselfan', t: 'Löse 5 Aufgaben', ok: () => geloest() >= 5 },
  { id: 'raetsel2', ico: '🧠', n: 'Rätselmeisterin', t: 'Löse alle Aufgaben', ok: () => geloest() >= alleAufgaben() },
  { id: 'rochade', ico: '🏰', n: 'Burgbauerin', t: 'Mach 5 Rochaden im Spiel', ok: () => D.stats.rochaden >= 5 },
  { id: 'planet4', ico: '🪐', n: 'Entdeckerin', t: 'Besiege Eisring', ok: () => (D.planeten[3] || 0) > 0 },
  { id: 'alle', ico: '🌟', n: 'Sternenkapitänin', t: 'Besiege alle Planeten', ok: () => PLANETEN.every((p, i) => (D.planeten[i] || 0) > 0) },
  { id: 'drei', ico: '⭐', n: 'Drei Sterne', t: 'Gewinne ohne Tipp und Zurück', ok: () => Object.values(D.planeten).some(s => s >= 3) },
  { id: 'fleissig', ico: '💪', n: 'Fleißig', t: 'Spiele 10 Partien', ok: () => D.stats.partien >= 10 },
  { id: 'zweier', ico: '🤝', n: 'Zu zweit', t: 'Spiele eine Partie zu zweit', ok: () => D.stats.zweier >= 1 }
];
function geloest() { return Object.values(D.aufgaben).reduce((s, o) => s + Object.keys(o).length, 0); }
function alleAufgaben() { return L.AUFGABEN.reduce((s, k) => s + k.liste.length, 0); }
function erfolgePruefen() {
  const neu = ERFOLGE.filter(e => !D.erfolge[e.id] && e.ok());
  neu.forEach(e => { D.erfolge[e.id] = Date.now(); });
  if (neu.length) { speichern(); neu.forEach((e, i) => setTimeout(() => toast(`${e.ico} Neues Abzeichen: ${e.n}!`), 1200 + i * 2600)); }
}
let toastEl = null;
function toast(t) {
  if (!toastEl) { toastEl = document.createElement('div'); toastEl.className = 'toast'; document.body.appendChild(toastEl); }
  toastEl.textContent = t; Klang.gut(); requestAnimationFrame(() => toastEl.classList.add('an'));
  clearTimeout(toast.t); toast.t = setTimeout(() => toastEl.classList.remove('an'), 2300);
}

/* ================= Brett ================= */
class Brett {
  constructor(el) {
    this.el = el; this.s = new Stellung(); this.seite = 'w'; this.figEl = new Map();
    this.aktiv = false; this.wahl = null; this.letzter = null; this.hervor = []; this.gefahr = []; this.zonen = [];
    this.darf = () => false; this.onZug = null; this.beschaeftigt = false;
    el.innerHTML = '<div class="b-rahmen"><div class="b-innen"><div class="felder"></div><div class="marker"></div><div class="figuren"></div><svg class="pfeile" viewBox="0 0 800 800"></svg><div class="effekte"></div></div></div>';
    this.innen = $('.b-innen', el); this.felderEl = $('.felder', el); this.markerEl = $('.marker', el);
    this.figurenEl = $('.figuren', el); this.pfeileEl = $('.pfeile', el); this.effekteEl = $('.effekte', el);
    this.felderBauen();
    this.eingabe();
  }
  pos(sq) { const r = sq >> 4, l = sq & 7; return this.seite === 'w' ? [l, 7 - r] : [7 - l, r]; }
  sqAt(x, y) { return this.seite === 'w' ? (7 - y) * 16 + x : y * 16 + (7 - x); }
  T(x, y, s = 1, lift = 0) { return `translate(${x * 100}%, ${(y + lift) * 100}%) scale(${s})`; }
  felderBauen() {
    let h = '';
    for (let y = 0; y < 8; y++) for (let x = 0; x < 8; x++) {
      const sq = this.sqAt(x, y), r = sq >> 4, l = sq & 7, hell = (r + l) % 2 === 1;
      h += `<div class="feld ${hell ? 'h' : 'd'}" style="animation-delay:${(x + y) * 28}ms">${x === 0 ? `<span class="kz z">${r + 1}</span>` : ''}${y === 7 ? `<span class="kz b">${'abcdefgh'[l]}</span>` : ''}</div>`;
    }
    this.felderEl.innerHTML = h;
  }
  setSeite(f) { if (f === this.seite) return; this.seite = f; this.felderBauen(); this.figurenBauen(); this.markieren(); }
  setStellung(s, auftritt) {
    this.s = s instanceof Stellung ? s : new Stellung(s);
    this.wahl = null; this.letzter = null; this.hervor = []; this.gefahr = []; this.zonen = []; this.pfeileWeg();
    this.figurenBauen(auftritt); this.markieren();
  }
  figurenBauen(auftritt) {
    this.figurenEl.innerHTML = ''; this.figEl.clear();
    for (let i = 0; i < 128; i++) {
      if (i & 0x88) { i += 7; continue; }
      const p = this.s.b[i]; if (!p) continue;
      const el = document.createElement('div'); el.className = 'fig'; el.innerHTML = figSvg(figId(p));
      const [x, y] = this.pos(i); el.style.transform = this.T(x, y);
      this.figurenEl.appendChild(el); this.figEl.set(i, el);
      if (auftritt) el.animate([{ transform: this.T(x, y, .3, -4), opacity: 0 }, { transform: this.T(x, y, 1.08, .06), opacity: 1, offset: .75 }, { transform: this.T(x, y) }],
        { duration: 620, delay: 260 + (this.seite === 'w' ? 7 - y : y) * 70 + x * 18, easing: 'cubic-bezier(.3,.8,.4,1)', fill: 'backwards' });
    }
    if (auftritt) { this.innen.classList.remove('auftritt'); void this.innen.offsetWidth; this.innen.classList.add('auftritt'); Klang.wusch(); }
  }
  markieren() {
    let h = '';
    const mk = (sq, kl, extra = '') => { const [x, y] = this.pos(sq); return `<div class="mk ${kl}" style="left:${x * 12.5}%;top:${y * 12.5}%;${extra}"></div>`; };
    this.zonen.forEach(sq => h += mk(sq, 'zone'));
    if (this.letzter) this.letzter.forEach(sq => h += mk(sq, 'zuletzt'));
    if (this.s.imSchach()) h += mk(this.s.koenig(this.s.amZug), 'schach');
    this.hervor.forEach(sq => h += mk(sq, 'hervor'));
    this.gefahr.forEach(sq => h += mk(sq, 'gefahr'));
    if (this.wahl !== null) {
      h += mk(this.wahl, 'wahl');
      const [wx, wy] = this.pos(this.wahl);
      const ziele = [...new Set(this.s.zuegeVon(this.wahl).map(z => z.nach))];
      ziele.forEach(sq => { const [x, y] = this.pos(sq); h += mk(sq, 'ziel' + (this.s.b[sq] || (this.s.figur(this.wahl).toLowerCase() === 'p' && (sq & 7) !== (this.wahl & 7)) ? ' schlag' : ''), `--v:${(Math.hypot(x - wx, y - wy) * 35) | 0}ms`); });
    }
    this.markerEl.innerHTML = h;
    this.figEl.forEach((el, sq) => el.classList.toggle('gewaehlt', sq === this.wahl));
  }
  pfeil(von, nach, farbe = '#ffd36b') {
    const [x1, y1] = this.pos(von), [x2, y2] = this.pos(nach);
    const a = [x1 * 100 + 50, y1 * 100 + 50], b = [x2 * 100 + 50, y2 * 100 + 50];
    const d = Math.hypot(b[0] - a[0], b[1] - a[1]), k = (d - 34) / d, e = [a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k];
    const id = 'sp' + Math.random().toString(36).slice(2, 7);
    this.pfeileEl.insertAdjacentHTML('beforeend', `<defs><marker id="${id}" markerWidth="3.2" markerHeight="3.2" refX="1.2" refY="1.6" orient="auto"><path d="M0,0 L3.2,1.6 L0,3.2 Z" fill="${farbe}"/></marker></defs>
      <line class="pf" x1="${a[0]}" y1="${a[1]}" x2="${e[0]}" y2="${e[1]}" stroke="${farbe}" stroke-width="22" stroke-linecap="round" opacity=".92" marker-end="url(#${id})" style="filter:drop-shadow(0 0 10px ${farbe})"/>`);
    const l = this.pfeileEl.lastElementChild, len = Math.hypot(e[0] - a[0], e[1] - a[1]);
    l.style.strokeDasharray = len; l.animate([{ strokeDashoffset: len }, { strokeDashoffset: 0 }], { duration: 480, easing: 'cubic-bezier(.3,.8,.3,1)', fill: 'forwards' });
    l.animate([{ opacity: .92 }, { opacity: .6 }], { duration: 900, delay: 500, direction: 'alternate', iterations: Infinity });
  }
  pfeileWeg() { this.pfeileEl.innerHTML = ''; }

  /* Zug animiert ausführen */
  async spiele(z, ohneTon) {
    this.beschaeftigt = true;
    const f = farbeVon(z.figur), el = this.figEl.get(z.von);
    const opferSq = z.art === 'ep' ? z.nach + (f === 'w' ? -16 : 16) : z.nach, opfer = z.geschlagen ? this.figEl.get(opferSq) : null;
    let turm = null, tv, tn;
    if (z.art === 'rochadeK') { tv = z.von + 3; tn = z.von + 1; } else if (z.art === 'rochadeD') { tv = z.von - 4; tn = z.von - 1; }
    if (tv !== undefined) turm = this.figEl.get(tv);
    this.s.ziehen(z);
    this.figEl.delete(z.von); if (opfer) this.figEl.delete(opferSq); this.figEl.set(z.nach, el);
    if (turm) { this.figEl.delete(tv); this.figEl.set(tn, turm); }
    this.wahl = null; this.hervor = []; this.gefahr = []; this.pfeileWeg();
    this.letzter = [z.von, z.nach]; this.markieren();
    const a = z.figur.toLowerCase(), dauer = this.flugDauer(z.von, z.nach);
    const jobs = [this.flug(el, z.von, z.nach, a === 'n')];
    if (turm) jobs.push(this.flug(turm, tv, tn, true, 120));
    if (opfer) jobs.push(warte(dauer * .72).then(() => this.schlagEffekt(opfer, opferSq, z.geschlagen)));
    await Promise.all(jobs);
    if (!ohneTon) { if (this.s.imSchach()) Klang.schach(); else if (!opfer) Klang.zug(); }
    if (z.umwandlung) { el.innerHTML = figSvg(figId(z.umwandlung)); this.funken(z.nach, ['#ffd36b', '#fff', '#3ef0b5'], 26); Klang.gut(); }
    if (this.s.imSchach()) { const k = this.figEl.get(this.s.koenig(this.s.amZug)); if (k) { k.classList.remove('wackeln'); void k.offsetWidth; k.classList.add('wackeln'); } }
    this.markieren();
    this.beschaeftigt = false;
  }
  flugDauer(von, nach) { const [x1, y1] = this.pos(von), [x2, y2] = this.pos(nach); return Math.min(560, 260 + Math.hypot(x2 - x1, y2 - y1) * 45); }
  flug(el, von, nach, sprung, delay = 0) {
    const [x1, y1] = this.pos(von), [x2, y2] = this.pos(nach), d = Math.hypot(x2 - x1, y2 - y1);
    const dauer = this.flugDauer(von, nach), lift = sprung ? -.85 : -.22 - d * .05;
    el.classList.add('fliegt');
    const an = el.animate([{ transform: this.T(x1, y1) }, { transform: this.T((x1 + x2) / 2, (y1 + y2) / 2, 1.22, lift), offset: .5 }, { transform: this.T(x2, y2, 1.04), offset: .85 }, { transform: this.T(x2, y2) }],
      { duration: dauer, delay, easing: 'cubic-bezier(.4,0,.2,1)', fill: 'backwards' });
    el.style.transform = this.T(x2, y2);
    return an.finished.then(() => {
      el.classList.remove('fliegt');
      const svg = el.querySelector('svg'); svg && svg.animate([{ transform: 'scale(1.14,.86)' }, { transform: 'scale(.96,1.05)' }, { transform: 'scale(1)' }], { duration: 260, easing: 'ease-out' });
    }).catch(() => el.classList.remove('fliegt'));
  }
  schlagEffekt(el, sq, was) {
    Klang.schlag();
    const [x, y] = this.pos(sq);
    el.style.zIndex = 20;
    const an = el.animate([{ transform: this.T(x, y), opacity: 1 }, { transform: this.T(x, y, 1.35) + ' rotate(25deg)', opacity: 1, offset: .3 }, { transform: this.T(x, y, 0) + ' rotate(220deg)', opacity: 0 }], { duration: 420, easing: 'ease-in' });
    an.finished.then(() => el.remove()).catch(() => el.remove());
    const wert = WERT[was.toLowerCase()] || 100;
    this.funken(sq, ['#ff6b8b', '#ffd36b', '#3ef0b5', '#ffffff'], 10 + Math.round(wert / 60));
    const welle = document.createElement('div'); welle.className = 'welle'; welle.style.left = x * 12.5 + '%'; welle.style.top = y * 12.5 + '%';
    this.effekteEl.appendChild(welle);
    welle.animate([{ transform: 'scale(.3)', opacity: 1 }, { transform: 'scale(2.6)', opacity: 0 }], { duration: 520, easing: 'ease-out' }).finished.then(() => welle.remove());
    if (wert >= 300) this.el.animate([{ transform: 'translate(0,0)' }, { transform: 'translate(-4px,2px)' }, { transform: 'translate(4px,-2px)' }, { transform: 'translate(-2px,1px)' }, { transform: 'translate(0,0)' }], { duration: 260 });
  }
  funken(sq, farben, n) {
    const [x, y] = this.pos(sq), r = this.innen.getBoundingClientRect(), gr = r.width / 8;
    for (let i = 0; i < n; i++) {
      const f = document.createElement('div'); f.className = 'funke';
      f.style.left = (x + .5) * 12.5 + '%'; f.style.top = (y + .5) * 12.5 + '%'; f.style.background = zufall(farben);
      if (Math.random() < .4) f.style.borderRadius = '50%';
      this.effekteEl.appendChild(f);
      const w = Math.random() * 6.283, d = gr * (.6 + Math.random() * 1.2);
      f.animate([{ transform: 'translate(0,0) scale(1) rotate(0)', opacity: 1 }, { transform: `translate(${Math.cos(w) * d}px,${Math.sin(w) * d}px) scale(0) rotate(${Math.random() * 540}deg)`, opacity: .2 }],
        { duration: 500 + Math.random() * 350, easing: 'cubic-bezier(.2,.8,.3,1)' }).finished.then(() => f.remove());
    }
  }
  async zurueckNehmen(n) {
    for (let i = 0; i < n && this.s.verlauf.length; i++) this.s.zurueck();
    this.wahl = null; this.hervor = []; this.gefahr = []; this.pfeileWeg();
    const v = this.s.verlauf[this.s.verlauf.length - 1]; this.letzter = v ? [v.z.von, v.z.nach] : null;
    this.figurenEl.animate([{ opacity: 1 }, { opacity: .2 }], { duration: 120 }).finished.then(() => { this.figurenBauen(); this.markieren(); this.figurenEl.animate([{ opacity: .2 }, { opacity: 1 }], { duration: 180 }); });
    Klang.wusch();
    await warte(320);
  }
  /* Bewegt eine Figur sichtbar hin und wieder zurück (falscher Zug in Aufgaben) */
  async probeUndZurueck(z) {
    const el = this.figEl.get(z.von); if (!el) return;
    const [x1, y1] = this.pos(z.von), [x2, y2] = this.pos(z.nach);
    el.classList.add('fliegt');
    await el.animate([{ transform: this.T(x1, y1) }, { transform: this.T(x2, y2, 1.1, -.15), offset: .45 }, { transform: this.T(x2, y2, 1.1, -.15), offset: .6 }, { transform: this.T(x1, y1) }], { duration: 900, easing: 'ease-in-out' }).finished.catch(() => {});
    el.classList.remove('fliegt'); el.classList.remove('wackeln'); void el.offsetWidth; el.classList.add('wackeln');
  }
  eingabe() {
    let zug = null;
    const feldVon = e => { const r = this.innen.getBoundingClientRect(); const x = Math.floor((e.clientX - r.left) / r.width * 8), y = Math.floor((e.clientY - r.top) / r.height * 8); return x < 0 || y < 0 || x > 7 || y > 7 ? null : this.sqAt(x, y); };
    const waehlbar = sq => sq !== null && this.s.b[sq] && this.darf(sq);
    this.innen.addEventListener('pointerdown', e => {
      if (!this.aktiv || this.beschaeftigt) return;
      const sq = feldVon(e); if (sq === null) return;
      if (this.wahl !== null && sq !== this.wahl && !waehlbar(sq)) { this.versuche(this.wahl, sq); return; }
      if (waehlbar(sq)) {
        const war = this.wahl === sq;
        this.wahl = sq; this.markieren(); Klang.auf();
        zug = { sq, x0: e.clientX, y0: e.clientY, zieht: false, war, el: this.figEl.get(sq) };
        this.innen.setPointerCapture && this.innen.setPointerCapture(e.pointerId);
      } else if (this.wahl !== null) { this.wahl = null; this.markieren(); }
    });
    this.innen.addEventListener('pointermove', e => {
      if (!zug) return;
      if (!zug.zieht && Math.hypot(e.clientX - zug.x0, e.clientY - zug.y0) > 8) { zug.zieht = true; zug.el.classList.add('zieht'); }
      if (zug.zieht) {
        const r = this.innen.getBoundingClientRect(), g = r.width / 8;
        const x = (e.clientX - r.left) / g - .5, y = (e.clientY - r.top) / g - .5 - .55;
        zug.el.style.transform = this.T(x, y);
      }
    });
    const ende = e => {
      if (!zug) return;
      const z = zug; zug = null;
      if (z.zieht) {
        z.el.classList.remove('zieht');
        const ziel = feldVon(e);
        const [x, y] = this.pos(z.sq);
        if (ziel !== null && ziel !== z.sq && this.s.zuegeVon(z.sq).some(m => m.nach === ziel)) {
          // von der aktuellen Fingerposition aus einfliegen lassen
          z.el.style.transform = this.T(x, y);
          this.versuche(z.sq, ziel);
        } else {
          const ist = z.el.style.transform;
          z.el.style.transform = this.T(x, y);
          z.el.animate([{ transform: ist }, { transform: this.T(x, y) }], { duration: 220, easing: 'cubic-bezier(.3,1.4,.5,1)' });
          if (ziel !== null && ziel !== z.sq) this.versuche(z.sq, ziel);
        }
      } else if (z.war) { this.wahl = null; this.markieren(); }
    };
    this.innen.addEventListener('pointerup', ende);
    this.innen.addEventListener('pointercancel', ende);
  }
  async versuche(von, nach) {
    const moegliche = this.s.zuegeVon(von).filter(z => z.nach === nach);
    if (!moegliche.length) {
      const el = this.figEl.get(von); if (el) { el.classList.remove('wackeln'); void el.offsetWidth; el.classList.add('wackeln'); }
      Klang.fehler(); this.wahl = null; this.markieren(); return;
    }
    let z = moegliche[0];
    if (moegliche.length > 1) { const u = await this.umwandlungWaehlen(farbeVon(z.figur)); z = moegliche.find(m => m.umwandlung.toLowerCase() === u) || z; }
    this.wahl = null; this.markieren();
    this.onZug && this.onZug(z);
  }
  umwandlungWaehlen(f) {
    return new Promise(res => {
      const d = document.createElement('div'); d.className = 'umwandlung';
      d.innerHTML = '<div>' + 'qrbn'.split('').map(a => `<button data-a="${a}">${figSvg(f + a)}</button>`).join('') + '</div>';
      d.addEventListener('pointerdown', e => { e.stopPropagation(); const b = e.target.closest('button'); if (b) { d.remove(); res(b.dataset.a); } });
      this.innen.appendChild(d);
    });
  }
}

/* ================= Aufbau der Oberfläche ================= */
const app = $('#app');
app.innerHTML = `
<section class="schirm" id="s-start"></section>
<section class="schirm" id="s-lernen"></section>
<section class="schirm" id="s-aufgaben"></section>
<section class="schirm" id="s-erfolge"></section>
<section class="schirm voll" id="s-brett">
  <div class="kopf"><button class="rund" id="b-zurueck" aria-label="Zurück">${ICO.zurueck}</button>
    <div class="av" id="b-av"></div><div class="wer"><b id="b-titel"></b><span id="b-unter"></span></div>
    <div class="status" id="b-status"></div><button class="rund" id="b-menue" aria-label="Menü">${ICO.mehr}</button></div>
  <div class="fortschrittsleiste" id="b-fort" hidden><i></i></div>
  <div class="beute" id="beute-oben"></div>
  <div class="brett" id="brett"></div>
  <div class="beute" id="beute-unten"></div>
  <div class="mentor">${BIT}<div class="blase" id="blase"><button class="laut" id="b-laut" aria-label="Vorlesen">${ICO.laut}</button><div class="txt"></div></div></div>
  <div class="knoepfe" id="b-knoepfe"></div>
  <div class="menue" id="menue"></div>
</section>
<nav class="leiste">
  <button data-s="start" class="an">${ICO.spielen}Spielen</button><button data-s="lernen">${ICO.lernen}Lernen</button>
  <button data-s="aufgaben">${ICO.aufgaben}Aufgaben</button><button data-s="erfolge">${ICO.erfolge}Erfolge</button>
</nav>
<div class="schleier" id="schleier"></div><div class="blatt" id="blatt"></div>
<div class="ende" id="ende"><div class="karte-e" id="ende-karte"></div></div>`;

const brett = new Brett($('#brett'));
let aktuellerSchirm = 'start', vorherSchirm = 'start';
function zeige(name) {
  Stimme.stop();
  if (name !== 'brett') vorherSchirm = name;
  aktuellerSchirm = name;
  document.querySelectorAll('.schirm').forEach(s => s.classList.toggle('an', s.id === 's-' + name));
  document.querySelectorAll('.leiste button').forEach(b => b.classList.toggle('an', b.dataset.s === name));
  document.body.classList.toggle('vollbild', name === 'brett');
  Himmel.tempo(name === 'brett' ? .4 : 1);
  if (name === 'start') startBauen(); else if (name === 'lernen') lernenBauen(); else if (name === 'aufgaben') aufgabenBauen(); else if (name === 'erfolge') erfolgeBauen();
  menueZu();
}
document.querySelectorAll('.leiste button').forEach(b => b.addEventListener('click', () => { Klang.klick(); zeige(b.dataset.s); }));

/* ---------- Blatt & Ende ---------- */
const blatt = $('#blatt'), schleier = $('#schleier');
function blattAuf(html) { blatt.innerHTML = '<div class="griff"></div>' + html; schleier.classList.add('an'); blatt.classList.add('an'); }
function blattZu() { schleier.classList.remove('an'); blatt.classList.remove('an'); }
schleier.addEventListener('click', blattZu);
const ende = $('#ende');
function endeAuf(html) { $('#ende-karte').innerHTML = html; ende.classList.add('an'); }
function endeZu() { ende.classList.remove('an'); }

/* ---------- Start ---------- */
function startBauen() {
  const s = $('#s-start'), gesamt = Object.values(D.planeten).reduce((a, b) => a + b, 0);
  const jetzt = PLANETEN.findIndex((p, i) => freigeschaltet(i) && !(D.planeten[i] > 0));
  const gruesse = [`Bereit für deine nächste Mission?`, `Schön, dass du da bist!`, `Lass uns zusammen Schach spielen!`, `Welchen Planeten erobern wir heute?`];
  s.innerHTML = `
    <div class="gruss"><div class="mentor" style="margin:0;min-height:0">${BIT}</div><div><h1>Hallo ${D.name}!</h1><p>${zufall(gruesse)}</p></div>
      <button class="zahnrad" id="einst" aria-label="Einstellungen">${ICO.zahnrad}</button></div>
    <div class="kacheln">
      <button class="kachel gross" id="k-weiter"><span class="ico">🚀</span><b>${jetzt >= 0 ? 'Mission: ' + PLANETEN[jetzt].n : 'Alle Planeten erobert!'}</b><span>${jetzt >= 0 ? 'Tippe, um loszufliegen' : 'Spiele noch einmal für mehr Sterne'}</span></button>
      <button class="kachel" id="k-zwei"><span class="ico">🤝</span><b>Zu zweit</b><span>Zwei Spieler, ein Handy</span></button>
      <button class="kachel" id="k-lernen"><span class="ico">🎓</span><b>Eröffnungen</b><span>Lerne gute Anfänge</span></button>
    </div>
    <div class="abschnitt"><h2>${D.name}s Sternenkarte</h2><span>★ ${gesamt} von ${PLANETEN.length * 3}</span></div>
    <div class="karte" id="karte"></div>`;
  const karte = $('#karte');
  karte.innerHTML = PLANETEN.map((p, i) => {
    const frei = freigeschaltet(i), st = D.planeten[i] || 0;
    return `<div class="planet-zeile" data-i="${i}">${planetHtml(p, (frei ? '' : 'zu ') + (i === jetzt ? 'jetzt' : '')).replace('</div></div>', '</div>' + (frei ? '' : '<div class="schloss">🔒</div>') + '</div>')}
      <div class="planet-info"><b>${p.n}</b><span>Stufe ${i + 1}</span><div class="st">${frei ? sterneText(st) : ''}</div></div></div>`;
  }).join('');
  requestAnimationFrame(() => {
    const zeilen = [...karte.children], r0 = karte.getBoundingClientRect();
    const pkt = zeilen.map(z => { const r = $('.planet', z).getBoundingClientRect(); return [r.left - r0.left + r.width / 2, r.top - r0.top + r.height / 2]; });
    let d = `M${pkt[0][0]} ${pkt[0][1]}`;
    for (let i = 1; i < pkt.length; i++) { const a = pkt[i - 1], b = pkt[i], my = (a[1] + b[1]) / 2; d += ` C${a[0]} ${my} ${b[0]} ${my} ${b[0]} ${b[1]}`; }
    karte.insertAdjacentHTML('afterbegin', `<svg class="bahn"><path d="${d}" fill="none" stroke="rgba(154,163,214,.35)" stroke-width="3" stroke-dasharray="2 10" stroke-linecap="round"><animate attributeName="stroke-dashoffset" from="24" to="0" dur="1.2s" repeatCount="indefinite"/></path></svg>`);
    const ziel = pkt[jetzt >= 0 ? jetzt : pkt.length - 1];
    karte.insertAdjacentHTML('beforeend', RAKETE);
    const rk = $('.rakete', karte); rk.style.left = ziel[0] + 30 + 'px'; rk.style.top = ziel[1] - 52 + 'px';
    rk.animate([{ transform: 'translateY(0) rotate(12deg)' }, { transform: 'translateY(-7px) rotate(18deg)' }], { duration: 1400, direction: 'alternate', iterations: Infinity, easing: 'ease-in-out' });
  });
  karte.querySelectorAll('.planet-zeile').forEach(z => z.addEventListener('click', () => {
    const i = +z.dataset.i; Klang.klick();
    if (!freigeschaltet(i)) { toast(`🔒 Besiege zuerst ${PLANETEN[i - 1].n}!`); return; }
    planetBlatt(i);
  }));
  $('#k-weiter').onclick = () => { Klang.klick(); planetBlatt(jetzt >= 0 ? jetzt : PLANETEN.length - 1); };
  $('#k-zwei').onclick = () => { Klang.klick(); zweiBlatt(); };
  $('#k-lernen').onclick = () => { Klang.klick(); zeige('lernen'); };
  $('#einst').onclick = () => { Klang.klick(); einstellungen(); };
}

function farbWahlHtml(wahl) {
  return `<div class="wahlreihe" id="farbwahl">
    <button data-f="w" class="${wahl === 'w' ? 'an' : ''}">${figSvg('wk')}Weiß</button>
    <button data-f="b" class="${wahl === 'b' ? 'an' : ''}">${figSvg('bk')}Schwarz</button>
    <button data-f="z" class="${wahl === 'z' ? 'an' : ''}"><span style="font-size:28px;line-height:34px">🎲</span>Zufall</button></div>`;
}
function farbWahlBinden(cb) {
  blatt.querySelectorAll('#farbwahl button').forEach(b => b.onclick = () => { Klang.klick(); blatt.querySelectorAll('#farbwahl button').forEach(x => x.classList.toggle('an', x === b)); cb(b.dataset.f); });
}
function planetBlatt(i) {
  const p = PLANETEN[i]; let farbe = 'w';
  blattAuf(`<div class="gross-planet">${planetHtml(p, 'jetzt').replace('class="planet', 'style="width:110px;height:110px" class="planet')}</div>
    <h2 style="text-align:center">${p.n}</h2><p style="text-align:center">${p.text}<br><span style="color:var(--gold);letter-spacing:3px">${sterneText(D.planeten[i] || 0)}</span></p>
    ${farbWahlHtml('w')}
    <div class="zeile"><span>Minuam hilft mit Tipps</span><button class="sch-k" id="lh"></button></div>
    <button class="start" id="los">Los geht's! 🚀</button>`);
  farbWahlBinden(f => farbe = f);
  schalter($('#lh'), () => D.lernhilfe, v => { D.lernhilfe = v; speichern(); });
  $('#los').onclick = () => { blattZu(); const f = farbe === 'z' ? zufall(['w', 'b']) : farbe; spielStarten({ modus: 'computer', planet: i, farbe: f }); };
}
function zweiBlatt() {
  let farbe = 'w', drehen = !!D.drehen;
  blattAuf(`<h2>Zu zweit spielen 🤝</h2><p>Ihr spielt abwechselnd am selben Handy. Minuam passt auf und hilft euch beiden.</p>
    <div class="zeile"><span>Mitspieler</span><input type="text" id="mitsp" maxlength="14" value="${D.mitspieler}"></div>
    <div class="zeile" style="border:0"><span>${D.name} spielt</span></div>
    ${farbWahlHtml('w')}
    <div class="zeile"><span>Brett nach jedem Zug drehen</span><button id="dreh"></button></div>
    <div class="zeile"><span>Minuam hilft mit Tipps</span><button id="lh"></button></div>
    <button class="start" id="los">Spiel starten</button>`);
  farbWahlBinden(f => farbe = f);
  schalter($('#dreh'), () => drehen, v => { drehen = v; D.drehen = v; speichern(); });
  schalter($('#lh'), () => D.lernhilfe, v => { D.lernhilfe = v; speichern(); });
  $('#los').onclick = () => {
    D.mitspieler = ($('#mitsp').value || 'Mitspieler').trim().slice(0, 14); speichern(); blattZu();
    const f = farbe === 'z' ? zufall(['w', 'b']) : farbe; spielStarten({ modus: 'zwei', farbe: f, drehen });
  };
}
function schalter(el, holen, setzen) {
  el.className = 'sch' + (holen() ? ' an' : ''); el.style.cssText = 'width:46px;height:28px;border-radius:99px;position:relative;background:' + (holen() ? 'var(--mint)' : 'rgba(255,255,255,.18)') + ';transition:background .2s';
  el.innerHTML = `<i style="position:absolute;left:4px;top:4px;width:20px;height:20px;border-radius:50%;background:#fff;transition:transform .2s;transform:translateX(${holen() ? 18 : 0}px)"></i>`;
  el.onclick = () => { Klang.klick(); setzen(!holen()); schalter(el, holen, setzen); };
}
function einstellungen() {
  blattAuf(`<h2>Einstellungen</h2><p>Hier kannst du Name, Stimme und Geräusche einstellen.</p>
    <div class="zeile"><span>Name</span><input type="text" id="e-name" maxlength="14" value="${D.name}"></div>
    <div class="zeile"><span>Minuam spricht</span><button id="e-st"></button></div>
    <div id="e-stimmen"></div>
    <div class="zeile"><span>Geräusche</span><button id="e-ton"></button></div>
    <div class="zeile"><span>Minuam hilft im Spiel</span><button id="e-lh"></button></div>
    <button class="start" id="e-ok">Fertig</button>
    <button class="start zweit" id="e-reset">Fortschritt löschen (3× tippen)</button>
    <p style="font-size:11.5px;margin-top:16px">Schachfiguren: Cburnett und Rfc1394, Wikimedia Commons, Lizenz CC BY-SA 3.0, über cm-chessboard. Schriften: Space Grotesk und Fredoka (SIL Open Font License).</p>`);
  const stSchalter = () => schalter($('#e-st'), () => D.stimme, v => { D.stimme = v; speichern(); if (v) Stimme.sag(`Hallo ${D.name}! Ich bin Minuam.`); else Stimme.stop(); });
  stSchalter();
  const liste = stimmenListe();
  if (liste.length > 1) {
    $('#e-stimmen').innerHTML = `<div class="zeile stimmzeile"><span>Minuams Stimme</span><div class="stimmwahl">${liste.map((n, i) => `<button aria-label="Stimme ${i + 1}">${i + 1}</button>`).join('')}</div></div>`;
    const kn = [...document.querySelectorAll('.stimmwahl button')];
    const zeigen = () => kn.forEach((b, i) => b.classList.toggle('an', liste[i] === D.stimmName));
    kn.forEach((b, i) => b.onclick = () => {
      D.stimmName = liste[i]; D.stimme = true; speichern(); Sprecher.stimme(D.stimmName); zeigen(); stSchalter();
      Stimme.sag(`Hallo ${D.name}! Ich bin Minuam. Wollen wir zusammen Schach spielen?`);
    });
    zeigen();
  }
  schalter($('#e-ton'), () => D.ton, v => { D.ton = v; speichern(); });
  schalter($('#e-lh'), () => D.lernhilfe, v => { D.lernhilfe = v; speichern(); });
  let n = 0;
  $('#e-reset').onclick = () => { n++; $('#e-reset').textContent = n >= 3 ? 'Gelöscht' : `Noch ${3 - n}× tippen`; if (n === 3) { const name = D.name; localStorage.removeItem(KEY); location.reload(); } };
  $('#e-ok').onclick = () => { D.name = ($('#e-name').value || 'Hermine').trim().slice(0, 14); speichern(); blattZu(); startBauen(); };
}

/* ---------- Lernen ---------- */
function lernenBauen() {
  const s = $('#s-lernen');
  const fertig = L.LEKTIONEN.filter(l => D.lektionen[l.id]).length;
  s.innerHTML = `<div class="gruss"><div class="mentor" style="margin:0;min-height:0">${BIT}</div><div><h1>Eröffnungen</h1><p>So fängst du eine Partie richtig an, ${D.name}.</p></div></div>
    <div class="regelleiste">${Object.values(L.REGELN).map(r => `<span>${r.ico} ${r.name}</span>`).join('')}</div>
    <div class="abschnitt"><h2>Lektionen</h2><span>${fertig} von ${L.LEKTIONEN.length} geschafft</span></div>
    <div class="karte-liste">${L.LEKTIONEN.map((l, i) => `<button class="eintrag ${D.lektionen[l.id] ? 'fertig' : ''}" data-i="${i}">
      <div class="ico">${l.karten ? '📜' : figSvg(l.farbe === 'w' ? 'wn' : 'bn')}</div><div><b>${l.titel}</b><span>${l.untertitel}</span></div>
      <span class="haken">${D.lektionen[l.id] ? '✓' : '›'}</span></button>`).join('')}</div>`;
  s.querySelectorAll('.eintrag').forEach(b => b.onclick = () => { Klang.klick(); lektionStarten(L.LEKTIONEN[+b.dataset.i]); });
}

/* ---------- Aufgaben ---------- */
function aufgabenBauen() {
  const s = $('#s-aufgaben');
  s.innerHTML = `<div class="gruss"><div class="mentor" style="margin:0;min-height:0">${BIT}</div><div><h1>Aufgaben</h1><p>Kleine Rätsel machen dich stark, ${D.name}!</p></div></div>
    <div class="abschnitt"><h2>Rätsel</h2><span>${geloest()} von ${alleAufgaben()} gelöst</span></div>
    <div class="karte-liste">${L.AUFGABEN.map((k, i) => { const n = Object.keys(D.aufgaben[k.id] || {}).length; return `<button class="eintrag ${n === k.liste.length ? 'fertig' : ''}" data-i="${i}">
      <div class="ico">${['👑', '🍒', '🍴'][i] || '🧩'}</div><div><b>${k.titel}</b><span>${k.text}</span><div class="fortschritt"><i style="width:${n / k.liste.length * 100}%"></i></div></div>
      <span class="haken">${n}/${k.liste.length}</span></button>`; }).join('')}</div>`;
  s.querySelectorAll('.eintrag').forEach(b => b.onclick = () => { Klang.klick(); const k = L.AUFGABEN[+b.dataset.i]; const o = D.aufgaben[k.id] || {}; const i = k.liste.findIndex((a, j) => !o[j]); aufgabeStarten(k, i < 0 ? 0 : i); });
}

/* ---------- Erfolge ---------- */
function erfolgeBauen() {
  const s = $('#s-erfolge'), sterne = Object.values(D.planeten).reduce((a, b) => a + b, 0);
  s.innerHTML = `<div class="gruss"><div class="mentor" style="margin:0;min-height:0">${BIT}</div><div><h1>${D.name}s Erfolge</h1><p>Schau, was du schon alles geschafft hast!</p></div></div>
    <div class="zahlen"><div class="zahl"><b>${D.stats.siege}</b><span>Siege</span></div><div class="zahl"><b>${sterne}</b><span>Sterne</span></div><div class="zahl"><b>${geloest()}</b><span>Rätsel</span></div></div>
    <div class="abschnitt"><h2>Abzeichen</h2><span>${ERFOLGE.filter(e => D.erfolge[e.id]).length} von ${ERFOLGE.length}</span></div>
    <div class="abzeichen">${ERFOLGE.map(e => `<div class="abz ${D.erfolge[e.id] ? (Date.now() - D.erfolge[e.id] < 60000 ? 'neu' : '') : 'zu'}"><span class="ico">${e.ico}</span><b>${e.n}</b><span>${e.t}</span></div>`).join('')}</div>`;
}

/* ================= Sprechblase & Knöpfe ================= */
const blase = $('#blase');
let blasenText = '';
function sage(text, opt = {}) {
  text = P(text); blasenText = opt.sprich || text;
  blase.className = 'blase' + (opt.art ? ' ' + opt.art : '');
  const rg = opt.regel && L.REGELN[opt.regel] ? `<span class="rg">${L.REGELN[opt.regel].ico} ${L.REGELN[opt.regel].name}</span><br>` : '';
  $('.txt', blase).outerHTML = `<div class="txt">${rg}${text}${opt.wahl ? '<div class="wahl">' + opt.wahl.map((w, i) => `<button class="${i === 0 ? 'eins' : ''}" data-i="${i}">${w[0]}</button>`).join('') + '</div>' : ''}</div>`;
  if (opt.wahl) blase.querySelectorAll('.wahl button').forEach(b => b.onclick = e => { e.stopPropagation(); Klang.klick(); opt.wahl[+b.dataset.i][1](); });
  Bit.laune(opt.art === 'gut' ? 'froh' : opt.art === 'warn' ? 'sorge' : '');
  if (opt.sprechen !== false) Stimme.sag(blasenText);
}
$('#b-laut').onclick = () => Stimme.sag(blasenText);
function knoepfe(liste) {
  const k = $('#b-knoepfe');
  k.innerHTML = liste.map((b, i) => `<button class="${b.eins ? 'eins' : ''}" data-i="${i}" ${b.aus ? 'disabled' : ''}>${b.t}</button>`).join('');
  k.querySelectorAll('button').forEach(b => b.onclick = () => { Klang.klick(); liste[+b.dataset.i].f(); });
  return k;
}
function kopf({ titel, unter, av, status, denkt }) {
  if (titel !== undefined) $('#b-titel').textContent = P(titel);
  if (unter !== undefined) $('#b-unter').innerHTML = unter;
  if (av !== undefined) $('#b-av').style.cssText = av;
  if (status !== undefined) { const s = $('#b-status'); s.textContent = P(status); s.classList.toggle('denkt', !!denkt); s.hidden = !status; }
}
function beuteZeigen() {
  const geschlagen = { w: [], b: [] };
  for (const v of brett.s.verlauf) if (v.z.geschlagen) geschlagen[farbeVon(v.z.figur)].push(v.z.geschlagen);
  const mat = brett.s.material('w') - brett.s.material('b');
  const reihe = (f, name) => {
    const liste = geschlagen[f].sort((a, b) => WERT[b.toLowerCase()] - WERT[a.toLowerCase()]);
    const vorteil = f === 'w' ? mat : -mat;
    return liste.map(p => figSvg(figId(p))).join('') + (vorteil > 0 ? `<em>+${Math.round(vorteil / 100)}</em>` : '') + `<span class="nm">${name || ''}</span>`;
  };
  const unten = brett.seite, oben = gegner(unten);
  $('#beute-unten').innerHTML = reihe(unten, S.namen ? S.namen[unten] : '');
  $('#beute-oben').innerHTML = reihe(oben, S.namen ? S.namen[oben] : '');
}

/* ---------- Menü ---------- */
const menue = $('#menue');
function menueZu() { menue.classList.remove('an'); }
$('#b-menue').onclick = e => {
  e.stopPropagation(); Klang.klick();
  if (menue.classList.contains('an')) { menueZu(); return; }
  const eintr = [];
  if (S.art === 'spiel') {
    eintr.push(['💡', 'Minuam hilft', () => D.lernhilfe, v => { D.lernhilfe = v; speichern(); if (!v) { brett.hervor = []; brett.gefahr = []; brett.markieren(); } }]);
    eintr.push(['🔄', 'Brett drehen', null, () => { brett.setSeite(gegner(brett.seite)); beuteZeigen(); menueZu(); }]);
    eintr.push(['✨', 'Neues Spiel', null, () => { menueZu(); spielStarten(S.start); }]);
    if (!S.vorbei) eintr.push(['🏳️', 'Aufgeben', null, () => { menueZu(); aufgeben(); }]);
  }
  eintr.push(['🔊', 'Minuam spricht', () => D.stimme, v => { D.stimme = v; speichern(); if (!v) Stimme.stop(); }]);
  eintr.push(['🎵', 'Geräusche', () => D.ton, v => { D.ton = v; speichern(); }]);
  menue.innerHTML = eintr.map((m, i) => `<button data-i="${i}"><span>${m[0]}</span>${m[1]}${m[2] ? `<i class="sch ${m[2]() ? 'an' : ''}"></i>` : ''}</button>`).join('');
  menue.querySelectorAll('button').forEach(b => b.onclick = ev => { ev.stopPropagation(); Klang.klick(); const m = eintr[+b.dataset.i]; if (m[2]) { m[3](!m[2]()); b.querySelector('.sch').classList.toggle('an', m[2]()); } else m[3](); });
  menue.classList.add('an');
};
document.addEventListener('pointerdown', e => { if (!menue.contains(e.target) && e.target.id !== 'b-menue') menueZu(); });
$('#b-zurueck').onclick = () => { Klang.klick(); S.gen++; zeige(vorherSchirm); };

/* ================= Spiel (gegen Computer oder zu zweit) ================= */
let S = { gen: 0 };
function spielStarten(start) {
  const gen = ++S.gen;
  S = { gen, art: 'spiel', start, modus: start.modus, tipps: 0, zurueck: 0, erkl: null, vorbei: false };
  const pl = start.modus === 'computer' || start.modus === 'uebung' ? PLANETEN[start.planet] : null;
  S.stufe = start.modus === 'uebung' ? 2 : start.planet + 1;
  S.hermine = start.farbe;
  S.gegnerName = start.modus === 'zwei' ? D.mitspieler : (start.modus === 'uebung' ? 'Minuam' : pl.n);
  S.namen = start.modus === 'zwei' ? { [start.farbe]: D.name, [gegner(start.farbe)]: D.mitspieler } : { [start.farbe]: D.name, [gegner(start.farbe)]: S.gegnerName };
  zeige('brett');
  $('#b-fort').hidden = true;
  brett.setSeite(start.modus === 'zwei' ? 'w' : start.farbe);
  brett.setStellung(new Stellung(start.fen), true);
  if (start.modus === 'zwei') kopf({ titel: `${D.name} gegen ${D.mitspieler}`, unter: 'Zu zweit', av: 'background: radial-gradient(circle at 35% 30%, #3ef0b5, #4a7bff)' });
  else if (start.modus === 'uebung') kopf({ titel: 'Minuam', unter: 'Üben · Stufe 2', av: 'background: radial-gradient(circle at 35% 30%, #e8ebff, #9aa6ff)' });
  else kopf({ titel: pl.n, unter: `Stufe ${start.planet + 1} · <span style="color:var(--gold)">${sterneText(D.planeten[start.planet] || 0)}</span>`, av: planetStil(pl) });
  brett.darf = sq => !S.vorbei && farbeVon(brett.s.b[sq]) === brett.s.amZug && (S.modus === 'zwei' || brett.s.amZug === S.hermine) && !S.denkt;
  brett.onZug = z => spielerZug(z, gen);
  spielKnoepfe();
  beuteZeigen();
  const los = start.modus === 'zwei' ? `Los geht's! ${S.namen.w} spielt Weiß und beginnt.` :
    (S.hermine === brett.s.amZug ? `Hallo ${D.name}! Du spielst ${S.hermine === 'w' ? 'Weiß' : 'Schwarz'} und fängst an. Viel Glück!` : `Du spielst Schwarz, ${D.name}. ${S.gegnerName} fängt an.`);
  sage(los);
  brett.aktiv = true;
  setTimeout(() => { if (gen === S.gen) amZug(); }, 900);
}
function spielKnoepfe() {
  const ende = S.vorbei;
  knoepfe([
    { t: '💡 Tipp', eins: true, aus: ende, f: tipp },
    { t: 'Warum?', aus: ende, f: warum },
    { t: '↶ Zurück', aus: ende || !brett.s.verlauf.length, f: zurueckZug }
  ]);
}
function statusSetzen() {
  if (S.vorbei) { kopf({ status: 'Spiel vorbei' }); return; }
  const f = brett.s.amZug;
  if (S.modus === 'zwei') kopf({ status: `${S.namen[f]} ist dran` });
  else if (f === S.hermine) kopf({ status: 'Du bist dran' });
  else kopf({ status: `${S.gegnerName} denkt nach`, denkt: true });
}
async function amZug() {
  const gen = S.gen;
  statusSetzen(); spielKnoepfe(); beuteZeigen();
  if (pruefeEnde()) return;
  const f = brett.s.amZug;
  if (S.modus !== 'zwei' && f !== S.hermine) { await computerZieht(gen); return; }
  if (S.modus === 'zwei' && S.start.drehen && brett.seite !== f) { await warte(350); if (gen !== S.gen) return; brett.setSeite(f); beuteZeigen(); }
  if (D.lernhilfe) {
    const name = S.namen[f];
    const w = L.warnung(brett.s, S.namen[gegner(f)], name);
    if (w) { brett.hervor = w.felder; brett.markieren(); sage(w.text, { art: w.felder.length ? 'warn' : '' }); }
  }
}
async function computerZieht(gen) {
  S.denkt = true; statusSetzen();
  const t0 = Date.now();
  const roh = await Denker.zug(brett.s.fen(), S.stufe);
  await warte(Math.max(0, 750 - (Date.now() - t0)));
  if (gen !== S.gen) return;
  S.denkt = false;
  if (!roh) { pruefeEnde(); return; }
  const z = brett.s.finde(roh.von, roh.nach, roh.umwandlung && roh.umwandlung.toLowerCase());
  await brett.spiele(z);
  if (gen !== S.gen) return;
  S.erkl = null;
  amZug();
}
async function spielerZug(z, gen) {
  if (S.vorbei) return;
  const vor = brett.s.kopie(), f = farbeVon(z.figur), verlauf = brett.s.verlauf.map(v => v.z);
  S.erkl = null;
  await brett.spiele(z);
  if (gen !== S.gen) return;
  if ((z.art === 'rochadeK' || z.art === 'rochadeD') && f === S.hermine) { D.stats.rochaden++; speichern(); }
  if (pruefeEnde()) return;
  if (D.lernhilfe && (S.modus === 'zwei' || f === S.hermine)) {
    const fehler = L.fehlerPruefen(vor, brett.s, z, S.namen[gegner(f)]);
    if (fehler) {
      brett.gefahr = [fehler.feld]; brett.markieren(); Klang.fehler();
      const antwort = await new Promise(res => sage(fehler.text, { art: 'warn', wahl: [['↶ Zurücknehmen', () => res(true)], ['Weiterspielen', () => res(false)]] }));
      if (gen !== S.gen) return;
      brett.gefahr = [];
      if (antwort) { S.zurueck++; await brett.zurueckNehmen(1); sage('Gut, probier einen anderen Zug. Schau, welche Figur sicher steht.'); statusSetzen(); spielKnoepfe(); beuteZeigen(); return; }
      brett.markieren();
    } else {
      const k = L.regelKommentar(vor, z, verlauf);
      if (k) sage(k, { art: k.startsWith('Super') ? 'gut' : '' });
      else if (z.geschlagen && WERT[z.geschlagen.toLowerCase()] >= 300 && Math.random() < .7) sage(zufall([`Stark, ${D.name}! Du hast ${L.NAME[z.geschlagen.toLowerCase()] === 'Dame' ? 'die Dame' : 'einen ' + L.NAME[z.geschlagen.toLowerCase()]} geschnappt.`, 'Super Fang! 🎉', 'Klasse, das war ein guter Zug!']), { art: 'gut' });
    }
  }
  amZug();
}
function pruefeEnde() {
  const st = brett.s.status();
  if (st === 'laeuft') return false;
  S.vorbei = true; brett.aktiv = false; statusSetzen(); spielKnoepfe();
  const amZ = brett.s.amZug, gewinner = st === 'matt' ? gegner(amZ) : null;
  spielEnde(gewinner, st);
  return true;
}
function aufgeben() {
  if (S.vorbei) return;
  S.vorbei = true; brett.aktiv = false; statusSetzen(); spielKnoepfe();
  spielEnde(S.modus === 'zwei' ? gegner(brett.s.amZug) : gegner(S.hermine), 'aufgabe');
}
function spielEnde(gewinner, grund) {
  const gen = S.gen;
  D.stats.partien++;
  if (S.modus === 'zwei') D.stats.zweier++;
  const grundText = { matt: 'Schachmatt!', patt: 'Patt! Der König kann nicht ziehen, steht aber nicht im Schach.', material: 'Es sind zu wenige Figuren übrig, niemand kann mehr gewinnen.', fuenfzig: '50 Züge ohne Schlagen oder Bauernzug.', wiederholung: 'Dieselbe Stellung kam dreimal vor.', aufgabe: 'Aufgegeben.' }[grund];
  let html, sterne = 0;
  if (S.modus === 'zwei') {
    if (gewinner) {
      const name = S.namen[gewinner]; if (grund === 'matt' && gewinner === S.hermine) D.stats.matts++;
      html = `<span class="gross-ico">🏆</span><h2>${name} gewinnt!</h2><p>${grundText} Tolles Spiel, ihr beiden!</p>`;
      setTimeout(() => Feuerwerk.gross(), 300); Klang.sieg(); Stimme.sag(`${grundText} ${name} gewinnt! Tolles Spiel, ihr beiden!`);
    } else { html = `<span class="gross-ico">🤝</span><h2>Unentschieden</h2><p>${grundText}</p>`; Stimme.sag('Unentschieden! ' + grundText); }
  } else if (gewinner === S.hermine) {
    D.stats.siege++; if (grund === 'matt') D.stats.matts++;
    if (S.modus === 'computer') {
      sterne = S.tipps === 0 && S.zurueck === 0 ? 3 : (S.tipps + S.zurueck <= 3 ? 2 : 1);
      const alt = D.planeten[S.start.planet] || 0; D.planeten[S.start.planet] = Math.max(alt, sterne);
    }
    const naechster = S.modus === 'computer' && S.start.planet < 7 ? PLANETEN[S.start.planet + 1] : null;
    html = `<span class="gross-ico">🚀</span><h2>Gewonnen, ${D.name}!</h2>
      ${S.modus === 'computer' ? `<div class="sterne-e">${[0, 1, 2].map(i => `<i class="${i < sterne ? 'voll' : ''}" style="animation-delay:${.4 + i * .35}s">★</i>`).join('')}</div>` : ''}
      <p>${grundText} Du hast ${S.gegnerName} besiegt!${naechster ? ` Jetzt wartet ${naechster.n} auf dich.` : ''}${sterne && sterne < 3 ? '<br><small>Für 3 Sterne: ohne Tipp und ohne Zurück gewinnen.</small>' : ''}</p>`;
    Klang.sieg(); setTimeout(() => Feuerwerk.gross(), 300);
    for (let i = 0; i < sterne; i++) setTimeout(() => Klang.stern(i), 700 + i * 350);
    Stimme.sag(`${grundText} Gewonnen, ${D.name}! Du hast ${S.gegnerName} besiegt.`);
  } else if (gewinner) {
    html = `<span class="gross-ico">🌙</span><h2>${S.gegnerName} hat gewonnen</h2><p>${grundText} Nicht schlimm, ${D.name}! Bei jedem Spiel lernst du etwas dazu. Versuch es gleich nochmal.</p>`;
    Stimme.sag(`${grundText} ${S.gegnerName} hat diesmal gewonnen. Nicht schlimm, ${D.name}! Versuch es gleich nochmal.`);
  } else { html = `<span class="gross-ico">🤝</span><h2>Unentschieden</h2><p>${grundText} Gut gekämpft, ${D.name}!</p>`; Stimme.sag(`Unentschieden. ${grundText}`); }
  speichern(); erfolgePruefen();
  const kurz = $('#ende-karte') && html.match(/<h2>(.*?)<\/h2>/);
  sage(kurz ? kurz[1] : 'Spiel vorbei', { sprechen: false, art: gewinner && (S.modus === 'zwei' || gewinner === S.hermine) ? 'gut' : '' });
  setTimeout(() => {
    if (gen !== S.gen) return;
    endeAuf(html + `<button class="start" id="e-neu">Nochmal spielen</button><button class="start zweit" id="e-brett">Brett ansehen</button><button class="start zweit" id="e-karte">${S.modus === 'zwei' ? 'Zum Start' : 'Zur Sternenkarte'}</button>`);
    $('#e-neu').onclick = () => { endeZu(); spielStarten(S.start); };
    $('#e-brett').onclick = () => { endeZu(); sage('Schau dir das Brett in Ruhe an. Mit dem Pfeil oben links geht es zurück.'); };
    $('#e-karte').onclick = () => { endeZu(); zeige('start'); };
  }, grund === 'aufgabe' ? 200 : 1300);
}
async function tipp() {
  if (S.vorbei || S.denkt || brett.beschaeftigt) return;
  if (S.modus !== 'zwei' && brett.s.amZug !== S.hermine) return;
  const gen = S.gen;
  sage('Moment, ich denke nach …', { sprechen: false });
  const liste = await Denker.beste(brett.s.fen(), 3, 1400);
  if (gen !== S.gen || !liste || !liste.length) return;
  const roh = liste[0].z, z = brett.s.finde(roh.von, roh.nach, roh.umwandlung && roh.umwandlung.toLowerCase());
  S.tipps++; D.stats.tipps++; speichern();
  S.erkl = L.erklaeren(brett.s, z);
  brett.pfeileWeg(); brett.pfeil(z.von, z.nach); brett.hervor = [z.von]; brett.markieren();
  sage(S.erkl.kurz + ' Tippe auf „Warum?“, wenn du wissen willst, warum.', { sprich: S.erkl.kurz });
}
function warum() {
  if (S.erkl) { sage(S.erkl.lang); return; }
  const w = L.warnung(brett.s, S.namen[gegner(brett.s.amZug)], S.namen[brett.s.amZug] || D.name);
  if (w) sage(w.text + ' Tippe auf „Tipp“, dann zeige ich dir einen guten Zug.');
  else sage('Tippe zuerst auf „Tipp“. Dann zeige ich dir einen guten Zug und erkläre ihn dir.');
}
async function zurueckZug() {
  if (S.vorbei || S.denkt || brett.beschaeftigt || !brett.s.verlauf.length) return;
  let n = 1;
  if (S.modus !== 'zwei') {
    n = brett.s.amZug === S.hermine ? 2 : 1;
    if (brett.s.verlauf.length < n) n = brett.s.verlauf.length;
    if (n === 1 && brett.s.amZug === S.hermine) return; // nur Computer-Eröffnungszug
  }
  S.zurueck++; S.erkl = null;
  await brett.zurueckNehmen(n);
  sage('Zug zurückgenommen. Versuch es nochmal!', { sprechen: false });
  amZug();
}

/* ================= Lektion ================= */
function lektionStarten(lek) {
  const gen = ++S.gen;
  S = { gen, art: 'lektion', lek, i: 0 };
  zeige('brett');
  brett.aktiv = false;
  $('#b-fort').hidden = false;
  kopf({ titel: lek.titel, unter: lek.untertitel, av: 'background: radial-gradient(circle at 35% 30%, #ffd36b, #ff6b8b)', status: '' });
  $('#beute-oben').innerHTML = ''; $('#beute-unten').innerHTML = '';
  brett.setSeite(lek.farbe);
  brett.setStellung(new Stellung(lek.karten ? lek.schritte[0].fen : undefined), true);
  brett.darf = sq => S.art === 'lektion' && !S.warten && farbeVon(brett.s.b[sq]) === lek.farbe && brett.s.amZug === lek.farbe;
  brett.onZug = z => lektionZug(z, gen);
  if (lek.karten) { karteZeigen(); return; }
  sage(lek.intro);
  knoepfe([{ t: 'Los geht\'s!', eins: true, f: () => schrittZeigen() }]);
  $('.knoepfe button').classList.add('hupf');
}
function fortschritt() { $('#b-fort i').style.width = (S.i / S.lek.schritte.length * 100) + '%'; }
function karteZeigen() {
  const st = S.lek.schritte[S.i]; fortschritt();
  if (S.i > 0) { brett.setStellung(new Stellung(st.fen)); brett.figurenEl.animate([{ opacity: 0, transform: 'scale(.96)' }, { opacity: 1, transform: 'none' }], { duration: 350 }); }
  brett.zonen = st.felder.map(FI); brett.markieren();
  if (st.felder.length) Klang.gut();
  sage(st.text, { regel: st.regel });
  const letzte = S.i === S.lek.schritte.length - 1;
  knoepfe([
    { t: '← Zurück', aus: S.i === 0, f: () => { S.i--; karteZeigen(); } },
    { t: letzte ? 'Fertig ✓' : 'Weiter →', eins: true, f: () => { if (letzte) lektionFertig(); else { S.i++; karteZeigen(); } } }
  ]);
}
async function schrittZeigen() {
  const gen = S.gen, lek = S.lek;
  fortschritt();
  if (S.i >= lek.schritte.length) { lektionFertig(); return; }
  const st = lek.schritte[S.i];
  brett.hervor = []; brett.pfeileWeg(); brett.markieren();
  if (brett.s.amZug === lek.farbe) {
    S.warten = false; S.fehlversuche = 0; brett.aktiv = true;
    sage(st.text, { regel: st.regel });
    knoepfe([{ t: '💡 Zeig es mir', eins: true, f: () => { const v = FI(st.zug.slice(0, 2)), n = FI(st.zug.slice(2)); brett.pfeileWeg(); brett.pfeil(v, n); brett.hervor = [v]; brett.markieren(); } }, { t: '🔊 Nochmal hören', f: () => Stimme.sag(P(st.text)) }]);
    clearTimeout(S.stupser);
    S.stupser = setTimeout(() => { if (gen === S.gen && brett.s.amZug === lek.farbe && S.lek.schritte[S.i] === st) { brett.hervor = [FI(st.zug.slice(0, 2))]; brett.markieren(); } }, 9000);
  } else {
    S.warten = true; brett.aktiv = false;
    knoepfe([{ t: 'Weiter →', eins: true, aus: true, f: () => {} }]);
    sage(st.text);
    await warte(900); if (gen !== S.gen) return;
    const z = brett.s.finde(FI(st.zug.slice(0, 2)), FI(st.zug.slice(2)));
    await brett.spiele(z); if (gen !== S.gen) return;
    S.i++; fortschritt();
    const k = knoepfe([{ t: 'Weiter →', eins: true, f: () => schrittZeigen() }]); k.firstChild.classList.add('hupf');
  }
}
async function lektionZug(z, gen) {
  const st = S.lek.schritte[S.i], zs = FN(z.von) + FN(z.nach);
  if (zs === st.zug || (st.auch || []).includes(zs)) {
    clearTimeout(S.stupser); brett.aktiv = false; S.warten = true;
    await brett.spiele(z); if (gen !== S.gen) return;
    Klang.gut(); brett.funken(z.nach, ['#3ef0b5', '#ffd36b', '#fff'], 16);
    sage(st.lob, { art: 'gut', regel: st.regel });
    S.i++; fortschritt();
    const k = knoepfe([{ t: S.i >= S.lek.schritte.length ? 'Fertig ✓' : 'Weiter →', eins: true, f: () => schrittZeigen() }]); k.firstChild.classList.add('hupf');
  } else {
    S.fehlversuche++;
    await brett.probeUndZurueck(z);
    Klang.fehler();
    const v = FI(st.zug.slice(0, 2)), n = FI(st.zug.slice(2));
    if (S.fehlversuche >= 2) { brett.pfeileWeg(); brett.pfeil(v, n); }
    brett.hervor = [v]; brett.markieren();
    sage(`Fast, ${D.name}! In dieser Eröffnung machen wir etwas anderes. ${st.text}${S.fehlversuche >= 2 ? ' Der Pfeil zeigt dir den Weg.' : ' Schau auf das leuchtende Feld.'}`, { art: 'warn' });
  }
}
function lektionFertig() {
  const lek = S.lek, gen = S.gen, neu = !D.lektionen[lek.id];
  D.lektionen[lek.id] = true; speichern(); erfolgePruefen();
  $('#b-fort i').style.width = '100%';
  Klang.sieg(); setTimeout(() => Feuerwerk.gross(), 200);
  const regeln = [...new Set(lek.schritte.map(s => s.regel).filter(Boolean))];
  Stimme.sag(`Lektion geschafft! Super gemacht, ${D.name}!`);
  setTimeout(() => {
    if (gen !== S.gen) return;
    endeAuf(`<span class="gross-ico">🎓</span><h2>Lektion geschafft!</h2><p>${lek.titel}${neu ? ' ist jetzt in deiner Sammlung.' : ''}</p>
      <div class="regelleiste" style="justify-content:center">${regeln.map(r => `<span>${L.REGELN[r].ico} ${L.REGELN[r].name}</span>`).join('')}</div>
      ${lek.karten ? '' : '<button class="start" id="e-ueben">Jetzt mit Minuam weiterspielen</button>'}
      <button class="start ${lek.karten ? '' : 'zweit'}" id="e-nochmal">Nochmal üben</button><button class="start zweit" id="e-liste">Zu den Lektionen</button>`);
    const ue = $('#e-ueben'); if (ue) ue.onclick = () => { endeZu(); spielStarten({ modus: 'uebung', planet: 1, farbe: lek.farbe, fen: brett.s.fen() }); };
    $('#e-nochmal').onclick = () => { endeZu(); lektionStarten(lek); };
    $('#e-liste').onclick = () => { endeZu(); zeige('lernen'); };
  }, 1100);
}

/* ================= Aufgaben ================= */
function aufgabeStarten(kat, idx) {
  const gen = ++S.gen, a = kat.liste[idx];
  S = { gen, art: 'aufgabe', kat, idx, versuche: 0 };
  zeige('brett');
  $('#b-fort').hidden = false; $('#b-fort i').style.width = (idx / kat.liste.length * 100) + '%';
  const s = new Stellung(a.fen);
  kopf({ titel: kat.titel, unter: `Aufgabe ${idx + 1} von ${kat.liste.length}`, av: 'background: radial-gradient(circle at 35% 30%, #b890ff, #4a7bff)', status: s.amZug === 'w' ? 'Weiß zieht' : 'Schwarz zieht' });
  $('#beute-oben').innerHTML = ''; $('#beute-unten').innerHTML = '';
  brett.setSeite(s.amZug);
  brett.setStellung(s, true);
  brett.darf = sq => S.art === 'aufgabe' && !S.geloest && farbeVon(brett.s.b[sq]) === brett.s.amZug;
  brett.onZug = z => aufgabeZug(z, gen);
  brett.aktiv = true;
  sage(`${kat.text}${s.amZug === 'b' ? ' Diesmal spielst du Schwarz.' : ''}`);
  knoepfe([{ t: '💡 Tipp', eins: true, f: () => { brett.hervor = [FI(a.tipp)]; brett.markieren(); sage(`Schau dir die Figur auf ${a.tipp} genau an. Wohin kann sie ziehen?`); } },
    { t: 'Überspringen', f: () => naechsteAufgabe() }]);
}
async function aufgabeZug(z, gen) {
  const kat = S.kat, a = kat.liste[S.idx];
  let richtig;
  if (kat.ziel === 'matt') { const t = brett.s.kopie(); t.ziehen(z); richtig = t.status() === 'matt'; }
  else richtig = a.loesung.includes(FN(z.von) + FN(z.nach));
  if (richtig) {
    S.geloest = true; brett.aktiv = false;
    await brett.spiele(z); if (gen !== S.gen) return;
    D.aufgaben[kat.id] = D.aufgaben[kat.id] || {}; D.aufgaben[kat.id][S.idx] = 1; speichern();
    Klang.sieg(); Feuerwerk.los(innerWidth / 2, innerHeight * .35, 90);
    sage(`Richtig, ${D.name}! ${a.erkl}`, { art: 'gut' });
    $('#b-fort i').style.width = ((S.idx + 1) / kat.liste.length * 100) + '%';
    const k = knoepfe([{ t: S.idx + 1 < kat.liste.length ? 'Nächste Aufgabe →' : 'Fertig ✓', eins: true, f: () => naechsteAufgabe() }]); k.firstChild.classList.add('hupf');
    erfolgePruefen();
  } else {
    S.versuche++;
    await brett.probeUndZurueck(z);
    Klang.fehler();
    sage(S.versuche >= 2 ? `Noch nicht ganz. Tipp: Die richtige Figur steht auf ${a.tipp}.` : (kat.ziel === 'matt' ? 'Das ist noch kein Schachmatt. Versuch es nochmal!' : 'Das war es noch nicht. Schau noch einmal genau hin!'), { art: 'warn' });
    if (S.versuche >= 2) { brett.hervor = [FI(a.tipp)]; brett.markieren(); }
  }
}
function naechsteAufgabe() {
  const kat = S.kat;
  if (S.idx + 1 < kat.liste.length) aufgabeStarten(kat, S.idx + 1);
  else {
    const n = Object.keys(D.aufgaben[kat.id] || {}).length;
    endeAuf(`<span class="gross-ico">🧩</span><h2>${n === kat.liste.length ? 'Alle gelöst!' : 'Geschafft!'}</h2><p>Du hast ${n} von ${kat.liste.length} Aufgaben „${kat.titel}“ gelöst, ${D.name}.</p>
      <button class="start" id="e-a">Zu den Aufgaben</button>`);
    if (n === kat.liste.length) { Klang.sieg(); Feuerwerk.gross(); }
    $('#e-a').onclick = () => { endeZu(); zeige('aufgaben'); };
  }
}

/* ================= Android-Zurück ================= */
window.zurueckTaste = () => {
  if (ende.classList.contains('an')) { endeZu(); return true; }
  if (blatt.classList.contains('an')) { blattZu(); return true; }
  if (menue.classList.contains('an')) { menueZu(); return true; }
  if (aktuellerSchirm === 'brett') { S.gen++; zeige(vorherSchirm); return true; }
  if (aktuellerSchirm !== 'start') { zeige('start'); return true; }
  return false;
};
document.addEventListener('visibilitychange', () => { if (document.hidden) Stimme.stop(); });

/* ================= Start ================= */
zeige('start');
setTimeout(() => { const h = new Date().getHours(); Stimme.sag(`${h < 11 ? 'Guten Morgen' : h < 18 ? 'Hallo' : 'Guten Abend'}, ${D.name}! Ich bin Minuam. Wollen wir Schach spielen?`); }, 700);
window.__schach = { D, brett, R, L, spielStarten, lektionStarten, aufgabeStarten, zeige, S: () => S };
})();
