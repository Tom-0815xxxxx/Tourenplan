"use strict";
/* Tourenplan TV: liest live.json (Zweig „live“) aus dem privaten Daten-Repository und zeigt die laufende Aufzeichnung. */
(() => {
const REPO = "https://api.github.com/repos/Tom-0815xxxxx/Tourenplan-daten";
const POLL = 30e3, OLD = 10 * 60e3, KEEP = 12 * 3600e3;
const $ = id => document.getElementById(id);
const ls = {get(k) { try { return JSON.parse(localStorage.getItem(k)); } catch (e) { return null; } }, set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) {} }, del(k) { localStorage.removeItem(k); }};
let token = ls.get("tok") || "", etag = "", cur = null, tours = ls.get("touren"), dates = ls.get("termine"), netErr = "", timer = null, follow = true;

/* ---------- GitHub ---------- */
async function get(path, tag) {
  const h = {Accept: "application/vnd.github.raw+json", Authorization: "Bearer " + token};
  if (tag) h["If-None-Match"] = tag;
  const r = await fetch(REPO + path, {headers: h, cache: "no-store"});
  if (r.status === 304) return {same: true};
  if (!r.ok) { const e = new Error("GitHub-Fehler " + r.status); e.status = r.status; throw e; }
  return {tag: r.headers.get("etag") || "", json: await r.json()};
}
async function base() {   // Touren und Termine: beim Start einmal auffrischen
  try { const t = (await get("/contents/daten/touren.json")).json; tours = t.map(({id, ph, p}) => ({id, ph, p})); ls.set("touren", tours); } catch (e) {}
  try { dates = (await get("/contents/daten/termine.json")).json; ls.set("termine", dates); } catch (e) {}
  route = null; show();
}
async function poll() {
  clearTimeout(timer);
  try {
    const r = await get("/contents/live.json?ref=live", etag);
    netErr = "";
    if (!r.same) { etag = r.tag; cur = decode(r.json); }
  } catch (e) {
    if (e.status === 401) return login("Der Zugangsschlüssel ist ungültig oder abgelaufen.");
    if (e.status === 404) { cur = null; etag = ""; netErr = ""; }
    else netErr = e.status ? e.message : "Fernseher ohne Internet";
  }
  show();
  timer = setTimeout(poll, POLL);
}

