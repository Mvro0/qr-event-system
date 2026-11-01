import csv, io, json, os, re, secrets, smtplib, sqlite3, threading, time, uuid
import asyncio
from collections import defaultdict, deque
from contextlib import asynccontextmanager, contextmanager
from email.message import EmailMessage
from pathlib import Path
from typing import Any, cast

import anyio
from anyio import to_thread

import aiosqlite
import qrcode
from dotenv import load_dotenv
from fastapi import (APIRouter, BackgroundTasks, Cookie, Depends, FastAPI, File, Form,
                     HTTPException, Request, UploadFile)
from fastapi.responses import FileResponse, JSONResponse, RedirectResponse
from fastapi.security import HTTPBasic, HTTPBasicCredentials
from fastapi.staticfiles import StaticFiles
from PIL import Image
from pydantic import BaseModel, EmailStr, TypeAdapter
from starlette.background import BackgroundTask
from starlette.concurrency import run_in_threadpool

db_semaphore = asyncio.Semaphore(50)
write_sheet_lock = asyncio.Lock()
_last_write_ts = 0.0
_WRITE_SHEET_EVERY = 3.0

load_dotenv()


@asynccontextmanager
async def lifespan(app: FastAPI):
    try:
        to_thread.current_default_thread_limiter().total_tokens = 50
    except Exception:
        pass
    yield


def env(key: str, default: str = "") -> str:
    return (os.getenv(key) or default).strip()


SMTP_USER, SMTP_PASSWORD = env("SMTP_USER"), env("SMTP_PASSWORD").replace(" ", "")
SMTP_HOST, SMTP_PORT = env("SMTP_HOST", "smtp.gmail.com"), int(env("SMTP_PORT", "465"))
ADMIN_PATH, ADMIN_USER, ADMIN_PASSWORD = env("ADMIN_PATH"), env("ADMIN_USER"), env("ADMIN_PASSWORD")
MAX_SEATS, TICKET_PRICE = int(env("MAX_SEATS", "3000")), int(env("TICKET_PRICE", "0"))
EVENT_NAME, PAYMENT_NOTE = env("EVENT_NAME", "Event"), env("PAYMENT_NOTE")
VODAFONE_CASH = env("VODAFONE_CASH")
INSTAPAY = env("INSTAPAY")
MAX_FRIENDS, MAX_UPLOAD = 4, 6 * 1024 * 1024
UPLOADS = Path("uploads")
UPLOADS.mkdir(exist_ok=True)
SHEET, sheet_lock = "accepted.csv", threading.Lock()

if not (re.fullmatch(r"[A-Za-z0-9_-]{12,}", ADMIN_PATH) and ADMIN_USER and len(ADMIN_PASSWORD) >= 10):
    raise SystemExit("Set ADMIN_PATH (12+ chars), ADMIN_USER and ADMIN_PASSWORD (10+ chars) in .env")

app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None, lifespan=lifespan)


# ---------- database ----------
@contextmanager
def db():
    c = sqlite3.connect("event.db", timeout=30, isolation_level=None)
    c.row_factory = sqlite3.Row
    cur = c.cursor()
    cur.execute("PRAGMA journal_mode=WAL;")
    cur.execute("PRAGMA synchronous=NORMAL;")
    cur.execute("PRAGMA busy_timeout=5000;")
    cur.execute("PRAGMA temp_store=MEMORY;")
    cur.execute("PRAGMA cache_size=-20000;")
    cur.execute("PRAGMA mmap_size=268435456;")
    cur.close()
    try:
        yield c
    finally:
        c.close()


@asynccontextmanager
async def adb():
    async with db_semaphore:
        c = await aiosqlite.connect("event.db", timeout=60)
        c.row_factory = aiosqlite.Row
        cur = await c.cursor()
        await cur.execute("PRAGMA journal_mode=WAL;")
        await cur.execute("PRAGMA synchronous=NORMAL;")
        await cur.execute("PRAGMA busy_timeout=60000;")
        await cur.execute("PRAGMA temp_store=MEMORY;")
        await cur.execute("PRAGMA cache_size=-20000;")
        await cur.execute("PRAGMA mmap_size=268435456;")
        await cur.execute("PRAGMA optimize;")
        await cur.close()
        try:
            yield c
        finally:
            await c.close()


