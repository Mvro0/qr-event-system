# Development Setup (Windows PowerShell)

## 1. Verify JDK 21

```powershell
java -version
javac -version
```

Both should report `21.x`. If `java` is not found, install a JDK 21 (for
example Eclipse Temurin 21) and add its `bin` directory to `PATH`. If
`JAVA_HOME` is unset, Maven and the `java` launcher use the JDK on `PATH`.

## 2. Verify Maven

```powershell
mvn -version
```

Expected: Apache Maven 3.9+ running on Java 21. If Maven is not on `PATH`,
invoke it by full path. On the reference machine it is:

```powershell
& 'C:\tools\apache-maven-3.10.3\bin\mvn.cmd' -version
```

No Maven wrapper is included in this repository.

## 3. Build and test

From the repository root (`D:\Projects\qr-event-system-java`):

```powershell
mvn clean verify
```

or with an explicit Maven path:

```powershell
& 'C:\tools\apache-maven-3.10.3\bin\mvn.cmd' clean verify
```

`verify` compiles all modules, runs the JUnit 5 tests (Surefire, with
`java.awt.headless=true`), and builds executable shaded jars through the Shade
plugin:

- `qr-event-server\target\qr-event-server-0.1.0-SNAPSHOT.jar`
- `qr-event-client\target\qr-event-client-0.1.0-SNAPSHOT.jar`

Run only the server/common tests:

```powershell
& 'C:\tools\apache-maven-3.10.3\bin\mvn.cmd' -B -pl qr-event-common,qr-event-server -am test
```

Run a focused test class:

```powershell
& 'C:\tools\apache-maven-3.10.3\bin\mvn.cmd' -B -pl qr-event-server -am test '-Dtest=TlsServerTest' '-Dsurefire.failIfNoSpecifiedTests=false'
```

The TLS tests use the synthetic PKCS12 fixtures under
`qr-event-server\src\test\resources\tls\`, bind only to `127.0.0.1` on an
ephemeral free port, and create all databases/uploads under JUnit temporary
directories; they do not touch project runtime data.

## 4. Initialize a new isolated Java database

Initialization happens only when explicitly requested. Use a new path that does
not already exist; the command refuses to overwrite an existing database or
sidecar (`-wal`, `-shm`, `-journal`) file. Normal server startup does **not**
create or migrate a database.

```powershell
New-Item -ItemType Directory -Force data | Out-Null
java -jar qr-event-server\target\qr-event-server-0.1.0-SNAPSHOT.jar --init-db --db data\event.db
```

Expected output includes the absolute database path and `Schema version: 1`.
Running the command a second time against the same path fails safely with an
"already exists" error.

The default Java database path (when `--db` and `database.path` are not given)
is `data\event.db`, which is gitignored. The legacy Python database path
`.\event.db` is rejected.

## 5. Create local TLS material

Generate a local development PKCS12 keystore and truststore (both under the
gitignored `certs\` directory; replace the placeholder passwords):

```powershell
New-Item -ItemType Directory -Force certs | Out-Null
keytool -genkeypair `
  -alias qrevent-server `
  -keyalg RSA -keysize 2048 -validity 365 `
  -storetype PKCS12 `
  -keystore certs\server-keystore.p12 `
  -storepass "<local-keystore-password>" `
  -keypass "<local-keystore-password>" `
  -dname "CN=localhost, O=QR Event System (Dev)" `
  -ext "SAN=dns:localhost,ip:127.0.0.1"

keytool -exportcert `
  -alias qrevent-server `
  -keystore certs\server-keystore.p12 `
  -storepass "<local-keystore-password>" `
  -file certs\server-cert.cer

keytool -importcert -noprompt `
  -alias qrevent-server `
  -file certs\server-cert.cer `
  -storetype PKCS12 `
  -keystore certs\client-truststore.p12 `
  -storepass "<local-truststore-password>"
```

Add any LAN IP/DNS names clients use to the SAN (for example
`-ext "SAN=dns:localhost,ip:127.0.0.1,ip:192.168.1.20"`). See
`docs/security.md` for details.

## 6. Configure the server

```powershell
Copy-Item config\server.properties.example config\server.properties
```

Edit `config\server.properties` and set at least:

```properties
database.path=data/event.db
runtime.uploads.dir=data/uploads
tls.keystore.path=certs/server-keystore.p12
tls.keystore.password=<local-keystore-password>
tls.key.alias=qrevent-server
tls.protocols=TLSv1.3,TLSv1.2
server.bind.host=0.0.0.0
server.tcp.port=9000
```

`config\server.properties` is local and gitignored. If it is absent, built-in
defaults are used (`0.0.0.0:9000`, `data/event.db`,
`certs/server-keystore.p12`, empty keystore password), so a missing keystore or
missing database fails startup until configured.

## 7. Start the server

