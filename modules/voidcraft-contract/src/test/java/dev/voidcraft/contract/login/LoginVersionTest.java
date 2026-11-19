package dev.voidcraft.contract.login;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LoginVersionTest {
    @Test
    void matchingProtocolIsAcceptedEvenWhenBuildsDiffer() {
        assertTrue(new LoginVersion(7, "server-build").compatibleWith(new LoginVersion(7, "client-build")));
    }

    @Test
    void clientOneProtocolBehindIsRejected() {
        assertFalse(new LoginVersion(7, "server-build").compatibleWith(new LoginVersion(6, "client-build")));
    }

    @Test
    void codecRoundTripsAndRejectsTrailingOrTruncatedData() {
        LoginVersion original = new LoginVersion(7, "0.1.0+build.123.abc");
        byte[] bytes = original.encode();
        assertEquals(original, LoginVersion.decode(bytes));
        assertThrows(IllegalArgumentException.class, () -> LoginVersion.decode(new byte[] {0}));
        byte[] trailing = java.util.Arrays.copyOf(bytes, bytes.length + 1);
        assertThrows(IllegalArgumentException.class, () -> LoginVersion.decode(trailing));
    }

    @Test
    void malformedBuildStringsAndOversizedMessagesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new LoginVersion(1, "x".repeat(257)));
        assertThrows(IllegalArgumentException.class, () -> new LoginVersion(-1, "build"));
        assertThrows(IllegalArgumentException.class, () -> LoginVersion.decode(new byte[265]));
        byte[] invalidUtf8 = {0, 0, 0, 1, 0, 0, 0, 1, (byte) 0xff};
        assertThrows(IllegalArgumentException.class, () -> LoginVersion.decode(invalidUtf8));
        assertThrows(IllegalArgumentException.class, () -> new LoginVersion(1, "build\nforged log"));
        assertThrows(IllegalArgumentException.class, () -> new LoginVersion(1, "build\u001b[31m"));
    }
}
