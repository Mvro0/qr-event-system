# Architecture

## Overview

The Java QR Event System is a desktop client-server application:

- **Server (`qr-event-server`)** is a standalone backend process. It owns the
  SQLite database exclusively and serves TLS-secured TCP connections on port
  9000 by default. Phase 2 implements the public commands `PING`,
  `GET_PUBLIC_CONFIG`, and `REGISTER`.
- **Client (`qr-event-client`)** is a Java Swing desktop application. It will
  communicate with the server over the framed JSON protocol and never accesses
  a database directly. In Phase 2 it is still the Phase 1 placeholder launcher
  and does not open a network connection.
- **Common (`qr-event-common`)** holds the shared wire protocol definitions and
  codecs used by both sides. It contains no business logic.

Phase 2 provides the TLS/TCP transport, bounded multithreaded request handling,
public event configuration, and public registration with payment-proof upload.
It does **not** implement admin/volunteer authentication or screens,
approval/rejection, QR codes, email, check-in, multicast announcements, UDP
heartbeat, CSV export, backups, legacy migration, or production Swing screens.

## Maven module responsibilities

| Module | Responsibility | Key dependencies |
| --- | --- | --- |
| `qr-event-common` | Protocol envelopes (`Request`, `Response`), `Command`, `ResponseCode`, `ProtocolConstants`, `ProtocolException`, `Utf8`, `JsonCodec`, `FrameCodec` | Gson; JUnit 5 (test) |
| `qr-event-server` | `ServerMain`, `ServerRuntime`, TLS networking (`net`), protocol parsing/routing (`protocol`), command handlers (`handler`), public config/registration services (`service`), DB/repositories/transactions (`db`), validation/email/phone (`validation`), image processing (`image`), rate limiting/token generation (`security`), `config`, `logging`, `V1__init.sql` | `qr-event-common`, SQLite JDBC, TwelveMonkeys `imageio-webp`, JMail; JUnit 5 (test) |
| `qr-event-client` | `ClientMain`, `LauncherFrame` (Swing), `ClientConfig`/`TlsClientConfig` | `qr-event-common`; JUnit 5 (test) |

The parent POM (`com.qrevent:qr-event-system`) manages dependency and plugin
versions and builds modules in the order `common` -> `server` -> `client`.

## Dependency boundaries

These boundaries are mandatory and are reflected in the POMs:

- **Common** does not depend on server or client.
- **Server** does not depend on Swing or client classes. Image processing uses
  `java.awt`/`javax.imageio` only and runs headless (`java.awt.headless=true`
  is set for tests and no window is created).
- **Client** does not depend on SQLite JDBC, JDBC APIs, or any server database
  class. Only the server module owns database access.
- **No business logic in common**; common is limited to protocol structures and
  codecs.
- Dependencies are intentionally minimal: Gson in common; SQLite JDBC,
  TwelveMonkeys `imageio-webp`, and JMail in server; JUnit 5 for tests. Logging
  uses the JDK's `java.util.logging`; no external logging framework, DI
  container, or HTTP framework is included.
- The server shaded jar uses `ServicesResourceTransformer` so ImageIO plugin
  service descriptors (needed for WebP decoding) are preserved.

## Server runtime components

- **`ServerMain`** parses CLI arguments (`--init-db`, `--config <path>`,
  `--db <path>`, `--help`/`-h`), loads configuration, configures logging, and
  either initializes a new database (explicit `--init-db` only) or starts
  `ServerRuntime` and blocks until shutdown. A JVM shutdown hook stops the
  server. Startup failures print a safe message and exit with code 1.
- **`ServerRuntime`** is the composition root. It validates the existing
  database schema, loads/verifies the TLS context, creates services and the
  router, and starts `TlsServer`. It implements `AutoCloseable` and delegates
  shutdown.
- **`TlsContextFactory`** loads the PKCS12 keystore, verifies the configured
  alias is a private-key entry with a certificate chain, and builds the server
  `SSLContext`. Passwords and key material are never logged.
- **`TlsServer`** binds the `SSLServerSocket`, restricts enabled protocols to
  the configured subset of TLSv1.3/TLSv1.2, and owns an accept thread plus a
  fixed worker pool with a bounded queue (or `SynchronousQueue` when
  `queueCapacity=0`). When the queue is full, the accepted socket is closed,
  removed from the connection registry, and a rate-limited warning is logged.
  Shutdown stops accepting, waits up to `shutdownGraceSeconds` for workers, then
  closes remaining connections and forces termination. Shutdown is idempotent.
- **`ConnectionRegistry`** tracks accepted sockets so shutdown can close them.
- **`ClientHandler`** serves one connection on a worker thread. It performs an
  explicit TLS handshake with the handshake timeout, switches the socket read
  timeout to the configured read timeout, and loops over frames until EOF,
  timeout, invalid frame length, or shutdown. There is no plaintext fallback.
- **`RequestRouter`** parses each complete frame payload with `RequestParser`,
  dispatches to a `CommandHandler`, converts `ServiceException` to error
  responses, and encodes responses with `JsonCodec`. Unexpected runtime errors
  become generic `INTERNAL_ERROR` responses without leaking details.
- **`RequestParser`** enforces strict UTF-8 and strict JSON object envelopes
  (see `docs/protocol.md`). `EnvelopeException` carries the safe request id to
  echo (or `null`).
