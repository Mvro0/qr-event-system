package com.qrevent.server;

import com.qrevent.server.db.Database;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerMainTest {

    @TempDir
    Path tempDir;

    @Test
    void normalStartupRefusesMissingDatabaseWithoutCreatingIt() {
        Path databasePath = tempDir.resolve("missing-should-not-exist.db");
        CapturedOutput output = new CapturedOutput();

        int exitCode = ServerMain.run(new String[]{"--db", databasePath.toString()}, output.out, output.err);

        assertEquals(1, exitCode);
        assertFalse(Files.exists(databasePath));
        assertFalse(Files.exists(databasePath.resolveSibling(databasePath.getFileName() + "-wal")));
        assertFalse(Files.exists(databasePath.resolveSibling(databasePath.getFileName() + "-shm")));
        assertTrue(output.errText().contains("Server command failed"));
    }

    @Test
    void initDbExplicitlyCreatesIsolatedDatabaseAndRefusesSecondRun() throws Exception {
        Path databasePath = tempDir.resolve("isolated").resolve("new-java.db");
        CapturedOutput first = new CapturedOutput();

        int firstCode = ServerMain.run(
                new String[]{"--init-db", "--db", databasePath.toString()}, first.out, first.err);

        assertEquals(0, firstCode);
        assertTrue(Files.isRegularFile(databasePath));
        try (Connection connection = Database.open(databasePath);
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM schema_version")) {
            assertTrue(resultSet.next());
            assertEquals(1, resultSet.getInt(1));
        }

        CapturedOutput second = new CapturedOutput();
        int secondCode = ServerMain.run(
                new String[]{"--init-db", "--db", databasePath.toString()}, second.out, second.err);
        assertEquals(1, secondCode);
        assertTrue(second.errText().contains("Server command failed"));
    }

    @Test
    void rejectsLegacyPythonDatabasePath() {
        CapturedOutput output = new CapturedOutput();
        Path legacyPath = Path.of("event.db").toAbsolutePath();

        int exitCode = ServerMain.run(new String[]{"--db", legacyPath.toString()}, output.out, output.err);

        assertEquals(1, exitCode);
        assertTrue(output.errText().contains("Server command failed"));
    }

    @Test
    void helpAndUnknownArgumentsAreHandled() {
        CapturedOutput help = new CapturedOutput();
        assertEquals(0, ServerMain.run(new String[]{"--help"}, help.out, help.err));
        assertTrue(help.outText().contains("Usage:"));

        CapturedOutput unknown = new CapturedOutput();
        assertEquals(1, ServerMain.run(new String[]{"--unknown"}, unknown.out, unknown.err));
        assertTrue(unknown.errText().contains("Server command failed"));
    }

    @Test
    void serverMainFailureLogsSafeGenericMessageWithoutExceptionDetails() {
        Logger logger = Logger.getLogger(ServerMain.class.getName());
        Level previousLevel = logger.getLevel();
        List<String> logs = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                StringBuilder text = new StringBuilder(String.valueOf(record.getMessage()));
                if (record.getThrown() != null) {
                    text.append(' ').append(record.getThrown());
                    if (record.getThrown().getMessage() != null) {
                        text.append(' ').append(record.getThrown().getMessage());
                    }
                }
                logs.add(text.toString());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handler.setLevel(Level.ALL);
        logger.setLevel(Level.ALL);
        logger.addHandler(handler);
        try {
            CapturedOutput output = new CapturedOutput();
            int exitCode = ServerMain.run(new String[]{"--unknown"}, output.out, output.err);
            assertEquals(1, exitCode);
            assertTrue(output.errText().contains("Server command failed"));
            assertFalse(output.errText().contains("Unknown argument"));
            assertEquals(1, logs.size());
            assertEquals("Server command failed", logs.get(0));
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    private static final class CapturedOutput {
        private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        final PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
        final PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

        String outText() {
            return outBytes.toString(StandardCharsets.UTF_8);
        }

        String errText() {
            return errBytes.toString(StandardCharsets.UTF_8);
        }
    }
}
