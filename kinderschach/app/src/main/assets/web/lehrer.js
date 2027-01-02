/* Minuam, der Lehrer: Tipps, Warnungen, Eröffnungslektionen und Aufgaben.
   Braucht regelnBauen(). Texte für Kinder von 6 bis 8 Jahren. */
function lehrerBauen(R) {
  const { Stellung, WERT, feldName, feldIndex, farbeVon, gegner } = R;

  const NAME = { k: 'König', q: 'Dame', r: 'Turm', b: 'Läufer', n: 'Springer', p: 'Bauer' };
  const weiblich = a => a === 'q';
  const dein = a => (weiblich(a) ? 'deine ' : 'dein ') + NAME[a];
  const deinen = a => (weiblich(a) ? 'deine ' : 'deinen ') + NAME[a];
  const den = a => (weiblich(a) ? 'die ' : 'den ') + NAME[a];
  const art = p => p.toLowerCase();
  const F = i => feldName(i);

  /* Figuren von "farbe", die geschlagen werden können, ohne dass es sich für den Gegner nicht lohnt */
  function haengend(s, farbe, minWert) {
    const out = [];
    for (let i = 0; i < 128; i++) {
      if (i & 0x88) { i += 7; continue; }
      const p = s.b[i];
      if (!p || farbeVon(p) !== farbe || art(p) === 'k') continue;
      const w = WERT[art(p)];
      if (w < (minWert || 100)) continue;
      const angr = s.angreifer(i, gegner(farbe));
      if (!angr.length) continue;
      const vert = s.angreifer(i, farbe);
      const billigster = Math.min(...angr.map(a => WERT[art(s.b[a])] || 0));
      if (!vert.length || billigster < w) out.push({ feld: i, figur: p, wert: w, angreifer: angr });
    }
    return out.sort((a, b) => b.wert - a.wert);
  }

  /* Matt in einem Zug für die Seite am Zug? */
  function mattZug(s) {
    for (const z of s.zuege()) {
      s.ziehen(z, true);
      const matt = !s.zuege().length && s.imSchach();
      s.zurueck(true);
      if (matt) return z;
    }
    return null;
  }

  function angegriffeneZiele(s, feld, farbe) {
    // welche gegnerischen Figuren greift die Figur auf "feld" an?
    const p = s.b[feld], out = [];
    const kopie = new Stellung(s.fen());
    kopie.amZug = farbe;
    kopie.ep = -1;
    for (const z of kopie.pseudoZuege()) if (z.von === feld && z.geschlagen && art(z.geschlagen) !== 'p') out.push({ feld: z.nach, figur: z.geschlagen });
    return out;
  }

  const entwickelt = (s, farbe) => {
    const grund = farbe === 'w' ? 0 : 7, fig = farbe === 'w' ? ['N', 'B'] : ['n', 'b'];
    let rest = 0;
    for (const l of [1, 2, 5, 6]) if (fig.includes(s.b[grund * 16 + l])) rest++;
    return rest;
  };
  const hatRochiert = (s, farbe) => {
    const k = s.koenig(farbe);
    return k === (farbe === 'w' ? 6 : 118) || k === (farbe === 'w' ? 2 : 114);
  };

  /* Erklärung für einen empfohlenen Zug. Gibt {kurz, lang} zurück. */
  function erklaeren(s, z) {
    const ich = s.amZug, a = art(z.figur), vorher = haengend(s, ich);
    const nach = s.kopie();
    nach.ziehen(z);
    const zielName = F(z.nach);
    if (!nach.zuege().length && nach.imSchach())
      return { kurz: `Schachmatt! Zieh ${deinen(a)} nach ${zielName}.`, lang: `Nach diesem Zug kann der gegnerische König nirgendwo mehr hin. Er wird angegriffen und kann sich nicht retten. Das ist Schachmatt und du hast gewonnen!` };
    if (z.art === 'rochadeK' || z.art === 'rochadeD')
      return { kurz: 'Mach eine Rochade! 🏰', lang: 'Bei der Rochade springt der König zwei Felder zur Seite und der Turm hüpft über ihn. So steht der König sicher hinter seinen Bauern und der Turm kommt ins Spiel. Regel 3: König in Sicherheit!' };
    if (z.geschlagen) {
      const g = art(z.geschlagen);
      const geschuetzt = s.angreifer(z.nach, gegner(ich)).length > 0;
      if (!geschuetzt)
        return { kurz: `Schnapp dir ${den(g)} auf ${zielName}!`, lang: `${den(g).replace(/^./, c => c.toUpperCase())} auf ${zielName} ist nicht beschützt. Niemand kann zurückschlagen. Das ist ein Geschenk für dich!` };
      if (WERT[g] > WERT[a])
        return { kurz: `Schlag ${den(g)} mit ${a === 'q' ? 'deiner Dame' : 'deinem ' + NAME[a]}!`, lang: `Du gibst ${a === 'p' ? 'einen Bauern' : dein(a)} und bekommst dafür ${den(g)}. ${NAME[g]} ist mehr wert. Ein guter Tausch!` };
    }
    const retten = vorher.find(h => h.feld === z.von);
    if (retten)
      return { kurz: `Rette ${deinen(art(retten.figur))}!`, lang: `${dein(art(retten.figur)).replace(/^./, c => c.toUpperCase())} auf ${F(retten.feld)} wird angegriffen. Bring ihn auf ${zielName} in Sicherheit. Regel 4: Nichts ungedeckt stehen lassen!`.replace('Bring ihn', weiblich(art(retten.figur)) ? 'Bring sie' : 'Bring ihn') };
    const ziele = angegriffeneZiele(nach, z.nach, ich).filter(t => art(t.figur) === 'k' || WERT[art(t.figur)] >= WERT[a]);
    const sicher = !nach.angreifer(z.nach, gegner(ich)).length;
    if (ziele.length >= 2 && sicher) {
      const namen = ziele.slice(0, 2).map(t => den(art(t.figur)));
      return { kurz: `Gabel! ${dein(a).replace(/^./, c => c.toUpperCase())} greift zwei Figuren an.`, lang: `Auf ${zielName} greift ${dein(a)} gleichzeitig ${namen[0]} und ${namen[1]} an. Der Gegner kann nur eine Figur retten. Das nennt man eine Gabel.` };
    }
    if (nach.imSchach())
      return { kurz: `Gib Schach mit ${a === 'q' ? 'deiner Dame' : 'deinem ' + NAME[a]}!`, lang: `Auf ${zielName} greift ${dein(a)} den gegnerischen König an. Der Gegner muss sich jetzt um seinen König kümmern.` };
    const nachher = haengend(nach, ich);
    const geschuetzt = vorher.find(h => h.feld !== z.von && !nachher.some(n => n.feld === h.feld));
    if (geschuetzt)
      return { kurz: `Beschütze ${deinen(art(geschuetzt.figur))} auf ${F(geschuetzt.feld)}! 🛡️`, lang: `${dein(art(geschuetzt.figur)).replace(/^./, c => c.toUpperCase())} auf ${F(geschuetzt.feld)} war in Gefahr. Nach diesem Zug ist ${weiblich(art(geschuetzt.figur)) ? 'sie' : 'er'} beschützt. Regel 4: Nichts ungedeckt stehen lassen!` };
    if (s.zugNr <= 12) {
      const grund = ich === 'w' ? 0 : 7;
      if ((a === 'n' || a === 'b') && (z.von >> 4) === grund)
        return { kurz: `Bring ${deinen(a)} ins Spiel! 🚀`, lang: `Springer und Läufer sind am Anfang am besten schnell draußen. Von ${zielName} aus kann ${dein(a)} viel mehr Felder erreichen. Regel 2: Figuren raus!` };
      if (a === 'p' && 'de'.includes(zielName[0]) && '45'.includes(zielName[1]))
        return { kurz: 'Ein Bauer in die Mitte! 🎯', lang: 'Die vier Felder in der Mitte sind die wichtigsten auf dem ganzen Brett. Ein Bauer dort macht Platz für deine Läufer und die Dame. Regel 1: Besetze die Mitte!' };
    }
    if (a === 'p' && ((ich === 'w' && (z.nach >> 4) >= 5) || (ich === 'b' && (z.nach >> 4) <= 2)))
      return { kurz: 'Lauf mit dem Bauern nach vorne!', lang: 'Wenn ein Bauer die letzte Reihe erreicht, wird er zu einer Dame. Je weiter vorne, desto gefährlicher ist er.' };
    return { kurz: `Zieh ${deinen(a)} nach ${zielName}.`, lang: `Von ${zielName} aus arbeitet ${dein(a)} besser mit deinen anderen Figuren zusammen. Minuam hat viele Züge durchgerechnet und das ist der stärkste.` };
  }

  /* Nach Hermines Zug: war das ein Fehler? s = Stellung NACH ihrem Zug. */
  function fehlerPruefen(vorStellung, s, z, gegnerName) {
    const ich = farbeVon(z.figur);
    const m = mattZug(s);
    if (m) return { text: `Hoppla! Jetzt kann ${gegnerName} dich mit einem Zug schachmatt setzen. Willst du den Zug zurücknehmen?`, feld: m.nach };
    const vorher = haengend(vorStellung, ich, 300).map(h => h.feld === z.von ? z.nach : h.feld);
    const neu = haengend(s, ich, 300).filter(h => !vorher.includes(h.feld) || h.feld === z.nach);
    if (neu.length) {
      const h = neu[0], a = art(h.figur);
      // lohnt es sich für den Gegner wirklich? Schlagen simulieren
      return { text: `Achtung! Jetzt kann ${gegnerName} ${deinen(a)} auf ${F(h.feld)} schlagen. Willst du den Zug zurücknehmen?`, feld: h.feld };
    }
    return null;
  }

  /* Kommentar zu den Eröffnungsregeln nach Hermines Zug (kein Fehler) */
  function regelKommentar(vorStellung, z, verlauf) {
    const a = art(z.figur), ich = farbeVon(z.figur), nr = vorStellung.zugNr;
    if (z.art === 'rochadeK' || z.art === 'rochadeD') return 'Super Rochade! Dein König ist jetzt in Sicherheit. 🏰';
    if (nr <= 5 && a === 'q' && !z.geschlagen) return 'Die Dame ist deine stärkste Figur. Am Anfang lieber erst Springer und Läufer rausbringen, sonst wird die Dame gejagt.';
    if (nr <= 10 && a === 'k') return 'Der König mag es gemütlich. Statt ihn so zu ziehen, ist eine Rochade meistens besser.';
    if (nr <= 8 && (a === 'n' || a === 'b')) {
      const schonGezogen = verlauf.filter(v => farbeVon(v.figur) === ich && v.nach === z.von).length;
      if (schonGezogen && entwickelt(vorStellung, ich) >= 2) return `Diese Figur war schon draußen. Besser: jede Figur erst einmal ziehen und auch die anderen rausholen.`;
    }
    return null;
  }

  /* Vor Hermines Zug: worauf soll sie achten? */
  function warnung(s, gegnerName, name) {
    const ich = s.amZug;
    if (s.imSchach()) return { text: `Schach, ${name}! Dein König wird angegriffen. Zieh ihn weg, stell etwas dazwischen oder schlag den Angreifer.`, felder: [s.koenig(ich)] };
    const h = haengend(s, ich, 300)[0] || haengend(s, ich, 100)[0];
    if (h) return { text: `Pass auf, ${name}! ${dein(art(h.figur)).replace(/^./, c => c.toUpperCase())} auf ${F(h.feld)} wird angegriffen.`, felder: [h.feld] };
    if (haengend(s, gegner(ich), 100).length) return { text: 'Schau mal genau hin! Kannst du irgendwo etwas schlagen? 🔍', felder: [] };
    if (s.zugNr >= 7 && s.zugNr <= 14 && !hatRochiert(s, ich) && /[KQkq]/.test(s.rochade) && s.rochade.split('').some(c => farbeVon(c) === ich))
      return { text: 'Denk an deinen König! Mit einer Rochade bringst du ihn in Sicherheit. 🏰', felder: [] };
    if (s.zugNr >= 4 && s.zugNr <= 9 && entwickelt(s, ich) >= 2)
      return { text: 'Tipp: Hol noch deine Springer und Läufer raus. 🚀', felder: [] };
    return null;
  }

  /* ---------- Lektionen ---------- */
  const REGELN = {
    mitte: { ico: '🎯', name: 'Mitte besetzen' },
    raus: { ico: '🚀', name: 'Figuren raus' },
    koenig: { ico: '🏰', name: 'König in Sicherheit' },
    decken: { ico: '🛡️', name: 'Nichts ungedeckt lassen' },
    dame: { ico: '👑', name: 'Dame nicht zu früh' }
  };

  const LEKTIONEN = [
    {
      id: 'regeln', titel: 'Die goldenen Regeln', untertitel: 'Worauf du am Anfang achten musst', farbe: 'w', karten: true,
      schritte: [
        { fen: 'rnbqkbnr/pppp1ppp/8/4p3/3PP3/8/PPP2PPP/RNBQKBNR b KQkq - 0 2', felder: ['d4', 'e4', 'd5', 'e5'], regel: 'mitte',
          text: 'Regel 1: Besetze die Mitte! Die vier Felder in der Mitte sind die wichtigsten. Von dort aus können deine Figuren überall hin.' },
        { fen: 'r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq - 3 3', felder: ['f3', 'c4'], regel: 'raus',
          text: 'Regel 2: Bring deine Springer und Läufer schnell raus! Am besten ziehst du jede Figur erst einmal, bevor du eine zweimal ziehst.' },
        { fen: 'r1bq1rk1/pppp1ppp/2n2n2/2b1p3/2B1P3/3P1N2/PPP2PPP/RNBQ1RK1 w - - 1 6', felder: ['g1', 'f1', 'g8', 'f8'], regel: 'koenig',
          text: 'Regel 3: Bring deinen König in Sicherheit! Mit der Rochade steht er geschützt hinter seinen Bauern. Mach sie früh.' },
        { fen: 'r1bqkb1r/pppp1ppp/2n2n2/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4', felder: ['e4', 'f6'], regel: 'decken',
          text: 'Regel 4: Lass nichts ungedeckt stehen! Hier greift der schwarze Springer deinen Bauern auf e4 an. Frag dich nach jedem Zug des Gegners: Was greift er an?' },
        { fen: 'rnb1kbnr/pppp1ppp/8/4p1q1/4P3/2N5/PPPP1PPP/R1BQKBNR w KQkq - 2 3', felder: ['g5'], regel: 'dame',
          text: 'Bonus: Die Dame ist deine stärkste Figur. Wenn sie zu früh rauskommt, wird sie von den anderen Figuren gejagt. Erst die kleinen Figuren, dann die Dame!' },
        { fen: 'r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3', felder: [], regel: null,
          text: 'Super, Hermine! Jetzt kennst du die goldenen Regeln. In den nächsten Lektionen spielst du echte Eröffnungen und übst die Regeln.' }
      ]
    },
    {
      id: 'italienisch', titel: 'Italienische Partie', untertitel: 'Du spielst Weiß', farbe: 'w',
      intro: 'In der Italienischen Partie spielst du Weiß. Wir bauen zusammen Schritt für Schritt eine starke Stellung auf.',
      schritte: [
        { zug: 'e2e4', regel: 'mitte', text: 'Zieh den Bauern vor deinem König zwei Felder nach vorne, auf e4.', lob: 'Super! Der Bauer steht in der Mitte und macht Platz für deine Dame und deinen Läufer.' },
        { zug: 'e7e5', text: 'Schwarz macht das Gleiche und stellt auch einen Bauern in die Mitte.' },
        { zug: 'g1f3', regel: 'raus', text: 'Jetzt kommt ein Springer raus. Zieh ihn nach f3.', lob: 'Prima! Der Springer greift sogar den schwarzen Bauern auf e5 an.' },
        { zug: 'b8c6', text: 'Schwarz beschützt seinen Bauern mit dem Springer.' },
        { zug: 'f1c4', regel: 'raus', text: 'Jetzt der Läufer nach c4!', lob: 'Sehr gut! Der Läufer zielt auf f7. Das ist die schwächste Stelle neben dem schwarzen König.' },
        { zug: 'f8c5', text: 'Schwarz stellt seinen Läufer genauso auf.' },
        { zug: 'e1g1', regel: 'koenig', text: 'Zeit für die Rochade! Zieh deinen König zwei Felder nach rechts auf g1.', lob: 'Klasse! Der Turm ist über den König gehüpft. Dein König steht jetzt sicher.' },
        { zug: 'g8f6', text: 'Schwarz bringt den zweiten Springer raus. Achtung: Er greift deinen Bauern auf e4 an!' },
        { zug: 'd2d3', regel: 'decken', text: 'Beschütze deinen Bauern auf e4! Zieh den Bauern von d2 nach d3.', lob: 'Genau! Jetzt ist e4 gedeckt. Nichts bleibt ungedeckt stehen.' },
        { zug: 'e8g8', text: 'Schwarz macht auch eine Rochade.' },
        { zug: 'b1c3', regel: 'raus', text: 'Hol deinen letzten Springer raus, nach c3.', lob: 'Geschafft, Hermine! Mitte besetzt, Figuren draußen, König sicher, alles gedeckt. So sieht eine tolle Eröffnung aus!' }
      ]
    },
    {
      id: 'schaefer', titel: 'Das Schäfermatt verhindern', untertitel: 'Du spielst Schwarz', farbe: 'b',
      intro: 'Manche Spieler versuchen einen schnellen Trick: das Schäfermatt. Du lernst, wie du dich dagegen wehrst. Du spielst Schwarz.',
      schritte: [
        { zug: 'e2e4', text: 'Weiß beginnt und stellt einen Bauern in die Mitte.' },
        { zug: 'e7e5', regel: 'mitte', text: 'Antworte auch mit einem Bauern in der Mitte: von e7 nach e5.', lob: 'Gut! Jetzt hast du auch deinen Teil der Mitte.' },
        { zug: 'f1c4', text: 'Der weiße Läufer kommt nach c4. Er zielt auf dein Feld f7.' },
        { zug: 'b8c6', regel: 'raus', text: 'Bring einen Springer raus, nach c6.', lob: 'Schön! Der Springer beschützt deinen Bauern auf e5.' },
        { zug: 'd1h5', text: 'Achtung! Die weiße Dame springt nach h5. Dame und Läufer greifen jetzt beide f7 an. Wenn du nicht aufpasst, schlägt die Dame auf f7 und es ist Schachmatt!' },
        { zug: 'g7g6', auch: ['d8e7', 'd8f6'], regel: 'decken', text: 'Stell den Bauern von g7 nach g6! Er greift die Dame an.', lob: 'Stark! Die Dame muss jetzt flüchten. Dein Feld f7 ist gerettet.' },
        { zug: 'h5f3', text: 'Die Dame geht nach f3 und zielt schon wieder auf f7.' },
        { zug: 'g8f6', regel: 'raus', text: 'Bring deinen Springer nach f6! Er stellt sich der Dame in den Weg.', lob: 'Perfekt, Hermine! Die Dame kommt nicht mehr an f7 heran. Merke dir: Wenn Dame und Läufer zusammen auf f7 zielen, musst du f7 beschützen.' }
      ]
    },
    {
      id: 'vierspringer', titel: 'Vierspringerspiel', untertitel: 'Du spielst Weiß', farbe: 'w',
      intro: 'Beim Vierspringerspiel kommen alle vier Springer ganz schnell raus. Eine ruhige und sichere Eröffnung. Du spielst Weiß.',
      schritte: [
        { zug: 'e2e4', regel: 'mitte', text: 'Fang mit dem Bauern nach e4 an.', lob: 'Prima, die Mitte gehört dir!' },
        { zug: 'e7e5', text: 'Schwarz antwortet mit e5.' },
        { zug: 'g1f3', regel: 'raus', text: 'Springer nach f3!', lob: 'Gut! Er greift den Bauern auf e5 an.' },
        { zug: 'b8c6', text: 'Schwarz deckt mit dem Springer.' },
        { zug: 'b1c3', regel: 'raus', text: 'Jetzt der zweite Springer nach c3.', lob: 'Super! Er beschützt deinen Bauern auf e4.' },
        { zug: 'g8f6', text: 'Schwarz holt auch den zweiten Springer raus. Jetzt sind alle vier Springer draußen!' },
        { zug: 'f1b5', regel: 'raus', text: 'Bring deinen Läufer nach b5.', lob: 'Gut gemacht! Der Läufer greift den Springer auf c6 an.' },
        { zug: 'f8b4', text: 'Schwarz macht es genauso mit seinem Läufer.' },
        { zug: 'e1g1', regel: 'koenig', text: 'Rochade! Der König geht nach g1.', lob: 'Sehr gut! Dein König ist in Sicherheit.' },
        { zug: 'e8g8', text: 'Schwarz macht auch eine Rochade.' },
        { zug: 'd2d3', regel: 'decken', text: 'Zum Schluss der Bauer nach d3. Er beschützt e4 und macht Platz für deinen anderen Läufer.', lob: 'Toll, Hermine! Alle Regeln erfüllt. Jetzt kann das Spiel richtig losgehen.' }
      ]
    },
    {
      id: 'london', titel: 'Londoner System', untertitel: 'Du spielst Weiß', farbe: 'w',
      intro: 'Das Londoner System ist ein Plan, den du fast immer spielen kannst. Du beginnst mit dem Damenbauern. Du spielst Weiß.',
      schritte: [
        { zug: 'd2d4', regel: 'mitte', text: 'Diesmal beginnen wir mit dem Bauern vor der Dame: von d2 nach d4.', lob: 'Gut! Auch d4 ist ein Mittelfeld.' },
        { zug: 'd7d5', text: 'Schwarz stellt sich mit d5 dagegen.' },
        { zug: 'c1f4', regel: 'raus', text: 'Bring deinen Läufer schnell raus, nach f4.', lob: 'Super! Das ist der typische Zug im Londoner System.' },
        { zug: 'g8f6', text: 'Schwarz holt einen Springer raus.' },
        { zug: 'e2e3', regel: 'decken', text: 'Jetzt der Bauer nach e3. Er beschützt d4 und macht Platz für den anderen Läufer.', lob: 'Sehr gut, d4 ist jetzt gedeckt!' },
        { zug: 'e7e6', text: 'Schwarz macht einen ähnlichen Zug.' },
        { zug: 'g1f3', regel: 'raus', text: 'Springer nach f3!', lob: 'Prima, wieder eine Figur mehr im Spiel.' },
        { zug: 'f8d6', text: 'Der schwarze Läufer kommt nach d6. Er will deinen Läufer auf f4 angreifen und tauschen.' },
        { zug: 'f4g3', regel: 'decken', text: 'Zieh deinen Läufer zurück nach g3. Dort ist er vom Bauern auf h2 beschützt.', lob: 'Schlau! Dein Läufer ist jetzt sicher.' },
        { zug: 'e8g8', text: 'Schwarz macht eine Rochade.' },
        { zug: 'f1d3', regel: 'raus', text: 'Jetzt der andere Läufer nach d3.', lob: 'Gut! Jetzt kannst du auch bald eine Rochade machen.' },
        { zug: 'c7c5', text: 'Schwarz greift mit dem Bauern deinen Bauern auf d4 an.' },
        { zug: 'c2c3', regel: 'decken', text: 'Beschütze d4 mit dem Bauern nach c3.', lob: 'Genau richtig!' },
        { zug: 'b8c6', text: 'Schwarz holt seinen letzten Springer raus.' },
        { zug: 'e1g1', regel: 'koenig', text: 'Und jetzt die Rochade!', lob: 'Wunderbar, Hermine! Das ist das Londoner System. Diesen Aufbau kannst du in vielen Partien spielen.' }
      ]
    },
    {
      id: 'zweispringer', titel: 'Zweispringerspiel', untertitel: 'Du spielst Schwarz', farbe: 'b',
      intro: 'Was machst du als Schwarz, wenn Weiß die Italienische Partie spielt? Du greifst mit deinen zwei Springern an. Du spielst Schwarz.',
      schritte: [
        { zug: 'e2e4', text: 'Weiß beginnt mit e4.' },
        { zug: 'e7e5', regel: 'mitte', text: 'Antworte mit dem Bauern nach e5.', lob: 'Gut, auch du hast jetzt einen Bauern in der Mitte.' },
        { zug: 'g1f3', text: 'Der weiße Springer greift deinen Bauern auf e5 an.' },
        { zug: 'b8c6', regel: 'decken', text: 'Beschütze deinen Bauern mit dem Springer nach c6.', lob: 'Richtig! Nichts bleibt ungedeckt.' },
        { zug: 'f1c4', text: 'Der weiße Läufer kommt nach c4 und zielt auf f7.' },
        { zug: 'g8f6', regel: 'raus', text: 'Hol deinen zweiten Springer nach f6!', lob: 'Stark! Er greift den weißen Bauern auf e4 an und beschützt dein Feld h7.' },
        { zug: 'd2d3', text: 'Weiß beschützt seinen Bauern mit d3.' },
        { zug: 'f8e7', regel: 'raus', text: 'Bring deinen Läufer nach e7. Dann ist der Weg für die Rochade frei.', lob: 'Sehr gut!' },
        { zug: 'e1g1', text: 'Weiß macht eine Rochade.' },
        { zug: 'e8g8', regel: 'koenig', text: 'Jetzt machst du auch eine Rochade! König nach g8.', lob: 'Prima, dein König ist sicher.' },
        { zug: 'c2c3', text: 'Weiß spielt c3.' },
        { zug: 'd7d6', regel: 'decken', text: 'Zum Schluss der Bauer nach d6. Er beschützt e5 und öffnet den Weg für deinen anderen Läufer.', lob: 'Super gemacht, Hermine! Jetzt weißt du, wie man als Schwarz gut startet.' }
      ]
    }
  ];

  /* ---------- Aufgaben ---------- */
  const AUFGABEN = [
    { id: 'matt', titel: 'Matt in 1', text: 'Finde den Zug, der Schachmatt setzt!', ziel: 'matt', liste: [
      { fen: '6k1/5ppp/8/8/8/8/5PPP/3R2K1 w - - 0 1', tipp: 'd1', erkl: 'Der Turm greift den König auf der letzten Reihe an. Seine eigenen Bauern versperren ihm den Fluchtweg.' },
      { fen: 'rnbqkbnr/ppppp2p/5p2/6p1/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 3', tipp: 'd1', erkl: 'Die Dame greift den König schräg von h5 an. Weil Schwarz die Bauern f und g gezogen hat, ist der Weg offen.' },
      { fen: 'r1bqkbnr/1ppp1ppp/p1n5/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 0 4', tipp: 'h5', erkl: 'Die Dame schlägt auf f7. Der Läufer beschützt sie. Das ist das Schäfermatt!' },
      { fen: '6rk/6pp/8/6N1/8/8/8/6K1 w - - 0 1', tipp: 'g5', erkl: 'Der Springer greift den König an. Der König ist von seinen eigenen Figuren eingesperrt. Das nennt man ein ersticktes Matt.' },
      { fen: 'k7/7R/8/8/8/8/8/6RK w - - 0 1', tipp: 'g1', erkl: 'Ein Turm sperrt die siebte Reihe, der andere setzt auf der achten Reihe matt. Die Turm-Treppe!' },
      { fen: '7k/8/6K1/8/8/8/8/1Q6 w - - 0 1', tipp: 'b1', erkl: 'Die Dame greift auf der achten Reihe an, und dein König bewacht die Fluchtfelder.' },
      { fen: 'r5k1/8/8/8/8/8/5PPP/6K1 b - - 0 1', tipp: 'a8', erkl: 'Diesmal spielst du Schwarz. Der Turm greift auf der ersten Reihe an, die weißen Bauern sperren den König ein.' },
      { fen: '6k1/5p1p/6pQ/8/8/2B5/5PPP/6K1 w - - 0 1', tipp: 'h6', erkl: 'Die Dame geht nach g7. Der Läufer auf c3 beschützt sie von weit weg.' }
    ] },
    { id: 'schnappen', titel: 'Figur schnappen', text: 'Eine Figur steht ungeschützt. Schnapp sie dir!', ziel: 'zug', liste: [
      { fen: '4k3/8/8/3q4/8/8/3R4/4K3 w - - 0 1', loesung: ['d2d5'], tipp: 'd2', erkl: 'Die schwarze Dame steht auf derselben Linie wie dein Turm und niemand beschützt sie.' },
      { fen: '4k3/8/8/3r4/4P3/8/8/4K3 w - - 0 1', loesung: ['e4d5'], tipp: 'e4', erkl: 'Ein Bauer schlägt schräg nach vorne. Ein Bauer gegen einen Turm, toller Tausch!' },
      { fen: '4k3/8/5n2/8/3B4/8/8/4K3 w - - 0 1', loesung: ['d4f6'], tipp: 'd4', erkl: 'Der Läufer zieht schräg und schnappt den Springer auf f6.' },
      { fen: '3qk3/8/8/8/3Q4/8/8/4K3 b - - 0 1', loesung: ['d8d4'], tipp: 'd8', erkl: 'Du spielst Schwarz. Die weiße Dame auf d4 ist nicht beschützt.' }
    ] },
    { id: 'gabel', titel: 'Gabel', text: 'Greife mit einer Figur zwei Figuren gleichzeitig an!', ziel: 'zug', liste: [
      { fen: 'r3k3/8/8/1N6/8/8/8/4K3 w - - 0 1', loesung: ['b5c7'], tipp: 'b5', erkl: 'Auf c7 greift der Springer König und Turm gleichzeitig an. Der König muss weg und dann holst du dir den Turm.' },
      { fen: 'k7/8/8/2r1n3/8/3P4/8/7K w - - 0 1', loesung: ['d3d4'], tipp: 'd3', erkl: 'Der Bauer auf d4 greift Turm und Springer an. Eine davon bekommst du.' },
      { fen: 'k7/8/8/8/8/8/6r1/1Q2K3 w - - 0 1', loesung: ['b1e4'], tipp: 'b1', erkl: 'Die Dame auf e4 gibt Schach und greift gleichzeitig den Turm auf g2 an.' }
    ] }
  ];

  return { haengend, mattZug, erklaeren, fehlerPruefen, regelKommentar, warnung, LEKTIONEN, AUFGABEN, REGELN, NAME, dein, deinen };
}