/* ---------- Daten ---------- */
function decode(j) {
  if (!j || j.v !== 1 || j.state === "aus") return null;
  const pts = [];
  if (j.o) {
    let [a, o, h, t] = j.o; pts.push([a / 1e5, o / 1e5, h, t * 1000]);
    for (let i = 0; i + 3 < j.d.length; i += 4) { a += j.d[i]; o += j.d[i + 1]; h += j.d[i + 2]; t += j.d[i + 3]; pts.push([a / 1e5, o / 1e5, h, t * 1000]); }
  }
  return Object.assign({}, j, {pts, s: stats(pts)});
}
const hv = (a, b) => { const R = 6371e3, r = Math.PI / 180, x = Math.sin((b[0] - a[0]) * r / 2) ** 2 + Math.cos(a[0] * r) * Math.cos(b[0] * r) * Math.sin((b[1] - a[1]) * r / 2) ** 2; return 2 * R * Math.asin(Math.sqrt(x)); };
/* Gleiche Regeln wie im Logbuch der Handy-App */
function stats(p) {
  let m = 0, mov = 0, up = 0, dn = 0, ref = null; const cum = [0];
  for (let i = 1; i < p.length; i++) { const d = hv(p[i - 1], p[i]), dt = (p[i][3] - p[i - 1][3]) / 1000; if (dt > 0 && dt < 600) { m += d; if (d / dt > .25 && dt < 180) mov += dt; } cum.push(m); }
  const sm = p.map((_, i) => { let a = 0, n = 0; for (let j = Math.max(0, i - 1); j <= Math.min(p.length - 1, i + 1); j++) { a += p[j][2]; n++; } return a / n; });
  for (const e of sm) { if (ref == null) ref = e; else if (e - ref >= 5) { up += e - ref; ref = e; } else if (ref - e >= 5) { dn += ref - e; ref = e; } }
  return {km: m / 1000, mov, up: Math.round(up), dn: Math.round(dn), sm, cum};
}
const de = (n, d = 0) => n.toLocaleString("de-DE", {minimumFractionDigits: d, maximumFractionDigits: d});
const dur = s => { s = Math.max(0, Math.round(s / 60)); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")} h`; };
const clock = t => new Date(t).toLocaleTimeString("de-DE", {hour: "2-digit", minute: "2-digit"});

/* ---------- Karte ---------- */
const map = L.map("map", {zoomControl: false, keyboard: false, zoomSnap: .5, attributionControl: true}).setView([47.45, 10.5], 11);
map.attributionControl.setPrefix(false);
L.tileLayer("https://{s}.tile.opentopomap.org/{z}/{x}/{y}.png", {subdomains: "abc", maxZoom: 17, attribution: "Karte: © OpenStreetMap-Mitwirkende, SRTM · Darstellung: © OpenTopoMap (CC-BY-SA)"}).addTo(map);
L.control.scale({imperial: false, position: "bottomleft"}).addTo(map);
const plan = L.polyline([], {color: "#1f6fb2", weight: 6, opacity: .55, dashArray: "2 11", lineCap: "round"}).addTo(map);
const halo = L.polyline([], {color: "#fff", weight: 11, opacity: .85}).addTo(map), line = L.polyline([], {color: "#d2231b", weight: 6}).addTo(map);
const dot = L.marker([0, 0], {icon: L.divIcon({className: "", html: '<div class="me"></div>', iconSize: [0, 0]}), interactive: false, keyboard: false});
let route = null, seen = "";
const KY = 110574, KX = 111320 * Math.cos(47.48 * Math.PI / 180);
function drawMap() {
  const ll = cur.pts.map(p => [p[0], p[1]]), last = ll[ll.length - 1];
  halo.setLatLngs(ll); line.setLatLngs(ll);
  if (last) dot.setLatLng(last).addTo(map); else dot.remove();
  if (route !== cur.tour) {
    const id = cur.tour === "hut" ? 16 : /^t\d+$/.test(cur.tour) ? +cur.tour.slice(1) : 0, t = (tours || []).find(x => x.id === id);
    plan.setLatLngs(t ? t.p.map(([x, y]) => [47 + y / KY, 10 + x / KX]) : []); route = cur.tour;
  }
  if (follow && last) { if (seen !== cur.rid) map.setView(last, 15, {animate: false}); else map.panTo(last); seen = cur.rid; }
  else fit();
}
function fit() { const b = L.latLngBounds([]); [line, plan].forEach(l => { if (l.getLatLngs().length) b.extend(l.getBounds()); }); if (b.isValid()) map.fitBounds(b, {padding: [60, 60], maxZoom: 16, animate: false}); }

/* ---------- Anzeige ---------- */
function profile() {
  const s = $("prof"), W = s.clientWidth, H = s.clientHeight, {sm, cum} = cur.s; s.innerHTML = "";
  if (sm.length < 5 || !W || !H) return;
  const mi = Math.min(...sm), ma = Math.max(mi + 40, ...sm), tot = cum[cum.length - 1] || 1, fs = parseFloat(getComputedStyle(document.documentElement).fontSize) * 1.1;
  const X = i => cum[i] / tot * W, Y = e => H - 2 - (e - mi) / (ma - mi) * (H - fs * 1.6 - 2);
  const step = Math.max(1, Math.floor(sm.length / 300)), pt = []; for (let i = 0; i < sm.length; i += step) pt.push(`${X(i).toFixed(1)},${Y(sm[i]).toFixed(1)}`);
  pt.push(`${W},${Y(sm[sm.length - 1]).toFixed(1)}`);
  s.setAttribute("viewBox", `0 0 ${W} ${H}`);
  s.innerHTML = `<path d="M0,${H}L${pt.join("L")}L${W},${H}Z" fill="#d2231b" opacity=".25"/><path d="M${pt.join("L")}" fill="none" stroke="#ff5a4f" stroke-width="3"/><text x="0" y="${fs}" fill="#9aa8b0" font-size="${fs}" font-family="Barlow,sans-serif">${de(Math.round(mi))}–${de(Math.round(Math.max(...sm)))} m</text>`;
}
function live() { if (!cur) return false; const a = Date.now() - cur.sent; return cur.state === "laeuft" ? a < 18 * 3600e3 : a < KEEP; }
let was = null;
function show() {
  if (!$("login").hidden) return;
  const on = live(); $("side").hidden = !on; $("idle").hidden = on;
  if (on) { if (was !== true) map.invalidateSize(); if (was !== true || drawn !== cur) { drawMap(); drawn = cur; texts(); profile(); } else texts(); }
  else idle();
  was = on;
}
let drawn = null;
function texts() {
  const {s, pts, state} = cur, last = pts[pts.length - 1], now = Date.now(), run = state === "laeuft", old = run && now - cur.sent > OLD;
  $("state").style.setProperty("--c", !run ? "var(--ink2)" : old ? "var(--warn)" : "var(--live)");
  $("state").lastElementChild.textContent = state === "pause" ? "Pause" : state === "ende" ? "Tour beendet" : old ? "Kein Empfang" : "Live unterwegs";
  $("title").textContent = cur.title || "Eigene Tour";
  $("who").textContent = [cur.who, "gestartet " + clock(cur.start)].filter(Boolean).join(" · ");
  $("km").innerHTML = de(s.km, 1) + "<small>km</small>"; $("up").innerHTML = de(s.up) + "<small>Hm</small>"; $("dn").textContent = de(s.dn) + " Hm";
  $("time").textContent = dur(((run ? now : last ? last[3] : cur.sent) - cur.start) / 1000); $("mov").textContent = dur(s.mov);
  $("alt").textContent = last ? de(last[2]) + " m" : "–";
  const m = Math.floor((now - cur.sent) / 60000);
  $("age").className = old || netErr ? "old" : "";
  $("age").textContent = netErr || (!last ? "Warte auf GPS-Signal …" : !run ? "Letzter Stand " + clock(cur.sent) : m < 1 ? "Gerade aktualisiert" : `Aktualisiert vor ${m < 60 ? m + " min" : dur(m * 60)}` + (old ? ` (${clock(cur.sent)})` : ""));
  $("hint").textContent = follow ? "OK: ganze Tour · ▲▼: Zoom" : "OK: Position folgen · ▲▼: Zoom";
}
function idle() {
  const d0 = new Date(); d0.setHours(0, 0, 0, 0);
  const at = s => { const [y, m, d] = s.split("-").map(Number); return new Date(y, m - 1, d); };
  const n = (dates || []).find(x => at(x.d) >= d0), days = n && Math.round((at(n.d) - d0) / 864e5);
  $("i-k").textContent = n ? `Nächster Termin · ${at(n.d).toLocaleDateString("de-DE", {weekday: "long", day: "numeric", month: "long"})} · ${days ? `noch ${days} ${days === 1 ? "Tag" : "Tage"}` : "heute"}` : "";
  $("i-t").textContent = n ? n.t : "Tourenplan"; $("i-s").textContent = n ? n.s : "";
  $("i-m").textContent = netErr || "Zurzeit läuft keine Aufzeichnung. Sobald du sie am Handy mit „Live auf dem Fernseher zeigen“ startest, erscheint hier die Karte.";
}

/* ---------- Anmeldung ---------- */
function login(msg) { clearTimeout(timer); $("login").hidden = false; $("side").hidden = $("idle").hidden = true; $("err").textContent = msg || ""; was = null; $("tok").focus(); }
$("f").onsubmit = async e => {
  e.preventDefault(); const t = $("tok").value.replace(/[^\x21-\x7e]/g, ""); if (!t) return $("tok").focus();
  token = t; $("go").disabled = true; $("err").textContent = "Prüfe Zugang …";
  try { await get("/contents/daten/touren.json"); ls.set("tok", token); $("tok").value = ""; $("login").hidden = true; $("err").textContent = ""; etag = ""; base(); poll(); }
  catch (x) { $("err").textContent = x.status === 401 ? "Der Zugangsschlüssel ist ungültig oder abgelaufen." : x.status ? "Der Schlüssel hat keinen Zugriff auf „Tourenplan-daten“." : "Keine Verbindung zu GitHub."; }
  $("go").disabled = false;
};

/* ---------- Fernbedienung ---------- */
const menu = on => { $("menu").hidden = !on; if (on) $("menu").querySelector("button").focus(); else if (document.activeElement) document.activeElement.blur(); };
$("menu").onclick = e => { const a = e.target.dataset.a; if (!a) return; menu(false); if (a === "ab") { ["tok", "touren", "termine"].forEach(ls.del); token = ""; cur = null; tours = dates = null; login(); } };
window.tvBack = () => { if (!$("menu").hidden) { menu(false); return true; } return false; };
document.addEventListener("keydown", e => {
  if (!$("menu").hidden) { const b = [...$("menu").querySelectorAll("button")], i = b.indexOf(document.activeElement); if (e.key === "ArrowDown" || e.key === "ArrowUp") { e.preventDefault(); b[(i + 1) % b.length].focus(); } return; }
  if (!$("login").hidden) return;
  if (e.key === "ArrowLeft" || e.key === "ContextMenu") { e.preventDefault(); return menu(true); }
  if (!cur || $("side").hidden) return;
  if (e.key === "Enter") { e.preventDefault(); follow = !follow; if (follow) seen = ""; drawMap(); texts(); }
  else if (e.key === "ArrowUp") { e.preventDefault(); map.zoomIn(1); }
  else if (e.key === "ArrowDown") { e.preventDefault(); map.zoomOut(1); }
});
setInterval(() => { if (token && $("login").hidden) show(); }, 20e3);
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible" && token && $("login").hidden) poll(); });
if (token) { show(); base(); poll(); } else login();
})();
