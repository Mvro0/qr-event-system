# Protocol (Phase 2)

> Phase 2 implements the TLS/TCP transport, strict envelope validation, and the
> public commands `PING`, `GET_PUBLIC_CONFIG`, and `REGISTER`. Admin, volunteer,
> and announcement commands remain unimplemented and return `UNKNOWN_COMMAND`.

## Transport

- The server listens on `server.bind.host:server.tcp.port` (default port
  `9000`) using TLS. Only `TLSv1.3` and `TLSv1.2` are permitted; plaintext
  connections are rejected and never receive protocol responses.
- Every protocol message is one frame sent over the TLS stream.
- The client must trust the server certificate and verify its hostname/IP SAN
  (the Phase 2 tests use HTTPS endpoint identification). There is no trust-all
  mode and no plaintext fallback.
- Handshake timeout defaults to 10 seconds; idle/read timeout defaults to 30
  seconds. When the read timeout expires the server closes the connection.
- When the bounded worker queue is full, excess connections are closed without
  a protocol exchange.

## TCP frame format

Every protocol message is one frame:

```
+-----------------------------+-----------------------------------+
| 4-byte big-endian length N  | N bytes of UTF-8 JSON payload     |
+-----------------------------+-----------------------------------+
```

- The length prefix is an unsigned 32-bit big-endian integer in bytes.
- The payload is a UTF-8 encoded JSON document.
- **Maximum frame size: 16 MiB** (`ProtocolConstants.MAX_FRAME_SIZE =
  16 * 1024 * 1024` bytes, excluding the 4-byte prefix).
- **Empty frames are invalid**: a declared length of zero is rejected.
- Frames may be sent consecutively on the same stream; a reader processes them
  one at a time in order.
- There is no plaintext fallback.

`FrameCodec` (`com.qrevent.common.protocol.FrameCodec`) implements
`writeFrame(byte[])` and `readFrame()` over `InputStream`/`OutputStream`:

- `writeFrame` rejects `null`, empty, and oversized payloads before writing.
- `readFrame` loops until the full 4-byte header and full payload are read,
  correctly handling partial reads (including streams returning one byte at a
  time).
- The payload buffer is allocated only **after** the declared length has been
  validated, avoiding unnecessary allocation for invalid or oversized frames.

## JSON envelopes

All payloads are serialized with Gson via `JsonCodec` (UTF-8, nulls preserved,
HTML escaping disabled). Decoding uses strict JSON syntax, so non-standard input
such as unquoted keys, single-quoted strings, or trailing commas is rejected.
Request frame payloads are decoded with strict UTF-8 (`Utf8.decodeStrict`; no
replacement characters) and must be a JSON object at the top level. Current
protocol version is `1` (`PROTOCOL_VERSION`).

### Request envelope

```json
{
  "version": 1,
  "requestId": "req-1",
  "command": "REGISTER",
  "sessionToken": null,
  "payload": {
    "name": "Example"
  }
}
```

| Field | Type | Notes |
| --- | --- | --- |
| `version` | integer | Required; must be numeric value `1` (strings, fractions, null, and other values are rejected) |
| `requestId` | string | Required; non-blank string of at most 128 characters |
| `command` | string | Required command name (exact `Command` enum name, case-sensitive) |
| `sessionToken` | string or `null` | Optional; absent or `null` is accepted, non-string values are rejected. Public Phase 2 commands ignore its value |
| `payload` | JSON object | Optional; when absent defaults to `{}`; when present must be a JSON object (`null`, arrays, and primitives are rejected) |

Validation order: strict UTF-8 -> strict top-level JSON object -> `version` ->
`requestId` -> `command` type -> `sessionToken` type -> `payload` type ->
command lookup. Envelope type/version errors return `PROTOCOL_ERROR` and echo
the `requestId` when it is a valid request id, otherwise `requestId` is `null`.
A syntactically valid command name that is unknown or not implemented in
Phase 2 (including admin/volunteer/announcement commands) returns
`UNKNOWN_COMMAND` (with the valid request id echoed).

### Response envelope

Success:

```json
{
  "version": 1,
  "requestId": "req-1",
  "success": true,
  "code": "OK",
  "message": "OK",
  "payload": {}
}
```

Error:

```json
{
  "version": 1,
  "requestId": "req-1",
  "success": false,
  "code": "VALIDATION_ERROR",
  "message": "Invalid phone number",
  "payload": {}
}
```

| Field | Type | Notes |
| --- | --- | --- |
| `version` | integer | Protocol version, currently `1` |
| `requestId` | string or `null` | Echoes a valid request identifier when available; otherwise `null` |
| `success` | boolean | `true` only when `code` is `OK` |
| `code` | string | One of `ResponseCode` enum names |
| `message` | string | Human-readable outcome or safe error text |
| `payload` | JSON object | Command-specific result data (empty object for errors and PING/REGISTER errors) |

