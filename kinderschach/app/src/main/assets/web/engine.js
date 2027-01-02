/* Computergegner: Alpha-Beta mit Ruhesuche. Läuft im Web-Worker oder direkt.
   Braucht regelnBauen(). */
function engineBauen(R) {
  const { Stellung, WERT, farbeVon } = R;
  // Figurentabellen aus Sicht von Weiß, Index = Reihe*8+Linie, Reihe 0 = "1"
  const T = {
    p: [0,0,0,0,0,0,0,0, 5,10,10,-20,-20,10,10,5, 5,-5,-10,0,0,-10,-5,5, 0,0,0,20,20,0,0,0, 5,5,10,25,25,10,5,5, 10,10,20,30,30,20,10,10, 50,50,50,50,50,50,50,50, 0,0,0,0,0,0,0,0],
    n: [-50,-40,-30,-30,-30,-30,-40,-50, -40,-20,0,5,5,0,-20,-40, -30,5,10,15,15,10,5,-30, -30,0,15,20,20,15,0,-30, -30,5,15,20,20,15,5,-30, -30,0,10,15,15,10,0,-30, -40,-20,0,0,0,0,-20,-40, -50,-40,-30,-30,-30,-30,-40,-50],
    b: [-20,-10,-10,-10,-10,-10,-10,-20, -10,5,0,0,0,0,5,-10, -10,10,10,10,10,10,10,-10, -10,0,10,10,10,10,0,-10, -10,5,5,10,10,5,5,-10, -10,0,5,10,10,5,0,-10, -10,0,0,0,0,0,0,-10, -20,-10,-10,-10,-10,-10,-10,-20],
    r: [0,0,0,5,5,0,0,0, -5,0,0,0,0,0,0,-5, -5,0,0,0,0,0,0,-5, -5,0,0,0,0,0,0,-5, -5,0,0,0,0,0,0,-5, -5,0,0,0,0,0,0,-5, 5,10,10,10,10,10,10,5, 0,0,0,0,0,0,0,0],
    q: [-20,-10,-10,-5,-5,-10,-10,-20, -10,0,5,0,0,0,0,-10, -10,5,5,5,5,5,0,-10, 0,0,5,5,5,5,0,-5, -5,0,5,5,5,5,0,-5, -10,0,5,5,5,5,0,-10, -10,0,0,0,0,0,0,-10, -20,-10,-10,-5,-5,-10,-10,-20],
    k: [20,30,10,0,0,10,30,20, 20,20,0,0,0,0,20,20, -10,-20,-20,-20,-20,-20,-20,-10, -20,-30,-30,-40,-40,-30,-30,-20, -30,-40,-40,-50,-50,-40,-40,-30, -30,-40,-40,-50,-50,-40,-40,-30, -30,-40,-40,-50,-50,-40,-40,-30, -30,-40,-40,-50,-50,-40,-40,-30],
    ke: [-50,-30,-30,-30,-30,-30,-30,-50, -30,-30,0,0,0,0,-30,-30, -30,-10,20,30,30,20,-10,-30, -30,-10,30,40,40,30,-10,-30, -30,-10,30,40,40,30,-10,-30, -30,-10,20,30,30,20,-10,-30, -30,-20,-10,0,0,-10,-20,-30, -50,-40,-30,-20,-20,-30,-40,-50]
  };
  const MATT = 100000;

  /* Bewertung aus Sicht von Weiß */
  function bewertenWeiss(s) {
    let sc = 0, dameW = 0, dameS = 0, leicht = 0;
    for (let i = 0; i < 128; i++) {
      if (i & 0x88) { i += 7; continue; }
      const p = s.b[i]; if (!p) continue;
      const a = p.toLowerCase(); if (a === 'q') { if (p === 'Q') dameW = 1; else dameS = 1; }
      if (a === 'n' || a === 'b' || a === 'r') leicht++;
    }
    const endspiel = (!dameW && !dameS) || leicht <= 2;
    for (let i = 0; i < 128; i++) {
      if (i & 0x88) { i += 7; continue; }
      const p = s.b[i]; if (!p) continue;
      const a = p.toLowerCase(), r = i >> 4, l = i & 7;
      const tab = a === 'k' && endspiel ? T.ke : T[a];
      if (p === p.toUpperCase()) sc += WERT[a] + tab[r * 8 + l];
      else sc -= WERT[a] + tab[(7 - r) * 8 + l];
    }
    return sc;
  }
  const bewerten = s => (s.amZug === 'w' ? 1 : -1) * bewertenWeiss(s);

  function ordnen(zuege) {
    for (const z of zuege) z.o = (z.geschlagen ? 10 * WERT[z.geschlagen.toLowerCase()] - WERT[z.figur.toLowerCase()] / 10 + 1000 : 0) + (z.umwandlung ? 800 : 0);
    zuege.sort((a, b) => b.o - a.o);
    return zuege;
  }

  let knoten = 0, stopZeit = 0, abgebrochen = false;

  function ruhe(s, alpha, beta, tiefe) {
    knoten++;
    const stand = bewerten(s);
    if (stand >= beta) return beta;
    if (alpha < stand) alpha = stand;
    if (tiefe > 6) return alpha;
    for (const z of ordnen(s.pseudoZuege(true))) {
      if (!s.ziehen(z, true)) continue;
      const w = -ruhe(s, -beta, -alpha, tiefe + 1);
      s.zurueck(true);
      if (w >= beta) return beta;
      if (w > alpha) alpha = w;
    }
    return alpha;
  }

  function suche(s, tiefe, alpha, beta, ply) {
    if ((++knoten & 1023) === 0 && stopZeit && Date.now() > stopZeit) abgebrochen = true;
    if (abgebrochen) return 0;
    if (tiefe <= 0) return ruhe(s, alpha, beta, 0);
    let legal = 0;
    for (const z of ordnen(s.pseudoZuege())) {
      if (!s.ziehen(z, true)) continue;
      legal++;
      const w = -suche(s, tiefe - 1, -beta, -alpha, ply + 1);
      s.zurueck(true);
      if (w >= beta) return beta;
      if (w > alpha) alpha = w;
    }
    if (!legal) return s.imSchach() ? -MATT + ply : 0;
    return alpha;
  }

  /* Bewertet alle Züge der Wurzel (für Stufen mit Zufall und für Tipps) */
  function wurzel(s, tiefe, zeitMs) {
    const zuege = ordnen(s.zuege());
    stopZeit = zeitMs ? Date.now() + zeitMs : 0;
    let ergebnis = zuege.map(z => ({ z, w: 0 }));
    for (let t = 1; t <= tiefe; t++) {
      abgebrochen = false;
      const neu = [];
      for (const e of ergebnis) {
        s.ziehen(e.z, true);
        const w = -suche(s, t - 1, -MATT, MATT, 1);
        s.zurueck(true);
        if (abgebrochen) break;
        neu.push({ z: e.z, w });
      }
      if (abgebrochen && t > 1) break;
      if (neu.length === ergebnis.length) ergebnis = neu.sort((a, b) => b.w - a.w);
      if (abgebrochen) break;
    }
    stopZeit = 0;
    return ergebnis;
  }

  /* Stufen 1–8: Tiefe, Rauschen (Centipawn) und Patzer-Chance */
  const STUFEN = [
    null,
    { tiefe: 1, rauschen: 450, patzer: 0.45 },
    { tiefe: 1, rauschen: 220, patzer: 0.25 },
    { tiefe: 2, rauschen: 140, patzer: 0.15 },
    { tiefe: 2, rauschen: 70, patzer: 0.08 },
    { tiefe: 3, rauschen: 45, patzer: 0.05 },
    { tiefe: 3, rauschen: 20, patzer: 0.02 },
    { tiefe: 4, rauschen: 8, patzer: 0 },
    { tiefe: 5, rauschen: 0, patzer: 0 }
  ];

  function computerZug(fen, stufe) {
    const s = new Stellung(fen), st = STUFEN[stufe] || STUFEN[3];
    const alle = s.zuege();
    if (!alle.length) return null;
    if (Math.random() < st.patzer) {
      // Patzer, aber keinen Matt-in-1 verschenken wäre zu hart – einfach zufällig
      return alle[Math.floor(Math.random() * alle.length)];
    }
    const liste = wurzel(s, st.tiefe, 1800);
    // sofortiges Matt nie auslassen ab Stufe 3
    if (stufe >= 3 && liste[0].w > MATT - 100) return liste[0].z;
    let best = null, bw = -Infinity;
    for (const e of liste) {
      const w = e.w + (Math.random() * 2 - 1) * st.rauschen;
      if (w > bw) { bw = w; best = e.z; }
    }
    return best;
  }

  function besteZuege(fen, tiefe, zeitMs) {
    const s = new Stellung(fen);
    return wurzel(s, tiefe || 3, zeitMs || 1500).map(e => ({ z: e.z, w: e.w }));
  }

  return { computerZug, besteZuege, bewertenWeiss, ruhe: (s) => ruhe(s, -MATT, MATT, 0), MATT, STUFEN };
}

/* Im Worker: Nachrichten beantworten */
if (typeof self !== 'undefined' && typeof window === 'undefined' && typeof importScripts === 'function') {
  let E = null;
  self.onmessage = e => {
    const m = e.data;
    if (!E) E = engineBauen(regelnBauen());
    if (m.art === 'zug') self.postMessage({ id: m.id, zug: E.computerZug(m.fen, m.stufe) });
    else if (m.art === 'beste') self.postMessage({ id: m.id, liste: E.besteZuege(m.fen, m.tiefe, m.zeit).slice(0, 8) });
  };
}
