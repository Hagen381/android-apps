/* Coach: deutsche Notation, Zugbewertung und Begründungen. Braucht regelnBauen(). */
function trainerBauen(R) {
  const { Stellung, WERT, feldName: F, farbeVon, gegner } = R;
  const MATT = 100000;
  const NAME = { k: 'König', q: 'Dame', r: 'Turm', b: 'Läufer', n: 'Springer', p: 'Bauer' };
  const KURZ = { k: 'K', q: 'D', r: 'T', b: 'L', n: 'S', p: '' };
  const art = p => p.toLowerCase();
  const w = a => a === 'q';
  const der = a => (w(a) ? 'die ' : 'der ') + NAME[a];
  const den = a => (w(a) ? 'die Dame' : a === 'n' ? 'den Springer' : a === 'p' ? 'den Bauern' : 'den ' + NAME[a]);
  const einen = a => (w(a) ? 'eine Dame' : a === 'p' ? 'einen Bauern' : 'einen ' + NAME[a]);
  const des = a => (w(a) ? 'der Dame' : a === 'p' ? 'des Bauern' : a === 'k' ? 'des Königs' : a === 'r' ? 'des Turms' : 'des ' + NAME[a] + 's');
  const gross = t => t.charAt(0).toUpperCase() + t.slice(1);

  /* ---------- Notation (K D T L S) ---------- */
  function notation(s, z) {
    let t;
    if (z.art === 'rochadeK') t = '0-0';
    else if (z.art === 'rochadeD') t = '0-0-0';
    else {
      const a = art(z.figur);
      if (a === 'p') t = (z.geschlagen ? F(z.von)[0] + 'x' : '') + F(z.nach) + (z.umwandlung ? KURZ[art(z.umwandlung)] : '');
      else {
        let zusatz = '';
        const andere = s.zuege().filter(o => o.figur === z.figur && o.nach === z.nach && o.von !== z.von);
        if (andere.length) {
          if (!andere.some(o => (o.von & 7) === (z.von & 7))) zusatz = F(z.von)[0];
          else if (!andere.some(o => (o.von >> 4) === (z.von >> 4))) zusatz = F(z.von)[1];
          else zusatz = F(z.von);
        }
        t = KURZ[a] + zusatz + (z.geschlagen ? 'x' : '') + F(z.nach);
      }
    }
    if (s.ziehen(z, true)) {
      if (s.imSchach()) t += s.zuege().length ? '+' : '#';
      s.zurueck(true);
    }
    return t;
  }
  const mitNr = (s, z) => s.zugNr + (s.amZug === 'w' ? '.' : '…') + notation(s, z);

  /* ---------- Bewertung ---------- */
  const gewinnchance = cp => 100 / (1 + Math.exp(-0.00368208 * Math.max(-1500, Math.min(1500, cp))));
  const mattIn = v => (Math.abs(v) > MATT - 200 ? Math.sign(v) * Math.ceil((MATT - Math.abs(v)) / 2) : null);
  const KLASSEN = {
    buch: { tag: 'Theorie', zeichen: '', farbe: 'blau' },
    stark: { tag: 'Starker Zug', zeichen: '!', farbe: 'gruen' },
    best: { tag: 'Bester Zug', zeichen: '', farbe: 'gruen' },
    gut: { tag: 'Guter Zug', zeichen: '', farbe: 'gruen' },
    ungenau: { tag: 'Ungenauigkeit', zeichen: '?!', farbe: 'gelb' },
    fehler: { tag: 'Fehler', zeichen: '?', farbe: 'rot' },
    patzer: { tag: 'Patzer', zeichen: '??', farbe: 'rot' }
  };
  /* liste = bewertete Züge VOR dem Zug (sortiert) */
  function urteil(s, z, liste) {
    const ich = liste.find(e => gleich(e.z, z)) || liste[liste.length - 1], b = liste[0];
    const verlust = Math.max(0, gewinnchance(b.w) - gewinnchance(ich.w));
    const mattVerpasst = mattIn(b.w) > 0 && !(mattIn(ich.w) > 0);
    let k;
    if (liste.length === 1) k = 'gut';
    else if (verlust < 1.5) {
      const zweit = liste.find(e => !gleich(e.z, z));
      const letzter = s.verlauf.length ? s.verlauf[s.verlauf.length - 1].z : null;
      const rueckschlag = letzter && letzter.geschlagen && letzter.nach === z.nach;
      k = gewinnchance(ich.w) - gewinnchance(zweit.w) > 18 && !rueckschlag && !s.imSchach() ? 'stark' : gleich(b.z, z) ? 'best' : 'gut';
    } else if (verlust < 8) k = 'gut';
    else if (verlust < 14) k = 'ungenau';
    else if (verlust < 24) k = 'fehler';
    else k = 'patzer';
    if (mattVerpasst && ['best', 'gut', 'stark'].includes(k)) k = ich.w > 500 ? 'ungenau' : 'fehler';
    return { k, verlust, wert: ich.w, bester: b.z, besterWert: b.w };
  }
  const gleich = (a, b) => a.von === b.von && a.nach === b.nach && (a.umwandlung || '') === (b.umwandlung || '');
  /* Genauigkeit einer Seite aus den einzelnen Verlusten (0–100) */
  const genauigkeit = verluste => verluste.length ? Math.max(0, Math.min(100, verluste.reduce((a, v) => a + (103.17 * Math.exp(-0.0435 * v) - 3.17), 0) / verluste.length)) : null;

  /* ---------- Motive ---------- */
  function haengend(s, farbe, minWert) {
    const out = [];
    for (let i = 0; i < 128; i++) {
      if (i & 0x88) { i += 7; continue; }
      const p = s.b[i]; if (!p || farbeVon(p) !== farbe || art(p) === 'k') continue;
      const v = WERT[art(p)]; if (v < (minWert || 100)) continue;
      const angr = s.angreifer(i, gegner(farbe)).filter(a => legalSchlag(s, a, i)); if (!angr.length) continue;
      const deck = s.angreifer(i, farbe), billig = Math.min(...angr.map(a => WERT[art(s.b[a])] || 10000));
      if (!deck.length || billig < v - 20) out.push({ feld: i, figur: p, wert: v });
    }
    return out.sort((a, b) => b.wert - a.wert);
  }
  function mitFarbe(s, f) { const k = new Stellung(s.fen()); if (k.amZug !== f) { k.amZug = f; k.ep = -1; } return k; }
  function legalSchlag(s, von, nach) { const k = mitFarbe(s, farbeVon(s.b[von])); return k.zuege().some(z => z.von === von && z.nach === nach); }
  /* Notation des Matts in einem Zug, falls es eins gibt */
  function mattAuf(s) { if (s.imSchach(gegner(s.amZug))) return null; for (const z of s.zuege()) { s.ziehen(z, true); const m = s.imSchach() && !s.zuege().length; s.zurueck(true); if (m) return notation(s, z); } return null; }
  /* Figuren, die vom Feld aus lohnend angegriffen werden */
  function ziele(s, feld) {
    const ich = farbeVon(s.b[feld]), v = WERT[art(s.b[feld])] || 10000, out = [];
    for (let i = 0; i < 128; i++) {
      if (i & 0x88) { i += 7; continue; }
      const p = s.b[i]; if (!p || farbeVon(p) === ich) continue;
      if (!s.angreifer(i, ich).includes(feld)) continue;
      const a = art(p);
      if (a === 'k' || WERT[a] > v + 20 || (a !== 'p' && !s.angreifer(i, gegner(ich)).length)) out.push({ feld: i, a });
    }
    return out.sort((x, y) => (y.a === 'k' ? 9999 : WERT[y.a]) - (x.a === 'k' ? 9999 : WERT[x.a]));
  }
  /* Fesselt die Figur auf "feld" etwas an König oder Dame? */
  function fesselung(s, feld) {
    const p = s.b[feld], a = art(p), ich = farbeVon(p);
    const richt = a === 'b' ? [-17, -15, 15, 17] : a === 'r' ? [-16, -1, 1, 16] : a === 'q' ? [-17, -16, -15, -1, 1, 15, 16, 17] : [];
    for (const d of richt) {
      let erst = null;
      for (let q = feld + d; !(q & 0x88); q += d) {
        const x = s.b[q]; if (!x) continue;
        if (farbeVon(x) === ich) break;
        if (erst === null) { if (art(x) === 'k' || art(x) === 'p') break; erst = q; }
        else { if (art(x) === 'k' || (art(x) === 'q' && WERT[art(s.b[erst])] < 900 && a !== 'q')) return { vorn: erst, hinten: q }; break; }
      }
    }
    return null;
  }

  /* Was leistet der Zug? Ein Satz, der mit der Notation beginnt. */
  function warumGut(s, z) {
    const n = notation(s, z), ich = s.amZug, a = art(z.figur), vorher = haengend(s, ich);
    const nach = new Stellung(s.fen()); nach.ziehen(z);
    const sicher = !haengend(nach, ich).some(h => h.feld === z.nach);
    if (n.endsWith('#')) return `${n} setzt matt.`;
    if (z.art === 'rochadeK' || z.art === 'rochadeD') return `${n} bringt den König in Sicherheit und den Turm ins Spiel.`;
    if (z.umwandlung) return `${n} verwandelt den Bauern in ${einen(art(z.umwandlung))}.`;
    const zl = ziele(nach, z.nach);
    const gabel = sicher && zl.length >= 2 ? `greift ${den(zl[0].a)} auf ${F(zl[0].feld)} und ${den(zl[1].a)} auf ${F(zl[1].feld)} gleichzeitig an, eine Gabel` : '';
    if (z.geschlagen) {
      const g = art(z.geschlagen);
      if (!s.angreifer(z.nach, gegner(ich)).length) return `${n} schlägt ${den(g)} auf ${F(z.nach)}, der nicht gedeckt ist${gabel ? ', und ' + gabel : ''}.`.replace('Dame auf ' + F(z.nach) + ', der', 'Dame auf ' + F(z.nach) + ', die');
      if (WERT[g] > WERT[a] + 20) return `${n} gewinnt Material: ${gross(der(g))} ist mehr wert als ${der(a)}.`;
      if (gabel) return `${n} ${gabel}.`;
      if (nach.imSchach()) return `${n} schlägt mit Schach. Der Gegner muss sofort reagieren.`;
      if (Math.abs(WERT[g] - WERT[a]) <= 20) return `${n} tauscht ${den(a)} gegen ${den(g)} ab.`;
      return `${n} gibt Material und öffnet die Stellung. Die Folgezüge rechtfertigen das Opfer.`;
    }
    const mv = mattAuf(mitFarbe(s, gegner(ich)));
    if (mv && !mattAuf(nach)) return `${n} verhindert das Matt durch ${mv}.`;
    if (gabel) return `${n} ${gabel}.`;
    const k = nach.koenig(nach.amZug), schachgeber = nach.imSchach() ? nach.angreifer(k, ich) : [];
    if (schachgeber.some(q => q !== z.nach)) return `${n} ist ein Abzugsschach: Der Zug öffnet die Linie für ${den(art(nach.b[schachgeber.find(q => q !== z.nach)]))}.`;
    const fs = sicher && fesselung(nach, z.nach);
    if (fs) return `${n} fesselt ${den(art(nach.b[fs.vorn]))} auf ${F(fs.vorn)}. Dahinter steht ${der(art(nach.b[fs.hinten]))}.`;
    const nachher = haengend(nach, ich);
    const rette = vorher.find(h => h.feld === z.von);
    if (rette && sicher) return `${n} bringt ${den(a)} aus dem Angriff in Sicherheit.`;
    if (nach.imSchach()) return `${n} gibt Schach und zwingt den Gegner zu einer Antwort.`;
    const droht = sicher && mattAuf(mitFarbe(nach, ich));
    if (droht) return `${n} droht sofort Matt durch ${droht}.`;
    const deckt = vorher.find(h => h.feld !== z.von && !nachher.some(x => x.feld === h.feld));
    if (deckt) return `${n} schützt ${den(art(deckt.figur))} auf ${F(deckt.feld)}.`;
    if (sicher && zl.length) return `${n} greift ${den(zl[0].a)} auf ${F(zl[0].feld)} an.`;
    const grund = ich === 'w' ? 0 : 7, feld = F(z.nach);
    if (s.zugNr <= 14) {
      if ((a === 'n' || a === 'b') && (z.von >> 4) === grund) return `${n} entwickelt ${den(a)} auf ein aktives Feld.`;
      if (a === 'p' && ['d4', 'e4', 'd5', 'e5'].includes(feld)) return `${n} beansprucht das Zentrum und macht Platz für die Figuren.`;
    }
    if (a === 'r') {
      let offen = true; for (let r = 0; r < 8; r++) { const x = nach.b[r * 16 + (z.nach & 7)]; if (x && art(x) === 'p' && farbeVon(x) === ich) offen = false; }
      if (offen) return `${n} stellt den Turm auf eine Linie ohne eigene Bauern.`;
    }
    if (a === 'p' && (ich === 'w' ? (z.nach >> 4) >= 5 : (z.nach >> 4) <= 2)) return `${n} bringt den Bauern der Umwandlung näher.`;
    if (a === 'k' && s.material('w') + s.material('b') < 2600) return `${n} aktiviert den König. Im Endspiel ist er eine starke Figur.`;
    return `${n} verbessert die Stellung ${des(a)}.`;
  }

  /* Was geht nach dem Zug schief? antwort = beste Antwort des Gegners (Stellung "nach" vor der Antwort) */
  function warumSchlecht(s, z, u, nach, antworten) {
    const mb = mattIn(u.besterWert);
    if (mb > 0 && !(mattIn(u.wert) > 0)) return `Hier gab es Matt in ${mb}, beginnend mit ${notation(s, u.bester)}.`;
    if (!antworten || !antworten.length) return '';
    const r = antworten[0], m = mattIn(r.w), rn = notation(nach, r.z);
    if (m > 0) return m === 1 ? `Danach setzt ${rn} sofort matt.` : `Danach kann der Gegner mit ${rn} ein Matt in ${m} erzwingen.`;
    if (r.z.geschlagen) {
      const g = art(r.z.geschlagen), frei = !nach.angreifer(r.z.nach, farbeVon(z.figur)).length;
      if (frei) return `Danach kostet ${rn} ${den(g)}, denn ${F(r.z.nach)} ist nicht gedeckt.`;
    }
    return 'Danach ist die Antwort stark: ' + warumGut(nach, r.z);
  }

  /* Ergebnis für die Sprechblase */
  function kommentar(s, z, liste, nach, antworten, theorie) {
    const u = urteil(s, z, liste), n = notation(s, z), kl = Object.assign({}, KLASSEN[u.k]);
    let text;
    const schlecht = ['ungenau', 'fehler', 'patzer'].includes(u.k);
    if (theorie && u.verlust < 12) { u.k = 'buch'; Object.assign(kl, KLASSEN.buch); text = theorie === "Eröffnung" ? `${n} steht im Eröffnungsbuch.` : `${n} gehört zur Theorie: ${theorie}.`; }
    else if (schlecht) {
      const besser = gleich(u.bester, z) ? '' : ` Besser war ${warumGut(s, u.bester)}`.replace(/ war (\S+) (setzt|bringt|droht|verhindert|verwandelt|greift|schlägt|gewinnt|tauscht|gibt|ist|fesselt|schützt|entwickelt|beansprucht|stellt|aktiviert|verbessert)/, ' war $1: Das $2');
      text = (warumSchlecht(s, z, u, nach, antworten) + besser).trim();
    } else if (u.k === 'stark') text = `${warumGut(s, z)} Jeder andere Zug wäre deutlich schwächer.`;
    else text = warumGut(s, z);
    return Object.assign(u, { schlecht: schlecht && u.k !== 'buch', tag: kl.tag, zeichen: kl.zeichen, farbe: kl.farbe, text, n });
  }

  const wertText = weiss => { const m = mattIn(weiss); if (m !== null) return (m < 0 ? '−' : '') + 'M' + Math.abs(m); const v = weiss / 100; return (v > 0.04 ? '+' : v < -0.04 ? '−' : '') + Math.abs(v).toFixed(1).replace('.', ','); };

  return { notation, mitNr, urteil, kommentar, warumGut, haengend, gewinnchance, genauigkeit, mattIn, wertText, KLASSEN, NAME, gleich };
}