with db() as _c:
    cols = [r["name"] for r in _c.execute("PRAGMA table_info(registrations)")]
    if "id_file" in cols or "companions" in cols:
        raise SystemExit("Old database found. Stop the server and run: rm -rf event.db* uploads accepted.csv")
    _c.executescript("""
    CREATE TABLE IF NOT EXISTS registrations (
      id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, phone TEXT NOT NULL, email TEXT NOT NULL,
      status TEXT NOT NULL DEFAULT 'pending', payment_file TEXT NOT NULL, note TEXT,
      created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, decided_at TIMESTAMP);
    CREATE TABLE IF NOT EXISTS attendees (
      id INTEGER PRIMARY KEY AUTOINCREMENT, reg_id INTEGER NOT NULL, name TEXT NOT NULL, email TEXT NOT NULL,
      is_leader INTEGER NOT NULL DEFAULT 0, token TEXT NOT NULL UNIQUE, email_sent INTEGER NOT NULL DEFAULT 0,
      used INTEGER NOT NULL DEFAULT 0, used_at TIMESTAMP, scanned_by INTEGER);
    CREATE TABLE IF NOT EXISTS volunteers (
      id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, token TEXT NOT NULL UNIQUE,
      active INTEGER NOT NULL DEFAULT 1, last_seen TIMESTAMP, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
    CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL);
    CREATE INDEX IF NOT EXISTS idx_att_token ON attendees(token);
    CREATE INDEX IF NOT EXISTS idx_att_reg_id ON attendees(reg_id);
    CREATE INDEX IF NOT EXISTS idx_att_used ON attendees(used);
    CREATE INDEX IF NOT EXISTS idx_att_scanned_by ON attendees(scanned_by);
    CREATE INDEX IF NOT EXISTS idx_reg_status ON registrations(status);
    CREATE INDEX IF NOT EXISTS idx_reg_id ON registrations(id);
    CREATE INDEX IF NOT EXISTS idx_vol_token ON volunteers(token);
    CREATE INDEX IF NOT EXISTS idx_vol_active ON volunteers(active);""")


# ---------- security: headers, body limit, rate limits ----------
CSP = ("default-src 'self'; script-src 'self'; style-src 'self' https://fonts.googleapis.com; "
       "font-src https://fonts.gstatic.com; img-src 'self' blob: data:; connect-src 'self'; "
       "frame-ancestors 'none'; base-uri 'none'; form-action 'self'")


def is_https(r: Request) -> bool:
    return r.url.scheme == "https" or r.headers.get("x-forwarded-proto") == "https"


@app.middleware("http")
async def secure(request: Request, call_next):
    if request.url.path == "/register" and int(request.headers.get("content-length") or 0) > MAX_UPLOAD + 2**20:
        return JSONResponse({"detail": "حجم الصورة كبير"}, 413)
    resp = await call_next(request)
    resp.headers.update({"Content-Security-Policy": CSP, "X-Content-Type-Options": "nosniff",
                         "X-Frame-Options": "DENY", "Referrer-Policy": "no-referrer",
                         "Permissions-Policy": "camera=(self), microphone=(), geolocation=()"})
    if is_https(request):
        resp.headers["Strict-Transport-Security"] = "max-age=31536000"
    return resp


class Limiter:
    """Per-IP sliding window with reverse proxy support."""
    def __init__(self, n: int, secs: int):
        self.n, self.secs, self.hits = n, secs, defaultdict(deque)

    def _ip(self, r: Request) -> str:
        xf = r.headers.get("x-forwarded-for")
        if xf:
            ip = xf.split(",")[0].strip()
            if ip and ip not in ("127.0.0.1", "::1", ""):
                return ip
        xr = r.headers.get("x-real-ip")
        if xr:
            ip = xr.strip()
            if ip and ip not in ("127.0.0.1", "::1", ""):
                return ip
        ip = r.client.host if r.client else ""
        if ip in ("", "127.0.0.1", "::1"):
            return ""
        return ip

    def blocked(self, r: Request) -> bool:
        ip = self._ip(r)
        if not ip:
            return False
        q = self.hits[ip]
        while q and time.time() - q[0] > self.secs:
            q.popleft()
        return len(q) >= self.n

    def add(self, r: Request):
        ip = self._ip(r)
        if ip:
            self.hits[ip].append(time.time())


