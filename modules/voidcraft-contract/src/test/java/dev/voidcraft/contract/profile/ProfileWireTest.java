package dev.voidcraft.contract.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.profile.TickWork;
import java.util.Collections;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProfileWireTest {
    private final TickSummary rate = new TickSummary(20, 15.8, 18, 1200, 45000, 40000, 50000, 75000, 97000, 21);

    @Test
    void requestIsFixedLengthAndCannotQueryUnknownSystemsOrArbitraryPages() {
        var ask = new ProfileRequest(ProfilePage.SHIP, 234, 2).forRequest(83);
        var wire = ProfileWire.encode(ask);
        assertEquals(11, wire.length);
        assertEquals(ask, ProfileWire.request(wire).orElseThrow());
        wire[0]++;
        assertTrue(ProfileWire.request(wire).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new ProfileRequest(ProfilePage.SYSTEM,
                TickWork.values().length, 0));
        assertThrows(IllegalArgumentException.class, () -> new ProfileRequest(ProfilePage.SHIP, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new ProfileRequest(ProfilePage.SUMMARY, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new ProfileRequest(ProfilePage.SHIPS, 0, 22));
    }

    @Test
    void dedicatedSummaryHasNoDetailTailAndMalformationsAreRejected() {
        var publicFrame = new ProfileFrame(7, 7567, rate, Optional.empty(), false);
        var pub = ProfileWire.encode(publicFrame);
        assertTrue(pub.length < 256);
        assertEquals(publicFrame, ProfileWire.frame(pub).orElseThrow());
        assertTrue(ProfileWire.frame(java.util.Arrays.copyOf(pub, pub.length + 1)).isEmpty());
        var row = new WorkDetail.Row(211, 5000, 12000, 5, 7, 3);
        var detail = new WorkDetail(ProfilePage.SHIPS, 0, 21, 22, 20, 256, 23000, -1, 0,
                5000, 10000, 8000, 0, 0, 5000, 20, Collections.nCopies(12, row));
        var full = new ProfileFrame(7, 7567, rate, Optional.of(detail), false);
        var packet = ProfileWire.encode(full);
        assertTrue(packet.length < 1024);
        assertEquals(full, ProfileWire.frame(packet).orElseThrow());
        for (int i = 0; i < packet.length; i++) {
            assertTrue(ProfileWire.frame(java.util.Arrays.copyOf(packet, i)).isEmpty());
        }
        java.nio.ByteBuffer.wrap(packet).putInt(packet.length - 24, 0);
        assertTrue(ProfileWire.frame(packet).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new ProfileFrame(1, 0, rate, Optional.of(detail), true));
    }
}