```powershell
java -jar qr-event-server\target\qr-event-server-0.1.0-SNAPSHOT.jar --config config\server.properties
```

Expected output:

```text
QR Event System server listening on 0.0.0.0:9000 (TLS)
Database: D:\Projects\qr-event-system-java\data\event.db
```

The process blocks until shut down with `Ctrl+C` (the shutdown hook closes the
listener and active connections). Startup fails with exit code 1 and a safe
error message if the database is missing/invalid, the TLS keystore is
missing/invalid (or password/alias is wrong), or the port cannot be bound.

CLI options:

```powershell
java -jar qr-event-server\target\qr-event-server-0.1.0-SNAPSHOT.jar --help
java -jar qr-event-server\target\qr-event-server-0.1.0-SNAPSHOT.jar --config config\server.properties
java -jar qr-event-server\target\qr-event-server-0.1.0-SNAPSHOT.jar --init-db --db data\event.db
java -jar qr-event-server\target\qr-event-server-0.1.0-SNAPSHOT.jar --db data\event.db
```

Common properties (defaults in parentheses): `server.bind.host` (`0.0.0.0`),
`server.tcp.port` (`9000`), `server.workerThreads` (`8`),
`server.queueCapacity` (`64`), `server.backlog` (`64`),
`server.handshakeTimeoutSeconds` (`10`), `server.readTimeoutSeconds` (`30`),
`server.shutdownGraceSeconds` (`5`), `security.rateLimit.maxAttempts` (`10`),
`security.rateLimit.windowSeconds` (`3600`),
`security.rateLimit.exemptLocalhost` (`true`),
`security.rateLimit.maxTrackedIps` (`10000`), `image.maxConcurrent` (`1`), and
the `event.*` values shown in `config\server.properties.example`.

## 8. Manual TLS smoke check (development only)

With the server running in another terminal, send a framed `PING` over TLS 1.2
from PowerShell (the certificate-validation callback accepts any certificate,
which is only appropriate for this local loopback smoke check):

```powershell
$port = 9000
$client = [System.Net.Sockets.TcpClient]::new()
$client.Connect('127.0.0.1', $port)
$callback = [System.Net.Security.RemoteCertificateValidationCallback]{ param($s, $c, $ch, $e) $true }
$ssl = [System.Net.Security.SslStream]::new($client.GetStream(), $false, $callback)
$ssl.AuthenticateAsClient('localhost', $null, [System.Security.Authentication.SslProtocols]::Tls12, $false)
$json = '{"version":1,"requestId":"smoke-1","command":"PING","sessionToken":null,"payload":{}}'
$payload = [System.Text.Encoding]::UTF8.GetBytes($json)
$header = [byte[]]@(
  [byte](($payload.Length -shr 24) -band 255)
  [byte](($payload.Length -shr 16) -band 255)
  [byte](($payload.Length -shr 8) -band 255)
  [byte]($payload.Length -band 255)
)
$ssl.Write($header, 0, 4)
$ssl.Write($payload, 0, $payload.Length)
$ssl.Flush()
$lengthBytes = New-Object byte[] 4
$read = 0
while ($read -lt 4) { $n = $ssl.Read($lengthBytes, $read, 4 - $read); if ($n -le 0) { throw 'Connection closed' }; $read += $n }
$length = ($lengthBytes[0] -shl 24) -bor ($lengthBytes[1] -shl 16) -bor ($lengthBytes[2] -shl 8) -bor $lengthBytes[3]
$buffer = New-Object byte[] $length
$read = 0
while ($read -lt $length) { $n = $ssl.Read($buffer, $read, $length - $read); if ($n -le 0) { throw 'Connection closed' }; $read += $n }
[System.Text.Encoding]::UTF8.GetString($buffer)
$ssl.Dispose()
$client.Close()
```

Expected response:

```json
{"version":1,"requestId":"smoke-1","success":true,"code":"OK","message":"OK","payload":{"pong":true}}
```

## 9. Start the Swing client placeholder

```powershell
java -jar qr-event-client\target\qr-event-client-0.1.0-SNAPSHOT.jar
```

Expected: a minimal window titled "QR Event System" with the subtitle
"Phase 1 Foundation - Desktop Client", showing the configured server host/port,
TLS truststore path, hostname/IP verification requirement, and language. It has
no business screens and opens no network connection. Close it with the **Close**
button or window close control.

Optional configuration:

```powershell
Copy-Item config\client.properties.example config\client.properties
java -jar qr-event-client\target\qr-event-client-0.1.0-SNAPSHOT.jar --config config\client.properties
```

## 10. Cleanup of local runtime artifacts

Local runtime files are gitignored and can be removed when finished:

```powershell
Remove-Item -Recurse -Force data
Remove-Item -Recurse -Force certs
Remove-Item -Force config\server.properties
```

The legacy Python `event.db`, `uploads\`, `.env`, and `accepted.csv` must remain
untouched.
