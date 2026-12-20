package com.qrevent.server.net;

import java.io.IOException;
import java.net.Socket;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks accepted client sockets so shutdown can close still-open connections.
 */
public final class ConnectionRegistry {

    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();

    public void register(Socket socket) {
        if (socket != null) {
            sockets.add(socket);
        }
    }

    public void unregister(Socket socket) {
        if (socket != null) {
            sockets.remove(socket);
        }
    }

    public int size() {
        return sockets.size();
    }

    /**
     * Closes every tracked socket. Individual close failures are ignored.
     */
    public void closeAll() {
        List<Socket> snapshot = List.copyOf(sockets);
        for (Socket socket : snapshot) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // Best-effort shutdown.
            }
        }
        sockets.clear();
    }
}
