package com.qrevent.server.validation;

/**
 * Python-compatible text helpers for business-rule parity.
 *
 * <p>Python's {@code str.strip()} and {@code \s} treat Unicode whitespace as
 * whitespace, including U+0085 (NEL), which Java's
 * {@code Character.isWhitespace}/{@code Character.isSpaceChar} omit. Name
 * length also counts Unicode code points in Python rather than UTF-16 code
 * units.</p>
 */
public final class TextCompat {

    private TextCompat() {
        // Utility class.
    }

    public static boolean isPythonWhitespace(int codePoint) {
        return codePoint == 0x0085
                || Character.isWhitespace(codePoint)
                || Character.isSpaceChar(codePoint);
    }

    /**
     * Equivalent to Python {@code str.strip()}.
     */
    public static String strip(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        int start = 0;
        int end = value.length();
        while (start < end) {
            int codePoint = value.codePointAt(start);
            if (!isPythonWhitespace(codePoint)) {
                break;
            }
            start += Character.charCount(codePoint);
        }
        while (end > start) {
            int codePoint = value.codePointBefore(end);
            if (!isPythonWhitespace(codePoint)) {
                break;
            }
            end -= Character.charCount(codePoint);
        }
        return value.substring(start, end);
    }

    /**
     * Equivalent to Python {@code len(str)} for character limits.
     */
    public static int codePointLength(String value) {
        if (value == null) {
            return 0;
        }
        return value.codePointCount(0, value.length());
    }
}
