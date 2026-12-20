package com.qrevent.server.net;

import com.qrevent.common.protocol.FrameCodec;
import com.qrevent.common.protocol.ProtocolException;
import com.qrevent.common.protocol.Response;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.protocol.RequestRouter;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Handles one TLS client connection on a worker thread.
 *
 * <p>Performs an explicit TLS handshake with the configured handshake timeout,
 * then reads length-prefixed protocol frames until the client disconnects, the
 * read timeout elapses, or shutdown closes the socket. No plaintext fallback
 * exists. Malformed complete JSON frames yield a PROTOCOL_ERROR response and
 * keep the connection synchronized; invalid frame lengths yield a
 * PROTOCOL_ERROR response when possible and then close the connection.</p>
 *
 * <p>Logging never includes JSON payloads, email addresses, phone numbers,
 * payment-proof data, or request contents.</p>
 */
public final class ClientHandler implements Runnable {

    private static final Logger LOGGER = Logger.getLogger(ClientHandler.class.getName());

    private final Socket socket;
    private final RequestRouter router;
    private final ServerConfig config;
    private final ConnectionRegistry registry;

    public ClientHandler(Socket socket,
                         RequestRouter router,
                         ServerConfig config,
                         ConnectionRegistry registry) {
        this.socket = Objects.requireNonNull(socket, "socket");
        this.router = Objects.requireNonNull(router, "router");
        this.config = Objects.requireNonNull(config, "config");
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public void run() {
        registry.register(socket);
        try {
            if (!(socket instanceof SSLSocket sslSocket)) {
                LOGGER.warning("Rejected non-TLS socket");
                return;
            }
            String remoteAddress = socket.getInetAddress() == null
                    ? ""
                    : socket.getInetAddress().getHostAddress();

            sslSocket.setSoTimeout(secondsToMillis(config.getHandshakeTimeoutSeconds()));
            sslSocket.startHandshake();
            sslSocket.setSoTimeout(secondsToMillis(config.getReadTimeoutSeconds()));

            FrameCodec codec = new FrameCodec(sslSocket.getInputStream(), sslSocket.getOutputStream());
            serveConnection(codec, remoteAddress);
        } catch (SocketTimeoutException e) {
            LOGGER.log(Level.FINE, "TLS handshake or connection timed out");
        } catch (SSLException e) {
            LOGGER.log(Level.FINE, "TLS handshake or transport failed: " + e.getClass().getSimpleName());
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Connection ended: " + e.getClass().getSimpleName());
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Unexpected connection error: " + e.getClass().getSimpleName());
        } finally {
            registry.unregister(socket);
            closeSilently();
        }
    }

    private void serveConnection(FrameCodec codec, String remoteAddress) throws IOException {
        while (!socket.isClosed()) {
            final byte[] frame;
            try {
                frame = codec.readFrame();
            } catch (ProtocolException e) {
                // Invalid frame length: the stream cannot be trusted to remain
                // synchronized, so send a protocol error if possible and close.
                try {
                    codec.writeFrame(router.encodeError(null, ResponseCode.PROTOCOL_ERROR,
                            "Invalid frame length"));
                } catch (IOException | RuntimeException ignored) {
                    // The peer may already be gone; closing is enough.
                }
                return;
            } catch (EOFException e) {
                return;
            } catch (SocketTimeoutException e) {
                LOGGER.log(Level.FINE, "Connection read timeout");
                return;
            } catch (IOException e) {
                return;
            }

            Response response = router.handle(frame, remoteAddress);
            byte[] encoded = router.encode(response);
            try {
                codec.writeFrame(encoded);
            } catch (IOException e) {
                return;
            }
        }
    }

    /**
     * Closes this connection's socket when it is rejected or dropped during
     * shutdown. The registry also closes tracked sockets.
     */
    public void closeSilentlyForShutdown() {
        closeSilently();
    }

    /**
     * Rejects a connection that could not be queued for a worker: removes it
     * from the connection registry and closes its socket.
     */
    public void rejectForOverload() {
        registry.unregister(socket);
        closeSilently();
    }

    private void closeSilently() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Best-effort close.
        }
    }

    private static int secondsToMillis(int seconds) {
        return Math.multiplyExact(seconds, 1000);
    }
}
