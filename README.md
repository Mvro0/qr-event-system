# QR Event System (Java)

A compact TLS/TCP server for an event QR workflow, built with Java 21, Maven,
SQLite, and Gson. It covers the backend through **Phase 5**: registration,
administrator review, QR tickets by email, volunteer sign-in, and check-in.

No GUI is included. Clients speak a framed JSON protocol over TLS.

## Features

| Phase | Feature |
| --- | --- |
| 1 | Protocol envelopes, strict JSON/UTF-8, framing, configuration, SQLite schema |
| 2 | Public registration with payment-proof image upload |
| 3 | Admin PBKDF2 sign-in, sessions, registration list/details, accept/reject |
| 4 | QR ticket generation, ticket email delivery, resend, ticket image download |
| 5 | Volunteer accounts, volunteer sign-in, ticket check-in, double-use prevention, attendee lookup |

Seat capacity, duplicate active emails, per-IP rate limits, path confinement, and
strict input validation are enforced.

## Requirements

- JDK 21
- Maven 3.9+

## Build and test

```bash
mvn clean verify
```

This runs all unit and TLS integration tests and builds the executable jar at
`target/qr-event-system-2.0.0.jar`.

## Quick start

The code is plain Java and runs the same on Linux, Windows, and macOS. The
commands below are the only OS-specific part.

### Linux / macOS (bash)

```bash
# 1. Create a configuration
cp config/server.properties.example config/server.properties

# 2. Create local TLS material (password: changeit in this example)
mkdir -p certs
keytool -genkeypair -alias qrevent-server -keyalg RSA -keysize 2048 -validity 365 \
  -storetype PKCS12 -keystore certs/server-keystore.p12 \
  -storepass changeit -keypass changeit \
  -dname "CN=localhost, O=QR Event System (Dev)" \
  -ext "SAN=dns:localhost,ip:127.0.0.1"

# 3. Set tls.keystore.password=changeit in config/server.properties,
#    then create the database
java -jar target/qr-event-system-2.0.0.jar --init-db --config config/server.properties

# 4. Create an admin password hash and put it in the config
java -jar target/qr-event-system-2.0.0.jar --hash-password
# admin.username=admin
# admin.passwordHash=pbkdf2-sha256$...

# 5. Run
java -jar target/qr-event-system-2.0.0.jar --config config/server.properties
```

### Windows (PowerShell)

```powershell
# 1. Create a configuration
Copy-Item config\server.properties.example config\server.properties

# 2. Create local TLS material (password: changeit in this example)
New-Item -ItemType Directory -Force certs | Out-Null
keytool -genkeypair -alias qrevent-server -keyalg RSA -keysize 2048 -validity 365 `
  -storetype PKCS12 -keystore certs\server-keystore.p12 `
  -storepass changeit -keypass changeit `
  -dname "CN=localhost, O=QR Event System (Dev)" `
  -ext "SAN=dns:localhost,ip:127.0.0.1"

# 3. Set tls.keystore.password=changeit in config\server.properties,
#    then create the database
java -jar target\qr-event-system-2.0.0.jar --init-db --config config\server.properties

# 4. Create an admin password hash and put it in the config
java -jar target\qr-event-system-2.0.0.jar --hash-password
# admin.username=admin
# admin.passwordHash=pbkdf2-sha256$...

# 5. Run
java -jar target\qr-event-system-2.0.0.jar --config config\server.properties
```

ملاحظات المنصات:

- Forward slashes work in paths on Windows too, so `data/event.db` is valid
  everywhere; inside `.properties` files a literal backslash must be doubled.
- `keytool` ships with the JDK on every OS.
- No native libraries or shell scripts are required; the build and run commands
  are identical apart from the path separators.
- When piping the admin password on Windows: `"admin12345" | java -jar ... --hash-password`.

The server prints `QR Event System listening on 0.0.0.0:9000 (TLS)` and blocks
until `Ctrl+C` (or `Ctrl+C` / `Stop-Process` on Windows).

### CLI options

```text
--config <path>   Load a properties file
--db <path>       Override database.path
--init-db         Create a new database (refuses an existing one)
--hash-password   Read a password and print its PBKDF2 hash
--help            Usage
```

## Commands

Public:

| Command | Purpose |
| --- | --- |
| `PING` | Connectivity check |
| `GET_PUBLIC_CONFIG` | Event name, price, payment info, remaining badge, max companions |
| `REGISTER` | Register a leader plus optional companions with a payment proof |

Admin (all except `ADMIN_LOGIN` require a session token):

| Command | Purpose |
| --- | --- |
| `ADMIN_LOGIN` / `LOGOUT` | Sign in / invalidate the session |
| `ADMIN_LIST_REGISTRATIONS` | List by status with search, counts, attendees |
| `ADMIN_GET_PAYMENT_PROOF` | Base64 JPEG of the uploaded proof |
| `ADMIN_DECIDE` | Accept or reject with a note; acceptance sends tickets |
| `ADMIN_GET_TICKET_QR` | Ticket PNG for one attendee |
| `ADMIN_RESEND_TICKET` | Resend one attendee ticket |
| `ADMIN_LIST_VOLUNTEERS` / `ADMIN_ADD_VOLUNTEER` / `ADMIN_TOGGLE_VOLUNTEER` | Manage volunteers |

Volunteer:

| Command | Purpose |
| --- | --- |
| `VOLUNTEER_LOGIN` | Sign in with the volunteer link token |
| `VOLUNTEER_PING` | Check the session |
| `VOLUNTEER_CHECK_TICKET` | Check in a scanned QR payload (`QREVENT:TICKET:<token>`) |
| `VOLUNTEER_CHECK_ATTENDEE` | Manual check-in by attendee id |
| `VOLUNTEER_LOOKUP` | Search accepted attendees by name/email/phone/token |

A ticket can be checked in only once: the update is conditional on
`used = 0`, so a second scan returns `CONFLICT`.

## Ticket email

Ticket email is optional:

```properties
mail.enabled=true
mail.host=smtp.example.com
mail.port=465
mail.username=user@example.com
mail.password=
mail.from=user@example.com
mail.ssl=true
```

When disabled, tickets are still generated on demand and on acceptance, but no
email is sent (the admin can resend later).

## Configuration

See `config/server.properties.example` for all keys with defaults. Important
ones: `server.bind.host`, `server.tcp.port`, `database.path`,
`runtime.uploads.dir`, `tls.*`, `admin.username`, `admin.passwordHash`,
`security.session.ttlSeconds`, rate limits, `event.*`, `mail.*`, and
`image.maxConcurrent`.

## Project layout

```text
src/main/java/com/qrevent/
├── App.java                  entry point and CLI
├── Config.java               all settings
├── Auth.java                 PBKDF2 hashing + sessions
├── RateLimiter.java          per-address sliding window
├── ServiceException.java     safe business error
├── protocol/                 Command, ResponseCode, Message, Codec, Payload
├── db/                       Database, Repositories, Transactions
├── server/                   Router, TlsServer
├── registration/             RegistrationValidator, RegistrationService, ImageStore
├── admin/                    AdminService
├── tickets/                  QrTickets, EmailSender
└── volunteer/                VolunteerService
```

Every package is feature-oriented and small; all SQL lives in
`db/Repositories.java`, and all command dispatch is in `server/Router.java`.

## Not implemented

Admin settings, CSV export, database backup, multicast announcements, legacy
Python data migration, volunteer/admin GUI, and Arabic RTL UI.