`Response.ok(requestId, payload)` builds success responses.
`Response.error(requestId, code, message)` requires a non-null, non-`OK`
response code. Error messages never include stored payment data, email
addresses on conflict, passwords, exception messages, or SQL details.

## Commands

### `PING`

Public connectivity check; request payload is ignored.

Response payload:

```json
{"pong": true}
```

### `GET_PUBLIC_CONFIG`

Public event configuration; request payload is ignored (an empty object is
conventional).

Response payload fields (camelCase, exactly these keys):

```json
{
  "eventName": "Event",
  "paymentNote": "",
  "vodafoneCash": "",
  "instapay": "",
  "price": 0,
  "closed": false,
  "badge": null,
  "maxCompanions": 4
}
```

- `eventName`, `price`, and `maxCompanions` come from configuration
  (`event.name`, `event.ticketPrice`, `event.maxCompanions`).
- `paymentNote`, `vodafoneCash`, and `instapay` use the database `settings`
  values (`payment_note`, `vodafone_cash`, `instapay`) when those keys exist,
  otherwise configured defaults.
- Occupied seats are attendees belonging to `pending` or `accepted`
  registrations; `rejected` registrations do not occupy seats.
- Remaining seats = `max(0, maxSeats - occupied)`; `closed` is `true` when
  remaining seats are `0`.
- `badge` comes from setting `badge_mode`:
  - `real`: remaining seats (integer, `0` when full).
  - `custom`: integer value of setting `badge_number` (blank or invalid values
    become `0`).
  - `hidden`, absent, or unrecognized: `null`.

### `REGISTER`

Public event registration with a payment-proof image.

Request payload:

```json
{
  "name": "Ahmed Ali",
  "phone": "+20 101 234 5678",
  "email": "Ahmed@Example.com",
  "companions": [
    {"name": "Mona Hassan", "email": "Mona@Example.com"}
  ],
  "paymentProof": {
    "data": "<standard padded Base64 of JPEG/PNG/WebP bytes>",
    "fileName": "proof.jpg",
    "mimeType": "image/jpeg"
  }
}
```

Fields:

| Field | Rules |
| --- | --- |
| `name` | Required string; trimmed of Python-compatible whitespace; 3-100 Unicode code points after trimming |
| `phone` | Required string; normalized (see below); must match Egyptian mobile format `01[0125]` followed by 8 digits |
| `email` | Required string; trimmed, validated, lower-cased; display names such as `Name <email>` are accepted and stripped; comments and quoted local parts are rejected |
| `companions` | Optional; if present must be an array of at most `event.maxCompanions` objects, each with required `name` (same 3-100 code-point rule) and `email` (same rules) |
| `paymentProof` | Required JSON object with required non-empty string `data`; optional `fileName` and `mimeType` must be strings or `null` if present, but their values are never trusted or used |
| duplicate emails | Normalized leader email and all companion emails must be unique within the request, otherwise `VALIDATION_ERROR` |

Phone normalization matches the legacy Python pipeline: remove `-`, `(`, `)`,
and Python whitespace characters (including Unicode spaces and NEL U+0085),
replace a leading `+20` or `0020` with `0`, and require `01[0125]` followed by
8 characters matching Python `\d` (Unicode decimal digits) while the prefix
remains ASCII. The normalized phone is stored as returned by this rule.

Payment proof data:

- Standard Base64 alphabet with required padding, canonical trailing bits, no
  whitespace/URL-safe alphabet. Malformed Base64 is `VALIDATION_ERROR`.
- Encoded length is checked before decoding; encoded length over 8,388,608
  characters or decoded size over 6 MiB (`6 * 1024 * 1024` bytes) is
  `PAYLOAD_TOO_LARGE`.
- Allowed image formats: JPEG, PNG, WebP. Format is detected from bytes only;
  client `fileName`/`mimeType` are ignored.
- Known disallowed formats (GIF, BMP, TIFF, ICO/CUR, ISO-BMFF containers such
  as HEIC/HEIF/AVIF, or any recognized ImageIO reader whose format is not
  JPEG/PNG/WebP) return `UNSUPPORTED_MEDIA_TYPE`.
- Corrupt/unreadable data returns `VALIDATION_ERROR`.
- Dimension limits: width/height at most 12,000 px and total pixels at most
  40,000,000, checked from headers before full pixel decoding and again after
  decoding; violations return `VALIDATION_ERROR`.
- Stored image is a normalized RGB JPEG (alpha flattened onto white), aspect
  ratio preserved, maximum 1800x1800, JPEG quality 0.85, stored under a
  generated 32-hex-character UUID filename + `.jpg` using `CREATE_NEW`.

Success response payload:

