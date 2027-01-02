/* Heinrichs Schach – Oberfläche und Spielabläufe: Partie, Analyse, Eröffnungen, Taktik, Statistik. */
(() => {
'use strict';
const R = regelnBauen(), T = trainerBauen(R);
const { Stellung, feldName: FN, feldIndex: FI, farbeVon, gegner, WERT } = R;
const $ = (s, e = document) => e.querySelector(s), alle = (s, e = document) => [...e.querySelectorAll(s)];
const warte = ms => new Promise(r => setTimeout(r, ms));
const zufall = a => a[Math.floor(Math.random() * a.length)];
const esc = t => String(t).replace(/[&<>"']/g, c => '&#' + c.charCodeAt(0) + ';');
const uci = z => FN(z.von) + FN(z.nach) + (z.umwandlung ? z.umwandlung.toLowerCase() : '');
const ausUci = (s, u) => s.finde(FI(u.slice(0, 2)), FI(u.slice(2, 4)), u[4]);

/* ================= Speicher ================= */
const KEY = 'heinrich-schach-v1';
const D = Object.assign({ name: 'Heinrich', mitspieler: 'Hermine', stimme: false, ton: true, balken: true, elo: 800, eloVerlauf: [800], partien: [], lektionen: {}, endspiele: {},
  taktik: {}, serie: 0, besteSerie: 0, sprint: 0, laufend: null, wahl: { farbe: 'w', art: 'training', zeit: 0 }, drehen: false },
  (() => { try { return JSON.parse(localStorage.getItem(KEY)) || {}; } catch (e) { return {}; } })());
function speichern() {
  for (;;) { try { localStorage.setItem(KEY, JSON.stringify(D)); return; } catch (e) { if (!D.partien.length) return; D.partien.pop(); } }
}

/* ================= Rechner im Hintergrund ================= */
const Denker = (() => {
  let w = null, id = 0, offen = {}, E = null;
  const sofort = m => { if (!E) E = engineBauen(R); return m.art === 'zug' ? { zug: E.computerZug(m.fen, m.stufe, m.wdh) } : { liste: E.besteZuege(m.fen, m.tiefe, m.zeit) }; };
  const aufgeben = () => { w = null; const o = Object.values(offen); offen = {}; o.forEach(x => x.res(sofort(x.m))); };
  try {
    const src = regelnBauen.toString() + '\n' + engineBauen.toString() +
      '\nconst E=engineBauen(regelnBauen());self.onmessage=e=>{const m=e.data;' +
      'if(m.art==="zug")self.postMessage({id:m.id,zug:E.computerZug(m.fen,m.stufe,m.wdh)});' +
      'else self.postMessage({id:m.id,liste:E.besteZuege(m.fen,m.tiefe,m.zeit)});};';
    w = new Worker(URL.createObjectURL(new Blob([src], { type: 'text/javascript' })));
    w.onmessage = e => { const o = offen[e.data.id]; if (o) { delete offen[e.data.id]; clearTimeout(o.t); o.res(e.data); } };
    w.onerror = aufgeben;
  } catch (e) { w = null; }
  const frage = m => new Promise(res => {
    if (!w) { setTimeout(() => res(sofort(m)), 20); return; }
    m.id = ++id; offen[m.id] = { res, m, t: setTimeout(aufgeben, 20000) }; w.postMessage(m);
  });
  return { zug: (fen, stufe, wdh) => frage({ art: 'zug', fen, stufe, wdh }).then(r => r.zug), beste: (fen, tiefe, zeit) => frage({ art: 'beste', fen, tiefe, zeit }).then(r => r.liste) };
})();

/* ================= Eröffnungsbuch ================= */
const Buch = (() => {
  const zuege = new Map(), namen = new Map();
  const k = s => s.fen().split(' ').slice(0, 3).join(' ');
  const lege = (name, liste) => { const s = new Stellung(); liste.forEach((u, i) => { const a = k(s); if (!zuege.has(a)) zuege.set(a, new Set()); zuege.get(a).add(u); s.ziehen(ausUci(s, u)); if (i === liste.length - 1) namen.set(k(s), name); }); };
  BUCH.forEach(([n, z]) => lege(n, z.split(' ')));
  // Lernvarianten: Fallen und Opfer nicht als Empfehlung für die Gegner übernehmen
  EROEFFNUNGEN.filter(l => !['leberangriff', 'legal'].includes(l.id)).forEach(l => lege(l.titel, l.z.map(x => x[0])));
  return { zuege: s => [...(zuege.get(k(s)) || [])], name: s => namen.get(k(s)) || null };
})();

/* ================= Stimme und Klang ================= */
const Stimme = {
  text(t) {
    const N = { K: 'König', D: 'Dame', T: 'Turm', L: 'Läufer', S: 'Springer' };
    return t.replace(/<[^>]+>/g, ' ').replace(/0-0-0/g, 'lange Rochade').replace(/0-0/g, 'kurze Rochade')
      .replace(/\b(\d+)[.…]+(?=[KDTLSa-h0])/g, '').replace(/\b([KDTLS])([a-h1-8]?)(x?)([a-h][1-8])([+#]?)/g, (m, f, zu, x, feld, e) => `${N[f]} ${zu} ${x ? 'schlägt ' : ''}${feld}${e === '+' ? ' Schach' : e === '#' ? ' matt' : ''}`)
      .replace(/\b([a-h])x([a-h][1-8])/g, '$1 schlägt $2').replace(/[+#]/g, '').replace(/\s+/g, ' ').trim();
  },
  sag(t, immer) {
    if (!(D.stimme || immer) || !t) return; t = this.text(t); this.stop();
    if (window.Sprecher && Sprecher.sag) Sprecher.sag(t);
    else if ('speechSynthesis' in window) { const u = new SpeechSynthesisUtterance(t); u.lang = 'de-DE'; speechSynthesis.speak(u); }
  },
  stop() { if (window.Sprecher && Sprecher.stop) Sprecher.stop(); else if ('speechSynthesis' in window) speechSynthesis.cancel(); }
};
if (D.stimmName && window.Sprecher && Sprecher.stimme) Sprecher.stimme(D.stimmName);
const stimmenListe = () => { try { return JSON.parse(Sprecher.stimmen()); } catch (e) { return []; } };
const Klang = (() => {
  let c = null;
  const ac = () => { if (!D.ton) return null; try { c = c || new (window.AudioContext || window.webkitAudioContext)(); if (c.state === 'suspended') c.resume(); } catch (e) {} return c; };
  const ton = (f, d, typ = 'sine', laut = .12, start = 0, ziel) => { const a = ac(); if (!a) return; const t = a.currentTime + start, o = a.createOscillator(), g = a.createGain(); o.type = typ; o.frequency.setValueAtTime(f, t); if (ziel) o.frequency.exponentialRampToValueAtTime(ziel, t + d); g.gain.setValueAtTime(0, t); g.gain.linearRampToValueAtTime(laut, t + .008); g.gain.exponentialRampToValueAtTime(.0008, t + d); o.connect(g).connect(a.destination); o.start(t); o.stop(t + d + .02); };
  const holz = (freq, laut, d = .07) => { const a = ac(); if (!a) return; const b = a.createBuffer(1, a.sampleRate * d | 0, a.sampleRate), x = b.getChannelData(0); for (let i = 0; i < x.length; i++) x[i] = (Math.random() * 2 - 1) * Math.pow(1 - i / x.length, 4); const s = a.createBufferSource(), f = a.createBiquadFilter(), g = a.createGain(); f.type = 'bandpass'; f.frequency.value = freq; f.Q.value = 2; g.gain.value = laut; s.buffer = b; s.connect(f).connect(g).connect(a.destination); s.start(); };
  const vib = m => { try { navigator.vibrate && navigator.vibrate(m); } catch (e) {} };
  return { auf: () => holz(1500, .15, .03), zug: () => { holz(700, .9); ton(150, .07, 'triangle', .16); vib(10); }, schlag: () => { holz(450, 1.1, .12); ton(110, .12, 'triangle', .2); vib(25); },
    schach: () => { holz(700, .9); ton(620, .16, 'triangle', .1, .05); vib([25, 30, 25]); }, gut: () => { ton(660, .12, 'triangle', .1); ton(990, .18, 'triangle', .1, .09); }, fehler: () => { ton(210, .16, 'triangle', .14); ton(160, .2, 'triangle', .14, .11); vib(40); },
    sieg: () => [392, 523, 659, 784].forEach((f, i) => ton(f, .26, 'triangle', .12, i * .12)), klick: () => holz(2200, .12, .02), wusch: () => holz(1800, .22, .2) };
})();

/* ================= Konfetti aus Papierschnipseln ================= */
const Konfetti = (() => {
  const c = $('#feuerwerk'), g = c.getContext('2d'); let t = [];
  const bild = () => { g.clearRect(0, 0, innerWidth, innerHeight); t = t.filter(p => p.y < innerHeight + 20); for (const p of t) { p.x += p.vx; p.y += p.vy; p.vy += .09; p.vx *= .99; p.w += p.dw; g.save(); g.translate(p.x, p.y); g.rotate(p.w); g.scale(1, Math.cos(p.w * 2)); g.fillStyle = p.f; g.fillRect(-p.r, -p.r * .6, p.r * 2, p.r * 1.2); g.restore(); } if (t.length) requestAnimationFrame(bild); };
  return () => { if (matchMedia('(prefers-reduced-motion: reduce)').matches) return; const d = Math.min(2, devicePixelRatio || 1); c.width = innerWidth * d; c.height = innerHeight * d; g.setTransform(d, 0, 0, d, 0, 0); const leer = !t.length; for (let i = 0; i < 90; i++) t.push({ x: innerWidth * Math.random(), y: -20 - Math.random() * 160, vx: Math.random() * 3 - 1.5, vy: 1 + Math.random() * 3, r: 3 + Math.random() * 5, w: Math.random() * 6, dw: Math.random() * .2 - .1, f: zufall(['#4f6d9a', '#f2b830', '#d1432f', '#23262d', '#fff']) }); if (leer) requestAnimationFrame(bild); };
})();

/* ================= Symbole ================= */
const S24 = p => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">${p}</svg>`;
const ICO = { partie: S24('<path d="M7 4h2v2h2V4h2v2h2V4h2v5l-2 2v5l2 2v2H7v-2l2-2v-5L7 9z"/>'), taktik: S24('<circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="3"/><path d="M12 2v4M12 18v4M2 12h4M18 12h4"/>'),
  buch: S24('<path d="M12 6c-2-2-5-2-8-2v14c3 0 6 0 8 2 2-2 5-2 8-2V4c-3 0-6 0-8 2zM12 6v14"/>'), stat: S24('<path d="M4 4v16h16M8 15l4-5 3 3 5-7"/>'), zurueck: S24('<path d="M15 5l-7 7 7 7"/>'),
  laut: S24('<path d="M4 9v6h4l5 4V5L8 9zM16.5 8.5a5 5 0 0 1 0 7"/>'), regler: S24('<path d="M4 7h10M18 7h2M4 17h2M10 17h10"/><circle cx="16" cy="7" r="2"/><circle cx="8" cy="17" r="2"/>'), dreh: S24('<path d="M4 12a8 8 0 0 1 14-5l2 2M20 4v5h-5M20 12a8 8 0 0 1-14 5l-2-2M4 20v-5h5"/>') };
const figSvg = id => `<svg viewBox="0 0 40 40"><use href="#${id}"/></svg>`;
const figId = p => (p === p.toUpperCase() ? 'w' : 'b') + p.toLowerCase();
const Brett = brettBauen(R, { $, Klang, figSvg, figId, warte, zufall });

/* ================= Gegner ================= */
const GEGNER = [
  { n: 'Tintenklecks', elo: 500, fig: 'bp', text: 'Spielt schnell und übersieht viel. Gut zum Aufwärmen.' },
  { n: 'Radiergummi', elo: 700, fig: 'bn', text: 'Tauscht am liebsten alles ab. Achte darauf, dass du dabei nicht schlechter wegkommst.' },
  { n: 'Bleistift', elo: 900, fig: 'bb', text: 'Solide, aber kurzsichtig. Doppelte Drohungen sieht er oft nicht.' },
  { n: 'Lineal', elo: 1100, fig: 'bp', text: 'Schiebt seine Bauern vor und nimmt dir den Platz. Greife die Bauernkette an.' },
  { n: 'Zirkel', elo: 1200, fig: 'bq', text: 'Kreist um deinen König und gibt gern Schach. Rochiere rechtzeitig.' },
  { n: 'Professor Läufer', elo: 1500, fig: 'bb', text: 'Kennt die Theorie und rechnet sauber. Einfache Fehler macht er nicht.' },
  { n: 'Die Großmeisterin', elo: 1700, fig: 'bq', text: 'Rechnet tief und nutzt kleine Fehler aus.' },
  { n: 'Der Atlas', elo: 1900, fig: 'bk', text: 'Die volle Rechenstärke der App, ohne eingebaute Fehler.' }
];
const ZEITEN = [[0, 'Ohne'], [5, '5 min'], [10, '10 min'], [15, '15 + 10']];

/* ================= Grundgerüst ================= */
$('#app').innerHTML = `
<section class="schirm" id="s-partie"></section><section class="schirm" id="s-taktik"></section><section class="schirm" id="s-buch"></section><section class="schirm" id="s-stat"></section>
<section class="schirm voll" id="s-brett">
  <div class="zeile-s"><button class="knopf-k" id="b-zurueck" aria-label="Zurück">${ICO.zurueck}</button><div class="av" id="b-av"></div><div class="wer"><b id="n-oben"></b><span id="u-oben"></span></div><i class="amzug" id="p-oben"></i><div class="uhr" id="uhr-oben"></div><button class="knopf-k" id="b-dreh" aria-label="Brett drehen">${ICO.dreh}</button></div>
  <div class="brettreihe"><div class="wertung" id="wertung"><i></i></div><div class="brett" id="brett"></div></div>
  <div class="zeile-s" id="z-unten"><div class="wer"><b id="n-unten"></b><span id="u-unten"></span></div><i class="amzug" id="p-unten"></i><div class="uhr" id="uhr-unten"></div></div>
  <div class="graph" id="graph" hidden></div>
  <div class="zuege" id="zuege"></div>
  <div class="coach" id="coach"></div>
  <div class="knoepfe" id="knoepfe"></div>
</section>
<nav class="leiste"><button data-s="partie">${ICO.partie}<span>Partie</span></button><button data-s="taktik">${ICO.taktik}<span>Taktik</span></button><button data-s="buch">${ICO.buch}<span>Eröffnungen</span></button><button data-s="stat">${ICO.stat}<span>Statistik</span></button></nav>
<div class="schleier" id="schleier"></div><div class="blatt" id="blatt"></div><div class="ende" id="ende"><div></div></div><div class="toast" id="toast" role="status"></div>`;
const brett = new Brett($('#brett'));
let S = { gen: 0 }, schirm = 'partie', vorher = 'partie';
const BAUEN = { partie: partieBauen, taktik: taktikBauen, buch: buchBauen, stat: statBauen };
function zeige(n) {
  Stimme.stop(); if (n !== 'brett') { vorher = n; S.gen++; uhrAus(); BAUEN[n](); }
  schirm = n; alle('.schirm').forEach(s => s.classList.toggle('an', s.id === 's-' + n)); alle('.leiste button').forEach(b => b.classList.toggle('an', b.dataset.s === n)); document.body.classList.toggle('vollbild', n === 'brett');
}
alle('.leiste button').forEach(b => b.onclick = () => { Klang.klick(); zeige(b.dataset.s); });
function blattAuf(h) { $('#blatt').innerHTML = h; $('#blatt').scrollTop = 0; $('#blatt').classList.add('an'); $('#schleier').classList.add('an'); }
function blattZu() { $('#blatt').classList.remove('an'); $('#schleier').classList.remove('an'); }
$('#schleier').onclick = blattZu;
function endeAuf(h, knoepfe) { const k = $('#ende > div'); k.innerHTML = h + knoepfe.map((b, i) => `<button class="start ${i ? 'zweit' : ''}">${b[0]}</button>`).join(''); alle('.start', k).forEach((b, i) => b.onclick = () => { Klang.klick(); $('#ende').classList.remove('an'); knoepfe[i][1](); }); $('#ende').classList.add('an'); }
function toast(t) { const e = $('#toast'); e.textContent = t; e.classList.add('an'); clearTimeout(toast.t); toast.t = setTimeout(() => e.classList.remove('an'), 2600); }
function reihe(el, werte, wahl, cb) { el.className = 'wahlreihe'; el.innerHTML = werte.map(([w, t]) => `<button class="${w === wahl ? 'an' : ''}">${t}</button>`).join(''); alle('button', el).forEach((b, i) => b.onclick = () => { Klang.klick(); alle('button', el).forEach(x => x.classList.toggle('an', x === b)); cb(werte[i][0]); }); }
function schalter(id, text, holen, setzen) { const e = $(id); e.className = 'schalt' + (holen() ? ' an' : ''); e.setAttribute('role', 'switch'); e.setAttribute('aria-checked', holen()); e.innerHTML = `<span>${text}</span><i></i>`; e.onclick = () => { setzen(!holen()); speichern(); Klang.klick(); schalter(id, text, holen, setzen); }; }

/* ================= Seite: Partie ================= */
function partieBauen() {
  const l = D.laufend, naechster = GEGNER.findIndex(g => g.elo >= D.elo - 50), tip = naechster < 0 ? 7 : naechster;
  $('#s-partie').innerHTML = `<div class="titel"><div><h1>Hallo ${esc(D.name)}</h1><p>Deine Spielstärke: <b class="marker-t">${D.elo}</b></p></div><button class="knopf-k" id="einst" aria-label="Einstellungen">${ICO.regler}</button></div>
    ${l ? `<button class="karte stark gelb" id="weiter"><b>Partie fortsetzen</b><span>${esc(l.start.modus === 'zwei' ? 'Gegen ' + D.mitspieler : 'Gegen ' + GEGNER[l.start.gegner].n)}, Zug ${Math.floor(l.zuege.length / 2) + 1}</span></button>` : `<button class="karte stark gelb" id="passend"><b>Gegen ${GEGNER[tip].n} spielen</b><span>Passt gerade gut zu deiner Spielstärke.</span></button>`}
    <div class="abschnitt"><h2>Gegner</h2><span>Spielstärke geschätzt</span></div>
    <div class="liste">${GEGNER.map((g, i) => { const s = D.partien.filter(p => p.gegner === i && p.punkte === 1).length; return `<button data-i="${i}"><div class="av">${figSvg(g.fig)}</div><div class="mitte"><b>${g.n}</b><small>${s ? s + (s === 1 ? ' Sieg' : ' Siege') : 'Noch nicht besiegt'}</small></div><div class="rechts mono">${g.elo}</div></button>`; }).join('')}</div>
    <div class="abschnitt"><h2>Zu zweit</h2></div><button class="karte" id="zwei"><b>Zwei Spieler, ein Handy</b><span>Mit Schachuhr und Analyse danach.</span></button>
    <div class="abschnitt"><h2>Letzte Partien</h2></div>${partienListe(8)}`;
  if (l) $('#weiter').onclick = () => { Klang.klick(); spielStarten(l.start, l); }; else $('#passend').onclick = () => { Klang.klick(); gegnerBlatt(tip); };
  alle('#s-partie .liste [data-i]').forEach(b => b.onclick = () => { Klang.klick(); gegnerBlatt(+b.dataset.i); });
  $('#zwei').onclick = () => { Klang.klick(); zweiBlatt(); }; $('#einst').onclick = () => { Klang.klick(); einstellungen(); };
  partienBinden($('#s-partie'));
}
function partienListe(n) {
  if (!D.partien.length) return '<p class="leer">Hier findest du deine Partien wieder. Du kannst jede Zug für Zug analysieren.</p>';
  return `<div class="liste">${D.partien.slice(0, n).map((p, i) => `<button data-p="${i}"><div class="mitte"><b>${esc(p.titel)}</b><small>${new Date(p.zeit).toLocaleDateString('de-DE', { day: 'numeric', month: 'short' })}, ${Math.ceil(p.zuege.length / 2)} ${p.zuege.length < 3 ? 'Zug' : 'Züge'}${p.eroeffnung ? ', ' + p.eroeffnung : ''}</small></div><div class="rechts ${p.punkte === 1 ? 'sieg' : p.punkte === 0 ? 'nied' : ''}">${p.ergebnis}${p.genau != null ? `<small>${p.genau} % genau</small>` : ''}</div></button>`).join('')}</div>`;
}
function partienBinden(e) { alle('[data-p]', e).forEach(b => b.onclick = () => { Klang.klick(); analyseStarten(D.partien[+b.dataset.p]); }); }
function gegnerBlatt(i) {
  const g = GEGNER[i], w = D.wahl;
  blattAuf(`<h2>${g.n}</h2><p>${g.text}</p><div class="lab">Deine Farbe</div><div id="w-f"></div><div class="lab">Art der Partie</div><div id="w-a"></div><div class="hinweis" id="w-h"></div><div class="lab">Bedenkzeit</div><div id="w-z"></div><button class="start" id="los">Partie starten</button>`);
  const h = () => { $('#w-h').textContent = w.art === 'training' ? 'Der Coach bewertet jeden Zug, gibt Tipps und warnt dich. Zählt nicht für deine Spielstärke.' : 'Ohne Hilfe und ohne Zurücknehmen. Das Ergebnis ändert deine Spielstärke.'; };
  reihe($('#w-f'), [['w', 'Weiß'], ['b', 'Schwarz'], ['z', 'Zufall']], w.farbe, v => { w.farbe = v; }); reihe($('#w-a'), [['training', 'Training'], ['wertung', 'Wertung']], w.art, v => { w.art = v; h(); }); reihe($('#w-z'), ZEITEN, w.zeit, v => { w.zeit = v; }); h();
  $('#los').onclick = () => neueFrage(() => { speichern(); blattZu(); spielStarten({ modus: 'bot', gegner: i, farbe: w.farbe === 'z' ? zufall(['w', 'b']) : w.farbe, wertung: w.art === 'wertung', zeit: w.zeit }); });
}
/* Eine laufende Wertungspartie darf nicht einfach verschwinden */
function neueFrage(los) {
  const l = D.laufend;
  if (!l || !l.start.wertung || l.zuege.length < 2) { D.laufend = null; los(); return; }
  blattZu(); endeAuf(`<h2>Laufende Wertungspartie</h2><p>Gegen ${GEGNER[l.start.gegner].n} ist noch nicht entschieden. Wenn du neu startest, zählt sie als verloren.</p>`, [['Partie fortsetzen', () => spielStarten(l.start, l)], ['Aufgeben und neu starten', () => { eloAendern(l.start.gegner, 0); D.laufend = null; los(); }]]);
}
function zweiBlatt() {
  let farbe = 'w', zeit = 10;
  blattAuf(`<h2>Zu zweit</h2><p>Ihr spielt abwechselnd am selben Handy. Danach könnt ihr die Partie zusammen analysieren.</p><label for="mit">Gegen wen spielst du?</label><input type="text" id="mit" maxlength="14" value="${esc(D.mitspieler)}"><div class="lab">${esc(D.name)} spielt</div><div id="w-f"></div><div class="lab">Bedenkzeit pro Spieler</div><div id="w-z"></div><div style="height:14px"></div><button id="dr"></button><button class="start" id="los">Partie starten</button>`);
  reihe($('#w-f'), [['w', 'Weiß'], ['b', 'Schwarz']], farbe, v => { farbe = v; }); reihe($('#w-z'), ZEITEN, zeit, v => { zeit = v; }); schalter('#dr', 'Brett nach jedem Zug drehen', () => D.drehen, v => { D.drehen = v; });
  $('#los').onclick = () => { D.mitspieler = ($('#mit').value.trim() || 'Mitspieler').slice(0, 14); neueFrage(() => { speichern(); blattZu(); spielStarten({ modus: 'zwei', farbe, zeit, drehen: D.drehen }); }); };
}
function einstellungen() {
  blattAuf(`<h2>Einstellungen</h2><label for="e-n">Name</label><input type="text" id="e-n" maxlength="14" value="${esc(D.name)}"><div style="height:14px"></div><button id="e-s"></button><div id="e-v"></div><button id="e-t"></button><button id="e-b"></button><button class="start" id="e-ok">Fertig</button><p style="font-size:12.5px;margin:20px 0 0">Figuren: Cburnett und Rfc1394, Wikimedia Commons, CC BY-SA 3.0, über cm-chessboard. Schriften: Fraunces, Inter, JetBrains Mono (SIL Open Font License).</p>`);
  schalter('#e-s', 'Coach liest vor', () => D.stimme, v => { D.stimme = v; if (!v) Stimme.stop(); }); schalter('#e-t', 'Geräusche', () => D.ton, v => { D.ton = v; }); schalter('#e-b', 'Wertungsbalken im Training', () => D.balken, v => { D.balken = v; });
  const st = stimmenListe(); if (st.length > 1) { $('#e-v').innerHTML = '<div class="lab">Stimme des Coachs</div><div id="e-w"></div><div style="height:12px"></div>'; reihe($('#e-w'), st.slice(0, 6).map((n, i) => [n, i + 1]), D.stimmName, v => { D.stimmName = v; speichern(); Sprecher.stimme(v); Stimme.sag(`Hallo ${D.name}. Ich bin dein Coach.`, true); }); }
  $('#e-ok').onclick = () => { D.name = ($('#e-n').value.trim() || 'Heinrich').slice(0, 14); speichern(); blattZu(); partieBauen(); };
}

/* ================= Brett-Schirm: gemeinsame Teile ================= */
let gesagt = '';
function coach({ tag = 'Coach', farbe = '', wert = '', text, wahl, still }) {
  gesagt = text; const c = $('#coach');
  c.innerHTML = `<div class="kopf"><span class="tag ${farbe}">${tag}</span><span class="wert">${wert}</span><button class="laut" aria-label="Vorlesen">${ICO.laut}</button></div><div>${text}</div>${wahl ? `<div class="wahl">${wahl.map((w, i) => `<button class="${i ? '' : 'eins'}">${w[0]}</button>`).join('')}</div>` : ''}`;
  c.scrollTop = 0; c.hidden = false; $('.laut', c).onclick = () => Stimme.sag(gesagt, true); if (wahl) alle('.wahl button', c).forEach((b, i) => b.onclick = () => { Klang.klick(); wahl[i][1](); });
  if (!still) Stimme.sag(text);
}
function knoepfe(l) { const k = $('#knoepfe'); k.innerHTML = l.map(b => `<button class="${b.eins ? 'eins' : ''}" ${b.aus ? 'disabled' : ''}>${b.t}</button>`).join(''); alle('button', k).forEach((b, i) => b.onclick = () => { Klang.klick(); l[i].f(); }); }
function balken(weiss) { const g = T.gewinnchance(weiss), w = $('#wertung'); w.classList.toggle('dreh', brett.seite === 'b'); $('i', w).style.height = Math.max(3, Math.min(97, g)) + '%'; }
function zugliste(nota, aktiv, klassen, klick) {
  const e = $('#zuege'), ab = S.abZug || 0;
  e.innerHTML = nota.map((n, i) => { const k = klassen && klassen[i]; return `${(i + ab) % 2 === 0 ? `<i>${(i + ab) / 2 + 1}.</i>` : i === 0 ? '<i>1…</i>' : ''}<span data-i="${i}" class="${i === aktiv ? 'an ' : ''}${k ? { gelb: 'kg', rot: 'kr', gruen: 'kgr' }[T.KLASSEN[k].farbe] || '' : ''}">${n}${k ? T.KLASSEN[k].zeichen : ''}</span>`; }).join('');
  const a = $('.an', e); if (a) e.scrollLeft = a.offsetLeft - e.clientWidth / 2; if (klick) alle('span', e).forEach(x => x.onclick = () => klick(+x.dataset.i));
}
function namen() {
  const u = brett.seite, o = gegner(u), N = S.namen || {}; $('#n-oben').textContent = N[o] || ''; $('#n-unten').textContent = N[u] || '';
  const gs = { w: [], b: [] }; brett.s.verlauf.forEach(v => { if (v.z.geschlagen) gs[farbeVon(v.z.figur)].push(v.z.geschlagen); });
  const mat = brett.s.material('w') - brett.s.material('b');
  const beute = f => `<div class="beute">${gs[f].sort((a, b) => WERT[b.toLowerCase()] - WERT[a.toLowerCase()]).map(p => figSvg(figId(p))).join('')}${(f === 'w' ? mat : -mat) >= 90 ? `<em>+${Math.round((f === 'w' ? mat : -mat) / 100)}</em>` : ''}</div>`;
  for (const [id, f] of [['oben', o], ['unten', u]]) { $('#u-' + id).innerHTML = S.art === 'spiel' ? beute(f) : (S.unter && S.unter[f]) || ''; $('#p-' + id).classList.toggle('an', S.art === 'spiel' && !S.vorbei && brett.s.amZug === f); }
  uhrMalen();
}
function brettOeffnen({ art, av, wertung, unten = true, graph = false }) {
  const gen = S.gen + 1; S = { gen, art }; zeige('brett'); uhrAus(); brett.beschaeftigt = false; brett.aktiv = false; brett.gezogen = false;
  $('#b-av').innerHTML = figSvg(av || 'wk'); $('#s-brett').classList.toggle('ohne-wertung', !wertung); $('#z-unten').hidden = !unten; $('#z-unten').style.display = unten ? '' : 'none'; $('#graph').hidden = !graph; $('#zuege').innerHTML = ''; $('#zuege').style.display = ''; balken(0);
  return gen;
}
$('#b-zurueck').onclick = () => { Klang.klick(); zeige(vorher); };
$('#b-dreh').onclick = () => { Klang.klick(); brett.setSeite(gegner(brett.seite)); brett.pfeileWeg(); balken(S.wertWeiss || 0); namen(); };

/* ================= Uhr ================= */
let takt = null, letzterTakt = 0;
function uhrAn() { uhrAus(); if (!S.uhr) return; letzterTakt = performance.now(); takt = setInterval(tick, 200); }
function uhrAus() { clearInterval(takt); takt = null; }
function tick() {
  const j = performance.now(), d = Math.min(1000, j - letzterTakt); letzterTakt = j;
  if (!S.uhr || S.vorbei || S.pause || document.hidden || brett.s.verlauf.length < 1) return;
  const f = brett.s.amZug; S.uhr[f] -= d; if (S.uhr[f] <= 0) { S.uhr[f] = 0; uhrMalen(); const mat = brett.s.material(gegner(f)); spielEnde(mat > 0 ? gegner(f) : null, 'zeit'); return; } uhrMalen();
}
function uhrMalen() {
  for (const [id, f] of [['oben', gegner(brett.seite)], ['unten', brett.seite]]) { const e = $('#uhr-' + id); e.style.display = S.uhr ? '' : 'none'; if (!S.uhr) continue; const s = Math.ceil(S.uhr[f] / 1000); e.textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; e.classList.toggle('an', brett.s.amZug === f && !S.vorbei); e.classList.toggle('knapp', s <= 30); }
}

/* ================= Partie ================= */
function spielStarten(start, fort) {
  const g = start.modus === 'bot' ? GEGNER[start.gegner] : null, training = start.modus === 'bot' && !start.wertung;
  const gen = brettOeffnen({ art: 'spiel', av: g ? g.fig : 'bk', wertung: training && D.balken });
  Object.assign(S, { start, ich: start.farbe, training, nota: [], klassen: [], tipps: 0, tippStufe: 0 });
  S.namen = { [start.farbe]: D.name, [gegner(start.farbe)]: g ? `${g.n}` : D.mitspieler };
  if (start.zeit) S.uhr = fort && fort.uhr ? fort.uhr : { w: start.zeit * 60000, b: start.zeit * 60000 };
  const s = new Stellung(start.fen); S.abZug = s.amZug === 'b' ? 1 : 0;
  if (fort) fort.zuege.forEach(u => { const z = ausUci(s, u); S.nota.push(T.notation(s, z)); s.ziehen(z); });
  brett.seite = start.modus === 'zwei' && start.drehen ? s.amZug : start.farbe; brett.felderBauen(); brett.setStellung(s, true);
  if (fort && s.verlauf.length) { const v = s.verlauf[s.verlauf.length - 1].z; brett.letzter = [v.von, v.nach]; brett.markieren(); }
  brett.darf = sq => !S.vorbei && !S.denkt && !S.pause && farbeVon(brett.s.b[sq]) === brett.s.amZug && (start.modus === 'zwei' || brett.s.amZug === S.ich);
  brett.onZug = z => spielerZug(z, gen); brett.aktiv = true;
  if (start.endspiel) coach({ tag: start.endspiel.titel, text: `${start.endspiel.text} ${start.endspiel.tipp}` });
  else if (fort) coach({ text: 'Weiter geht es. Schau dir die Stellung kurz an: Was droht der Gegner?' });
  else if (training) coach({ text: `Du hast ${S.ich === 'w' ? 'Weiß' : 'Schwarz'}. ${zufall(['Denk an Zentrum, Entwicklung und Königssicherheit.', 'Prüfe vor jedem Zug Schach, Schlagzüge und Drohungen.', 'Nimm dir Zeit. Ein guter Plan schlägt schnelle Züge.'])}` });
  else coach({ tag: start.modus === 'zwei' ? 'Zu zweit' : 'Wertungspartie', text: start.modus === 'zwei' ? `${esc(S.namen.w)} hat Weiß und beginnt. Viel Spaß!` : 'Keine Hilfe, kein Zurück. Nach der Partie kannst du alles analysieren.', still: true });
  zugliste(S.nota, S.nota.length - 1); uhrAn(); setTimeout(() => { if (gen === S.gen) amZug(gen); }, fort ? 300 : 800);
}
function spielKnoepfe() {
  const v = S.vorbei, dran = brett.s.amZug === S.ich && !S.denkt;
  if (v) knoepfe([...(S.start.endspiel || !S.partie ? [] : [{ t: 'Analyse', eins: true, f: () => analyseStarten(S.partie) }]), { t: 'Neue Partie', f: () => spielStarten(S.start) }]);
  else if (S.training) knoepfe([{ t: 'Tipp', eins: true, aus: !dran, f: tipp }, { t: 'Was droht?', aus: !dran, f: drohung }, { t: 'Zurück', aus: !dran || brett.s.verlauf.length < 2, f: () => zurueckNehmen(2) }]);
  else if (S.start.modus === 'zwei') knoepfe([{ t: 'Zurück', aus: !brett.s.verlauf.length, f: () => zurueckNehmen(1) }, { t: 'Remis', f: () => endeAuf('<h2>Remis vereinbaren?</h2><p>Seid ihr beide einverstanden?</p>', [['Ja, Remis', () => spielEnde(null, 'einigung')], ['Weiterspielen', () => {}]]) }, { t: 'Aufgeben', f: aufgeben }]);
  else knoepfe([{ t: 'Aufgeben', f: aufgeben }]);
}
function merken() { if (S.start.endspiel || S.start.fen) return; D.laufend = S.vorbei ? null : { start: S.start, zuege: brett.s.verlauf.map(v => uci(v.z)), uhr: S.uhr || null }; speichern(); }
async function amZug(gen) {
  merken(); namen(); spielKnoepfe(); if (pruefeEnde()) return;
  const f = brett.s.amZug;
  if (S.start.modus === 'zwei') { if (S.start.drehen && brett.seite !== f) { await warte(450); if (gen !== S.gen) return; brett.setSeite(f); namen(); } return; }
  if (f !== S.ich) return botZieht(gen);
  S.tippStufe = 0;
  if (S.training) { const fen = brett.s.fen(); S.vor = { fen, p: Denker.beste(fen, 4, 900) }; S.vor.p.then(l => { if (gen === S.gen && brett.s.fen() === fen && l.length) wertSetzen(l[0].w, f); }); }
}
function wertSetzen(w, f) { S.wertWeiss = f === 'w' ? w : -w; balken(S.wertWeiss); }
async function botZieht(gen) {
  S.denkt = true; spielKnoepfe(); const t0 = Date.now(), s = brett.s, stufe = S.start.gegner + 1; let z = null;
  if (!S.start.fen && s.zugNr <= (stufe >= 6 ? 9 : 5) && Math.random() < .55 + stufe * .06) { const b = Buch.zuege(s); if (b.length) z = ausUci(s, zufall(b)); }
  if (!z) { const r = await Denker.zug(s.fen(), stufe, [...s.wdh].flatMap(([k, n]) => Array(n).fill(k))); if (gen !== S.gen || S.vorbei) return; z = s.finde(r.von, r.nach, r.umwandlung && r.umwandlung.toLowerCase()); }
  await warte(Math.max(0, 650 + Math.random() * 500 - (Date.now() - t0))); if (gen !== S.gen || S.vorbei) return;
  const n = T.notation(s, z); zuschlag(s.amZug); await brett.spiele(z); if (gen !== S.gen) return;
  S.nota.push(n); S.klassen.push(null); S.denkt = false; zugliste(S.nota, S.nota.length - 1, S.klassen); eroeffnungMerken(); amZug(gen);
}
function zuschlag(f) { if (S.uhr && S.start.zeit === 15) S.uhr[f] += 10000; }
function eroeffnungMerken() { const n = Buch.name(brett.s); if (n) S.eroeffnung = n; }
async function spielerZug(z, gen) {
  if (S.vorbei || S.denkt) return; S.denkt = true;
  const vor = brett.s.kopie(), f = vor.amZug, theorieZug = Buch.zuege(brett.s).includes(uci(z)), n = T.notation(vor, z); vor.verlauf = brett.s.verlauf.slice();
  zuschlag(f); await brett.spiele(z); if (gen !== S.gen) return;
  S.nota.push(n); S.klassen.push(null); zugliste(S.nota, S.nota.length - 1, S.klassen); eroeffnungMerken(); namen();
  if (S.vorbei) return;
  if (S.training && S.vor && S.vor.fen === vor.fen()) {
    S.pause = true; const liste = await S.vor.p; if (gen !== S.gen) return;
    const u = T.urteil(vor, z, liste); let antw = null;
    if (['ungenau', 'fehler', 'patzer'].includes(u.k) && brett.s.status() === 'laeuft') { antw = await Denker.beste(brett.s.fen(), 3, 500); if (gen !== S.gen) return; }
    const k = T.kommentar(vor, z, liste, brett.s, antw, theorieZug && !S.start.fen ? S.eroeffnung || 'Eröffnung' : null);
    wertSetzen(k.wert, f); S.klassen[S.klassen.length - 1] = k.k; zugliste(S.nota, S.nota.length - 1, S.klassen);
    const info = { tag: k.tag, farbe: k.farbe, wert: T.wertText(S.wertWeiss), text: k.text };
    if (['fehler', 'patzer'].includes(k.k)) {
      Klang.fehler(); brett.kringel(z.nach); if (antw && antw.length) brett.pfeil(antw[0].z.von, antw[0].z.nach);
      const weg = await new Promise(res => coach(Object.assign(info, { text: T.kommentar(vor, z, liste, brett.s, antw).text.replace(/ Besser war .*/, ' Findest du einen besseren Zug?'), wahl: [['Zurücknehmen', () => res(true)], ['Weiterspielen', () => res(false)]] })));
      if (gen !== S.gen) return; S.pause = false; brett.pfeileWeg();
      if (weg) { S.denkt = false; await zurueckNehmen(1, true); return; }
      coach({ tag: k.tag, farbe: k.farbe, wert: info.wert, text: k.text, still: true });
    } else coach(info);
    S.pause = false;
  }
  S.denkt = false; amZug(gen);
}
async function zurueckNehmen(n, still) {
  if (brett.beschaeftigt || S.vorbei) return; const gen = S.gen; n = Math.min(n, brett.s.verlauf.length); S.nota.length -= n; S.klassen.length = S.nota.length;
  await brett.zurueckNehmen(n); if (gen !== S.gen) return; zugliste(S.nota, S.nota.length - 1, S.klassen); if (!still || S.training) coach({ text: 'Zug zurückgenommen. Prüfe: Schach, Schlagzüge, Drohungen.', still: true }); amZug(gen);
}
async function tipp() {
  if (S.denkt || brett.beschaeftigt || !S.vor) return; const gen = S.gen, fen = brett.s.fen(), l = await S.vor.p; if (gen !== S.gen || brett.s.fen() !== fen || !l.length) return;
  const z = ausUci(brett.s, uci(l[0].z)); S.tipps++; S.tippStufe++; brett.pfeileWeg();
  if (S.tippStufe === 1) { brett.kringel(z.von, '#3a5580'); coach({ tag: 'Tipp', farbe: 'blau', text: `Schau dir ${z.figur.toLowerCase() === 'q' ? 'die Dame' : 'den ' + T.NAME[z.figur.toLowerCase()].replace('Bauer', 'Bauern')} auf ${FN(z.von)} an. Was kann diese Figur erreichen? Tippe noch einmal für den Zug.` }); }
  else { brett.pfeil(z.von, z.nach, '#3a5580'); coach({ tag: 'Bester Zug', farbe: 'gruen', wert: T.wertText(S.wertWeiss || 0), text: T.warumGut(brett.s, z) }); }
}
async function drohung() {
  if (S.denkt || brett.beschaeftigt) return; const gen = S.gen, s = brett.s, fen = s.fen(); brett.pfeileWeg();
  if (s.imSchach()) { brett.kringel(s.koenig(s.amZug)); coach({ tag: 'Was droht?', farbe: 'rot', text: 'Du stehst im Schach. Du kannst mit dem König ausweichen, etwas dazwischenstellen oder den Angreifer schlagen.' }); return; }
  const t = s.kopie(); t.amZug = gegner(s.amZug); t.ep = -1; const eigen = await S.vor.p, l = await Denker.beste(t.fen(), 3, 700); if (gen !== S.gen || s.fen() !== fen) return;
  const ruhig = -eigen[0].w, z = l.length && ausUci(t, uci(l[0].z));
  if (!z || (l[0].w - ruhig < 130 && !(T.mattIn(l[0].w) > 0))) { coach({ tag: 'Was droht?', farbe: 'gruen', text: 'Im Moment droht nichts Ernstes. Du kannst deinen eigenen Plan verfolgen.' }); return; }
  brett.pfeil(z.von, z.nach); brett.kringel(z.nach); coach({ tag: 'Was droht?', farbe: 'rot', text: 'Wenn du nichts dagegen tust: ' + T.warumGut(t, z) });
}
function aufgeben() { endeAuf('<h2>Wirklich aufgeben?</h2><p>Viele Partien drehen sich noch.</p>', [['Weiterspielen', () => {}], ['Aufgeben', () => { if (!S.vorbei) spielEnde(S.start.modus === 'zwei' ? gegner(brett.s.amZug) : gegner(S.ich), 'aufgabe'); }]]); }
function pruefeEnde() { if (S.vorbei) return true; const st = brett.s.status(); if (st === 'laeuft') return false; spielEnde(st === 'matt' ? gegner(brett.s.amZug) : null, st); return true; }
function eloAendern(i, punkte) { const e = 1 / (1 + Math.pow(10, (GEGNER[i].elo - D.elo) / 400)), d = Math.round(32 * (punkte - e)); D.elo = Math.max(100, D.elo + d); D.eloVerlauf.push(D.elo); if (D.eloVerlauf.length > 100) D.eloVerlauf.shift(); return d; }
function spielEnde(gewinner, grund) {
  if (S.vorbei) return; S.vorbei = true; S.denkt = false; brett.aktiv = false; uhrAus(); const gen = S.gen, st = S.start;
  const punkte = gewinner === S.ich ? 1 : gewinner ? 0 : .5;
  const G = { matt: 'Schachmatt', patt: 'Patt: kein legaler Zug, aber auch kein Schach', material: 'Zu wenig Material zum Mattsetzen', fuenfzig: '50 Züge ohne Schlagen und ohne Bauernzug', wiederholung: 'Dreimal dieselbe Stellung', aufgabe: 'Aufgabe', zeit: 'Zeit abgelaufen', einigung: 'Remis vereinbart' }[grund];
  if (st.endspiel) {
    const ok = punkte === 1; if (ok) { D.endspiele[st.endspiel.id] = 1; Klang.sieg(); Konfetti(); } speichern(); namen(); spielKnoepfe();
    setTimeout(() => { if (gen === S.gen) endeAuf(`<h2>${ok ? 'Technik sitzt!' : 'Noch nicht geschafft'}</h2><p>${G}. ${ok ? `Du hast in ${Math.ceil(brett.s.verlauf.length / 2)} Zügen gewonnen.` : st.endspiel.tipp}</p>`, [[ok ? 'Zur Übersicht' : 'Nochmal', () => ok ? zeige('taktik') : spielStarten(st)], ok ? ['Nochmal', () => spielStarten(st)] : ['Zur Übersicht', () => zeige('taktik')]]); }, 1000); return;
  }
  let delta = null; if (st.wertung) delta = eloAendern(st.gegner, punkte);
  if (!st.fen && brett.s.verlauf.length > 1) { S.partie = { zeit: Date.now(), titel: st.modus === 'zwei' ? `${S.namen.w} – ${S.namen.b}` : `Gegen ${GEGNER[st.gegner].n}`, gegner: st.modus === 'bot' ? st.gegner : null, modus: st.modus, farbe: S.ich, namen: S.namen, zuege: brett.s.verlauf.map(v => uci(v.z)), punkte: st.modus === 'bot' ? punkte : null, ergebnis: gewinner === 'w' ? '1:0' : gewinner === 'b' ? '0:1' : '½:½', grund: G, wertung: !!st.wertung, eroeffnung: S.eroeffnung || '' }; D.partien.unshift(S.partie); D.partien.length = Math.min(D.partien.length, 30); }
  D.laufend = null; speichern(); namen(); spielKnoepfe();
  const sieg = gewinner && (st.modus === 'zwei' || punkte === 1); if (sieg) { Klang.sieg(); setTimeout(Konfetti, 500); }
  const titel = !gewinner ? 'Remis' : st.modus === 'zwei' ? `${esc(S.namen[gewinner])} gewinnt` : punkte ? `Gewonnen, ${esc(D.name)}!` : `${GEGNER[st.gegner].n} gewinnt`;
  coach({ tag: 'Partie beendet', text: `${titel}. ${G}.`, still: true });
  setTimeout(() => { if (gen !== S.gen) return; endeAuf(`<h2>${titel}</h2><p>${G}.</p>${delta !== null ? `<p>Spielstärke: <span class="elo">${D.elo} (${delta >= 0 ? '+' : '−'}${Math.abs(delta)})</span></p>` : ''}${!punkte ? '<p>Schau in der Analyse nach, wo die Partie gekippt ist.</p>' : ''}`, [...(S.partie ? [['Partie analysieren', () => analyseStarten(S.partie)]] : []), ['Revanche', () => spielStarten(Object.assign({}, st, st.modus === 'bot' ? { farbe: gegner(st.farbe) } : {}))], ['Zur Übersicht', () => zeige('partie')]]); }, grund === 'aufgabe' ? 250 : 1300);
}

/* ================= Analyse ================= */
function analyseStarten(p) {
  const gen = brettOeffnen({ art: 'analyse', av: 'wk', wertung: true, unten: false, graph: true });
  const s = new Stellung(), fens = [s.fen()], nota = []; p.zuege.forEach(u => { const z = ausUci(s, u); nota.push(T.notation(s, z)); s.ziehen(z); fens.push(s.fen()); });
  Object.assign(S, { p, fens, nota, i: 0, werte: [], infos: [] }); brett.seite = p.farbe || 'w'; brett.felderBauen(); brett.springe(fens[0]);
  $('#n-oben').textContent = 'Analyse'; $('#u-oben').textContent = `${p.titel}, ${p.ergebnis}`; $('#uhr-oben').style.display = 'none'; $('#p-oben').classList.remove('an');
  if (p.analyse) { S.werte = p.analyse.werte; S.infos = p.analyse.infos; S.fertig = true; zusammenfassung(); blaettern(0, true); } else { rechne(gen); blaettern(0, true); }
}
async function rechne(gen) {
  const { p, fens } = S; let vor = null, theorie = '';
  for (let i = 0; i < fens.length; i++) {
    const s = new Stellung(fens[i]), st = s.status(); let l = [];
    if (st !== 'matt' && st !== 'patt') l = await Denker.beste(fens[i], 4, 420); if (gen !== S.gen) return;
    const w = l.length ? l[0].w : st === 'matt' ? -100000 : 0; S.werte[i] = s.amZug === 'w' ? w : -w;
    if (i) { const a = new Stellung(fens[i - 1]), z = ausUci(a, p.zuege[i - 1]), b = Buch.zuege(a).includes(p.zuege[i - 1]); theorie = Buch.name(s) || theorie; if (i > 1) a.verlauf = [{ z: ausUci(new Stellung(fens[i - 2]), p.zuege[i - 2]) }];
      const k = T.kommentar(a, z, vor, s, l, b ? theorie || 'Eröffnung' : null); S.infos[i - 1] = { k: k.k, text: k.text, v: +k.verlust.toFixed(1), b: uci(k.bester) }; }
    vor = l; graph(); if (S.i === i || S.i === i - 1) blaettern(S.i, true); else liste();
    if (S.i === 0) coach({ tag: 'Analyse läuft', wert: Math.round((i + 1) / fens.length * 100) + ' %', text: 'Der Coach prüft jeden Zug. Du kannst schon blättern.', still: true });
  }
  S.fertig = true; zusammenfassung(); p.analyse = { werte: S.werte.map(Math.round), infos: S.infos }; p.genau = p.modus === 'bot' ? S.genau[p.farbe] : null; speichern(); if (S.i === 0) blaettern(0, true);
}
function zusammenfassung() {
  const v = { w: [], b: [] }; S.infos.forEach((x, i) => v[i % 2 ? 'b' : 'w'].push(x.v)); const g = f => { const x = T.genauigkeit(v[f]); return x === null ? null : Math.round(x); }; S.genau = { w: g('w'), b: g('b') };
  const N = S.p.namen || { w: 'Weiß', b: 'Schwarz' }, z = f => { const c = { ungenau: 0, fehler: 0, patzer: 0 }; S.infos.forEach((x, i) => { if ((i % 2 ? 'b' : 'w') === f && x.k in c) c[x.k]++; }); return `<p><b>${esc(N[f])}:</b> ${S.genau[f] ?? '–'} % genau. ${c.ungenau} ${c.ungenau === 1 ? 'Ungenauigkeit' : 'Ungenauigkeiten'}, ${c.fehler} Fehler, ${c.patzer} Patzer.</p>`; };
  const meine = S.infos.map((x, i) => ({ x, i })).filter(o => !S.p.farbe || S.p.modus === 'zwei' || (o.i % 2 ? 'b' : 'w') === S.p.farbe).sort((a, b) => b.x.v - a.x.v)[0];
  S.wende = meine && meine.x.v >= 6 ? meine.i + 1 : null; S.fazit = z('w') + z('b') + (S.wende ? `<p>Der wichtigste Moment war ${Math.floor((S.wende - 1) / 2) + 1}${S.wende % 2 ? '.' : '…'}${S.nota[S.wende - 1]}.</p>` : '<p>Keine groben Fehler. Stark gespielt!</p>');
}
function liste() { zugliste(S.nota, S.i - 1, S.infos.map(x => x && x.k), i => blaettern(i + 1)); }
function graph() {
  const n = S.fens.length - 1, pt = S.werte.map((w, i) => [n ? i / n * 100 : 0, 100 - T.gewinnchance(w)]); if (!pt.length) return; const e = $('#graph'), x = n ? S.i / n * 100 : 0;
  const pkt = S.infos.map((k, i) => k && T.KLASSEN[k.k].farbe === 'rot' && pt[i + 1] ? `<line x1="${pt[i + 1][0]}" x2="${pt[i + 1][0]}" y1="${pt[i + 1][1]}" y2="${pt[i + 1][1]}" stroke="#d1432f" stroke-width="7" stroke-linecap="round" vector-effect="non-scaling-stroke"/>` : '').join('');
  e.innerHTML = `<svg viewBox="0 0 100 100" preserveAspectRatio="none"><path d="M0 100 ${pt.map(p => `L${p[0]} ${p[1]}`).join(' ')} L${pt[pt.length - 1][0]} 100 Z" fill="#fbf8f1"/><path d="M0 50H100" stroke="#4f6d9a" stroke-width="1" vector-effect="non-scaling-stroke" stroke-dasharray="3 3"/><path d="M${x} 0V100" stroke="#f2b830" stroke-width="2.5" vector-effect="non-scaling-stroke"/>${pkt}</svg>`;
}
const gz = e => { if (S.art !== 'analyse') return; const r = $('#graph').getBoundingClientRect(), i = Math.round((e.clientX - r.left) / r.width * (S.fens.length - 1)); if (i !== S.i) blaettern(i, true); };
$('#graph').addEventListener('pointerdown', e => { $('#graph').setPointerCapture(e.pointerId); gz(e); }); $('#graph').addEventListener('pointermove', e => { if (e.buttons) gz(e); });
function blaettern(i, schnell) {
  const n = S.fens.length - 1; i = Math.max(0, Math.min(n, i)); const vor = S.i; S.i = i; const u = i ? S.p.zuege[i - 1] : null;
  if (!schnell && i === vor + 1 && !brett.beschaeftigt) { brett.pfeileWeg(); brett.s = new Stellung(S.fens[vor]); brett.figurenBauen(); const gen = S.gen; brett.spiele(ausUci(brett.s, u)).then(() => { if (gen === S.gen && S.i === i) zeichnen(); else if (gen === S.gen) blaettern(S.i, true); }); } else if (!brett.beschaeftigt) { brett.springe(S.fens[i], u && [FI(u.slice(0, 2)), FI(u.slice(2, 4))]); zeichnen(); }
  function zeichnen() { const x = S.infos[i - 1]; if (x && T.KLASSEN[x.k].farbe !== 'gruen' && x.k !== 'buch' && x.b !== u) brett.pfeil(FI(x.b.slice(0, 2)), FI(x.b.slice(2, 4)), '#3f7d58'); }
  liste(); graph(); if (S.werte[i] !== undefined) { S.wertWeiss = S.werte[i]; balken(S.werte[i]); }
  const x = S.infos[i - 1];
  if (!i) { if (S.fertig) coach({ tag: 'Auswertung', text: S.fazit, still: true }); } else if (x) coach({ tag: `${Math.floor((i - 1) / 2) + 1}${i % 2 ? '.' : '…'}${S.nota[i - 1]}: ${T.KLASSEN[x.k].tag}`, farbe: T.KLASSEN[x.k].farbe, wert: T.wertText(S.werte[i]), text: x.text, still: true }); else coach({ tag: S.nota[i - 1], text: 'Wird gleich geprüft …', still: true });
  knoepfe([{ t: '◀', aus: !i, f: () => blaettern(S.i - 1) }, { t: '▶', aus: i === n, f: () => blaettern(S.i + 1) }, i || !S.wende || !S.fertig ? { t: 'Ab hier spielen', aus: new Stellung(S.fens[i]).status() !== 'laeuft', f: abHier } : { t: 'Zur Wende', eins: true, f: () => blaettern(S.wende, true) }]);
}
function abHier() { const fen = S.fens[S.i], f = S.p.farbe || 'w'; spielStarten({ modus: 'bot', gegner: S.p.gegner ?? 4, farbe: f, wertung: false, zeit: 0, fen }); }

/* ================= Eröffnungen ================= */
function buchBauen() {
  const st = ['Neu', 'Gelernt', 'Sitzt'], sitzt = EROEFFNUNGEN.filter(l => D.lektionen[l.id] === 2).length;
  const li = f => `<div class="liste">${EROEFFNUNGEN.map((l, i) => l.farbe !== f ? '' : `<button data-i="${i}"><div class="av">${figSvg(f === 'w' ? 'wn' : 'bn')}</div><div class="mitte"><b>${l.titel}</b><small>${l.kurz}</small></div><span class="status-l s${D.lektionen[l.id] || 0}">${st[D.lektionen[l.id] || 0]}</span></button>`).join('')}</div>`;
  $('#s-buch').innerHTML = `<div class="titel"><div><h1>Eröffnungen</h1><p>Erst mit Erklärung lernen, dann aus dem Kopf spielen. ${sitzt} von ${EROEFFNUNGEN.length} sitzen.</p></div></div>
    <details class="prinz"><summary>Fünf Prinzipien für den Anfang</summary>${PRINZIPIEN.map(p => `<p><b>${p[0]}.</b> ${p[1]}</p>`).join('')}</details>
    <div class="abschnitt"><h2>Mit Weiß</h2></div>${li('w')}<div class="abschnitt"><h2>Mit Schwarz</h2></div>${li('b')}`;
  alle('#s-buch [data-i]').forEach(b => b.onclick = () => { Klang.klick(); const l = EROEFFNUNGEN[+b.dataset.i]; blattAuf(`<h2>${l.titel}</h2><p>${l.idee}</p><button class="start" id="l1">Mit Erklärung lernen</button><button class="start zweit" id="l2">Aus dem Kopf spielen</button>`); $('#l1').onclick = () => { blattZu(); lektion(l, false); }; $('#l2').onclick = () => { blattZu(); lektion(l, true); }; });
}
function lektion(l, frei) {
  const gen = brettOeffnen({ art: 'lektion', av: l.farbe === 'w' ? 'wn' : 'bn', wertung: false, unten: false });
  Object.assign(S, { l, frei, i: 0, fehler: 0, nota: [] }); $('#n-oben').textContent = l.titel; $('#u-oben').textContent = frei ? 'Aus dem Kopf' : 'Mit Erklärung'; $('#uhr-oben').style.display = 'none'; $('#p-oben').classList.remove('an');
  brett.seite = l.farbe; brett.felderBauen(); brett.setStellung(new Stellung(), true); brett.darf = sq => !S.warten && farbeVon(brett.s.b[sq]) === l.farbe && brett.s.amZug === l.farbe; brett.onZug = z => lektionZug(z, gen); S.warten = true;
  coach({ tag: 'Idee', text: l.idee, still: true }); knoepfe([{ t: 'Los', eins: true, f: () => schritt(gen) }]);
}
async function schritt(gen, text = '') {
  const l = S.l; if (S.i >= l.z.length) return lektionEnde(gen); const [u, t] = l.z[S.i], s = brett.s;
  if (s.amZug !== l.farbe) {
    S.warten = true; knoepfe([{ t: 'Zug zeigen', aus: true, f() {} }]); await warte(S.i ? 700 : 300); if (gen !== S.gen) return; const z = ausUci(s, u), n = T.mitNr(s, z); S.nota.push(T.notation(s, z)); await brett.spiele(z); if (gen !== S.gen) return; S.i++; zugliste(S.nota, S.nota.length - 1); return schritt(gen, `<p><b>${n}</b> ${t}</p>`);
  }
  const z = ausUci(s, u); S.warten = false; S.versuch = 0; brett.aktiv = true;
  if (S.frei) coach({ tag: `Zug ${s.zugNr}`, text: text + '<p>Was spielst du?</p>' }); else { brett.pfeil(z.von, z.nach, '#3a5580'); coach({ tag: 'Dein Zug', farbe: 'blau', text: `${text}<p><b class="marker-t">${T.mitNr(s, z)}</b> ${t}</p>` }); }
  knoepfe([{ t: 'Zug zeigen', f: () => { if (S.frei && !S.versuch) S.fehler++; S.versuch = 2; brett.pfeileWeg(); brett.pfeil(z.von, z.nach, '#3a5580'); } }, { t: 'Von vorn', f: () => lektion(l, S.frei) }]);
}
async function lektionZug(z, gen) {
  const [u, t] = S.l.z[S.i], s = brett.s;
  if (uci(z) === u) { S.warten = true; brett.aktiv = false; S.nota.push(T.notation(s, z)); await brett.spiele(z); if (gen !== S.gen) return; S.i++; zugliste(S.nota, S.nota.length - 1); if (S.frei) Klang.gut(); schritt(gen); return; }
  if (!S.versuch) S.fehler++; S.versuch++; S.warten = true; await brett.probeUndZurueck(z); if (gen !== S.gen) return; S.warten = false; Klang.fehler(); const r = ausUci(s, u);
  if (S.versuch >= 2 || !S.frei) { brett.pfeileWeg(); brett.pfeil(r.von, r.nach, '#3a5580'); coach({ tag: 'So geht die Variante', farbe: 'gelb', text: `<b>${T.mitNr(s, r)}</b> ${t}` }); } else { brett.kringel(r.von, '#3a5580'); coach({ tag: 'Nicht diese Variante', farbe: 'gelb', text: 'Der Zug ist möglich, gehört aber nicht zu dieser Eröffnung. Die richtige Figur ist eingekreist.' }); }
}
function lektionEnde(gen) {
  const l = S.l, ok = S.frei && !S.fehler; D.lektionen[l.id] = Math.max(D.lektionen[l.id] || 0, ok ? 2 : 1); speichern(); Klang.sieg(); if (ok) Konfetti(); brett.aktiv = false; coach({ tag: 'Plan für die Partie', text: l.plan, still: true });
  const kn = [['Nochmal', () => lektion(l, S.frei)], ['Zur Übersicht', () => zeige('buch')]]; if (brett.s.status() === 'laeuft') kn.unshift(['Ab hier weiterspielen', () => spielStarten({ modus: 'bot', gegner: 4, farbe: l.farbe, wertung: false, zeit: 0, fen: brett.s.fen() })]); if (!ok) kn.unshift(['Aus dem Kopf spielen', () => lektion(l, true)]);
  knoepfe(kn.slice(0, 2).map((k, i) => ({ t: k[0], eins: !i, f: k[1] }))); setTimeout(() => { if (gen === S.gen) endeAuf(`<h2>${ok ? 'Sitzt, ' + esc(D.name) + '!' : S.frei ? 'Fast sicher' : 'Variante gelernt'}</h2><p>${S.frei && !ok ? `Du hattest ${S.fehler} ${S.fehler === 1 ? 'Fehler' : 'Fehler'}. ` : ''}${l.plan}</p>`, kn.slice(0, 3)); }, 900);
}

/* ================= Taktik ================= */
const THEMEN = { matt1: ['Matt in 1', 'Der König hat kein Feld mehr.'], matt2: ['Matt in 2', 'Erst einsperren, dann mattsetzen.'], matt3: ['Matt in 3 und mehr', 'Jeder Zug muss zwingend sein.'], gabel: ['Gabel', 'Eine Figur greift zwei Ziele an.'], fesselung: ['Fesselung', 'Die vordere Figur darf nicht weg.'], spiess: ['Spieß', 'Die vordere Figur weicht, die hintere fällt.'], abzug: ['Abzug', 'Ein Zug öffnet den Angriff einer anderen Figur.'], opfer: ['Opfer', 'Material geben und mehr zurückholen.'], schnappen: ['Material sichern', 'Was steht schlecht gedeckt?'], kombination: ['Kombination', 'Mehrere Motive hintereinander.'] };
const proThema = t => TAKTIK.map((a, i) => ({ a, i })).filter(x => x.a.m === t), geloest = t => proThema(t).filter(x => D.taktik[x.i] === 1).length;
function taktikBauen() {
  const ges = Object.values(D.taktik).filter(x => x === 1).length, offen = Object.values(D.taktik).filter(x => x === -1).length;
  $('#s-taktik').innerHTML = `<div class="titel"><div><h1>Taktik</h1><p>Schach, Schlagen, Drohung: In dieser Reihenfolge suchen. ${ges} von ${TAKTIK.length} gelöst.</p></div></div>
    <button class="karte stark gelb" id="mix"><b>Gemischtes Training</b><span>Passend schwere Aufgaben. Serie: ${D.serie}, Rekord: ${D.besteSerie}</span></button><div style="height:12px"></div>
    <button class="karte" id="sprint"><b>Sprint</b><span>3 Minuten, 3 Fehler erlaubt. Rekord: ${D.sprint}</span></button>${offen ? `<div style="height:12px"></div><button class="karte" id="fehl"><b>Fehler wiederholen</b><span>${offen} ${offen === 1 ? 'Aufgabe wartet' : 'Aufgaben warten'} auf einen zweiten Versuch.</span></button>` : ''}
    <div class="abschnitt"><h2>Nach Motiv</h2></div><div class="themen">${Object.keys(THEMEN).filter(t => proThema(t).length).map(t => { const n = proThema(t).length, g = geloest(t); return `<button class="karte" data-t="${t}"><b>${THEMEN[t][0]}</b><span>${g} von ${n}</span><div class="balken"><i style="width:${g / n * 100}%"></i></div></button>`; }).join('')}</div>
    <div class="abschnitt"><h2>Endspiele</h2><span>Gegen den stärksten Gegner</span></div><div class="liste">${ENDSPIELE.map((e, i) => `<button data-e="${i}"><div class="av">${figSvg(['wr', 'wq', 'wr', 'wp', 'wr'][i])}</div><div class="mitte"><b>${e.titel}</b><small>${e.text}</small></div><span class="status-l s${D.endspiele[e.id] ? 2 : 0}">${D.endspiele[e.id] ? 'Sitzt' : 'Neu'}</span></button>`).join('')}</div>`;
  $('#mix').onclick = () => { Klang.klick(); aufgabe({ art: 'mix' }); }; $('#sprint').onclick = () => { Klang.klick(); aufgabe({ art: 'sprint', punkte: 0, fehler: 0, rest: 180000, reihe: TAKTIK.map((a, i) => ({ i, o: a.s + Math.random() * .9 })).sort((a, b) => a.o - b.o).map(x => x.i) }); }; if (offen) $('#fehl').onclick = () => { Klang.klick(); aufgabe({ art: 'fehler' }); };
  alle('#s-taktik [data-t]').forEach(b => b.onclick = () => { Klang.klick(); aufgabe({ art: 'thema', t: b.dataset.t }); });
  alle('#s-taktik [data-e]').forEach(b => b.onclick = () => { Klang.klick(); const e = ENDSPIELE[+b.dataset.e]; spielStarten({ modus: 'bot', gegner: 7, farbe: 'w', wertung: false, zeit: 0, fen: e.fen, endspiel: e }); });
}
function waehle(q, letzte) {
  const frei = TAKTIK.map((a, i) => ({ a, i })).filter(x => x.i !== letzte); let k;
  if (q.art === 'sprint') return q.reihe.length ? q.reihe.shift() : -1; if (q.art === 'fehler') k = frei.filter(x => D.taktik[x.i] === -1);
  else { k = frei.filter(x => (q.art === 'mix' || x.a.m === q.t) && D.taktik[x.i] !== 1); if (q.art === 'mix') { const g = Object.values(D.taktik).filter(x => x === 1).length, max = g < 12 ? 1 : g < 45 ? 2 : 3, e = k.filter(x => x.a.s <= max); if (e.length) k = e; } else k.sort((a, b) => a.a.s - b.a.s), k = k.slice(0, 4); if (!k.length) k = frei.filter(x => q.art === 'mix' || x.a.m === q.t); }
  return k.length ? zufall(k).i : -1;
}
function aufgabe(q, letzte) {
  const i = waehle(q, letzte); if (i < 0) { if (q.art === 'sprint') return sprintEnde(q); endeAuf('<h2>Alles erledigt</h2><p>Hier ist gerade keine Aufgabe offen.</p>', [['Zur Übersicht', () => zeige('taktik')]]); return; }
  const a = TAKTIK[i], s = new Stellung(a.f), ich = gegner(s.amZug), gen = brettOeffnen({ art: 'taktik', av: ich === 'w' ? 'wk' : 'bk', wertung: false, unten: false }); Object.assign(S, { q, a, nr: i, k: 0, patzer: 0, nota: [] });
  $('#n-oben').textContent = q.art === 'sprint' ? `Sprint: ${q.punkte}` : q.art === 'thema' ? THEMEN[a.m][0] : 'Taktik'; $('#u-oben').textContent = q.art === 'sprint' ? `${q.fehler} von 3 Fehlern` : `Schwierigkeit ${a.s} von 3`; $('#p-oben').classList.remove('an'); $('#zuege').style.display = 'none'; $('#uhr-oben').style.display = q.art === 'sprint' ? '' : 'none';
  brett.seite = ich; brett.felderBauen(); brett.setStellung(s, q.art !== 'sprint'); S.warten = true; brett.darf = sq => !S.warten && farbeVon(brett.s.b[sq]) === ich && brett.s.amZug === ich; brett.onZug = z => aufgabeZug(z, gen);
  coach({ tag: `${ich === 'w' ? 'Weiß' : 'Schwarz'} am Zug`, text: q.art === 'sprint' ? 'Finde den besten Zug.' : q.art === 'thema' ? THEMEN[a.m][1] : `Finde den besten Zug für ${ich === 'w' ? 'Weiß' : 'Schwarz'}.`, still: q.art === 'sprint' }); aufgabeKnoepfe();
  if (q.art === 'sprint') { const m = () => { const r = Math.ceil(q.rest / 1000); $('#uhr-oben').textContent = `${Math.floor(r / 60)}:${String(r % 60).padStart(2, '0')}`; $('#uhr-oben').className = 'uhr an' + (r <= 20 ? ' knapp' : ''); }; m(); letzterTakt = performance.now(); takt = setInterval(() => { const j = performance.now(); if (!document.hidden) q.rest -= Math.min(1000, j - letzterTakt); letzterTakt = j; if (q.rest <= 0) { q.rest = 0; m(); sprintEnde(q); } else m(); }, 200); }
  setTimeout(async () => { if (gen !== S.gen) return; await brett.spiele(ausUci(brett.s, a.v)); if (gen !== S.gen) return; S.warten = false; brett.aktiv = true; }, q.art === 'sprint' ? 250 : 950);
}
function aufgabeKnoepfe() { const q = S.q; if (q.art === 'sprint') return knoepfe([{ t: 'Sprint beenden', f: () => sprintEnde(q) }]); const hilf = f => () => { if (S.warten || S.gelost) return; aufgabeFalsch(); f(ausUci(brett.s, S.a.l[S.k])); };
  knoepfe([{ t: 'Tipp', eins: true, f: hilf(z => { brett.pfeileWeg(); brett.kringel(z.von, '#3a5580'); coach({ tag: 'Tipp', farbe: 'blau', text: `${THEMEN[S.a.m][0]}: ${THEMEN[S.a.m][1]} Die richtige Figur ist eingekreist.` }); }) }, { t: 'Lösung', f: hilf(z => { brett.pfeileWeg(); brett.pfeil(z.von, z.nach, '#3f7d58'); coach({ tag: 'Lösung', farbe: 'gruen', text: T.warumGut(brett.s, z) + ' Spiel den Zug aus.' }); }) }, { t: 'Nächste', f: () => aufgabe(S.q, S.nr) }]); }
function aufgabeFalsch() { if (S.patzer++) return; if (D.taktik[S.nr] !== 1) D.taktik[S.nr] = -1; D.serie = 0; speichern(); }
async function aufgabeZug(z, gen) {
  const { a, q } = S, probe = brett.s.kopie(); probe.ziehen(z); const ok = uci(z) === a.l[S.k] || probe.status() === 'matt'; S.warten = true;
  if (!ok) {
    if (q.art === 'sprint') { q.fehler++; Klang.fehler(); D.taktik[S.nr] = D.taktik[S.nr] === 1 ? 1 : -1; speichern(); $('#u-oben').textContent = `${q.fehler} von 3 Fehlern`; await brett.probeUndZurueck(z); if (gen !== S.gen) return; return q.fehler >= 3 ? sprintEnde(q) : aufgabe(q, S.nr); }
    aufgabeFalsch(); await brett.probeUndZurueck(z); if (gen !== S.gen) return; S.warten = false; Klang.fehler(); coach({ tag: 'Noch nicht', farbe: 'rot', text: a.m.startsWith('matt') ? 'Das führt nicht schnell genug zum Matt. Suche zuerst alle Schachgebote.' : 'Es gibt etwas Stärkeres. Prüfe Schachgebote, Schlagzüge und Doppelangriffe.' }); return;
  }
  const satz = a.m.startsWith('matt') && S.k < a.l.length - 1 && probe.status() !== 'matt' ? `${T.notation(brett.s, z)} ist der Schlüssel. Jetzt ist das Matt nicht mehr zu verhindern.` : T.warumGut(brett.s, z); await brett.spiele(z); if (gen !== S.gen) return; S.k++; brett.funken(z.nach, ['#3f7d58', '#f2b830'], 8);
  if (S.k < a.l.length && brett.s.status() === 'laeuft') { coach({ tag: 'Richtig, weiter', farbe: 'gruen', text: satz, still: true }); await warte(q.art === 'sprint' ? 150 : 550); if (gen !== S.gen) return; await brett.spiele(ausUci(brett.s, a.l[S.k])); if (gen !== S.gen) return; S.k++; S.warten = false; return; }
  S.gelost = true; brett.aktiv = false; Klang.gut();
  if (q.art === 'sprint') { q.punkte++; D.taktik[S.nr] = 1; speichern(); await warte(250); if (gen === S.gen) aufgabe(q, S.nr); return; }
  if (!S.patzer) { D.taktik[S.nr] = 1; D.serie++; D.besteSerie = Math.max(D.besteSerie, D.serie); if (D.serie % 10 === 0) { toast(`${D.serie} in Folge. Starke Serie!`); Konfetti(); } } speichern();
  coach({ tag: S.patzer ? 'Gelöst mit Hilfe' : 'Gelöst', farbe: 'gruen', text: `${satz} Motiv: ${THEMEN[a.m][0]}.` }); knoepfe([{ t: 'Nächste Aufgabe', eins: true, f: () => aufgabe(q, S.nr) }, { t: 'Übersicht', f: () => zeige('taktik') }]);
}
function sprintEnde(q) { if (q.ende) return; q.ende = true; uhrAus(); S.gen++; brett.aktiv = false; const neu = q.punkte > D.sprint; if (neu) { D.sprint = q.punkte; Konfetti(); Klang.sieg(); } speichern(); endeAuf(`<h2>${q.punkte} gelöst</h2><p>${neu ? 'Neuer Rekord!' : `Dein Rekord steht bei ${D.sprint}.`} ${q.fehler ? 'Die Fehler kannst du unter „Fehler wiederholen“ üben.' : ''}</p>`, [['Nochmal', () => { zeige('taktik'); $('#sprint').click(); }], ['Zur Übersicht', () => zeige('taktik')]]); }

/* ================= Statistik ================= */
function statBauen() {
  const b = D.partien.filter(p => p.punkte != null), c = x => b.filter(p => p.punkte === x).length, g = b.filter(p => p.genau != null).slice(0, 10), v = D.eloVerlauf, lo = Math.min(...v) - 30, hi = Math.max(...v) + 30, pt = v.map((e, i) => `${v.length > 1 ? 3 + i / (v.length - 1) * 94 : 50} ${96 - (e - lo) / (hi - lo) * 92}`);
  $('#s-stat').innerHTML = `<div class="titel"><div><h1>Statistik</h1><p>Spielstärke <b class="marker-t">${D.elo}</b>, Bestwert ${Math.max(...v)}</p></div></div>
    ${v.length > 1 ? `<div class="karte" style="padding:8px"><svg viewBox="0 0 100 100" preserveAspectRatio="none" style="width:100%;height:130px;display:block" role="img" aria-label="Verlauf der Spielstärke"><path d="M${pt.join(' L')}" fill="none" stroke="#4f6d9a" stroke-width="3" stroke-linejoin="round" stroke-linecap="round" vector-effect="non-scaling-stroke"/></svg></div>` : '<p class="leer">Spiele eine Wertungspartie, dann siehst du hier, wie sich deine Spielstärke entwickelt.</p>'}
    <div class="abschnitt"><h2>Gegen Computer</h2><span>${b.length === 1 ? 'Eine Partie' : `Letzte ${b.length} Partien`}</span></div><div class="zahlen"><div><b class="sieg">${c(1)}</b><span>Siege</span></div><div><b>${c(.5)}</b><span>Remis</span></div><div><b class="nied">${c(0)}</b><span>Niederlagen</span></div></div>
    <div class="abschnitt"><h2>Training</h2></div><div class="zahlen"><div><b>${Object.values(D.taktik).filter(x => x === 1).length}</b><span>Taktik gelöst</span></div><div><b>${Object.values(D.lektionen).filter(x => x === 2).length}</b><span>Eröffnungen</span></div><div><b>${g.length ? Math.round(g.reduce((s, p) => s + p.genau, 0) / g.length) + ' %' : '–'}</b><span>Genauigkeit</span></div></div>
    <p class="hinweis">Die Genauigkeit kommt aus deinen analysierten Partien. Die Spielstärke gilt nur in dieser App.</p><div class="abschnitt"><h2>Alle Partien</h2></div>${partienListe(30)}`;
  partienBinden($('#s-stat'));
}

/* ================= Android-Zurück ================= */
window.zurueckTaste = () => { if ($('#ende').classList.contains('an')) { if (!S.vorbei) $('#ende').classList.remove('an'); else { $('#ende').classList.remove('an'); } return true; } if ($('#blatt').classList.contains('an')) { blattZu(); return true; } if (schirm === 'brett') { zeige(vorher); return true; } if (schirm !== 'partie') { zeige('partie'); return true; } return false; };
document.addEventListener('visibilitychange', () => { if (document.hidden) { Stimme.stop(); if (S.art === 'spiel' && !S.vorbei) merken(); } });
zeige('partie');
window.__schach = { D, brett, R, T, Buch, Denker, spielStarten, analyseStarten, lektion, aufgabe, zeige, S: () => S };
})();
