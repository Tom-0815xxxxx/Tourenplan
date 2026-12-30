// Tourenplan: speichert die öffentliche Hülle (Anmeldeseite, Icons, Kartenbibliothek) und
// angesehene/vorab geladene Kartenkacheln und Tourbilder für den Start ohne Netz.
// Tourdaten kommen nie hierher – die legt die App nach der Anmeldung im Gerätespeicher ab.
const C = "tourenplan-huelle-v5", K = "tourenplan-kacheln-v1", B = "tourenplan-bilder-v1", MAXK = 6000;
const FILES = ["./", "index.html", "manifest.webmanifest", "lib/leaflet.js", "lib/leaflet.css",
  "icon-180.png", "icon-192.png", "icon-512.png", "icon-maskable-512.png"];
self.addEventListener("install", e => { e.waitUntil(caches.open(C).then(c => c.addAll(FILES))); self.skipWaiting(); });
self.addEventListener("activate", e => { e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== C && k !== K && k !== B).map(k => caches.delete(k))))); self.clients.claim(); });
let n = 0;
async function trim() { const c = await caches.open(K); const ks = await c.keys(); for (let i = 0; i < ks.length - MAXK; i++) await c.delete(ks[i]); }
self.addEventListener("fetch", e => {
  const r = e.request, u = new URL(r.url);
  if (r.method !== "GET") return;
  if (u.origin === location.origin) {
    e.respondWith(fetch(r).then(res => { const k = res.clone(); caches.open(C).then(c => c.put(r, k)); return res; })
      .catch(() => caches.match(r, {ignoreSearch: true}).then(m => m || caches.match("index.html"))));
  } else if (/\.tile\.opentopomap\.org$/.test(u.hostname)) {
    // Kacheln: aus dem Speicher, sonst laden und merken (Subdomain egal)
    const key = "https://tile.opentopomap.org" + u.pathname;
    e.respondWith(caches.open(K).then(c => c.match(key).then(m => m || fetch(r).then(res => {
      if (res.ok || res.type === "opaque") { c.put(key, res.clone()); if (++n % 200 === 0) trim(); }
      return res; }))));
  } else if (u.hostname === "upload.wikimedia.org") {
    // Tourbilder (frei lizenziert, Wikimedia Commons): einmal laden, dann vom Gerät
    e.respondWith(caches.open(B).then(c => c.match(r).then(m => m || fetch(r).then(res => {
      if (res.ok || res.type === "opaque") c.put(r, res.clone()); return res; }))));
  } else if (/^fonts\.(googleapis|gstatic)\.com$/.test(u.hostname)) {
    e.respondWith(caches.match(r).then(m => m || fetch(r).then(res => { const k = res.clone(); caches.open(C).then(c => c.put(r, k)); return res; })));
  }
});