```json
{
  "registrationId": 1,
  "status": "pending"
}
```

Registration semantics:

- Attempts are per-remote-IP rate limited (default 10 attempts per sliding
  3600-second window; loopback exempt by default for development). The blocked
  check happens before payload validation; an attempt is recorded only after
  the fields/companions/proof shape pass validation. Blocked attempts return
  `RATE_LIMITED`.
- Active duplicate normalized emails (leader or companion in a `pending` or
  `accepted` registration) return `CONFLICT` with the generic message
  `"One of the email addresses is already registered"`, never naming the
  address. Emails from `rejected` registrations can register again.
- Seat capacity counts leader + companions against `event.maxSeats`; occupied
  seats are pending/accepted attendees. If the whole request does not fit, no
  rows are inserted and the response is `CAPACITY_FULL`.
- On success, one `registrations` row with status `pending` and one `attendees`
  row per person (leader flagged `is_leader=1`, companions `0`) are inserted in
  one `BEGIN IMMEDIATE` transaction. Each attendee gets a distinct random
  URL-safe token (22 Base64url characters, 128 bits of entropy from
  `SecureRandom`); uniqueness is checked in-request and against the database.
- Any failure after storing the image rolls back the transaction and deletes
  the stored image.
- A busy/locked SQLite database returns `SERVER_BUSY`; other unexpected
  transaction/storage failures return `INTERNAL_ERROR` with a generic message.

## Error handling rules

- **Invalid frame lengths** (negative, zero, or greater than 16 MiB): the
  server sends a `PROTOCOL_ERROR` response with `requestId: null` when the
  stream permits and then closes the connection.
- **Malformed complete frames** (invalid UTF-8, invalid JSON, non-object
  top-level JSON, invalid envelope fields): the server returns a
  `PROTOCOL_ERROR` response (echoing a valid `requestId` when available) and
  **keeps the connection open and synchronized**, so subsequent frames are
  processed normally.
- **Truncated frames** (stream ends mid-header or mid-payload, or at a frame
  boundary with no header) raise `EOFException`; the connection is closed.
- **Read timeout or TLS failure**: the server closes the connection.
- `JsonCodec` is immutable after construction and safe for concurrent use.
  `FrameCodec` is bound to one input/output stream pair and is not thread-safe;
  each connection uses its own instance.
- Unexpected handler/runtime failures return `INTERNAL_ERROR` without exposing
  exception text; errors are logged without request payloads or personal data.

## Response codes

`ResponseCode`: `OK`, `VALIDATION_ERROR`, `UNAUTHORIZED`, `FORBIDDEN`,
`NOT_FOUND`, `CONFLICT`, `CAPACITY_FULL`, `RATE_LIMITED`, `PAYLOAD_TOO_LARGE`,
`UNSUPPORTED_MEDIA_TYPE`, `SERVER_BUSY`, `SESSION_EXPIRED`, `UNKNOWN_COMMAND`,
`PROTOCOL_ERROR`, `INTERNAL_ERROR`.

Phase 2 uses `OK`, `VALIDATION_ERROR`, `CONFLICT`, `CAPACITY_FULL`,
`RATE_LIMITED`, `PAYLOAD_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE`, `SERVER_BUSY`,
`UNKNOWN_COMMAND`, `PROTOCOL_ERROR`, and `INTERNAL_ERROR`. Authentication and
authorization codes remain reserved for later phases.

## Implemented tests

- Common: `FrameCodecTest` (framing/partial reads/invalid lengths/truncation),
  `JsonCodecTest` (envelope round trips/JSON strictness), `Utf8Test` (strict
  UTF-8), `JsonCodecStrictObjectTest` (object-only/trailing-token rejection).
- Server protocol/network: `ProtocolEnvelopeTest` (envelope validation and
  router mapping), `TlsContextFactoryTest` (keystore/alias/password failures),
  `TlsServerTest` (TLS 1.3/1.2 negotiation, untrusted certificate, hostname
  mismatch, plaintext rejection, malformed-frame synchronization, invalid
  lengths, timeouts, bounded queue rejection, concurrent clients, end-to-end
  registration/conflict/rate limit, shutdown idempotence, safe logging).
- Server services/validation/images/database/startup: `PublicConfigServiceTest`,
  `RegistrationServiceTest` (workflow, duplicates, capacity, rate limit,
  rollback/cleanup, token retry, busy DB, SQL metacharacters, oversized proof),
  `RegistrationValidatorTest`, `PhoneNormalizerTest`, `EmailNormalizerTest`,
  `TextCompatTest`, `ImageProcessorTest`, `PaymentProofProcessorTest`,
  `RegistrationRateLimiterTest`, `SchemaManagerTest`, `StartupValidationTest`,
  `ServerMainTest`, `ServerConfigTest`.
