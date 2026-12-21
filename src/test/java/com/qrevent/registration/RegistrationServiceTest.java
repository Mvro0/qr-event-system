package com.qrevent.registration;

import com.qrevent.Config;
import com.qrevent.ServiceException;
import com.qrevent.TestSupport;
import com.qrevent.db.Database;
import com.qrevent.db.Repositories;
import com.qrevent.protocol.ResponseCode;
import com.qrevent.tickets.EmailSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistrationServiceTest {

    @TempDir
    Path dir;

    private TestSupport.Services services() throws Exception {
        return TestSupport.services(TestSupport.initializedConfig(dir), new EmailSender.Disabled());
    }

    @Test
    void registersLeaderAndCompanions() throws Exception {
        TestSupport.Services services = services();

        long id = services.registration().register(
                TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com",
                        TestSupport.companion("Mona Hassan", "mona@example.com")),
                "203.0.113.5");

        assertTrue(id > 0);
        try (Connection connection = Database.openExisting(services.config().database)) {
            assertEquals(2, Repositories.Attendees.findByRegistration(connection, id).size());
            assertEquals(2, Repositories.Attendees.countOccupiedSeats(connection));
        }
        try (var files = Files.list(services.config().uploads)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void rejectsDuplicateActiveEmailAndRemovesStoredImage() throws Exception {
        TestSupport.Services services = services();
        services.registration().register(
                TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com"),
                "203.0.113.5");

        ServiceException error = assertThrows(ServiceException.class, () -> services.registration().register(
                TestSupport.registrationPayload("Other Name", "01098765432", "AHMED@example.com"),
                "203.0.113.6"));

        assertEquals(ResponseCode.CONFLICT, error.getCode());
        try (var files = Files.list(services.config().uploads)) {
            assertEquals(1, files.count(), "only the first registration's proof remains");
        }
    }

    @Test
    void rejectsWhenTheWholeRequestDoesNotFit() throws Exception {
        Properties overrides = new Properties();
        overrides.setProperty("event.maxSeats", "1");
        Config config = TestSupport.config(dir, overrides);
        com.qrevent.db.Database.initialize(config.database);
        TestSupport.Services services = TestSupport.services(config, EmailSender.from(config));

        ServiceException error = assertThrows(ServiceException.class, () -> services.registration().register(
                TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com",
                        TestSupport.companion("Mona Hassan", "mona@example.com")),
                "203.0.113.5"));

        assertEquals(ResponseCode.CAPACITY_FULL, error.getCode());
    }

    @Test
    void rateLimitsAfterConfiguredAttempts() throws Exception {
        Properties overrides = new Properties();
        overrides.setProperty("security.rateLimit.maxAttempts", "1");
        Config config = TestSupport.config(dir, overrides);
        com.qrevent.db.Database.initialize(config.database);
        TestSupport.Services services = TestSupport.services(config, EmailSender.from(config));

        services.registration().register(
                TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com"),
                "203.0.113.5");
        ServiceException error = assertThrows(ServiceException.class, () -> services.registration().register(
                TestSupport.registrationPayload("Other Name", "01098765432", "other@example.com"),
                "203.0.113.5"));

        assertEquals(ResponseCode.RATE_LIMITED, error.getCode());
    }
}
