const BASE = location.pathname.replace(/\/$/, ""), $ = i => document.getElementById(i);
const LAB = { pending: "قيد المراجعة", accepted: "مقبول", rejected: "مرفوض", team: "المتطوعين", settings: "الإعدادات" };
let cur = "pending", PRICE = 0, timer;
function el(t, c, x) { const e = document.createElement(t); if (c) e.className = c; if (x != null) e.textContent = x; return e; }
function iconSpan(name) {
  const s = document.createElement("span");
  s.className = "btn-ico";
  if (window.ICONS) s.innerHTML = window.ICONS.get(name) || "";
  s.style.width="18px"; s.style.height="18px"; s.style.display="inline-flex";
  return s;
}
function badgeWrap() {
  const w = document.createElement("div");
  w.className = "card-header";
  const b = document.createElement("div");
  b.className = "card-badge";
  if (window.ICONS) { const iv = document.createElement("div"); iv.innerHTML = window.ICONS.get("user"); iv.style.width="26px"; iv.style.height="26px"; b.append(iv); }
  w.append(b);
  const t = document.createElement("div");
  t.className = "card-head-text";
  w.append(t);
  w._title = t;
  return w;
}
async function api(p, o) { const r = await fetch(BASE + p, o); if (!r.ok) throw new Error(r.status); return r.json(); }
const post = (p, b) => api(p, { method: "POST", headers: { "Content-Type": "application/json" }, body: b ? JSON.stringify(b) : undefined });
$("sheet").href = BASE + "/sheet";
$("backup").href = BASE + "/backup";
if (window.ICONS) {
  const sh = $("sheet"); const bi = $("backup");
  if (sh) { const si = iconSpan("link"); sh.prepend(si); }
  if (bi) { const ii = iconSpan("copy"); bi.prepend(ii); }
}
$("lb").onclick = () => $("lb").hidden = true;
$("q").oninput = () => { clearTimeout(timer); timer = setTimeout(load, 280); };
const zoom = s => { const img = $("lb").firstElementChild; if (img) img.src = s; $("lb").hidden = false; };

async function load() {
  const qv = encodeURIComponent($("q").value || "");
  const status = cur === "team" || cur === "settings" ? "pending" : cur;
  const d = await api("/list?status=" + status + "&q=" + qv).catch(() => ({ rows: [], counts: {}, price: 0 }));
  PRICE = d.price || 0;
  const qel = $("q");
  if (qel) qel.hidden = cur === "team" || cur === "settings";
  $("tabs").replaceChildren();
  for (const s of Object.keys(LAB)) {
    const count = s === "team" || s === "settings" ? "" : " (" + (d.counts[s] || 0) + ")";
    const b = el("button", "tab" + (s === cur ? " on" : ""), LAB[s] + count);
    b.onclick = () => { cur = s; load(); };
    $("tabs").append(b);
  }
  if (cur === "team") team();
  else if (cur === "settings") settings();
  else render(d.rows);
}

