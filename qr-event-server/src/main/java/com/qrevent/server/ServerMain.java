package com.qrevent.server;

import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.db.SchemaManager;
import com.qrevent.server.logging.LoggingConfigurator;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Standalone Phase 2 server entry point.
 *
 * <p>Normal startup validates an existing Java database and starts the
 * TLS/TCP listener. It never creates or migrates a database. Running with
 * {@code --init-db} explicitly initializes a new, separate Java database.</p>
 */
public final class ServerMain {

    private static final Logger LOGGER = Logger.getLogger(ServerMain.class.getName());

    private ServerMain() {
        // Entry point only.
    }

    public static void main(String[] args) {
        int exitCode = run(args, System.out, System.err);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    /**
     * Runs the server command without calling {@link System#exit(int)}.
     * Normal startup blocks until the server is shut down.
     * Exposed for tests and tooling.
     *
     * @return process exit code (0 on success)
     */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        try {
            Arguments arguments = parseArguments(args);
            if (arguments.help()) {
                printUsage(out);
                return 0;
            }

            ServerConfig config;
            if (arguments.configPath() != null) {
                config = ServerConfig.load(arguments.configPath());
            } else {
                config = ServerConfig.loadOrDefault(ServerConfig.DEFAULT_CONFIG_PATH);
            }
            if (arguments.databasePath() != null) {
                config = config.withDatabasePath(arguments.databasePath());
            }

            LoggingConfigurator.configure(config.getLoggingLevel());

            if (arguments.initDb()) {
                Path databasePath = config.getDatabasePath();
                SchemaManager.initializeNewDatabase(databasePath);
                out.println("Initialized new Java database: " + databasePath.toAbsolutePath().normalize());
                out.println("Schema version: " + SchemaManager.latestVersion());
                return 0;
            }

            ServerRuntime runtime = ServerRuntime.start(config);
            out.println("QR Event System server listening on " + config.getBindHost() + ":"
                    + runtime.getTcpPort() + " (TLS)");
            out.println("Database: " + config.getDatabasePath().toAbsolutePath().normalize());

            Thread shutdownHook = new Thread(runtime::close, "qrevent-shutdown-hook");
            Runtime.getRuntime().addShutdownHook(shutdownHook);
            try {
                runtime.awaitTermination();
            } finally {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException ignored) {
                    // The JVM is already shutting down.
                }
                runtime.close();
            }
            return 0;
        } catch (Exception e) {
            err.println("Server command failed");
            LOGGER.log(Level.SEVERE, "Server command failed");
            return 1;
        }
    }

    private static Arguments parseArguments(String[] args) {
        boolean initDb = false;
        boolean help = false;
        Path configPath = null;
        Path databasePath = null;

        for (int i = 0; i < args.length; i++) {
            String argument = args[i];
            switch (argument) {
                case "--init-db" -> initDb = true;
                case "--help", "-h" -> help = true;
                case "--config" -> {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException("Missing value for --config");
                    }
                    configPath = Path.of(args[++i]);
                }
                case "--db" -> {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException("Missing value for --db");
                    }
                    databasePath = Path.of(args[++i]);
                }
                default -> throw new IllegalArgumentException("Unknown argument: " + argument);
            }
        }
        return new Arguments(initDb, configPath, databasePath, help);
    }

    private static void printUsage(PrintStream out) {
        out.println("Usage: java -jar qr-event-server.jar [options]");
        out.println();
        out.println("  (no options)        Start the TLS/TCP server using configuration and an existing database.");
        out.println("  --init-db           Explicitly initialize a NEW isolated Java SQLite database.");
        out.println("  --config <path>     Load server properties from the given path.");
        out.println("  --db <path>         Override database.path from configuration.");
        out.println("  --help              Show this help.");
        out.println();
        out.println("Default config path (if present): " + ServerConfig.DEFAULT_CONFIG_PATH);
        out.println("Default database path: " + ServerConfig.DEFAULT_DATABASE_PATH);
        out.println("Default TLS port: " + ServerConfig.DEFAULT_TCP_PORT);
    }

    private record Arguments(boolean initDb, Path configPath, Path databasePath, boolean help) {
    }
}
