package dev.voidcraft.diagnostics.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.contract.profile.ProfileFrame;
import dev.voidcraft.contract.profile.ProfilePage;
import dev.voidcraft.contract.profile.ProfileRequest;
import dev.voidcraft.model.profile.TickWork;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class ProfileSessionTest {
    private final AtomicLong time = new AtomicLong();
    private final ProfileSession service = new ProfileSession(time::get);
    private final ArrayList<ProfileFrame> frames = new ArrayList<>();
    private final UUID op = UUID.randomUUID();
    private boolean detail = true;

    private void run(int count) {
        for (int i = 0; i < count; i++) {
            service.start();
            service.work().next(7, TickWork.DAMAGE);
            time.addAndGet(3_000_000);
            service.work().outside();
            time.addAndGet(5_000_000);
            service.end(8_000_000, -1, 0, id -> detail, true, (id, frame) -> frames.add(frame));
            time.addAndGet(42_000_000);
        }
    }

    @Test
    void intervalRetainsMidWindowSpikeAndItsTickEvenIfTheLastTickIsFast() {
        var request = ProfileRequest.of(ProfilePage.SUMMARY).forRequest(42);
        service.watch(op, request, true, true);
        for (int i = 0; i < 5; i++) {
            service.start();
            long work = i == 2 ? 200_000_000 : 5_000_000;
            time.addAndGet(200_000_000);
            service.end(work, -1, 0, id -> true, true, (id, frame) -> frames.add(frame));
        }
        var frame = frames.get(0);
        assertEquals(42, frame.requestId());
        assertEquals(5, frame.interval().count());
        assertEquals(44_000, frame.interval().meanUs());
        assertEquals(200_000, frame.interval().peakUs());
        assertEquals(3, frame.interval().peakTick());
        assertEquals(1, frame.interval().late());
        assertEquals(5_000, frame.summary().latest());
        assertEquals(frame, dev.voidcraft.contract.profile.ProfileWire.frame(
                dev.voidcraft.contract.profile.ProfileWire.encode(frame)).orElseThrow());
    }

    @Test
    void oneFramePerSecondRechecksGrantAndStopsAfterDisconnect() {
        assertTrue(service.watch(op, ProfileRequest.of(ProfilePage.SYSTEMS), true, true));
        run(21);
        assertEquals(1, frames.size());
        var frame = frames.get(0);
        assertTrue(frame.generation() > 0);
        assertEquals(1008, frame.intervalMillis());
        assertEquals(frame, dev.voidcraft.contract.profile.ProfileWire.frame(
                dev.voidcraft.contract.profile.ProfileWire.encode(frame)).orElseThrow());
        assertEquals(20, frames.get(0).summary().five(), .01);
        assertEquals(3000, frames.get(0).detail().orElseThrow().rows().get(0).meanUs());
        detail = false;
        run(20);
        assertEquals(ProfileFrame.DENIED, frames.get(1));
        run(20);
        assertEquals(2, frames.size());
        assertTrue(service.watch(op, ProfileRequest.of(ProfilePage.SUMMARY), false, true));
        run(20);
        assertTrue(frames.get(2).detail().isEmpty());
        service.remove(op);
        run(20);
        assertEquals(3, frames.size());
        service.reset();
        assertEquals(0, service.summary().samples());
        assertTrue(service.watch(op, ProfileRequest.of(ProfilePage.SUMMARY), true, true));
        run(21);
        assertNotEquals(frame.generation(), frames.get(3).generation());
    }

    @Test
    void recipientsSharePagesAndAnUnreachablePlayerCannotBreakPublication() {
        var peers = java.util.List.of(op, UUID.randomUUID(), UUID.randomUUID());
        peers.forEach(p -> service.watch(p, ProfileRequest.of(ProfilePage.SYSTEMS), true, true));
        run(20);
        service.start();
        service.end(0, -1, 0, p -> true, true, (p, frame) -> {
            if (p.equals(op)) {
                throw new IllegalStateException("Disconnected");
            }
            frames.add(frame);
        });
        assertEquals(2, frames.size());
        assertSame(frames.get(0).detail().orElseThrow(), frames.get(1).detail().orElseThrow());
        assertEquals(0, service.work().ticks());
    }

    @Test
    void sleepingIntegratedServerLetsAUserRenewWithoutAFalseDenial() {
        var ask = ProfileRequest.of(ProfilePage.SUMMARY);
        assertTrue(service.watch(op, ask, true, true));
        run(21);
        time.addAndGet(19_000_000_000L);
        run(1);
        assertEquals(1, frames.size());
        assertTrue(service.watch(op, ask, true, true));
        run(21);
        assertEquals(2, frames.size());
        assertFalse(frames.get(1).denied());
    }
}
