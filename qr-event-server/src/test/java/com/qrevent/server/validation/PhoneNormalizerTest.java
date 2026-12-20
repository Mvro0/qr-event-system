package com.qrevent.server.validation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PhoneNormalizerTest {

    @Test
    void acceptsEgyptianPrefixesAndFormatting() {
        assertEquals("01012345678", PhoneNormalizer.normalize("01012345678"));
        assertEquals("01112345678", PhoneNormalizer.normalize("01112345678"));
        assertEquals("01212345678", PhoneNormalizer.normalize("01212345678"));
        assertEquals("01512345678", PhoneNormalizer.normalize("01512345678"));
        assertEquals("01012345678", PhoneNormalizer.normalize("+201012345678"));
        assertEquals("01012345678", PhoneNormalizer.normalize("00201012345678"));
        assertEquals("01012345678", PhoneNormalizer.normalize("+20 101 234 5678"));
        assertEquals("01012345678", PhoneNormalizer.normalize("(+20) 101-234-5678"));
        assertEquals("01012345678", PhoneNormalizer.normalize("0020 101 234 5678"));
        assertEquals("01012345678", PhoneNormalizer.normalize("010-123-45678"));
    }

    @Test
    void removesPythonCompatibleUnicodeWhitespace() {
        assertEquals("01012345678", PhoneNormalizer.normalize("01012345678\u00A0"));
        assertEquals("01012345678", PhoneNormalizer.normalize("01012345678\u2003"));
        assertEquals("01012345678", PhoneNormalizer.normalize("010\u300012345678"));
        assertEquals("01012345678", PhoneNormalizer.normalize("010\u008512345678"));
        assertEquals("01012345678", PhoneNormalizer.normalize("010\u202812345678"));
    }

    @Test
    void matchesPythonUnicodeDigitParityInSuffixOnly() {
        // Python \d matches Unicode decimal digits; the prefix is ASCII.
        assertEquals("011\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668",
                PhoneNormalizer.normalize("011\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668"));
        assertEquals("012\u06F1\u06F2\u06F3\u06F4\u06F5\u06F6\u06F7\u06F8",
                PhoneNormalizer.normalize("012\u06F1\u06F2\u06F3\u06F4\u06F5\u06F6\u06F7\u06F8"));
        assertEquals("0151234567\u0660", PhoneNormalizer.normalize("0151234567\u0660"));

        // Arabic-Indic/fullwidth prefix digits are not accepted as 01[0125].
        assertEquals("", PhoneNormalizer.normalize("\u0660\u0661\u0660\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668"));
        assertEquals("", PhoneNormalizer.normalize("\uFF10\uFF11\uFF10\uFF11\uFF12\uFF13\uFF14\uFF15\uFF16\uFF17\uFF18"));
        assertEquals("", PhoneNormalizer.normalize("01\u066012345678"));
        assertEquals("", PhoneNormalizer.normalize("\u06601012345678"));
        // Suffix with a non-decimal letter digit is still rejected.
        assertEquals("", PhoneNormalizer.normalize("010\uff11\uff12\uff13\uff14\uff15\uff16\uff17"));
    }

    @Test
    void rejectsInvalidLengthsAndPrefixes() {
        assertEquals("", PhoneNormalizer.normalize(null));
        assertEquals("", PhoneNormalizer.normalize(""));
        assertEquals("", PhoneNormalizer.normalize("0101234567"));
        assertEquals("", PhoneNormalizer.normalize("010123456789"));
        assertEquals("", PhoneNormalizer.normalize("+2010123456789"));
        assertEquals("", PhoneNormalizer.normalize("002010123456789"));
        assertEquals("", PhoneNormalizer.normalize("01312345678"));
        assertEquals("", PhoneNormalizer.normalize("0101234567a"));
        assertEquals("", PhoneNormalizer.normalize("++201012345678"));
    }
}
