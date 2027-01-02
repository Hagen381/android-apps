/* Schachbrett: Darstellung, Animationen, Eingabe per Tippen oder Ziehen. */
function brettBauen(R, { $, Klang, figSvg, figId, warte, zufall }) {
const { Stellung, WERT, farbeVon } = R;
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
  /* Pfeil wie mit dem Stift gezeichnet: leichte Kurve, Spitze aus zwei Strichen */
  pfeil(von, nach, farbe = '#d1432f') {
    const [x1, y1] = this.pos(von), [x2, y2] = this.pos(nach);
    const a = [x1 * 100 + 50, y1 * 100 + 50], b = [x2 * 100 + 50, y2 * 100 + 50], d = Math.hypot(b[0] - a[0], b[1] - a[1]);
    const ux = (b[0] - a[0]) / d, uy = (b[1] - a[1]) / d, bg = Math.min(26, d * .07);
    const s0 = [a[0] + ux * 26, a[1] + uy * 26], e = [b[0] - ux * 12, b[1] - uy * 12], m = [(a[0] + b[0]) / 2 - uy * bg, (a[1] + b[1]) / 2 + ux * bg];
    const w = Math.atan2(e[1] - m[1], e[0] - m[0]), k = q => `${e[0] - Math.cos(w + q) * 40} ${e[1] - Math.sin(w + q) * 40}`;
    this.strich(`M${s0[0]} ${s0[1]} Q${m[0]} ${m[1]} ${e[0]} ${e[1]}`, farbe, 13, 380, 0);
    this.strich(`M${k(.55)} L${e[0]} ${e[1]} L${k(-.5)}`, farbe, 13, 200, 340);
  }
  /* Kringel um ein Feld */
  kringel(sq, farbe = '#d1432f') {
    const [x, y] = this.pos(sq), cx = x * 100 + 50, cy = y * 100 + 50;
    let d = ''; for (let i = 0; i <= 27; i++) { const w = -2.2 + i / 24 * 6.283, rr = 43 + Math.sin(i * 1.7) * 1.6 + i * .14; d += `${i ? 'L' : 'M'}${(cx + Math.cos(w) * rr).toFixed(1)} ${(cy + Math.sin(w) * rr * .95).toFixed(1)} `; }
    this.strich(d, farbe, 7, 520, 0);
  }
  strich(d, farbe, dicke, dauer, delay) {
    const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    for (const [k, v] of Object.entries({ d, fill: 'none', stroke: farbe, 'stroke-width': dicke, 'stroke-linecap': 'round', 'stroke-linejoin': 'round', opacity: .88 })) p.setAttribute(k, v);
    this.pfeileEl.appendChild(p);
    const len = p.getTotalLength(); p.style.strokeDasharray = len;
    p.animate([{ strokeDashoffset: len }, { strokeDashoffset: 0 }], { duration: dauer, delay, easing: 'ease-out', fill: 'both' });
  }
  pfeileWeg() { this.pfeileEl.innerHTML = ''; }

  /* Zug animiert ausführen */
  async spiele(z, ohneTon) {
    this.beschaeftigt = true; const direkt = this.gezogen; this.gezogen = false;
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
    const jobs = [direkt ? this.landen(el, z.nach) : this.flug(el, z.von, z.nach, a === 'n')];
    if (turm) jobs.push(this.flug(turm, tv, tn, true, 120));
    if (opfer) jobs.push(warte(direkt ? 30 : dauer * .72).then(() => this.schlagEffekt(opfer, opferSq, z.geschlagen)));
    await Promise.all(jobs);
    if (!ohneTon) { if (this.s.imSchach()) Klang.schach(); else if (!opfer) Klang.zug(); }
    if (z.umwandlung) { el.innerHTML = figSvg(figId(z.umwandlung)); this.funken(z.nach, ['#f2b830', '#23262d', '#4f6d9a'], 24); Klang.gut(); }
    if (this.s.imSchach()) { const k = this.figEl.get(this.s.koenig(this.s.amZug)); if (k) { k.classList.remove('wackeln'); void k.offsetWidth; k.classList.add('wackeln'); } }
    this.markieren();
    this.beschaeftigt = false;
  }
  landen(el, nach) { const [x, y] = this.pos(nach); el.style.transform = this.T(x, y); return el.animate([{ transform: this.T(x, y, 1.15, -.1) }, { transform: this.T(x, y) }], { duration: 130, easing: 'ease-in' }).finished.catch(() => {}); }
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
    this.funken(sq, ['#23262d', '#23262d', '#d1432f', '#4f6d9a'], 8 + Math.round(wert / 70));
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
      const g = 5 + Math.random() * 9; f.style.width = f.style.height = g + 'px';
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
          this.gezogen = true;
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
  /* schnelles Umstellen ohne Flug, z. B. beim Blättern */
  springe(fen, letzter) { this.s = new Stellung(fen); this.wahl = null; this.hervor = []; this.gefahr = []; this.letzter = letzter || null; this.pfeileWeg(); this.figurenBauen(); this.markieren(); }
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
return Brett;
}
