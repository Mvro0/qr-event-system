package com.qrevent.server.net;

import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.protocol.RequestRouter;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Bounded TLS/TCP server accepting connections on the configured port.
 *
 * <p>Only the configured TLS protocols ({@code TLSv1.3} and/or
 * {@code TLSv1.2}) are enabled. Client connections are served by a fixed
 * worker pool backed by a bounded queue; when the queue is full, newly
 * accepted sockets are closed immediately and warnings are rate-limited.
 * Shutdown is idempotent and waits up to the configured grace period for the
 * worker pool before closing remaining sockets.</p>
 */
public final class TlsServer implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TlsServer.class.getName());

    private final ServerConfig config;
    private final SSLContext sslContext;
    private final RequestRouter router;
    private final ConnectionRegistry registry;

    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final CountDownLatch terminated = new CountDownLatch(1);
    private final AtomicLong lastRejectionWarningNanos = new AtomicLong(0);

    private volatile SSLServerSocket serverSocket;
    private volatile ThreadPoolExecutor executor;
    private volatile Thread acceptThread;

    public TlsServer(ServerConfig config,
                     SSLContext sslContext,
                     RequestRouter router,
                     ConnectionRegistry registry) {
        this.config = Objects.requireNonNull(config, "config");
        this.sslContext = Objects.requireNonNull(sslContext, "sslContext");
        this.router = Objects.requireNonNull(router, "router");
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /**
     * Binds the TLS listener and starts the accept loop and worker pool.
     *
     * @throws IOException if the listener cannot be bound
     */
    public void start() throws IOException {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("TLS server has already been started");
        }

        SSLServerSocket listener = null;
        ThreadPoolExecutor pool = null;
        try {
            SSLServerSocketFactory factory = sslContext.getServerSocketFactory();
            listener = (SSLServerSocket) factory.createServerSocket();
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(config.getBindHost(), config.getTcpPort()), config.getBacklog());
            listener.setEnabledProtocols(config.getTls().getEnabledProtocols().toArray(String[]::new));
            listener.setNeedClientAuth(false);
            listener.setWantClientAuth(false);

            pool = createExecutor();

            this.serverSocket = listener;
            this.executor = pool;
            this.running.set(true);

            SSLServerSocket boundListener = listener;
            ThreadPoolExecutor boundPool = pool;
            Thread accept = new Thread(() -> acceptLoop(boundListener, boundPool), "qrevent-accept");
            accept.setDaemon(false);
            this.acceptThread = accept;
            accept.start();
        } catch (IOException e) {
            running.set(false);
            closeQuietly(listener);
            if (pool != null) {
                pool.shutdownNow();
            }
            terminated.countDown();
            throw new IOException("Unable to bind TLS server to "
                    + config.getBindHost() + ":" + config.getTcpPort() + ": " + e.getMessage(), e);
        } catch (RuntimeException e) {
            running.set(false);
            closeQuietly(listener);
            if (pool != null) {
                pool.shutdownNow();
            }
            terminated.countDown();
            throw e;
        }
    }

    public int getBoundPort() {
        SSLServerSocket listener = serverSocket;
        return listener == null ? -1 : listener.getLocalPort();
    }

    public boolean isRunning() {
        return running.get();
    }

    public int activeConnectionCount() {
        return registry.size();
    }

    /**
     * Blocks until the server has fully shut down.
     */
    public void awaitTermination() throws InterruptedException {
        terminated.await();
    }

    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        return terminated.await(timeout, unit);
    }

    /**
     * Stops accepting new connections, waits up to the configured grace period
     * for workers, then closes remaining sockets. Safe to call repeatedly.
     */
    public void shutdown() {
        if (!stopping.compareAndSet(false, true)) {
            return;
        }
        try {
            running.set(false);
            closeQuietly(serverSocket);

            ThreadPoolExecutor pool = executor;
            if (pool != null) {
                pool.shutdown();
                boolean terminatedGracefully;
                try {
                    int graceSeconds = config.getShutdownGraceSeconds();
                    terminatedGracefully = graceSeconds == 0
                            ? pool.isTerminated()
                            : pool.awaitTermination(graceSeconds, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    terminatedGracefully = false;
                }
                if (!terminatedGracefully) {
                    registry.closeAll();
                    pool.shutdownNow();
                    try {
                        pool.awaitTermination(2, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                } else {
                    registry.closeAll();
                }
                // Close any queued handlers that never started and release
                // their socket references.
                List<Runnable> dropped = pool.shutdownNow();
                for (Runnable runnable : dropped) {
                    if (runnable instanceof ClientHandler handler) {
                        handler.closeSilentlyForShutdown();
                    }
                }
                registry.closeAll();
            } else {
                registry.closeAll();
            }

            Thread accept = acceptThread;
            if (accept != null && accept != Thread.currentThread()) {
                try {
                    accept.join(2000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        } finally {
            terminated.countDown();
        }
    }

    @Override
    public void close() {
        shutdown();
    }

    private ThreadPoolExecutor createExecutor() {
        int queueCapacity = config.getQueueCapacity();
        BlockingQueue<Runnable> queue = queueCapacity == 0
                ? new SynchronousQueue<>()
                : new ArrayBlockingQueue<>(queueCapacity);
        ThreadFactory threadFactory = new ThreadFactory() {
            private final AtomicInteger counter = new AtomicInteger();

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "qrevent-worker-" + counter.incrementAndGet());
                thread.setDaemon(false);
                return thread;
            }
        };
        return new ThreadPoolExecutor(
                config.getWorkerThreads(),
                config.getWorkerThreads(),
                0L,
                TimeUnit.MILLISECONDS,
                queue,
                threadFactory,
                (runnable, executor) -> {
                    if (runnable instanceof ClientHandler handler) {
                        handler.rejectForOverload();
                    }
                    warnRejectedConnection();
                });
    }

    private void acceptLoop(SSLServerSocket listener, ThreadPoolExecutor pool) {
        while (running.get()) {
            final Socket socket;
            try {
                socket = listener.accept();
            } catch (SocketException e) {
                if (running.get()) {
                    LOGGER.log(Level.WARNING, "TLS listener stopped accepting connections: "
                            + e.getClass().getSimpleName());
                }
                break;
            } catch (IOException e) {
                if (!running.get() || listener.isClosed()) {
                    break;
                }
                LOGGER.log(Level.WARNING, "TLS listener accept failed: " + e.getClass().getSimpleName());
                continue;
            }

            if (!running.get()) {
                closeQuietly(socket);
                break;
            }
            try {
                socket.setTcpNoDelay(true);
            } catch (SocketException ignored) {
                // Optional performance hint only.
            }
            // Register before submission so shutdown can close sockets that are
            // still queued or have not started running yet.
            registry.register(socket);
            ClientHandler handler = new ClientHandler(socket, router, config, registry);
            try {
                pool.execute(handler);
            } catch (RejectedExecutionException e) {
                registry.unregister(socket);
                closeQuietly(socket);
                warnRejectedConnection();
            }
        }
    }

    private void warnRejectedConnection() {
        long now = System.nanoTime();
        long last = lastRejectionWarningNanos.get();
        if (now - last >= TimeUnit.SECONDS.toNanos(1)
                && lastRejectionWarningNanos.compareAndSet(last, now)) {
            LOGGER.warning("Connection rejected: server worker queue is full");
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ignored) {
            // Best-effort close.
        }
    }
}
