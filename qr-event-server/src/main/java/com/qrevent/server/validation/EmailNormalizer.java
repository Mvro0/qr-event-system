package com.qrevent.server.validation;

import com.sanctionco.jmail.Email;
import com.sanctionco.jmail.EmailValidator;
import com.sanctionco.jmail.JMail;

import java.net.IDN;
import java.util.Locale;
import java.util.Optional;

/**
 * Email normalization approximating the legacy Pydantic {@code EmailStr}
 * pipeline followed by {@code .lower()}:
 *
 * <pre>
 * str(TypeAdapter(EmailStr).validate_python(e.strip())).lower()
 * </pre>
 *
 * <p>JMail 2.2.2 provides RFC-style parsing/validation with display-name
 * extraction. Rules are added to reject comments and quoted local parts, which
 * Pydantic's email-validator rejects in the verified sample set, and to reject
 * Unicode symbol domains that IDNA does not permit. Punycode domains are
 * converted to Unicode with {@link IDN#toUnicode(String)} for parity with
 * Pydantic where JDK IDNA2003 supports the label. Known unavoidable
 * differences are documented in {@code docs/security.md}.</p>
 */
public final class EmailNormalizer {

    private static final EmailValidator VALIDATOR = JMail.strictValidator()
            .withRule(email -> email.comments().isEmpty(), "COMMENTS_NOT_ALLOWED")
            .withRule(email -> !isQuotedLocalPart(email.localPart()), "QUOTED_LOCAL_PART_NOT_ALLOWED")
            .withRule(email -> normalizedDomain(email.domain()) != null, "INVALID_DOMAIN");

    private EmailNormalizer() {
        // Utility class.
    }

    /**
     * @return normalized lower-case email address (display name removed), or
     *         an empty string when invalid
     */
    public static String normalize(String input) {
        if (input == null) {
            return "";
        }
        String stripped = TextCompat.strip(input);
        if (stripped.isEmpty()) {
            return "";
        }
        Optional<Email> parsed = VALIDATOR.tryParse(stripped);
        if (parsed.isEmpty()) {
            return "";
        }
        Email email = parsed.get();
        String localPart = email.localPart();
        if (isQuotedLocalPart(localPart)) {
            return "";
        }
        String domain = normalizedDomain(email.domain());
        if (domain == null) {
            return "";
        }
        return (localPart + "@" + domain).toLowerCase(Locale.ROOT);
    }

    private static boolean isQuotedLocalPart(String localPart) {
        return localPart != null && (localPart.startsWith("\"") || localPart.endsWith("\""));
    }

    private static String normalizedDomain(String rawDomain) {
        if (rawDomain == null || rawDomain.isEmpty() || rawDomain.startsWith("[")) {
            return null;
        }
        String unicodeDomain;
        try {
            unicodeDomain = IDN.toUnicode(rawDomain, IDN.ALLOW_UNASSIGNED);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (!hasAcceptableDomainCharacters(unicodeDomain)) {
            return null;
        }
        return unicodeDomain;
    }

    private static boolean hasAcceptableDomainCharacters(String domain) {
        if (domain.isEmpty() || domain.startsWith(".") || domain.endsWith(".")) {
            return false;
        }
        String[] labels = domain.split("\\.", -1);
        for (String label : labels) {
            if (label.isEmpty() || label.startsWith("-") || label.endsWith("-")) {
                return false;
            }
            for (int i = 0; i < label.length(); ) {
                int codePoint = label.codePointAt(i);
                i += Character.charCount(codePoint);
                int type = Character.getType(codePoint);
                boolean allowed = codePoint == '-'
                        || Character.isLetterOrDigit(codePoint)
                        || type == Character.NON_SPACING_MARK
                        || type == Character.COMBINING_SPACING_MARK
                        || type == Character.ENCLOSING_MARK;
                if (!allowed) {
                    return false;
                }
            }
        }
        return true;
    }
}
