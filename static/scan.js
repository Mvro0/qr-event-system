const $ = i => document.getElementById(i);
let busy = false, qr = null;
const ok = (t, c) => { $("ks").className = "status " + c; $("ks").textContent = t; };

async function api(url, opt) {
  const r = await fetch(url, opt);
  if (r.status === 401) { $("app").hidden = true; $("locked").hidden = false; throw new Error("401"); }
  return r.json();
}
async function ping() {
  try {
    const d = await api("/ping");
    $("who").textContent = "👋 " + d.name; $("stats").textContent = "دخل " + d.done + " من " + d.total;
    $("locked").hidden = true; $("app").hidden = false;
  } catch (e) { if (e.message !== "401") { $("locked").hidden = true; $("app").hidden = false; ok("مفيش اتصال بالسيرفر", "bad-t"); } }
}
function showRes(good, t, s) {
  const o = $("res"); o.className = "res " + (good ? "ok" : "bad");
  $("rt").textContent = t; $("rs").textContent = s || ""; o.hidden = false;
  if (navigator.vibrate) navigator.vibrate(good ? 80 : [120, 60, 120]);
  const end = () => { o.hidden = true; busy = false; };
  o.onclick = end; setTimeout(end, 3500);
}
function result(d) {
  if (d.valid) { showRes(true, "✅ " + d.name, "تذكرة #" + d.ticket + " — مجموعة " + d.group); ping(); }
  else showRes(false, "❌ " + d.reason, d.name || "");
}
async function onScan(text) {
  if (busy) return; busy = true;
  try { result(await api("/check", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ token: text.trim() }) })); }
  catch (e) { if (e.message !== "401") showRes(false, "مفيش اتصال", "اعمل scan تاني"); else busy = false; }
}
const startBtn = $("start");
if (startBtn && window.ICONS) {
  const si = startBtn.querySelector(".btn-ico");
  if (si) { si.innerHTML = window.ICONS.get("search"); si.style.width="18px"; si.style.height="18px"; si.style.display="inline-flex"; }
}
const photoLbl = document.querySelector("label[for='photo'], .stack label.btn");
if (photoLbl && window.ICONS) {
  const pi = photoLbl.querySelector(".btn-ico");
  if (pi) { pi.innerHTML = window.ICONS.get("upload"); pi.style.width="18px"; pi.style.height="18px"; pi.style.display="inline-flex"; }
}

$("start").onclick = async () => {
  try {
    qr = qr || new Html5Qrcode("reader");
    await qr.start({ facingMode: "environment" }, { fps: 10, qrbox: { width: 240, height: 240 } }, onScan, () => {});
    $("start").hidden = true;
  } catch { ok("الكاميرا المباشرة مش شغالة (محتاجة HTTPS وإذن الكاميرا). استخدم 'تصوير QR' أو البحث بالاسم.", "bad-t"); }
};
$("photo").onchange = async e => {
  const f = e.target.files[0]; if (!f) return;
  qr = qr || new Html5Qrcode("reader");
  try { onScan(await qr.scanFile(f, false)); }
  catch { showRes(false, "مقدرتش أقرأ الـ QR", "صوّر تاني أقرب وفي إضاءة أحسن"); }
  e.target.value = "";
};
let t;
$("q").oninput = () => { clearTimeout(t); t = setTimeout(search, 300); };
async function search() {
  const L = $("found"); L.replaceChildren();
  const q = $("q").value.trim(); if (q.length < 2) return;
  try {
    for (const p of await api("/lookup?q=" + encodeURIComponent(q))) {
      const li = document.createElement("li"), w = document.createElement("div"), b = document.createElement("button");
      w.textContent = "#" + p.id + " " + p.name + " — " + p.leader;
      b.className = "btn sm" + (p.used ? " ghost" : ""); b.textContent = p.used ? "دخل قبل كده" : "تسجيل دخول"; b.disabled = !!p.used;
      b.onclick = async () => { b.disabled = true; busy = true; result(await api("/enter/" + p.id, { method: "POST" })); search(); };
      li.append(w, b); L.append(li);
    }
    if (!L.children.length) L.innerHTML = "<li>مفيش نتايج</li>";
  } catch {}
}
if (!window.isSecureContext) ok("الكاميرا المباشرة محتاجة HTTPS. تقدر تستخدم 'تصوير QR' أو البحث.", "bad-t");
ping();
