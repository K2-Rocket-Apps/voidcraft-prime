package dev.voidcraft.adapter.fabric.login;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.login.LoginVersion;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class LoginVersionNetworkingTest {
    @Test
    void fabricLoginPayloadRoundTripsVersionAndBuild() {
        LoginVersion expected = new LoginVersion(4, "0.1.0+build.42.abc");
        FriendlyByteBuf payload = LoginVersionNetworking.packet(expected);
        try {
            assertEquals(expected, LoginVersionNetworking.read(payload));
        } finally {
            payload.release();
        }
    }

    @Test
    void fabricLoginPayloadRejectsTrailingBytes() {
        FriendlyByteBuf payload = LoginVersionNetworking.packet(new LoginVersion(4, "build"));
        try {
            payload.writeByte(1);
            assertThrows(IllegalArgumentException.class, () -> LoginVersionNetworking.read(payload));
        } finally {
            payload.release();
        }
    }

    @Test
    void mismatchMessageNamesBothVersionsAndTheDownload() {
        String message = LoginVersionNetworking.mismatchMessage(
                new LoginVersion(7, "server-build"), new LoginVersion(6, "client-build")).getString();
        assertTrue(message.contains("7 (server-build)"), message);
        assertTrue(message.contains("6 (client-build)"), message);
        assertTrue(message.contains("https://dev.voidcraft-prime.com/download"), message);
        assertTrue(message.contains("Update your client"), message);
    }

    @Test
    void newerClientIsToldTheServerNeedsUpdating() {
        String message = LoginVersionNetworking.mismatchMessage(
                new LoginVersion(6, "server-build"), new LoginVersion(7, "client-build")).getString();
        assertTrue(message.contains("server needs updating"), message);
    }
}