- **Handlers**: `PingHandler`, `PublicConfigHandler`, `RegisterHandler`.

## Startup and database safety

1. `ServerConfig.load`/`loadOrDefault` loads properties (default
   `config/server.properties` if present). Configuration rejects the legacy
   Python `./event.db` and `./uploads` paths, invalid ports/timeouts, unsupported
   TLS protocols, and out-of-range values.
2. `SchemaManager.validateExistingDatabase` opens an **immutable read-only**
   SQLite URI (`?immutable=1`) so validation never creates WAL/SHM sidecars or
   initializes a missing/damaged file. It verifies required tables, columns,
   indexes, and the latest schema version.
3. `TlsContextFactory.create` verifies the keystore before any runtime
   directory is created or listener is bound.
4. Services and the `TlsServer` are created and the listener is bound.
5. Normal startup never creates or migrates a database. Only explicit
   `--init-db` creates a new database via `SchemaManager.initializeNewDatabase`
   (which refuses existing files or sidecars and configures WAL mode during
   initialization only).

## Database access and transactions

- `Database.open` (initialization/tests) applies `busy_timeout`, foreign keys,
  WAL journal mode, and other pragmas.
- `Database.openExisting` is used by request-time read paths and refuses a
  missing file. It applies foreign keys, synchronous/temp-store pragmas, and
  `busy_timeout=5000` ms without repeating the `journal_mode` change on every
  connection (the database is already WAL after `--init-db`).
- `DatabaseTransactions.executeImmediate` opens a fresh connection per
  transaction, configures sqlite-jdbc `SQLiteConfig.TransactionMode.IMMEDIATE`,
  disables auto-commit, runs the callback, commits on success, and rolls back
  on failure. Nested transactions are rejected.
- Repositories use `PreparedStatement` for all user data:
  `RegistrationRepository`, `AttendeeRepository`, `SettingsRepository`.
- `RegistrationWriteLock` is a fair in-process lock serializing registration
  writes before `BEGIN IMMEDIATE`, reducing SQLite lock contention across
  worker threads. `SqlErrors.isBusyOrLocked` maps lock/busy failures to
  `SERVER_BUSY`; other transaction failures become a generic `INTERNAL_ERROR`.

## Registration workflow

`RegistrationService.register` performs:

1. Rate-limit blocked check (before validation; returns `RATE_LIMITED`).
2. Validate leader name/phone/email, optional companions, within-request
   duplicate normalized emails, and payment proof shape (`VALIDATION_ERROR`).
3. Record the rate-limit attempt.
4. Strictly decode Base64 payment proof (`PAYLOAD_TOO_LARGE` if the encoded or
   decoded size exceeds 6 MiB; malformed/non-canonical Base64 is
   `VALIDATION_ERROR`).
5. Validate, convert, and store the image under `runtime.uploads.dir` as a
   normalized RGB JPEG (`UNSUPPORTED_MEDIA_TYPE` for disallowed known formats,
   `VALIDATION_ERROR` for corrupt images or dimension/pixel limits).
6. Under the write lock and `BEGIN IMMEDIATE` transaction: check active
   duplicate emails (pending/accepted attendees) -> generic `CONFLICT` without
   revealing which address matched; count occupied seats (pending/accepted
   attendees only) -> `CAPACITY_FULL` if the whole request does not fit; insert
   the pending registration; insert leader and companion attendee rows with
   unique locally generated tokens (checked against the local request set and
   database, retried); commit.
7. On any failure after image storage, roll back and delete the stored image
   (path-confined to the uploads directory).

## Public configuration

`PublicConfigService.getPublicConfig` reads the `settings` table and occupied
seat count. Database settings (`badge_mode`, `badge_number`, `payment_note`,
`vodafone_cash`, `instapay`) override configured payment defaults when present.
Event name, price, and max companions come from configuration;
`closed`/`badge` derive from remaining seats (`max(0, maxSeats - occupied)`) and
badge mode (`hidden` default, `real`, or `custom`). See `docs/protocol.md`.

## Image processing

`ImageProcessor` uses ImageIO with the TwelveMonkeys WebP plugin. Allowed
inputs are JPEG, PNG, and WebP. Limits: 6 MiB raw (enforced before/after Base64
decode), max dimension 12,000 px, max 40,000,000 pixels, checked from image
headers before pixel decoding and re-checked after decode. Output is an RGB
JPEG (alpha flattened on white), aspect ratio preserved, max 1800x1800, quality
0.85. Files are stored with a generated 32-hex-character UUID name plus `.jpg`
using `CREATE_NEW`; client-supplied filenames are ignored. Concurrent processing
is limited by a fair semaphore of `image.maxConcurrent` permits (default 1).

## Deferred (not implemented in Phase 2)

- Admin/volunteer authentication, sessions, role checks, and screens.
- Approval/rejection workflows, registration listing/decisions.
- QR code generation, email delivery, and volunteer check-in.
- Authenticated multicast announcements on `239.5.4.1:5600` using HMAC.
- UDP heartbeat (removed; must not be reimplemented).
- CSV export, database backup (`VACUUM INTO`), and legacy Python data migration.
- Production Swing client screens and network connection code.

All of these remain out of scope until a later phase; unknown or unimplemented
commands currently return `UNKNOWN_COMMAND`.
