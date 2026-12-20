# Security

## TLS-first policy (implemented for the Phase 2 server)

All client-server communication uses TCP on port 9000 (default) wrapped in TLS.

- **No plaintext fallback.** There is no unencrypted mode and no automatic
  downgrade to plaintext. The server accepts only TLS sockets; plaintext bytes
  are rejected during the TLS handshake and never receive a protocol response.
- **TLS protocols:** only `TLSv1.3` and `TLSv1.2` can be configured and enabled
  (`TlsServerConfig` rejects all other protocol names, including SSLv3, TLSv1,
  and TLSv1.1). The default enables both `TLSv1.3` and `TLSv1.2`.
- **Server keystore verification:** `TlsContextFactory` requires an existing
  PKCS12 keystore, loads it with the configured password, resolves the
  configured alias (case-insensitively), requires a private-key entry with a
  certificate chain, and verifies the private key is recoverable. Failure aborts
  startup before the listener is bound. Passwords and key material are never
  logged.
- **No trust-all certificates (client requirement).** Trust managers must
  validate the server chain against a configured PKCS12 truststore;
  `TrustAll`-style managers and empty trust managers are forbidden.
- **Mandatory hostname/IP verification (client requirement).** The client must
  verify that the server certificate contains a Subject Alternative Name (SAN)
  matching the configured `server.host` (DNS name or IP address).
  `TlsClientConfig` exposes `isHostnameVerificationEnabled()` and always returns
  `true`; connection code must keep
  `SSLParameters.setEndpointIdentificationAlgorithm("HTTPS")` (or equivalent)
  enabled. Phase 2 tests verify that the JDK client rejects untrusted
  certificates and hostname mismatches. The Phase 2 client module does not yet
  open network connections.

## PKCS12 keystore and truststore

- **Server keystore** (`certs/server-keystore.p12`, PKCS12): contains the server
  private key and certificate chain under alias `qrevent-server` (configurable
  with `tls.key.alias`).
- **Client truststore** (`certs/client-truststore.p12`, PKCS12): contains only
  the trusted server certificate (public), no private keys.
- Passwords are read from local, gitignored configuration
  (`tls.keystore.password` / `tls.truststore.password`) and are never logged;
  `toString()` on the TLS config classes redacts them as `***`. Startup error
  messages never include the password.

## Certificate SAN and hostname verification

Server certificates must include the names clients use to connect:

- `localhost` and `127.0.0.1` for local development.
- The server's LAN IP or DNS hostname for phones/other machines (for example
  `192.168.1.20` or `server.example.local`).

Generate a local development PKCS12 keystore with the JDK `keytool` (run from
the repository root; use a strong local password and never commit it):

```powershell
New-Item -ItemType Directory -Force certs | Out-Null
keytool -genkeypair `
  -alias qrevent-server `
  -keyalg RSA -keysize 2048 -validity 365 `
  -storetype PKCS12 `
  -keystore certs/server-keystore.p12 `
  -storepass "<local-keystore-password>" `
  -keypass "<local-keystore-password>" `
  -dname "CN=localhost, O=QR Event System (Dev)" `
  -ext "SAN=dns:localhost,ip:127.0.0.1"
```

Export the public certificate and import it into a client truststore:

```powershell
keytool -exportcert `
  -alias qrevent-server `
  -keystore certs/server-keystore.p12 `
  -storepass "<local-keystore-password>" `
  -file certs/server-cert.cer

keytool -importcert -noprompt `
  -alias qrevent-server `
  -file certs/server-cert.cer `
  -storetype PKCS12 `
  -keystore certs/client-truststore.p12 `
  -storepass "<local-truststore-password>"