reg_limit, auth_fail, link_fail = Limiter(10, 3600), Limiter(8, 900), Limiter(20, 600)


# ---------- helpers ----------
def _process_image(data: bytes) -> str:
    if len(data) > MAX_UPLOAD:
        raise ValueError("الصورة أكبر من 6MB")
    try:
        img = Image.open(io.BytesIO(data))
        img.load()
    except Exception:
        raise ValueError("الملف مش صورة صالحة (JPG / PNG / WebP)")
    img = img.convert("RGB")
    img.thumbnail((1800, 1800))
    name = uuid.uuid4().hex + ".jpg"
    img.save(UPLOADS / name, "JPEG", quality=85)
    return name


def save_image(up: UploadFile) -> str:
    data = up.file.read(MAX_UPLOAD + 1)
    return _process_image(data)


def norm_phone(p: str) -> str:
    p = re.sub(r"^(\+20|0020)", "0", re.sub(r"[\s\-()]", "", p))
    return p if re.fullmatch(r"01[0125]\d{8}", p) else ""


def clean_email(e: str) -> str:
    try:
        return str(TypeAdapter(EmailStr).validate_python(e.strip())).lower()
    except Exception:
        return ""


def safe(v) -> str:
    v = str(v)
    return "'" + v if v[:1] in "=+-@\t\r" else v


async def seats_used(c) -> int:
    cur = await c.execute("SELECT COUNT(*) FROM attendees a JOIN registrations g ON g.id=a.reg_id "
                          "WHERE g.status!='rejected'")
    r = await cur.fetchone()
    return r[0] if r else 0


def _seats_used_sync() -> int:
    with db() as c:
        r = c.execute("SELECT COUNT(*) FROM attendees a JOIN registrations g ON g.id=a.reg_id "
                      "WHERE g.status!='rejected'").fetchone()
        return r[0] if r else 0


async def write_sheet():
    async with adb() as c:
        cur = await c.execute("SELECT a.*, g.name AS leader, g.phone FROM attendees a JOIN registrations g ON g.id=a.reg_id "
                              "WHERE g.status='accepted' ORDER BY a.reg_id, a.is_leader DESC, a.id")
        rows = await cur.fetchall()

    def _ws():
        with sheet_lock:
            with open(SHEET + ".tmp", "w", newline="", encoding="utf-8-sig") as f:
                w = csv.writer(f)
                w.writerow(["Ticket", "Name", "Email", "Role", "Group leader", "Group phone", "Checked in", "Checked in at"])
                for r in rows:
                    w.writerow([r["id"], safe(r["name"]), safe(r["email"]), "leader" if r["is_leader"] else "friend",
                                safe(r["leader"]), safe(r["phone"]), "yes" if r["used"] else "no", r["used_at"] or ""])
            os.replace(SHEET + ".tmp", SHEET)

    await run_in_threadpool(_ws)


async def _delayed_write_sheet():
    async with write_sheet_lock:
        global _last_write_ts
        now = time.time()
        if now - _last_write_ts < _WRITE_SHEET_EVERY:
            await anyio.sleep(_WRITE_SHEET_EVERY - (now - _last_write_ts) + 0.05)
        now2 = time.time()
        if now2 - _last_write_ts >= _WRITE_SHEET_EVERY:
            _last_write_ts = now2
            try:
                await write_sheet()
            except Exception:
                pass


