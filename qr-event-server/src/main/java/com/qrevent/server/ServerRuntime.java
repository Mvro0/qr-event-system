package com.qrevent.server;

import com.qrevent.common.protocol.JsonCodec;
import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.db.RegistrationWriteLock;
import com.qrevent.server.db.SchemaManager;
import com.qrevent.server.image.ImageProcessor;
import com.qrevent.server.image.PaymentProofProcessor;
import com.qrevent.server.net.ConnectionRegistry;
import com.qrevent.server.net.TlsContextFactory;
import com.qrevent.server.net.TlsServer;
import com.qrevent.server.protocol.RequestRouter;
import com.qrevent.server.security.AttendeeTokenGenerator;
import com.qrevent.server.security.RegistrationRateLimiter;
import com.qrevent.server.service.PublicConfigService;
import com.qrevent.server.service.RegistrationService;
import com.qrevent.server.validation.RegistrationValidator;

import javax.net.ssl.SSLContext;
import java.util.Objects;

/**
 * Assembles and runs the Phase 2 server runtime.
 *
 * <p>Startup order ensures that a missing or invalid database, invalid TLS
 * keystore/configuration, or listener bind failure is reported before the
 * server accepts traffic. Normal startup never creates a database.</p>
 */
public final class ServerRuntime implements AutoCloseable {

    private final ServerConfig config;
    private final TlsServer tlsServer;
    private final ImageProcessor imageProcessor;
    private final RequestRouter router;

    private ServerRuntime(ServerConfig config,
                          TlsServer tlsServer,
                          ImageProcessor imageProcessor,
                          RequestRouter router) {
        this.config = config;
        this.tlsServer = tlsServer;
        this.imageProcessor = imageProcessor;
        this.router = router;
    }

    public static ServerRuntime start(ServerConfig config) throws Exception {
        Objects.requireNonNull(config, "config");

        // Validate existing database schema without creating or migrating it.
        SchemaManager.validateExistingDatabase(config.getDatabasePath());

        // Load and verify the TLS keystore before creating runtime directories
        // or binding a listener.
        SSLContext sslContext = TlsContextFactory.create(config.getTls());

        ImageProcessor imageProcessor = new ImageProcessor(config.getUploadsDir(), config.getImageMaxConcurrent());
        ConnectionRegistry registry = new ConnectionRegistry();

        PublicConfigService publicConfigService = new PublicConfigService(config);
        RegistrationRateLimiter rateLimiter = new RegistrationRateLimiter(
                config.getRateLimitMaxAttempts(),
                config.getRateLimitWindowSeconds(),
                config.isRateLimitExemptLocalhost(),
                config.getRateLimitMaxTrackedIps());
        RegistrationValidator validator = new RegistrationValidator(config.getMaxCompanions());
        RegistrationService registrationService = new RegistrationService(
                config,
                validator,
                new PaymentProofProcessor(),
                imageProcessor,
                new RegistrationWriteLock(),
                new AttendeeTokenGenerator(),
                rateLimiter);

        JsonCodec jsonCodec = new JsonCodec();
        RequestRouter router = RequestRouter.forPhase2(jsonCodec, publicConfigService, registrationService);

        TlsServer tlsServer = new TlsServer(config, sslContext, router, registry);
        tlsServer.start();
        return new ServerRuntime(config, tlsServer, imageProcessor, router);
    }

    public ServerConfig getConfig() {
        return config;
    }

    public int getTcpPort() {
        return tlsServer.getBoundPort();
    }

    public boolean isRunning() {
        return tlsServer.isRunning();
    }

    public int activeConnectionCount() {
        return tlsServer.activeConnectionCount();
    }

    public RequestRouter getRouter() {
        return router;
    }

    ImageProcessor getImageProcessor() {
        return imageProcessor;
    }

    public void awaitTermination() throws InterruptedException {
        tlsServer.awaitTermination();
    }

    public boolean awaitTermination(long timeout, java.util.concurrent.TimeUnit unit) throws InterruptedException {
        return tlsServer.awaitTermination(timeout, unit);
    }

    public void shutdown() {
        tlsServer.shutdown();
    }

    @Override
    public void close() {
        tlsServer.shutdown();
    }
}