function render(rows) {
  const L = $("list");
  L.replaceChildren();
  if (!rows.length) {
    const empty = el("article", "card span");
    empty.append(el("h3", null, "مفيش طلبات هنا"), el("p", null, "جرب تغيير التبويب أو مسح البحث."));
    L.append(empty);
    return;
  }
  for (const r of rows) {
    const c = el("article", "card");
    const hw = badgeWrap();
    const ht = hw._title;
    ht.append(el("h3", null, "#" + r.id + " — " + r.name));
    ht.append(el("div", "sub", (r.phone || "") + (r.phone && r.email ? " | " : "") + (r.email || "")));
    ht.append(el("div", "sub", r.created_at || ""));
    c.append(hw);
    if (PRICE) {
      const sumP = el("p", null, "المطلوب: " + (r.attendees.length * PRICE) + " جنيه • عدد الأشخاص: " + r.attendees.length);
      c.append(sumP);
    }
    if (r.note) {
      const note = el("p", "bad-t", "ملاحظة: " + r.note);
      c.append(note);
    }
    const src = BASE + "/file/" + r.id;
    if (cur === "pending") {
      const im = el("div", "imgs");
      const f = el("figure");
      const i = new Image();
      i.loading = "lazy";
      i.alt = "صورة التحويل";
      i.src = src;
      i.onclick = () => zoom(src);
      f.append(i, el("figcaption", null, "اضغط للتكبير"));
      im.append(f);
      c.append(im);
    } else {
      const a = el("a", "btn ghost sm", "عرض صورة التحويل");
      a.href = src;
      a.target = "_blank";
      a.rel = "noopener";
      if (window.ICONS) { a.prepend(iconSpan("upload")); }
      c.append(a);
    }
    const ul = el("ul", "people");
    for (const a of r.attendees) {
      const li = el("li");
      const w = el("div");
      w.append(el("b", null, a.name + " "), el("span", "tag", a.is_leader ? "صاحب الطلب" : "مرافق"));
      w.append(el("div", "meta", a.email));
      li.append(w);
      if (cur === "accepted") {
        const st = el("span", a.used ? "ok-t" : a.email_sent ? "ok-t" : "bad-t", a.used ? "دخل ✔" : a.email_sent ? "اترسل QR ✓" : "لم يرسل بعد");
        li.append(st);
        if (!a.email_sent && !a.used) {
          const b = el("button", "btn ghost sm", "إعادة الإرسال");
          if (window.ICONS) { b.prepend(iconSpan("link")); }
          b.onclick = async () => { b.disabled = true; b.textContent = "جاري الإرسال..."; try { await post("/resend/" + a.id); b.textContent = "في الطابور"; } catch { b.disabled = false; b.textContent = "إعادة الإرسال"; } };
          li.append(b);
        }
      }
      ul.append(li);
    }
    c.append(ul);
    const row = el("div", "acts");
    if (cur !== "accepted") {
      const b = el("button", "btn ok", "قبول وإرسال التذاكر");
      if (window.ICONS) { b.prepend(iconSpan("check")); }
      b.onclick = async () => { b.disabled = true; b.textContent = "جاري القبول..."; try { await post("/decide", { id: r.id, action: "accept" }); load(); } catch { b.disabled = false; b.textContent = "قبول وإرسال التذاكر"; } };
      row.append(b);
    }
    if (cur !== "rejected") {
      const b = el("button", "btn bad", cur === "accepted" ? "إلغاء القبول" : "رفض الطلب");
      if (window.ICONS) { b.prepend(iconSpan("stop-circle")); }
      b.onclick = async () => {
        const n = prompt("سبب الرفض (سيصل للإيميل إن وُجد)");
        if (n === null) return;
        b.disabled = true;
        try { await post("/decide", { id: r.id, action: "reject", note: n }); load(); } catch { b.disabled = false; }
      };
      row.append(b);
    }
    c.append(row);
    L.append(c);
  }
}

async function team() {
  const L = $("list");
  L.replaceChildren();
  const f = el("article", "card span");
  const fwrap = badgeWrap();
  const fht = fwrap._title;
  fht.append(el("h3", null, "إضافة متطوع"));
  fht.append(el("div", "sub", "كل متطوع يحصل على رابط خاص به للدخول لصفحة الفحص. يقدر المنظم إيقافه في أي وقت."));
  f.append(fwrap);
  const row = el("div", "row2");
  const inp = el("input");
  inp.placeholder = "اسم المتطوع";
  inp.maxLength = 60;
  const add = el("button", "btn", "إضافة متطوع");
  if (window.ICONS) { add.prepend(iconSpan("user-plus")); }
  add.onclick = async () => {
    const name = inp.value.trim();
    if (name.length < 2) return;
    add.disabled = true;
    try { await post("/team", { name }); inp.value = ""; load(); } catch { add.disabled = false; }
  };
  row.append(inp, add);
  f.append(row);
  L.append(f);
  let list;
  try { list = await api("/team"); } catch { list = []; }
  for (const v of list) {
    const c = el("article", "card");
    const wwrap = badgeWrap();
    if (window.ICONS) {
      const iv = wwrap.querySelector(".card-badge > div");
      if (iv) iv.innerHTML = window.ICONS.get("user");
    }
    const wht = wwrap._title;
    wht.append(el("h3", null, v.name + (v.active ? "" : " • موقوف")));
    wht.append(el("div", "sub", "آخر ظهور: " + (v.last_seen || "—") + " | عدد الفحوصات: " + (v.scans || 0)));
    c.append(wwrap);
    const link = location.origin + "/v/" + v.token;
    const a = el("div", "stack");
    const cp = el("button", "btn ghost block", "نسخ الرابط");
    if (window.ICONS) { cp.prepend(iconSpan("copy")); }
    cp.onclick = () => {
      if (navigator.clipboard) {
        navigator.clipboard.writeText(link).then(() => { cp.innerHTML = ""; cp.append(iconSpan("check")); const t = document.createElement("span"); t.textContent = "اتنسخ"; cp.append(t); setTimeout(() => { cp.innerHTML = ""; cp.append(iconSpan("copy")); const t2 = document.createElement("span"); t2.textContent = "نسخ الرابط"; cp.append(t2); }, 1400); });
      } else {
        prompt("انسخ الرابط", link);
      }
    };
    const wa = el("a", "btn ghost block", "مشاركة واتساب");
    if (window.ICONS) { wa.prepend(iconSpan("share")); }
    wa.href = "https://wa.me/?text=" + encodeURIComponent("رابط فحص التذاكر: " + link);
    wa.target = "_blank";
    wa.rel = "noopener";
    const tg = el("button", "btn block " + (v.active ? "bad" : ""), v.active ? "إيقاف" : "تفعيل");
    if (window.ICONS) { tg.prepend(iconSpan(v.active ? "stop-circle" : "check")); }
    tg.onclick = async () => { tg.disabled = true; try { await post("/team/" + v.id + "/toggle"); load(); } catch { tg.disabled = false; } };
    a.append(cp, wa, tg);
    c.append(a);
    L.append(c);
  }
}