# ---------- email ----------
def _smtp_send(m: EmailMessage):
    m["From"] = SMTP_USER
    s = (smtplib.SMTP_SSL(SMTP_HOST, SMTP_PORT, timeout=25) if SMTP_PORT == 465
         else smtplib.SMTP(SMTP_HOST, SMTP_PORT, timeout=25))
    with s:
        if SMTP_PORT != 465:
            s.starttls()
        s.login(SMTP_USER, SMTP_PASSWORD)
        s.send_message(m)


def smtp_send(m: EmailMessage):
    _smtp_send(m)


async def send_qr_email(aid: int):
    async with adb() as c:
        cur = await c.execute("SELECT a.*, g.name AS leader FROM attendees a JOIN registrations g ON g.id=a.reg_id "
                              "WHERE a.id=?", (aid,))
        r = await cur.fetchone()
    if not r:
        return
    try:
        buf = io.BytesIO()
        qrcode.make(r["token"]).save(buf, kind="PNG")
        m = EmailMessage()
        m["Subject"], m["To"] = f"تذكرتك لـ {EVENT_NAME}", r["email"]
        extra = "" if r["is_leader"] else f"\nتم تسجيلك ضمن مجموعة {r['leader']}."
        m.set_content(f"أهلاً {r['name']}،\n\nطلب التسجيل اتقبل ✅{extra}\nرقم التذكرة: {r['id']}\n\n"
                      "اعرض الـ QR المرفق عند الدخول. الكود شخصي ليك إنت بس، وبيتستخدم مرة واحدة.")
        m.add_attachment(buf.getvalue(), maintype="image", subtype="png", filename="ticket-qr.png")
        await run_in_threadpool(_smtp_send, m)
        async with adb() as c:
            await c.execute("UPDATE attendees SET email_sent=1 WHERE id=?", (aid,))
            await c.commit()
    except Exception as e:
        print(f"Email failed for {r['email']}: {e}")


async def send_group(rid: int):
    async with adb() as c:
        cur = await c.execute("SELECT id FROM attendees WHERE reg_id=? ORDER BY id", (rid,))
        ids = [row[0] for row in await cur.fetchall()]
    for i in ids:
        await send_qr_email(i)
        await anyio.sleep(0.2)


async def send_rejection(rid: int):
    async with adb() as c:
        cur = await c.execute("SELECT name, email, note FROM registrations WHERE id=?", (rid,))
        r = await cur.fetchone()
    if not r:
        return
    r_dict = dict(r)
    try:
        m = EmailMessage()
        m["Subject"], m["To"] = f"بخصوص طلبك لـ {EVENT_NAME}", r_dict["email"]
        m.set_content(f"أهلاً {r_dict['name']}،\n\nللأسف طلب التسجيل ما اتقبلش."
                      + (f"\nالسبب: {r_dict['note']}" if r_dict["note"] else "")
                      + "\nتقدر تسجّل تاني من نفس الصفحة بعد التصحيح.")
        await run_in_threadpool(_smtp_send, m)
    except Exception as e:
        print(f"Rejection email failed for {r_dict.get('email')}: {e}")


# ---------- public ----------
async def get_settings() -> dict:
    async with adb() as c:
        cur = await c.execute("SELECT key, value FROM settings")
        rows = await cur.fetchall()
        s = {r["key"]: r["value"] for r in rows}
    return {"badge_mode": s.get("badge_mode", "hidden"), "badge_number": int(s.get("badge_number") or 0),
            "payment_note": s.get("payment_note", PAYMENT_NOTE), "vodafone_cash": s.get("vodafone_cash", VODAFONE_CASH),
            "instapay": s.get("instapay", INSTAPAY)}


def brand_asset(*names: str) -> str:
    for n in names:
        if (Path("static/brand") / n).is_file():
            return f"/static/brand/{n}"
    return ""


