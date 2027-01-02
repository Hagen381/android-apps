// Holt neue Fahrdaten vom Handy (Vigo-Connector, TCP 27188) in den Ordner, in dem holen.json liegt.
// Aufruf: node holen.js <Ordner>      holen.json: {"netz":"<Anfang des WLAN-Namens>","ip":"<letzte Adresse>","schluessel":"<wird erzeugt>"}
// Nur lesend am Handy. Gesucht wird nur im eigenen WLAN, in fremden Netzen passiert nichts.
"use strict";
const fs = require("fs"), net = require("net"), os = require("os"), path = require("path"), cp = require("child_process"), crypto = require("crypto");
const dir = path.resolve(process.argv[2] || "."), cf = path.join(dir, "holen.json");
const c = fs.existsSync(cf) ? JSON.parse(fs.readFileSync(cf, "utf8")) : {}; const port = c.port || 27188;
const save = () => fs.writeFileSync(cf, JSON.stringify(c, null, 1)); if (!c.schluessel) { c.schluessel = crypto.randomBytes(16).toString("hex"); save(); }
const log = s => { const f = path.join(dir, "holen.log"); try { if (fs.existsSync(f) && fs.statSync(f).size > 200000) fs.renameSync(f, f + ".alt"); } catch { } const d = new Date(); fs.appendFileSync(f, new Date(d - d.getTimezoneOffset() * 60000).toISOString().slice(0, 19).replace("T", " ") + "  " + s + "\n"); console.log(s); };
const PIECE = /^(\d{8}-\d{6})_(\d{8}-\d{6})_([0-9a-f]{8})\.gz$/, TRIP = /^fahrt_(\d{8}-\d{6})\.json$/;
const TAB = Array.from({ length: 256 }, (_, n) => { for (let k = 0; k < 8; k++) n = n & 1 ? 0xEDB88320 ^ (n >>> 1) : n >>> 1; return n >>> 0; });
const crc = b => { let x = ~0; for (const v of b) x = TAB[(x ^ v) & 255] ^ (x >>> 8); return (~x >>> 0).toString(16).padStart(8, "0"); };
const ask = (ip, q, ms = 15000) => new Promise((ok, no) => { const a = []; const s = net.connect({ host: ip, port }, () => s.write(q + "\n")); s.setTimeout(ms, () => s.destroy(new Error("Zeit"))); s.on("data", d => a.push(d)); s.on("error", no); s.on("end", () => ok(Buffer.concat(a))); s.on("close", () => no(new Error("abgebrochen"))); });
const open = (ip, ms) => new Promise(ok => { const s = net.connect({ host: ip, port }); const e = v => { s.destroy(); ok(v); }; s.setTimeout(ms, () => e(null)); s.on("connect", () => e(ip)); s.on("error", () => e(null)); });
const list = async ip => { const t = (await ask(ip, "LISTE " + c.schluessel)).toString(); if (!t.endsWith("ENDE\n")) throw new Error(t.trim().slice(0, 60) || "keine Liste"); return t.split("\n").slice(0, -2).map(l => l.split(" ")).map(([n, g, z]) => ({ n, g: +g, z: +z })); };

async function find() {
  if (c.ip && await open(c.ip, 2500)) return c.ip;
  if (!c.netz) return null;
  for (const a of Object.values(os.networkInterfaces()).flat()) if (a.family === "IPv4" && !a.internal && /^192\.168\./.test(a.address) && a.netmask === "255.255.255.0") {
    const r = await Promise.all(Array.from({ length: 254 }, (_, i) => a.address.replace(/\d+$/, i + 1)).filter(x => x !== a.address).map(x => open(x, 2500))); const h = r.find(Boolean); if (h) return h;
  }
  return null;
}
function home() {
  if (!c.netz) return true;
  try { return cp.execFileSync("powershell", ["-NoProfile", "-NonInteractive", "-Command", "(Get-NetConnectionProfile).Name"], { encoding: "utf8", windowsHide: true, timeout: 20000 }).split(/\r?\n/).some(n => n.startsWith(c.netz)); } catch { return false; }
}
const place = n => TRIP.test(n) ? path.join(dir, "Fahrten", n) : path.join(dir, "Rohdaten", n.slice(0, 4) + "-" + n.slice(4, 6), n);
const put = (f, b) => { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f + ".neu", b); fs.renameSync(f + ".neu", f); };

function table() {
  const d = path.join(dir, "Fahrten"); if (!fs.existsSync(d)) return;
  const key = s => s.slice(0, 19).replace(/-|:/g, "").replace("T", "-").padEnd(15, "0");
  let all = fs.readdirSync(d).filter(n => TRIP.test(n)).sort().map(n => ({ n, ...JSON.parse(fs.readFileSync(path.join(d, n), "utf8")) }));
  // Hat das Handy eine Fahrt nachträglich verlängert, ist die alte Zusammenfassung in der neuen enthalten
  all = all.filter(x => { const s = TRIP.exec(x.n)[1]; const o = all.some(y => y !== x && TRIP.exec(y.n)[1] < s && key(y.bis) >= s); if (o) fs.unlinkSync(path.join(d, x.n)); return !o; });
  all = all.filter(x => x.motor_min > 0); // nur Zündung an zählt nicht als Fahrt
  if (!all.length) return; const k = Object.keys(all[all.length - 1]).filter(x => x !== "n");
  const v = x => x == null ? "" : typeof x === "number" ? String(x).replace(".", ",") : x.replace("T", " ");
  fs.writeFileSync(path.join(dir, "Fahrten.csv"), "\ufeff" + [k.join(";"), ...all.map(x => k.map(q => v(x[q])).join(";"))].join("\r\n") + "\r\n");
}
(async () => {
  if (!home()) return console.log("nicht im eigenen WLAN");
  const ip = await find(); if (!ip) return console.log("Handy nicht erreichbar");
  const l = await list(ip); if (ip !== c.ip) { c.ip = ip; save(); }
  c.stand ??= {}; let n = 0, kb = 0;
  for (const { n: name, g, z } of l) {
    const m = PIECE.exec(name); if (!m && !TRIP.test(name)) continue;
    const f = place(name); if (m ? fs.existsSync(f) : c.stand[name] === z && fs.existsSync(f)) continue;
    const b = await ask(ip, `HOLE ${c.schluessel} ${name}`), i = b.indexOf(10), x = b.subarray(i + 1);
    if (+b.subarray(0, i).toString() !== x.length || (m ? crc(x) !== m[3] : !x.toString().endsWith("}\n"))) { log("Übertragung fehlerhaft: " + name); continue; }
    put(f, x); if (!m) { c.stand[name] = z; save(); } else { n++; kb += x.length / 1024; }
  }
  if (n) log(`${n} neue Stücke, ${Math.ceil(kb)} KB`);
  try { table(); } catch (e) { log("Fahrten.csv: " + e.message); }
})().catch(e => { log("Fehler: " + e.message); process.exitCode = 1; });
