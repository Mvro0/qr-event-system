package com.qrevent.server.validation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextCompatTest {

    @Test
    void stripRemovesPythonWhitespaceIncludingNelAndUnicodeSpaces() {
        assertEquals("Ahmed", TextCompat.strip(" \t\n\r\u0085\u00A0\u2003\u3000Ahmed\u2028\u2029\u00A0 "));
        assertEquals("", TextCompat.strip(" \u0085\u00A0 "));
        assertEquals("", TextCompat.strip(null));
        assertEquals("a b", TextCompat.strip(" a b "));
    }

    @Test
    void isPythonWhitespaceIncludesNelAndSpaceCharacters() {
        assertTrue(TextCompat.isPythonWhitespace(0x0085));
        assertTrue(TextCompat.isPythonWhitespace(0x00A0));
        assertTrue(TextCompat.isPythonWhitespace(0x2003));
        assertTrue(TextCompat.isPythonWhitespace(0x3000));
        assertTrue(TextCompat.isPythonWhitespace('\t'));
        assertFalse(TextCompat.isPythonWhitespace('a'));
        assertFalse(TextCompat.isPythonWhitespace(0));
    }

    @Test
    void codePointLengthCountsUnicodeCharactersNotUtf16Units() {
        assertEquals(2, TextCompat.codePointLength("\uD83D\uDE00\uD83D\uDE00"));
        assertEquals(3, TextCompat.codePointLength("\uD83D\uDE00\uD83D\uDE00a"));
        assertEquals(2, "\uD83D\uDE00\uD83D\uDE00".length() == 4 ? TextCompat.codePointLength("\uD83D\uDE00\uD83D\uDE00") : -1);
        assertEquals(0, TextCompat.codePointLength(null));
        assertEquals(0, TextCompat.codePointLength(""));
    }
}