@app.get("/config")
async def config():
    async with adb() as c:
        cur = await c.execute("SELECT COUNT(*) FROM attendees a JOIN registrations g ON g.id=a.reg_id "
                              "WHERE g.status!='rejected'")
        row = await cur.fetchone()
        used = row[0] if row else 0
        real = max(MAX_SEATS - used, 0)
    s = await get_settings()
    badge = real if s["badge_mode"] == "real" else s["badge_number"] if s["badge_mode"] == "custom" else None
    return {"event": EVENT_NAME, "payment_note": s["payment_note"], "vodafone_cash": s["vodafone_cash"],
            "instapay": s.get("instapay", INSTAPAY),
            "price": TICKET_PRICE, "closed": real <= 0, "badge": badge, "max_friends": MAX_FRIENDS,
            "logo": brand_asset("logo.svg", "logo.png", "logo.webp"),
            "hero": brand_asset("hero.jpg", "hero.webp", "hero.png")}


@app.post("/register")
async def register(request: Request, name: str = Form(...), phone: str = Form(...), email: str = Form(...),
                   friends: str = Form("[]"), website: str = Form(""), payment: UploadFile = File(...)):
    if website:
        return {"status": "ok"}
    if reg_limit.blocked(request):
        raise HTTPException(429, "محاولات كتير، جرّب بعد شوية")
    name, phone_n, email_n = name.strip(), norm_phone(phone), clean_email(email)
    if not 3 <= len(name) <= 100:
        raise HTTPException(400, "اكتب الاسم بالكامل")
    if not phone_n:
        raise HTTPException(400, "رقم الموبايل مش صحيح (مثال: 01012345678)")
    if not email_n:
        raise HTTPException(400, "الإيميل مش صحيح")
    people = [(name, email_n, 1)]
    try:
        fl = json.loads(friends)
        if not isinstance(fl, list) or len(fl) > MAX_FRIENDS:
            raise ValueError
        for f in fl:
            fn, fe = str(f.get("name", "")).strip(), clean_email(str(f.get("email", "")))
            if not 3 <= len(fn) <= 100 or not fe:
                raise ValueError
            people.append((fn, fe, 0))
    except Exception:
        raise HTTPException(400, f"راجع بيانات الأصدقاء (اسم وإيميل صحيح لكل واحد، بحد أقصى {MAX_FRIENDS})")
    emails = [p[1] for p in people]
    if len(set(emails)) != len(emails):
        raise HTTPException(400, "كل شخص لازم يكون له إيميل مختلف")
    reg_limit.add(request)
    data = await payment.read()
    try:
        pf = await run_in_threadpool(_process_image, data)
    except ValueError as e:
        raise HTTPException(400, str(e))
    async with adb() as c:
        try:
            marks = ",".join("?" * len(emails))
            cur = await c.execute("SELECT a.email FROM attendees a JOIN registrations g ON g.id=a.reg_id "
                                  f"WHERE g.status!='rejected' AND a.email IN ({marks}) LIMIT 1", emails)
            dup = await cur.fetchone()
            if dup:
                raise HTTPException(409, f"الإيميل {dup[0]} مسجّل قبل كده")
            if await seats_used(c) + len(people) > MAX_SEATS:
                raise HTTPException(400, "للأسف الأماكن خلصت")
            cur = await c.execute("INSERT INTO registrations (name,phone,email,payment_file) VALUES (?,?,?,?)",
                                  (name, phone_n, email_n, pf))
            rid = cur.lastrowid
            for n, e, lead in people:
                await c.execute("INSERT INTO attendees (reg_id,name,email,is_leader,token) VALUES (?,?,?,?,?)",
                                (rid, n, e, lead, secrets.token_urlsafe(16)))
            await c.commit()
        except HTTPException:
            try:
                await c.rollback()
            except Exception:
                pass
            (UPLOADS / pf).unlink(missing_ok=True)
            raise
        except BaseException:
            try:
                await c.rollback()
            except Exception:
                pass
            (UPLOADS / pf).unlink(missing_ok=True)
            raise
    return {"status": "ok", "id": rid}


# ---------- volunteers ----------
async def current_volunteer(vol: str | None = Cookie(default=None)) -> dict:
    if vol:
        async with adb() as c:
            cur = await c.execute("SELECT id, name FROM volunteers WHERE token=? AND active=1", (vol,))
            v = await cur.fetchone()
        if v:
            return dict(v)
    raise HTTPException(401, "Not authorized")


