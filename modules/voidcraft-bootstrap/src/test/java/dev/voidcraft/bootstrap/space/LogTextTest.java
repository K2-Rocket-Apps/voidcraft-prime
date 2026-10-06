package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Text from an operator's file is shown with its control characters escaped, never as a forged line. */
class LogTextTest {

    @Test
    @DisplayName("ordinary text, including punctuation and non-ASCII letters, is returned untouched")
    void ordinaryTextIsUntouched() {
        String plain = "voidcraft:sol/earth \"quoted\" is ± 6,500 km, röck";
        assertSame(plain, LogText.safe(plain));
    }

    @Test
    @DisplayName("a newline, a return, a tab, ESC, NUL, DEL and the Unicode line separators are escaped")
    void controlCharactersAreEscaped() {
        assertEquals("a\\u000a[ERROR] forged", LogText.safe("a\n[ERROR] forged"));
        assertEquals("a\\u000d\\u000aFAKE", LogText.safe("a\r\nFAKE"));
        assertEquals("a\\u0009b\\u001b[31m\\u0000\\u007f", LogText.safe("a\tb\u001b[31m\u0000\u007f"));
        assertEquals("x\\u0085y\\u2028z\\u2029", LogText.safe("x\u0085y z "));
    }

    @Test
    @DisplayName("null is shown as the word null")
    void nullIsHandled() {
        assertEquals("null", LogText.safe(null));
    }
}
