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
    void appendedSystemIdentifiersAndTheHighestCurrentRowRoundTrip() {
        assertEquals(81, TickWork.DIAGNOSTICS.ordinal());
        assertEquals(82, TickWork.FAR_HULLS.ordinal());
        assertEquals(83, TickWork.REMOTE_TERRAIN.ordinal());
        assertEquals(84, TickWork.FAR_HULL_GALLERY.ordinal());
        assertEquals(85, TickWork.ECONOMY.ordinal());
        int highest = TickWork.values().length - 1;
        var request = new ProfileRequest(ProfilePage.SYSTEM, highest, 0);
        assertEquals(request, ProfileWire.request(ProfileWire.encode(request)).orElseThrow());
        var row = new WorkDetail.Row(highest, 250, 1500, 10, 14, 1 << 3);
        var page = new WorkDetail(ProfilePage.SYSTEMS, 0, 0, 1, 20, 0, 1000, -1, 0,
                0, 250, 700, 50, 0, 250, 20, java.util.List.of(row));
        var frame = new ProfileFrame(8, 8120, rate, Optional.of(page), false);
        assertEquals(frame, ProfileWire.frame(ProfileWire.encode(frame)).orElseThrow());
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
