package com.qrevent.server.validation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmailNormalizerTest {

    @Test
    void normalizesCaseWhitespaceAndDisplayNames() {
        assertEquals("ahmed@example.com", EmailNormalizer.normalize("ahmed@example.com"));
        assertEquals("ahmed@example.com", EmailNormalizer.normalize(" Ahmed@Example.COM "));
        assertEquals("ahmed@example.com", EmailNormalizer.normalize("John Doe <Ahmed@Example.com>"));
        assertEquals("ahmed@example.com", EmailNormalizer.normalize("ahmed@example.com\n"));
        assertEquals("ahmed@example.com", EmailNormalizer.normalize("ahmed@example.com\u0085"));
        assertEquals("a+b@example.com", EmailNormalizer.normalize("A+b@Example.com"));
        assertEquals("a_b@example.com", EmailNormalizer.normalize("a_b@example.com"));
        assertEquals("'a'@example.com", EmailNormalizer.normalize("'a'@example.com"));
    }

    @Test
    void acceptsUnicodeAndPunycodeDomainsConsistentWithLegacyWhereSupported() {
        assertEquals("a@m\u00FCnchen.de", EmailNormalizer.normalize("a@m\u00FCnchen.de"));
        assertEquals("a@m\u00FCnchen.de", EmailNormalizer.normalize("A@M\u00DCNCHEN.DE"));
        assertEquals("a@m\u00FCnchen.de", EmailNormalizer.normalize("a@xn--mnchen-3ya.de"));
        assertEquals("a@b\u00FCcher.example", EmailNormalizer.normalize("a@xn--bcher-kva.example"));
        assertEquals("test@example.\u0440\u0444", EmailNormalizer.normalize("test@example.xn--p1ai"));
        assertEquals("\u00FCser@example.com", EmailNormalizer.normalize("\u00FCser@example.com"));
        assertEquals("a@example.c", EmailNormalizer.normalize("a@example.c"));
        assertEquals("a@example.invalidtld", EmailNormalizer.normalize("a@example.invalidtld"));
        assertEquals("user@sub.domain.example.co.uk", EmailNormalizer.normalize("user@sub.domain.example.co.uk"));
    }

    @Test
    void rejectsCommentsQuotedLocalPartsIpLiteralsAndMalformedAddresses() {
        assertRejected("a(comment)@example.com");
        assertRejected("a@example.com (comment)");
        assertRejected("\"a b\"@example.com");
        assertRejected("a@[127.0.0.1]");
        assertRejected("a@[IPv6:2001:db8::1]");
        assertRejected("a@127.0.0.1");
        assertRejected("a@localhost");
        assertRejected("a@example");
        assertRejected("a@example.com.");
        assertRejected("a..b@example.com");
        assertRejected(".a@example.com");
        assertRejected("a.@example.com");
        assertRejected("a@@example.com");
        assertRejected("a@b@c.com");
        assertRejected("a@exa mple.com");
        assertRejected("a b@example.com");
        assertRejected("first@last@example.org");
        assertRejected("a@example..com");
        assertRejected("a@-example.com");
        assertRejected("a@example-.com");
        assertRejected("a@example_com.com");
        assertRejected("a@\u2603.example");
        assertRejected("a@xn--n3h.example");
        assertRejected("a@");
        assertRejected("@example.com");
        assertRejected("not an email");
        assertRejected("");
        assertRejected("   ");
        assertRejected(null);
    }

    @Test
    void documentsValidatedDifferenceForLongLocalPart() {
        // Pydantic's EmailStr accepted this sample during the parity probe,
        // while JMail strict validation enforces the RFC 64-character local
        // part limit. The difference is documented in docs/security.md.
        String local65 = "a".repeat(65) + "@example.com";
        assertFalse(EmailNormalizer.normalize(local65).equals(local65));
        String local64 = "a".repeat(64) + "@example.com";
        assertEquals(local64, EmailNormalizer.normalize(local64));
    }

    @Test
    void acceptsReasonableLengthAddresses() {
        String local = "a".repeat(64);
        String result = EmailNormalizer.normalize(local + "@example.com");
        assertTrue(result.endsWith("@example.com"));
    }

    private static void assertRejected(String input) {
        assertEquals("", EmailNormalizer.normalize(input), "Expected rejection for: " + input);
    }
}
