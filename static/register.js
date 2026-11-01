const $ = i => document.getElementById(i);
let MAXF = 3, PRICE = 0;
const count = () => 1 + ($("friends").children.length);

function sum() {
  const n = count();
  const total = PRICE ? n * PRICE : 0;
  $("sum").innerHTML = "<span>عدد الأشخاص: " + n + "</span>" + (PRICE ? "<span>المطلوب تحويله: " + total + " جنيه</span>" : "<span>التسجيل مجاني</span>");
  $("add").hidden = n > MAXF;
}

fetch("/config").then(r => r.json()).then(c => {
  MAXF = c.max_friends || 3;
  PRICE = c.price || 0;
  $("mf").textContent = MAXF;
  $("event").textContent = c.event || "التسجيل";
  document.title = c.event || "التسجيل";
  const sp = $("spots");
  if (c.closed) {
    sp.textContent = "التسجيل اتقفل";
    sp.hidden = false;
    const btn = $("btn");
    if (btn) { btn.disabled = true; }
  } else if (c.badge !== null && c.badge !== undefined) {
    sp.textContent = "متبقي " + c.badge + " مكان";
    sp.hidden = false;
  }
  const addBtn = $("add");
  if (addBtn && window.ICONS) {
    const ai = document.createElement("span");
    ai.innerHTML = window.ICONS.get("user-plus");
    ai.style.width="18px"; ai.style.height="18px"; ai.style.display="inline-flex";
    addBtn.prepend(ai);
  }
  const subBtn = $("btn");
  if (subBtn && window.ICONS) {
    const si = document.createElement("span");
    si.innerHTML = window.ICONS.get("check");
    si.style.width="18px"; si.style.height="18px"; si.style.display="inline-flex";
    subBtn.prepend(si);
  }
  if (c.logo) {
    $("logo").src = c.logo;
    $("logo").hidden = false;
  }
  if (c.hero) {
    const hb = $("heroBanner");
    const hi = $("heroImg");
    if (hb && hi) {
      hi.src = c.hero;
      hb.hidden = false;
    }
  }
  const payBox = $("pay");
  const payNote = $("paynote");
  if (c.payment_note) {
    payNote.textContent = c.payment_note;
    payNote.hidden = false;
  } else {
    payNote.hidden = true;
    payNote.textContent = "";
  }

  const methods = $("paymethods");
  if (methods) methods.innerHTML = "";

  if (c.vodafone_cash) {
    const row = document.createElement("div");
    row.className = "pay-row";
    row.innerHTML =
      '<div class="pay-row-head"><div class="pay-row-title">فودافون كاش</div></div>' +
      '<div class="pay-row-value"><b dir="ltr">' + c.vodafone_cash + '</b><button type="button" class="btn ghost sm copy-pay" data-copy="' + c.vodafone_cash.replace(/"/g, "&quot;") + '"><span class="copy-icon"></span><span class="copy-text">نسخ</span></button></div>';
    methods.appendChild(row);
  }

  if (c.instapay) {
    const row = document.createElement("div");
    row.className = "pay-row";
    row.innerHTML =
      '<div class="pay-row-head"><div class="pay-row-title">إنستاباي</div></div>' +
      '<div class="pay-row-value"><b dir="ltr">' + c.instapay + '</b><button type="button" class="btn ghost sm copy-pay" data-copy="' + c.instapay.replace(/"/g, "&quot;") + '"><span class="copy-icon"></span><span class="copy-text">نسخ</span></button></div>';
    methods.appendChild(row);
  }

  if (methods && methods.children.length) {
    methods.querySelectorAll(".copy-pay").forEach(btn => {
      const ci = btn.querySelector(".copy-icon");
      const ct = btn.querySelector(".copy-text");
      if (window.ICONS && ci) { ci.innerHTML = window.ICONS.get("copy"); ci.style.width="18px"; ci.style.height="18px"; ci.style.display="inline-flex"; }
      btn.onclick = () => {
        const v = btn.getAttribute("data-copy") || "";
        if (!v) return;
        const done = () => { if (ct) ct.textContent = "اتنسخ"; setTimeout(() => { if (ct) ct.textContent = "نسخ"; }, 1400); };
        if (navigator.clipboard) {
          navigator.clipboard.writeText(v).then(done).catch(() => { prompt("انسخ", v); done(); });
        } else {
          prompt("انسخ", v);
          done();
        }
      };
    });
  }

  if (payBox) {
    payBox.hidden = !(c.payment_note || (methods && methods.children.length));
  }
  sum();
}).catch(() => {
  $("mf").textContent = MAXF;
  sum();
});

const pay = $("payment"), prev = document.querySelector(".drop img"), cap = document.querySelector(".drop span"), drop = document.querySelector(".drop");
if (pay) {
  pay.onchange = () => {
    const f = pay.files[0];
    if (!f) {
      prev.removeAttribute("src");
      prev.style.display = "none";
      cap.textContent = "اضغط لاختيار صورة أو اسحبها هنا";
      drop.classList.remove("has");
      return;
    }
    prev.src = URL.createObjectURL(f);
    prev.style.display = "block";
    cap.textContent = f.name.length > 28 ? f.name.slice(0, 25) + "..." : f.name;
    drop.classList.add("has");
  };
}

$("add").onclick = () => {
  if (count() > MAXF) return;
  const d = document.createElement("div");
  d.className = "friend";
  d.innerHTML =
    '<header><span>شخص معاك</span><button type="button" class="btn ghost sm"><span class="rm-icon"></span><span>حذف</span></button></header>' +
    '<div class="grid two"><div><label>الاسم بالكامل</label><input class="fn" autocomplete="off" placeholder="اسم الشخص"></div>' +
    '<div><label>الإيميل</label><input class="fe" type="email" dir="ltr" inputmode="email" autocomplete="off" placeholder="name@example.com"></div></div>';
  const rb = d.querySelector("button");
  const rmi = rb.querySelector(".rm-icon");
  if (window.ICONS && rmi) { rmi.innerHTML = window.ICONS.get("stop-circle"); rmi.style.width="18px"; rmi.style.height="18px"; rmi.style.display="inline-flex"; }
  rb.onclick = () => { d.remove(); sum(); };
  $("friends").append(d);
  sum();
  d.scrollIntoView({ behavior: "smooth", block: "nearest" });
};

$("form").addEventListener("submit", async e => {
  e.preventDefault();
  const m = $("msg"), b = $("btn");
  const bad = t => { m.className = "msg bad-t"; m.textContent = t; };
  if (!$("name").value.trim() || !$("phone").value.trim() || !$("email").value.trim()) {
    return bad("كمّل بياناتك الأساسية أولاً.");
  }
  const fr = [...$("friends").children].map(d => ({ name: d.querySelector(".fn").value, email: d.querySelector(".fe").value }));
  if (fr.some(f => !f.name.trim() || !f.email.trim())) {
    return bad("كمّل اسم وإيميل كل شخص مضاف أو احذفه.");
  }
  if (!pay.files[0]) {
    return bad("ارفع صورة التحويل عشان نراجع طلبك.");
  }
  const f = new FormData();
  f.append("name", $("name").value);
  f.append("phone", $("phone").value);
  f.append("email", $("email").value);
  f.append("friends", JSON.stringify(fr));
  f.append("website", $("website").value);
  f.append("payment", pay.files[0]);
  b.disabled = true;
  b.textContent = "جارِ الإرسال...";
  m.className = "msg";
  m.textContent = "بيتم إرسال الطلب، برجاء الانتظار...";
  try {
    const r = await fetch("/register", { method: "POST", body: f });
    const d = await r.json();
    if (r.ok) {
      $("box").innerHTML =
        '<div class="done"><div class="tick"></div><h2>وصلنا طلبك بنجاح</h2><p>هنراجع صورة التحويل، ولو اتقبل الطلب هيوصل QR لكل شخص على إيميله. يفضل تشوف صندوق الرسائل أو السبام.</p></div>';
      window.scrollTo({ top: 0, behavior: "smooth" });
      return;
    }
    bad(typeof d.detail === "string" ? d.detail : "مفيش حاجة، راجع البيانات والصورة وحاول تاني.");
  } catch {
    bad("فيه مشكلة في الاتصال، جرّب تاني.");
  }
  b.disabled = false;
  b.textContent = "إرسال الطلب";
});
