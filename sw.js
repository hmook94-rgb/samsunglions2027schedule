// 인터넷이 되면 항상 최신 화면·데이터를 먼저 받고(network-first), 안 되면 저장본을 씁니다.
// 엠블럼·아이콘 같은 그림만 저장본을 먼저 씁니다.
const CACHE = "samsung-2027-v7";
const SHELL = ["./", "index.html", "manifest.webmanifest", "icons/icon-192.png", "icons/icon-512.png", "data/games.json"];

self.addEventListener("install", e => {
  // cache: "reload" → 브라우저 임시 저장(최대 10분)을 건너뛰고 서버의 최신 파일을 저장
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(SHELL.map(u => new Request(u, { cache: "reload" })))).then(() => self.skipWaiting()));
});

self.addEventListener("activate", e => {
  e.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k !== CACHE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});

const fresh = req => fetch(req, { cache: "no-cache" }).then(r => {
  if (r.ok) { const copy = r.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
  return r;
});

self.addEventListener("fetch", e => {
  const req = e.request;
  if (req.method !== "GET") return;
  const url = new URL(req.url);
  const same = url.origin === location.origin;
  const isPicture = same && /\.(png|jpg|jpeg|webp|gif|svg)$/i.test(url.pathname);
  if (same && !isPicture) {
    // 화면(index.html), 데이터(games.json), 스크립트: 최신 먼저, 실패하면 저장본
    e.respondWith(fresh(req).catch(() => caches.match(req, { ignoreSearch: true }).then(hit => hit || caches.match("index.html"))));
    return;
  }
  // 그림·글꼴: 저장본 먼저
  e.respondWith(caches.match(req).then(hit => hit || fetch(req).then(r => {
    if (r.ok && (same || /fonts\.(googleapis|gstatic)\.com|cdn\.jsdelivr\.net/.test(url.host))) { const copy = r.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
    return r;
  })));
});