@app.get("/v/{token}")
async def volunteer_login(token: str, request: Request):
    if link_fail.blocked(request):
        raise HTTPException(429)
    async with adb() as c:
        cur = await c.execute("SELECT 1 FROM volunteers WHERE token=? AND active=1", (token,))
        ok = await cur.fetchone()
    if not ok:
        link_fail.add(request)
        raise HTTPException(404)
    r = RedirectResponse("/volunteers", status_code=303)
    r.set_cookie("vol", token, max_age=7 * 86400, httponly=True, samesite="strict", secure=is_https(request))
    return r


class Tok(BaseModel):
    token: str


@app.get("/ping")
async def ping(v: dict = Depends(current_volunteer)):
    async with adb() as c:
        await c.execute("UPDATE volunteers SET last_seen=CURRENT_TIMESTAMP WHERE id=?", (v["id"],))
        await c.commit()
        cur = await c.execute("SELECT COUNT(*) FROM attendees WHERE used=1")
        done_row = await cur.fetchone()
        done = done_row[0] if done_row else 0
        cur = await c.execute("SELECT COUNT(*) FROM attendees a JOIN registrations g ON g.id=a.reg_id "
                              "WHERE g.status='accepted'")
        total_row = await cur.fetchone()
        total = total_row[0] if total_row else 0
    return {"name": v["name"], "done": done, "total": total}


async def mark_in(by: int, col: str, val) -> dict:
    async with adb() as c:
        cur = await c.execute("UPDATE attendees SET used=1, used_at=CURRENT_TIMESTAMP, scanned_by=? "
                              f"WHERE {col}=? AND used=0 AND reg_id IN (SELECT id FROM registrations WHERE status='accepted')",
                              (by, val))
        await c.commit()
        changed = cur.rowcount
        cur = await c.execute("SELECT a.id, a.name, a.used_at, g.status, g.name AS leader FROM attendees a "
                              f"JOIN registrations g ON g.id=a.reg_id WHERE a.{col}=?", (val,))
        r = await cur.fetchone()
        cur = await c.execute("SELECT COUNT(*) FROM attendees WHERE used=1")
        done_row = await cur.fetchone()
        done = done_row[0] if done_row else 0
    if changed == 1 and r:
        global _last_write_ts
        now = time.time()
        if now - _last_write_ts >= _WRITE_SHEET_EVERY:
            _last_write_ts = now
            try:
                await write_sheet()
            except Exception:
                pass
        else:
            try:
                asyncio.create_task(_delayed_write_sheet())
            except Exception:
                pass
        r_dict = dict(r)
        return {"valid": True, "name": r_dict["name"], "ticket": r_dict["id"], "group": r_dict["leader"], "done": done}
    if r and r["status"] == "accepted":
        r_dict = dict(r)
        return {"valid": False, "reason": "الكود ده استخدم قبل كده", "name": r_dict["name"]}
    return {"valid": False, "reason": "كود غير صالح"}


@app.post("/check")
async def check(t: Tok, v: dict = Depends(current_volunteer)):
    return await mark_in(v["id"], "token", t.token.strip())


@app.post("/enter/{aid}")
async def enter(aid: int, v: dict = Depends(current_volunteer)):
    return await mark_in(v["id"], "id", aid)


@app.get("/lookup")
async def lookup(q: str = "", v: dict = Depends(current_volunteer)):
    q = q.strip()
    if len(q) < 2:
        return []
    like = f"%{q}%"
    async with adb() as c:
        cur = await c.execute("SELECT a.id, a.name, a.used, g.name AS leader FROM attendees a "
                              "JOIN registrations g ON g.id=a.reg_id WHERE g.status='accepted' AND "
                              "(a.name LIKE ? OR a.email LIKE ? OR g.phone LIKE ? OR CAST(a.id AS TEXT)=?) "
                              "ORDER BY a.name LIMIT 10", (like, like, like, q))
        rows = await cur.fetchall()
    return [dict(r) for r in rows]


# ---------- admin ----------
basic = HTTPBasic()


