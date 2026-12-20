# QR Event System (Java)

Java 21 migration of the QR Event Management System: a standalone TLS-first TCP
server backed by SQLite and a Java Swing desktop client.

> **Status: Phase 2 - TLS server, public configuration, and public
> registration.** The server now accepts TLS 1.3/1.2 connections on port 9000
> by default, validates request envelopes, and serves `PING`,
> `GET_PUBLIC_CONFIG`, and `REGISTER` (with payment-proof image processing and
> SQLite persistence). Phase 3 features are **not** implemented: there are no
> admin/volunteer authentication flows or screens, no approval/rejection, QR
> generation, email delivery, check-in, multicast announcements, UDP heartbeat,
> CSV export, backups, legacy migration, or production Swing registration
> screen. The client module remains the Phase 1 placeholder launcher.

The original Python (FastAPI + SQLite) implementation is preserved unchanged in
this repository; see [Legacy Python implementation](#legacy-python-implementation).

## Project structure

```
qr-event-system-java/
|-- pom.xml                    Maven parent (modules, dependency/plugin versions)
|-- qr-event-common/           Shared protocol: Request/Response, Command,
|                              ResponseCode, JsonCodec, FrameCodec, Utf8
|-- qr-event-server/           Standalone TLS/TCP server: ServerMain,
|                              ServerRuntime, TLS networking, request router,
|                              public config/registration services, image
|                              processing, config, logging, Database,
|                              SchemaManager, V1__init.sql
|-- qr-event-client/           Swing desktop client placeholder: ClientMain,
|                              LauncherFrame, config (no JDBC)
|-- config/                    *.properties.example templates (local *.properties ignored)
|-- docs/                      Architecture, protocol, setup, and security docs
|-- main.py, pages/, ...       Original legacy Python project (untouched)
```

## Required software

- JDK 21 (verified with Eclipse Temurin 21.0.13)
- Apache Maven 3.9+ (verified with Maven 3.10.3)

No Maven wrapper is included; install Maven or invoke it by full path.

## Build

```powershell
mvn clean verify
```

From PowerShell, if Maven is not on `PATH`:

```powershell
& 'C:\tools\apache-maven-3.10.3\bin\mvn.cmd' clean verify
```

This compiles all three modules, runs unit/integration tests, and builds
executable shaded jars:

- `qr-event-server/target/qr-event-server-0.1.0-SNAPSHOT.jar`
- `qr-event-client/target/qr-event-client-0.1.0-SNAPSHOT.jar`

See `docs/development-setup.md` for run instructions, `docs/architecture.md`,
`docs/protocol.md`, and `docs/security.md` for design and security details.

## Quick start (server)

```powershell
# 1. Create local TLS material (gitignored certs/) - see docs/security.md
# 2. Initialize a new, isolated Java database explicitly
java -jar qr-event-server\target\qr-event-server-0.1.0-SNAPSHOT.jar --init-db --db data\event.db
# 3. Configure config\server.properties (copy from config\server.properties.example)
# 4. Start the TLS listener (blocks until Ctrl+C)
java -jar qr-event-server\target\qr-event-server-0.1.0-SNAPSHOT.jar --config config\server.properties
```

Normal startup **refuses to create or migrate a database**: the configured
database file must already exist and pass schema validation. The only creation
path is an explicit `--init-db`.

## Current implementation status (Phase 2)

- Maven parent and `qr-event-common`, `qr-event-server`, `qr-event-client`
  modules with the same dependency boundaries as Phase 1.
- Protocol envelopes and strict Gson JSON codec; 4-byte big-endian
  length-prefixed UTF-8 JSON frame codec with a 16 MiB maximum, safe partial-read
  handling, and rejection of zero/negative/oversized lengths. Strict UTF-8
  decoding and strict top-level JSON object parsing.
- **TLS/TCP server** (`TlsServer`, `ClientHandler`, `TlsContextFactory`):
  TLSv1.3 and TLSv1.2 only, PKCS12 server keystore, mandatory TLS handshake with
  handshake/read timeouts, bounded worker pool and bounded queue, explicit
  overload rejection, idempotent shutdown that closes active connections, and
  no plaintext fallback.
- **Startup safety**: validates an existing Java database (schema/tables/
  columns/indexes/version) with an immutable read-only SQLite connection and
  loads/verifies the TLS keystore before binding; missing/invalid database or
  TLS material fails fast with a safe message.
- **Protocol router** with strict envelope validation and error mapping
  (`PROTOCOL_ERROR`, `UNKNOWN_COMMAND`, `VALIDATION_ERROR`,
  `PAYLOAD_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE`, `CONFLICT`, `CAPACITY_FULL`,
  `RATE_LIMITED`, `SERVER_BUSY`, `INTERNAL_ERROR`). Malformed complete JSON
  keeps the connection synchronized; invalid frame lengths return
  `PROTOCOL_ERROR` and close the connection.
- **Public commands**:
  - `PING` -> `{"pong": true}`.
  - `GET_PUBLIC_CONFIG` -> event settings, price, closed state, badge, and
    `maxCompanions` derived from configuration, database settings, and seat
    occupancy.
  - `REGISTER` -> validates leader/companions and a Base64 payment proof;
    decodes and converts JPEG/PNG/WebP to a normalized RGB JPEG (max 1800x1800,
    quality 0.85); stores under a generated UUID filename; persists a pending
    registration and leader/companion attendee rows with unique tokens inside
    an in-process write lock and SQLite `BEGIN IMMEDIATE` transaction; cleans
    up the stored image on failure.
- **Validation**: Egyptian phone normalization with Python-compatible Unicode
  whitespace/digit parity; email normalization via JMail 2.2.2 strict validator
  with custom rules and IDN Unicode domain conversion (known differences from
  Pydantic documented in `docs/security.md`); code-point name length limits.
- **Rate limiting**: per-IP sliding window for `REGISTER` attempts (checked
  before validation, recorded after successful field validation), optional
  localhost exemption, bounded tracked-IP map.
- **Image processing** runs headless (`java.awt.headless=true` in tests; no GUI
  dependencies) with a fair semaphore limiting concurrent conversions
  (`image.maxConcurrent`, default 1) and header-based dimension/pixel limits.
- **Tests**: Phase 1 coverage preserved and expanded with envelope, validation,
  image, service, startup, TLS, protocol, concurrency, rate-limit, and
  logging-safety tests.
- **Client** remains the Phase 1 placeholder window; no network connection or
  business screens yet.

## Not implemented (deferred to later phases)

- Admin/volunteer authentication, sessions, role checks, and screens.
- Registration approval/rejection workflows and admin settings UI.
- QR code generation, email delivery, and volunteer check-in.
- Multicast announcements, UDP heartbeat (removed, must not return), CSV export,
  backups, and legacy Python data migration.
- Production Swing registration/desktop client screens and network client.

## Legacy Python implementation

The original FastAPI + SQLite application remains in place and unmodified.
Its runtime data (`event.db`, `.env`, `uploads/`, `accepted.csv`) is never read
or written by the Java code (`./event.db` and `./uploads` are explicitly
rejected as Java paths). Original instructions:

```text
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
```