```

For multiple SANs add them to `-ext "SAN=..."` (for example
`dns:localhost,ip:127.0.0.1,ip:192.168.1.20`). Self-signed development
certificates are only appropriate for local development; production deployments
should use certificates issued by a trusted CA or a properly managed internal CA.

## Network hardening

- **Bounded concurrency:** a fixed worker pool (`server.workerThreads`, default
  8) backed by a bounded queue (`server.queueCapacity`, default 64) and bind
  backlog (`server.backlog`, default 64). When the queue is full, excess
  connections are rejected immediately (socket closed and removed from the
  connection registry); rejection warnings are rate-limited (at most one per
  second).
- **Timeouts:** TLS handshake timeout (`server.handshakeTimeoutSeconds`,
  default 10) and per-connection read timeout (`server.readTimeoutSeconds`,
  default 30). Silent or idle connections are closed.
- **Framing limits:** frames are limited to 16 MiB and zero/negative/oversized
  declared lengths are rejected before allocating the payload; a
  `PROTOCOL_ERROR` is sent when possible and the connection is closed. Malformed
  complete JSON returns `PROTOCOL_ERROR` without desynchronizing the stream.
- **Graceful shutdown:** the server stops accepting, waits up to
  `server.shutdownGraceSeconds` (default 5) for workers, then closes remaining
  sockets. Shutdown is idempotent and safe from the JVM shutdown hook.
- **Safe logging:** connection logs contain only exception/event categories;
  request payloads, names, phone numbers, email addresses, Base64 images,
  keystore passwords, SQL error details, arbitrary exception messages, and
  stack traces are never logged. Unexpected handler/runtime failures and
  startup failures are logged with a generic message only; client-facing
  responses remain generic. Tests capture server logs during registration,
  conflict, malformed input, and plaintext handshake attempts and assert
  sensitive values are absent.

## Database startup safety

- Normal startup validates an existing Java SQLite database at
  `database.path` (default `data/event.db`) and refuses to create or migrate it.
  Only explicit `--init-db` creates a new database, and it refuses existing
  database/sidecar files.
- Validation uses an immutable read-only SQLite URI (`?immutable=1`), so it
  neither initializes missing/damaged files nor creates `-wal`/`-shm` sidecars;
  the configured database file is not modified. It checks required tables,
  columns, indexes, and the latest schema version.
- The legacy Python `./event.db` and `./uploads` paths are explicitly rejected.
  The Java code never reads or writes legacy `.env`, `event.db`, `uploads/`, or
  `accepted.csv`.
- SQL uses prepared statements for all user-supplied values. Stored filenames
  never use client input. The in-process fair write lock plus SQLite
  `BEGIN IMMEDIATE` transaction serializes registration writes; busy/locked
  errors map to `SERVER_BUSY`.

## Rate limiting

- `REGISTER` has a per-remote-address sliding-window limiter
  (`security.rateLimit.maxAttempts` default 10, `windowSeconds` default 3600)
  matching the legacy check-before-work order: blocked addresses get
  `RATE_LIMITED` before payload validation, and attempts are recorded only
  after the registration fields/companions/proof shape pass validation.
- `security.rateLimit.exemptLocalhost` defaults to `true` for local
  development; disable it for production.
- The number of tracked addresses is bounded
  (`security.rateLimit.maxTrackedIps`, default 10,000); the oldest bucket is
  evicted when the bound is reached.
- The limiter uses the actual TCP remote address only. `X-Forwarded-For` /
  `X-Real-IP` headers are not trusted or supported; if the server is placed
  behind a proxy, all clients would appear as the proxy address.

## Input validation

- Registration names are trimmed using Python-compatible whitespace (including
  NEL U+0085 and Unicode space characters) and measured in Unicode code points
  (3-100) to match Python string lengths.
- Phone normalization reproduces the legacy Python regex behavior: it removes
  `-`, `(`, `)`, and Python whitespace, maps `+20`/`0020` prefixes to `0`, and
  validates `01[0125]` followed by 8 Python `\d` characters (Unicode Nd decimal
  digits, with an ASCII-only prefix). Java parity tests cover Arabic-Indic,
  Extended Arabic-Indic, fullwidth digits, and Unicode whitespace.
- Email normalization uses JMail 2.2.2's strict validator plus custom rules:
  comments and quoted local parts are rejected; display names (`Name <addr>`)
  are stripped; IP-literal domains and Unicode symbol domains are rejected;
  domains are converted to Unicode via `IDN.toUnicode` (with
  `ALLOW_UNASSIGNED`); the result is lower-cased with `Locale.ROOT`.
- **Documented email validation differences from Pydantic `EmailStr`:** Java
  uses JMail strict RFC-oriented validation rather than Pydantic's
  email-validator. Known differences include:
  - JMail enforces the RFC 64-character local-part limit; the parity probe
    showed Pydantic accepting a 65-character local part, while Java rejects it
    (covered by `EmailNormalizerTest`).
  - Punycode/Unicode domain conversion uses JDK `IDN` (IDNA2003 with
    `ALLOW_UNASSIGNED`) rather than the `idna` package/UTS #46 used by Pydantic,
    so some newer internationalized domain labels may be accepted or rejected
    differently.
  - JMail does not require a real/public TLD; syntactically valid single-label
    TLDs such as `example.c` or `example.invalidtld` are accepted, while
    IP-literal domains, comments, quoted local parts, and symbol domains are
    rejected by the added rules.
  - Very long addresses/labels are subject to JMail's RFC limits.

## Payment-proof image processing

- `PaymentProofProcessor` accepts only canonical padded standard Base64, checks
  encoded length before decoding, and enforces a 6 MiB raw limit before and
  after decoding. Malformed Base64 is `VALIDATION_ERROR`; oversized data is
  `PAYLOAD_TOO_LARGE`.
- `ImageProcessor` detects formats from bytes (never from client-supplied
  filename/MIME metadata). JPEG, PNG, and WebP are allowed; GIF, BMP, TIFF,
  ICO/CUR, ISO-BMFF (HEIC/HEIF/AVIF), and recognized non-allowed ImageIO
  formats return `UNSUPPORTED_MEDIA_TYPE`; corrupt data returns
  `VALIDATION_ERROR`.
- Dimension (12,000 px max width/height) and pixel count (40,000,000 max)
  limits are checked from headers before decoding and re-checked after decode,
  mitigating decompression-bomb memory use. Images are converted to RGB JPEG
  (max 1800x1800, aspect preserved, quality 0.85) with alpha flattened onto
  white.
- Processing runs headless (`java.awt.headless=true` in tests; no GUI
  dependencies) under a fair semaphore bounding concurrent conversions
  (`image.maxConcurrent`, default 1).
- Stored files use a generated 32-hex-character UUID filename under
  `runtime.uploads.dir` with `CREATE_NEW` (no overwrite), and rollback cleanup
  deletes only paths normalized inside that directory. Client filenames such as
  `../../outside.jpg` are ignored. `deleteStored` refuses paths outside the
  uploads directory.

## Future multicast announcements

Multicast announcements (approved for a later phase on `239.5.4.1:5600`) are
**not implemented in Phase 2**. When implemented, every announcement must carry
message authentication and integrity protection using HMAC (or an equivalent
authenticated design) with a shared key. Unauthenticated multicast messages
must never be trusted. Replay protection (such as a timestamp/nonce window) must
also be considered.

The legacy UDP heartbeat is removed and must not be reimplemented.

## Secret management rules

- Never commit `.env`, `config/server.properties`, `config/client.properties`,
  keystores/truststores (`*.p12`, `*.pfx`, `*.jks`), private keys (`*.pem`,
  `*.key`), certificates under `certs/`, or runtime data (`data/`, logs,
  backups, uploads, SQLite files).
- Test keystores under `qr-event-server/src/test/resources/tls/` are synthetic
  fixtures for automated tests only (password `changeit`) and are not used for
  real deployments.
- `.gitignore` excludes local secrets and runtime paths; `*.properties.example`
  templates contain no real passwords.
- Do not hardcode credentials or keystore passwords in source or tests; use
  local gitignored config, placeholders, or environment-specific setup outside
  version control.
- Passwords are not printed in logs or `toString()` output.
- The Java server never reads or writes the legacy Python `.env` or `event.db`.

## Authentication and authorization (later phases)

Admin/volunteer authentication, sessions, role checks, and authenticated
commands are **not implemented in Phase 2**. Public Phase 2 commands
(`PING`, `GET_PUBLIC_CONFIG`, `REGISTER`) ignore `sessionToken`. The protocol
reserves `UNAUTHORIZED`, `FORBIDDEN`, `SESSION_EXPIRED`, and related response
codes for later phases. All admin, volunteer, and announcement commands return
`UNKNOWN_COMMAND`.