def require_admin(request: Request, cred: HTTPBasicCredentials = Depends(basic)):
    if auth_fail.blocked(request):
        raise HTTPException(429, "محاولات كتير")
    ok = secrets.compare_digest(cred.username.encode(), ADMIN_USER.encode()) & \
         secrets.compare_digest(cred.password.encode(), ADMIN_PASSWORD.encode())
    if not ok:
        auth_fail.add(request)
        time.sleep(1)
        raise HTTPException(401, headers={"WWW-Authenticate": 'Basic realm="admin"'})


admin = APIRouter(prefix=f"/{ADMIN_PATH}", dependencies=[Depends(require_admin)])
NOCACHE = {"Cache-Control": "no-store"}


@admin.get("/")
def admin_page():
    return FileResponse("private/admin.html", headers=NOCACHE)


@admin.get("/app.js")
def admin_js():
    return FileResponse("private/admin.js", media_type="text/javascript", headers=NOCACHE)


@admin.get("/list")
async def admin_list(status: str = "pending", q: str = ""):
    if status not in ("pending", "accepted", "rejected"):
        raise HTTPException(400)
    like = f"%{q.strip()}%"
    order = "ASC" if status == "pending" else "DESC"
    async with adb() as c:
        cur = await c.execute("SELECT id,name,phone,email,status,note,created_at FROM registrations "
                              "WHERE status=? AND (name LIKE ? OR email LIKE ? OR phone LIKE ? OR id IN "
                              "(SELECT reg_id FROM attendees WHERE name LIKE ? OR email LIKE ?)) "
                              f"ORDER BY id {order} LIMIT 200", (status, like, like, like, like, like))
        rows = await cur.fetchall()
        rows_list = list(rows)
        att: dict = {}
        if rows_list:
            marks = ",".join("?" * len(rows_list))
            cur2 = await c.execute("SELECT id,reg_id,name,email,is_leader,email_sent,used FROM attendees "
                                   f"WHERE reg_id IN ({marks}) ORDER BY is_leader DESC, id", [r["id"] for r in rows_list])
            for a in await cur2.fetchall():
                att.setdefault(a["reg_id"], []).append(dict(a))
        cur3 = await c.execute("SELECT status, COUNT(*) n FROM registrations GROUP BY status")
        counts = {r["status"]: r["n"] for r in await cur3.fetchall()}
    return {"rows": [{**dict(r), "attendees": att.get(r["id"], [])} for r in rows_list],
            "counts": counts, "price": TICKET_PRICE}


@admin.get("/file/{rid}")
async def admin_file(rid: int):
    async with adb() as c:
        cur = await c.execute("SELECT payment_file f FROM registrations WHERE id=?", (rid,))
        r = await cur.fetchone()
    if not r:
        raise HTTPException(404)
    r_dict = dict(r)
    return FileResponse(UPLOADS / r_dict["f"], media_type="image/jpeg", headers=NOCACHE)


class Decision(BaseModel):
    id: int
    action: str
    note: str = ""


@admin.post("/decide")
async def admin_decide(d: Decision, bg: BackgroundTasks):
    if d.action not in ("accept", "reject"):
        raise HTTPException(400)
    status = "accepted" if d.action == "accept" else "rejected"
    async with adb() as c:
        cur = await c.execute("SELECT status FROM registrations WHERE id=?", (d.id,))
        prev = await cur.fetchone()
        if not prev:
            raise HTTPException(404)
        prev_dict = dict(prev)
        await c.execute("UPDATE registrations SET status=?, note=?, decided_at=CURRENT_TIMESTAMP WHERE id=?",
                        (status, d.note.strip()[:300], d.id))
        await c.commit()
    bg.add_task(write_sheet)
    if status == "accepted":
        bg.add_task(send_group, d.id)
    elif prev_dict["status"] == "pending":
        bg.add_task(send_rejection, d.id)
    return {"ok": True}


