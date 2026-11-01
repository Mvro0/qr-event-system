# Event QR system (FastAPI + SQLite)

    python -m venv venv && source venv/bin/activate
    pip install -r requirements.txt
    cp .env.example .env        # fill ADMIN_PATH, ADMIN_USER, ADMIN_PASSWORD (+ SMTP to send emails)
    uvicorn main:app --host 127.0.0.1 --port 8000 --proxy-headers

- Registration: `/`   |   Volunteers: `/volunteers`   |   Admin: `/<ADMIN_PATH>/` (hidden, login required)
- Volunteers get a personal link from the admin page (Team tab). Open it once on the phone; no typing.
- Phone camera needs HTTPS: use `cloudflared tunnel --url http://localhost:8000`, or a VPS with Caddy.
- Production: put Caddy/Cloudflare in front for HTTPS, run uvicorn on 127.0.0.1 with `--proxy-headers`.
- Backup: admin page -> "نسخة احتياطية" (database) + copy the `uploads/` folder.
