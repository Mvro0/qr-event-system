package com.qrevent.server.validation;

import java.util.regex.Pattern;

/**
 * Egyptian phone normalization matching the legacy Python implementation:
 *
 * <pre>
 * p = re.sub(r"^(\+20|0020)", "0", re.sub(r"[\s\-()]", "", p))
 * return p if re.fullmatch(r"01[0125]\d{8}", p) else ""
 * </pre>
 *
 * <p>Python's {@code \d} matches any Unicode decimal digit and {@code \s}
 * matches Unicode whitespace. Java's {@link Pattern#UNICODE_CHARACTER_CLASS}
 * reproduces that behavior while keeping the {@code 01[0125]} prefix ASCII.</p>
 */
public final class PhoneNormalizer {

    private static final Pattern VALID =
            Pattern.compile("01[0125]\\d{8}", Pattern.UNICODE_CHARACTER_CLASS);

    private PhoneNormalizer() {
        // Utility class.
    }

    /**
     * @return normalized phone number or an empty string when invalid
     */
    public static String normalize(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        StringBuilder cleaned = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); ) {
            int codePoint = input.codePointAt(i);
            i += Character.charCount(codePoint);
            if (codePoint == '-' || codePoint == '(' || codePoint == ')'
                    || TextCompat.isPythonWhitespace(codePoint)) {
                continue;
            }
            cleaned.appendCodePoint(codePoint);
        }
        String value = cleaned.toString();
        if (value.startsWith("+20")) {
            value = "0" + value.substring(3);
        } else if (value.startsWith("0020")) {
            value = "0" + value.substring(4);
        }
        return VALID.matcher(value).matches() ? value : "";
    }
}