@admin.post("/resend/{aid}")
async def admin_resend(aid: int, bg: BackgroundTasks):
    async with adb() as c:
        cur = await c.execute("SELECT g.status FROM attendees a JOIN registrations g ON g.id=a.reg_id WHERE a.id=?",
                              (aid,))
        r = await cur.fetchone()
    if not r or r["status"] != "accepted":
        raise HTTPException(404)
    r_dict = dict(r)
    if r_dict["status"] != "accepted":
        raise HTTPException(404)
    bg.add_task(send_qr_email, aid)
    return {"ok": True}


@admin.get("/sheet")
async def admin_sheet():
    await write_sheet()
    return FileResponse(SHEET, filename="accepted.csv", media_type="text/csv")


@admin.get("/backup")
async def admin_backup():
    path = f"backup-{time.strftime('%Y%m%d-%H%M%S')}.db"

    def _bk():
        dst = sqlite3.connect(path)
        with db() as c:
            c.backup(dst)
        dst.close()

    await run_in_threadpool(_bk)
    return FileResponse(path, filename=path, background=BackgroundTask(os.remove, path))


class NameIn(BaseModel):
    name: str


@admin.get("/team")
async def team_list():
    async with adb() as c:
        cur = await c.execute("SELECT v.id, v.name, v.token, v.active, v.last_seen, "
                              "(SELECT COUNT(*) FROM attendees WHERE scanned_by=v.id) AS scans "
                              "FROM volunteers v ORDER BY v.id DESC")
        rows = await cur.fetchall()
    return [dict(r) for r in rows]


@admin.post("/team")
async def team_add(b: NameIn):
    n = b.name.strip()[:60]
    if len(n) < 2:
        raise HTTPException(400)
    async with adb() as c:
        await c.execute("INSERT INTO volunteers (name, token) VALUES (?,?)", (n, secrets.token_urlsafe(16)))
        await c.commit()
    return {"ok": True}


@admin.post("/team/{vid}/toggle")
async def team_toggle(vid: int):
    async with adb() as c:
        await c.execute("UPDATE volunteers SET active=1-active WHERE id=?", (vid,))
        await c.commit()
    return {"ok": True}


class SettingsIn(BaseModel):
    badge_mode: str
    badge_number: int = 0
    payment_note: str = ""
    vodafone_cash: str = ""
    instapay: str = ""


@admin.get("/settings")
async def settings_get():
    async with adb() as c:
        cur = await c.execute("SELECT COUNT(*) FROM attendees a JOIN registrations g ON g.id=a.reg_id "
                              "WHERE g.status!='rejected'")
        row = await cur.fetchone()
        used = row[0] if row else 0
        real = max(MAX_SEATS - used, 0)
    gs = await get_settings()
    return {**gs, "real_remaining": real, "capacity": MAX_SEATS}


@admin.post("/settings")
async def settings_set(s: SettingsIn):
    if s.badge_mode not in ("hidden", "real", "custom") or not 0 <= s.badge_number <= 100000:
        raise HTTPException(400)
    if not re.fullmatch(r"[0-9+ \-]{0,25}", s.vodafone_cash.strip()):
        raise HTTPException(400, "رقم فودافون كاش غير صالح")
    if s.instapay.strip() and len(s.instapay.strip()) > 80:
        raise HTTPException(400, "عنوان إنستاباي طويل جدًا")
    vals = {"badge_mode": s.badge_mode, "badge_number": str(s.badge_number),
            "payment_note": s.payment_note.strip()[:300], "vodafone_cash": s.vodafone_cash.strip(),
            "instapay": s.instapay.strip()[:80]}
    async with adb() as c:
        for k, v in vals.items():
            await c.execute("INSERT INTO settings (key, value) VALUES (?,?) "
                            "ON CONFLICT(key) DO UPDATE SET value=excluded.value", (k, v))
        await c.commit()
    return {"ok": True}


app.include_router(admin)


@app.get("/")
def home():
    return FileResponse("pages/register.html")


@app.get("/volunteers")
def volunteers_page():
    return FileResponse("pages/volunteers.html", headers=NOCACHE)


app.mount("/static", StaticFiles(directory="static"), name="static")