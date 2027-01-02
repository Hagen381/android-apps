/* Schachregeln: Stellung, Zuggenerator, Schach, Matt, Patt, Remis.
   Brett im 0x88-Format: Feld = Reihe * 16 + Linie, Reihe 0 = Reihe "1".
   Als Funktion verpackt, damit derselbe Code auch im Web-Worker läuft. */
function regelnBauen() {
  const START = 'rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1';
  const SPRINGER = [-33, -31, -18, -14, 14, 18, 31, 33];
  const LAEUFER = [-17, -15, 15, 17];
  const TURM = [-16, -1, 1, 16];
  const KOENIG = [-17, -16, -15, -1, 1, 15, 16, 17];
  const WERT = { p: 100, n: 320, b: 330, r: 500, q: 900, k: 0 };

  const feldName = i => 'abcdefgh'[i & 7] + ((i >> 4) + 1);
  const feldIndex = n => (n.charCodeAt(1) - 49) * 16 + (n.charCodeAt(0) - 97);
  const farbeVon = p => (p === p.toUpperCase() ? 'w' : 'b');
  const gegner = f => (f === 'w' ? 'b' : 'w');

  class Stellung {
    constructor(fen) { this.laden(fen || START); }

    laden(fen) {
      const t = fen.trim().split(/\s+/);
      this.b = new Array(128).fill(null);
      let r = 7, l = 0;
      for (const ch of t[0]) {
        if (ch === '/') { r--; l = 0; }
        else if (/\d/.test(ch)) l += +ch;
        else { this.b[r * 16 + l] = ch; l++; }
      }
      this.amZug = t[1] || 'w';
      this.rochade = t[2] && t[2] !== '-' ? t[2] : '';
      this.ep = t[3] && t[3] !== '-' ? feldIndex(t[3]) : -1;
      this.halbzuege = +(t[4] || 0);
      this.zugNr = +(t[5] || 1);
      this.verlauf = [];
      this.wdh = new Map();
      this.wdhZaehlen(1);
    }

    kopie() { const s = new Stellung(this.fen()); return s; }

    fen() {
      let out = '';
      for (let r = 7; r >= 0; r--) {
        let leer = 0;
        for (let l = 0; l < 8; l++) {
          const p = this.b[r * 16 + l];
          if (!p) leer++;
          else { if (leer) { out += leer; leer = 0; } out += p; }
        }
        if (leer) out += leer;
        if (r) out += '/';
      }
      return out + ' ' + this.amZug + ' ' + (this.rochade || '-') + ' ' + (this.ep >= 0 ? feldName(this.ep) : '-') + ' ' + this.halbzuege + ' ' + this.zugNr;
    }
    schluessel() { return this.fen().split(' ').slice(0, 4).join(' '); }
    wdhZaehlen(d) { const k = this.schluessel(); this.wdh.set(k, (this.wdh.get(k) || 0) + d); }

    figur(n) { return this.b[typeof n === 'string' ? feldIndex(n) : n]; }

    koenig(f) {
      const k = f === 'w' ? 'K' : 'k';
      for (let i = 0; i < 128; i++) if (!(i & 0x88) && this.b[i] === k) return i;
      return -1;
    }

    /* Wird Feld sq von Farbe "von" angegriffen? */
    angegriffen(sq, von) {
      const b = this.b;
      if (von === 'w') {
        if (!((sq - 15) & 0x88) && b[sq - 15] === 'P') return true;
        if (!((sq - 17) & 0x88) && b[sq - 17] === 'P') return true;
      } else {
        if (!((sq + 15) & 0x88) && b[sq + 15] === 'p') return true;
        if (!((sq + 17) & 0x88) && b[sq + 17] === 'p') return true;
      }
      const N = von === 'w' ? 'N' : 'n', K = von === 'w' ? 'K' : 'k';
      const B = von === 'w' ? 'B' : 'b', R = von === 'w' ? 'R' : 'r', Q = von === 'w' ? 'Q' : 'q';
      for (const d of SPRINGER) { const s = sq + d; if (!(s & 0x88) && b[s] === N) return true; }
      for (const d of KOENIG) { const s = sq + d; if (!(s & 0x88) && b[s] === K) return true; }
      for (const d of LAEUFER) {
        let s = sq + d;
        while (!(s & 0x88)) { const p = b[s]; if (p) { if (p === B || p === Q) return true; break; } s += d; }
      }
      for (const d of TURM) {
        let s = sq + d;
        while (!(s & 0x88)) { const p = b[s]; if (p) { if (p === R || p === Q) return true; break; } s += d; }
      }
      return false;
    }

    /* Alle Felder, von denen aus Farbe "von" das Feld sq angreift */
    angreifer(sq, von) {
      const b = this.b, out = [];
      const pruef = (s, arten) => { if (!(s & 0x88) && b[s] && farbeVon(b[s]) === von && arten.includes(b[s].toLowerCase())) out.push(s); };
      if (von === 'w') { pruef(sq - 15, 'p'); pruef(sq - 17, 'p'); } else { pruef(sq + 15, 'p'); pruef(sq + 17, 'p'); }
      for (const d of SPRINGER) pruef(sq + d, 'n');
      for (const d of KOENIG) pruef(sq + d, 'k');
      for (const [richt, arten] of [[LAEUFER, 'bq'], [TURM, 'rq']]) {
        for (const d of richt) {
          let s = sq + d;
          while (!(s & 0x88)) { if (b[s]) { pruef(s, arten); break; } s += d; }
        }
      }
      return out;
    }

    imSchach(f) { f = f || this.amZug; const k = this.koenig(f); return k >= 0 && this.angegriffen(k, gegner(f)); }

    pseudoZuege(nurSchlag) {
      const b = this.b, f = this.amZug, out = [];
      const vor = f === 'w' ? 16 : -16, startR = f === 'w' ? 1 : 6, letzteR = f === 'w' ? 7 : 0;
      const add = (von, nach, art, geschlagen) => {
        const p = b[von];
        if (p.toLowerCase() === 'p' && (nach >> 4) === letzteR) {
          for (const u of 'qrbn') out.push({ von, nach, figur: p, geschlagen, umwandlung: f === 'w' ? u.toUpperCase() : u, art });
        } else out.push({ von, nach, figur: p, geschlagen, art });
      };
      for (let i = 0; i < 128; i++) {
        if (i & 0x88) { i += 7; continue; }
        const p = b[i];
        if (!p || farbeVon(p) !== f) continue;
        const a = p.toLowerCase();
        if (a === 'p') {
          const e = i + vor;
          if (!nurSchlag && !(e & 0x88) && !b[e]) {
            add(i, e, 'normal', null);
            if ((i >> 4) === startR && !b[e + vor]) add(i, e + vor, 'doppel', null);
          } else if (nurSchlag && !(e & 0x88) && !b[e] && (e >> 4) === letzteR) add(i, e, 'normal', null);
          for (const s of [e - 1, e + 1]) {
            if (s & 0x88) continue;
            if (b[s] && farbeVon(b[s]) !== f) add(i, s, 'normal', b[s]);
            else if (s === this.ep) add(i, s, 'ep', f === 'w' ? 'p' : 'P');
          }
        } else if (a === 'n' || a === 'k') {
          for (const d of a === 'n' ? SPRINGER : KOENIG) {
            const s = i + d;
            if (s & 0x88) continue;
            if (!b[s]) { if (!nurSchlag) add(i, s, 'normal', null); }
            else if (farbeVon(b[s]) !== f) add(i, s, 'normal', b[s]);
          }
          if (a === 'k' && !nurSchlag) this.rochadeZuege(i, out);
        } else {
          const richt = a === 'b' ? LAEUFER : a === 'r' ? TURM : KOENIG;
          for (const d of richt) {
            let s = i + d;
            while (!(s & 0x88)) {
              if (!b[s]) { if (!nurSchlag) add(i, s, 'normal', null); }
              else { if (farbeVon(b[s]) !== f) add(i, s, 'normal', b[s]); break; }
              s += d;
            }
          }
        }
      }
      return out;
    }

    rochadeZuege(k, out) {
      const f = this.amZug, b = this.b, g = gegner(f);
      if (f === 'w' && k === 4) {
        if (this.rochade.includes('K') && b[7] === 'R' && !b[5] && !b[6] && !this.angegriffen(4, g) && !this.angegriffen(5, g) && !this.angegriffen(6, g))
          out.push({ von: 4, nach: 6, figur: 'K', geschlagen: null, art: 'rochadeK' });
        if (this.rochade.includes('Q') && b[0] === 'R' && !b[3] && !b[2] && !b[1] && !this.angegriffen(4, g) && !this.angegriffen(3, g) && !this.angegriffen(2, g))
          out.push({ von: 4, nach: 2, figur: 'K', geschlagen: null, art: 'rochadeD' });
      } else if (f === 'b' && k === 116) {
        if (this.rochade.includes('k') && b[119] === 'r' && !b[117] && !b[118] && !this.angegriffen(116, g) && !this.angegriffen(117, g) && !this.angegriffen(118, g))
          out.push({ von: 116, nach: 118, figur: 'k', geschlagen: null, art: 'rochadeK' });
        if (this.rochade.includes('q') && b[112] === 'r' && !b[115] && !b[114] && !b[113] && !this.angegriffen(116, g) && !this.angegriffen(115, g) && !this.angegriffen(114, g))
          out.push({ von: 116, nach: 114, figur: 'k', geschlagen: null, art: 'rochadeD' });
      }
    }

    /* Zug ausführen. Gibt false zurück (und macht ihn rückgängig), wenn der eigene König danach im Schach stünde. */
    ziehen(z, ohneWdh) {
      const b = this.b, f = this.amZug;
      const rueck = { z, rochade: this.rochade, ep: this.ep, halbzuege: this.halbzuege, zugNr: this.zugNr };
      this.verlauf.push(rueck);
      b[z.nach] = z.umwandlung || b[z.von];
      b[z.von] = null;
      if (z.art === 'ep') b[z.nach + (f === 'w' ? -16 : 16)] = null;
      else if (z.art === 'rochadeK') { b[z.von + 1] = b[z.von + 3]; b[z.von + 3] = null; }
      else if (z.art === 'rochadeD') { b[z.von - 1] = b[z.von - 4]; b[z.von - 4] = null; }
      // Rochaderechte
      if (this.rochade) {
        const weg = s => {
          if (s === 4) this.rochade = this.rochade.replace(/[KQ]/g, '');
          else if (s === 116) this.rochade = this.rochade.replace(/[kq]/g, '');
          else if (s === 7) this.rochade = this.rochade.replace('K', '');
          else if (s === 0) this.rochade = this.rochade.replace('Q', '');
          else if (s === 119) this.rochade = this.rochade.replace('k', '');
          else if (s === 112) this.rochade = this.rochade.replace('q', '');
        };
        weg(z.von); weg(z.nach);
      }
      this.ep = z.art === 'doppel' ? (z.von + z.nach) / 2 : -1;
      this.halbzuege = (z.geschlagen || z.figur.toLowerCase() === 'p') ? 0 : this.halbzuege + 1;
      if (f === 'b') this.zugNr++;
      this.amZug = gegner(f);
      if (this.imSchach(f)) { this.zurueck(true); return false; }
      rueck.wdh = !ohneWdh;
      if (!ohneWdh) this.wdhZaehlen(1);
      return true;
    }

    zurueck(ohneWdh) {
      const r = this.verlauf.pop();
      if (!r) return null;
      if (r.wdh && !ohneWdh) this.wdhZaehlen(-1);
      const z = r.z, b = this.b;
      this.amZug = farbeVon(z.figur);
      b[z.von] = z.figur;
      b[z.nach] = z.art === 'ep' ? null : z.geschlagen;
      if (z.art === 'ep') b[z.nach + (this.amZug === 'w' ? -16 : 16)] = z.geschlagen;
      else if (z.art === 'rochadeK') { b[z.von + 3] = b[z.von + 1]; b[z.von + 1] = null; }
      else if (z.art === 'rochadeD') { b[z.von - 4] = b[z.von - 1]; b[z.von - 1] = null; }
      this.rochade = r.rochade; this.ep = r.ep; this.halbzuege = r.halbzuege; this.zugNr = r.zugNr;
      return z;
    }

    zuege() {
      const out = [];
      for (const z of this.pseudoZuege()) if (this.ziehen(z, true)) { this.zurueck(true); out.push(z); }
      return out;
    }

    zuegeVon(feld) { return this.zuege().filter(z => z.von === feld); }

    /* Findet den legalen Zug von -> nach (bei Umwandlung standardmäßig Dame) */
    finde(von, nach, umw) {
      const alle = this.zuege().filter(z => z.von === von && z.nach === nach);
      if (!alle.length) return null;
      if (alle.length > 1) return alle.find(z => z.umwandlung && z.umwandlung.toLowerCase() === (umw || 'q')) || alle[0];
      return alle[0];
    }

    zuWenigMaterial() {
      const fig = [];
      for (let i = 0; i < 128; i++) if (!(i & 0x88) && this.b[i] && this.b[i].toLowerCase() !== 'k') fig.push([this.b[i].toLowerCase(), ((i >> 4) + (i & 7)) % 2]);
      if (fig.length === 0) return true;
      if (fig.length === 1 && (fig[0][0] === 'n' || fig[0][0] === 'b')) return true;
      if (fig.length === 2 && fig[0][0] === 'b' && fig[1][0] === 'b' && fig[0][1] === fig[1][1]) return true;
      return false;
    }

    /* 'laeuft', 'matt', 'patt', 'material', 'fuenfzig', 'wiederholung' */
    status() {
      const zuege = this.zuege();
      if (!zuege.length) return this.imSchach() ? 'matt' : 'patt';
      if (this.zuWenigMaterial()) return 'material';
      if (this.halbzuege >= 100) return 'fuenfzig';
      if ((this.wdh.get(this.schluessel()) || 0) >= 3) return 'wiederholung';
      return 'laeuft';
    }

    material(f) {
      let s = 0;
      for (let i = 0; i < 128; i++) if (!(i & 0x88) && this.b[i] && farbeVon(this.b[i]) === f) s += WERT[this.b[i].toLowerCase()];
      return s;
    }
  }

  return { Stellung, START, WERT, feldName, feldIndex, farbeVon, gegner };
}