async function settings() {
  const s = await api("/settings").catch(() => ({ badge_mode: "hidden", badge_number: 0, payment_note: "", vodafone_cash: "", instapay: "", real_remaining: 0, capacity: 0 }));
  const L = $("list");
  L.replaceChildren();
  const c = el("article", "card span");
  const sw = badgeWrap();
  if (window.ICONS) {
    const iv = sw.querySelector(".card-badge > div");
    if (iv) iv.innerHTML = window.ICONS.get("settings");
  }
  const sht = sw._title;
  sht.append(el("h3", null, "إعدادات الفعالية"));
  sht.append(el("div", "sub", "المتبقي الحقيقي الآن: " + (s.real_remaining || 0) + " من " + (s.capacity || 0)));
  c.append(sw);
  const field = (label, node) => { const d = el("div", "fld"); d.append(el("label", null, label), node); c.append(d); return node; };
  const mode = el("select");
  for (const [v, t] of [["hidden", "مخفي"], ["real", "يظهر المتبقي الحقيقي"], ["custom", "يظهر رقم مخصص"]]) {
    const o = el("option", null, t);
    o.value = v;
    mode.append(o);
  }
  mode.value = s.badge_mode || "hidden";
  field("عرض عدد الأماكن في صفحة التسجيل", mode);
  const num = el("input");
  num.type = "number";
  num.min = 0;
  num.max = 100000;
  num.value = s.badge_number || 0;
  const nf = field("الرقم المخصص للعرض", num).parentElement;
  const sync = () => { if (nf) nf.hidden = mode.value !== "custom"; };
  mode.onchange = sync;
  sync();
  const note = el("textarea");
  note.rows = 2;
  note.value = s.payment_note || "";
  field("تعليمات التحويل (اختياري)", note);
  const vc = el("input");
  vc.dir = "ltr";
  vc.inputmode = "tel";
  vc.value = s.vodafone_cash || "";
  vc.placeholder = "01xxxxxxxxx";
  field("رقم فودافون كاش (يظهر في صف لوحده)", vc);
  const ip = el("input");
  ip.dir = "ltr";
  ip.value = s.instapay || "";
  ip.placeholder = "@username أو رقم إنستاباي";
  field("رقم / حساب إنستاباي (يظهر في صف لوحده)", ip);
  const msg = el("div", "msg");
  const save = el("button", "btn", "حفظ الإعدادات");
  if (window.ICONS) { save.prepend(iconSpan("check")); }
  save.onclick = async () => {
    save.disabled = true;
    save.textContent = "جاري الحفظ...";
    try {
      await post("/settings", { badge_mode: mode.value, badge_number: +num.value || 0, payment_note: note.value, vodafone_cash: vc.value, instapay: ip.value });
      msg.className = "msg ok-t";
      msg.textContent = "تم الحفظ بنجاح";
    } catch {
      msg.className = "msg bad-t";
      msg.textContent = "راجع البيانات، تأكد من صيغة الأرقام/الحساب.";
    }
    save.disabled = false;
    save.textContent = "حفظ الإعدادات";
  };
  c.append(save, msg);
  L.append(c);
}

load().catch(() => {
  const L = $("list");
  L.replaceChildren();
  const e = el("article", "card span");
  e.append(el("h3", null, "حدث خطأ"), el("p", "bad-t", "تعذر تحميل البيانات. تأكد من صلاحيات الدخول."));
  L.append(e);
});
