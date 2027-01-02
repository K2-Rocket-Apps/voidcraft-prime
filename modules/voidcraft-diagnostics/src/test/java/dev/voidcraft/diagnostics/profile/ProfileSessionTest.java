package dev.voidcraft.diagnostics.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.contract.profile.ProfileFrame;
import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.ProfileView;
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
        var request = ProfileRequest.of(ProfileView.SUMMARY).forRequest(42);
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
        assertTrue(service.watch(op, ProfileRequest.of(ProfileView.OVERVIEW), true, true));
        run(21);
        assertEquals(1, frames.size());
        var frame = frames.get(0);
        assertTrue(frame.generation() > 0);
        assertEquals(1008, frame.intervalMillis());
        assertEquals(frame, dev.voidcraft.contract.profile.ProfileWire.frame(
                dev.voidcraft.contract.profile.ProfileWire.encode(frame)).orElseThrow());
        assertEquals(20, frames.get(0).summary().five(), .01);
        assertEquals(3000, frames.get(0).overview().orElseThrow().systems().get(0).meanUs());
        detail = false;
        run(20);
        assertEquals(ProfileFrame.DENIED, frames.get(1));
        run(20);
        assertEquals(2, frames.size());
        assertTrue(service.watch(op, ProfileRequest.of(ProfileView.SUMMARY), false, true));
        run(20);
        assertTrue(frames.get(2).overview().isEmpty());
        service.remove(op);
        run(20);
        assertEquals(3, frames.size());
        service.reset();
        assertEquals(0, service.summary().samples());
        assertTrue(service.watch(op, ProfileRequest.of(ProfileView.SUMMARY), true, true));
        run(21);
        assertNotEquals(frame.generation(), frames.get(3).generation());
    }

    @Test
    void recipientsSharePagesAndAnUnreachablePlayerCannotBreakPublication() {
        var peers = java.util.List.of(op, UUID.randomUUID(), UUID.randomUUID());
        peers.forEach(p -> service.watch(p, ProfileRequest.of(ProfileView.OVERVIEW), true, true));
        run(20);
        service.start();
        service.end(0, -1, 0, p -> true, true, (p, frame) -> {
            if (p.equals(op)) {
                throw new IllegalStateException("Disconnected");
            }
            frames.add(frame);
        });
        assertEquals(2, frames.size());
        assertSame(frames.get(0).overview().orElseThrow(), frames.get(1).overview().orElseThrow());
        assertEquals(0, service.work().ticks());
    }

    @Test
    void anOpenedTickIsMeasuredFromItsHeadToItsTailAndWithoutOneFromVoidcraftsStart() {
        service.watch(op, ProfileRequest.of(ProfileView.OVERVIEW), true, true);
        for (int i = 0; i < 21; i++) {
            service.open(); // the head of the server's tick
            service.work().engineEnter();
            time.addAndGet(2_000_000); // the engine before Voidcraft's start-of-tick callback
            service.work().engineLeave();
            time.addAndGet(1_000_000); // vanilla
            service.start();
            assertTrue(service.edged(), "start inside an opened tick does not begin another");
            service.work().next(7, TickWork.DAMAGE);
            time.addAndGet(3_000_000);
            service.work().outside();
            time.addAndGet(1_000_000);
            service.work().engineEnter();
            time.addAndGet(4_000_000); // the engine after Voidcraft's end-of-tick callback
            service.work().engineLeave();
            long wall = service.close();
            assertEquals(11_000_000, wall);
            assertFalse(service.edged());
            assertEquals(-1, service.close(), "closed once");
            service.end(wall, -1, 0, id -> true, true, (id, frame) -> frames.add(frame));
            time.addAndGet(39_000_000); // between ticks: nobody's
        }
        var o = frames.get(0).overview().orElseThrow();
        assertEquals(11_000, o.wallUs());
        assertEquals(2_000, o.minecraftUs());
        assertEquals(6_000, o.skiesUs());
        assertEquals(3_000, o.voidcraftUs());
        assertEquals(0, o.otherUs());
        // Without the marks (the engine's hooks missing), the tick is Voidcraft's start to its end, as before.
        frames.clear();
        run(21);
        var fallback = frames.get(0).overview().orElseThrow();
        assertEquals(8_000, fallback.wallUs());
        assertEquals(0, fallback.skiesUs());
        assertEquals(3_000, fallback.voidcraftUs());
    }

    /**
     * A real clock moves between any two reads, by however long the code between them took: here every read is later
     * than the one before by up to 100 microseconds, so the gap after the tick's last mark is as often longer as shorter
     * than the gap after its first. The ledger must still end where the wall ends, keep every tick, and keep each ship's
     * alias.
     */
    @Test
    void aClockThatMovesOnEveryReadKeepsEveryOpenedTickAndEveryShipsAlias() {
        var steps = new java.util.Random(7);
        var moving = new ProfileSession(() -> time.addAndGet(steps.nextInt(100_001)));
        moving.watch(op, ProfileRequest.of(ProfileView.OVERVIEW), true, true);
        var ships = java.util.List.of(
                new dev.voidcraft.model.ship.ShipHandle(new dev.voidcraft.model.ship.ShipKey(3),
                        dev.voidcraft.model.ship.ShipEpoch.INITIAL),
                new dev.voidcraft.model.ship.ShipHandle(new dev.voidcraft.model.ship.ShipKey(4),
                        dev.voidcraft.model.ship.ShipEpoch.INITIAL));
        int published = 0;
        var aliases = new java.util.TreeSet<Integer>();
        while (frames.size() < 4) {
            moving.open();
            moving.work().engineEnter();
            time.addAndGet(2_000_000);
            moving.work().engineLeave();
            moving.start();
            for (var ship : ships) {
                moving.work().next(6, TickWork.PROPULSION, ship);
                time.addAndGet(1_000_000);
            }
            moving.work().outside();
            moving.work().engineEnter();
            time.addAndGet(3_000_000);
            moving.work().engineLeave();
            long wall = moving.close();
            moving.end(wall, -1, 0, id -> true, true, (id, frame) -> frames.add(frame));
            published++;
            time.addAndGet(40_000_000);
        }
        int counted = 0;
        for (var frame : frames) {
            var o = frame.overview().orElseThrow();
            assertEquals(frame.interval().count(), o.ticks(), "no tick of the interval is dropped");
            counted += o.ticks();
            assertEquals(2, o.ships().size());
            o.ships().forEach(ship -> aliases.add(ship.id()));
            assertTrue(o.wallUs() >= o.minecraftUs() + o.skiesUs() + o.voidcraftUs());
        }
        assertEquals(published, counted);
        assertEquals(2, aliases.size(), "the same two ships keep their aliases: " + aliases);
    }

    @Test
    void sleepingIntegratedServerLetsAUserRenewWithoutAFalseDenial() {
        var ask = ProfileRequest.of(ProfileView.SUMMARY);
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

    @Test
    void summaryCarriesNoShipSystemOrCountAndFocusedFramesAreComputedOncePerFocus() {
        var peer = UUID.randomUUID();
        var third = UUID.randomUUID();
        service.watch(op, ProfileRequest.of(ProfileView.SUMMARY), false, true);
        service.watch(peer, ProfileRequest.focus(FocusKind.SYSTEM, TickWork.DAMAGE.ordinal()), true, true);
        service.watch(third, ProfileRequest.focus(FocusKind.SYSTEM, TickWork.DAMAGE.ordinal()), true, true);
        var sent = new java.util.HashMap<UUID, ProfileFrame>();
        var names = new ArrayList<String>();
        for (int i = 0; i < 21; i++) {
            service.start();
            service.work().next(7, TickWork.DAMAGE, new dev.voidcraft.model.ship.ShipHandle(
                    new dev.voidcraft.model.ship.ShipKey(3), dev.voidcraft.model.ship.ShipEpoch.INITIAL));
            time.addAndGet(3_000_000);
            service.work().outside();
            time.addAndGet(5_000_000);
            service.end(8_000_000, -1, 0, id -> !id.equals(op), true, ship -> {
                names.add("asked");
                return "voidcraft-spawn-1-endeavour";
            }, sent::put);
            time.addAndGet(42_000_000);
        }
        assertTrue(sent.get(op).overview().isEmpty());
        var focus = sent.get(peer).overview().orElseThrow().focus().orElseThrow();
        assertEquals(FocusKind.SYSTEM, focus.kind());
        assertEquals("Endeavour", focus.ships().get(0).name());
        assertSame(sent.get(peer).overview().orElseThrow(), sent.get(third).overview().orElseThrow());
        assertEquals(1, names.size(), "one publication asks the engine once per ship");
    }
}
