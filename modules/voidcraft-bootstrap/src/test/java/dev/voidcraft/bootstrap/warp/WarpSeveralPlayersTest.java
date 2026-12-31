package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.WarpFollow;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp.State;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Several players and one warp, as far as an in-process test can take it (review, 2026-12-28: every live run had one
 * client). The server's own pieces, {@link WarpAudience} (who is told she is busy, and released) and
 * {@link WarpPlacementWatch} (who the jump's move keeps aboard), are driven tick by tick in the order
 * {@code WarpRuntime} calls them, with each client's {@link WarpFollow} hearing what its player is sent. What it
 * cannot show is a real second client's picture, sound and network: that needs a two-client live run, which has not
 * been made.
 */
class WarpSeveralPlayersTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final long ENGINE = 12;
    private static final UUID PILOT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID GUEST = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    private static final UUID WALKER = UUID.fromString("00000000-0000-0000-0000-0000000000a3");
    private static final UUID WATCHER = UUID.fromString("00000000-0000-0000-0000-0000000000a4");

    private final WarpAudience audience = new WarpAudience();
    private final WarpPlacementWatch<String> watch = new WarpPlacementWatch<>();
    private final List<WarpAudience.Release> released = new ArrayList<>();

    /** One server tick of her drive's record being sent to whoever is her crew now. */
    private void send(boolean busy, Set<UUID> crew, long tick) {
        released.addAll(audience.sent(SHIP, ENGINE, busy, crew, tick));
    }

    private List<UUID> releasedPlayers() {
        return released.stream().map(WarpAudience.Release::player).toList();
    }

    @Test
    void oneWhoStepsOffIsReleasedAloneTheOthersStayHersAndAWatcherIsNeverTold() {
        WarpFollow pilot = new WarpFollow();
        WarpFollow walker = new WarpFollow();
        WarpFollow watcher = new WarpFollow();
        // Armed and charging with three aboard.
        for (long tick = 0; tick < 10; tick++) {
            send(true, Set.of(PILOT, GUEST, WALKER), tick);
        }
        assertEquals(WarpFollow.Said.BOARDED, pilot.hear(ENGINE, State.CHARGING, ENGINE));
        assertEquals(WarpFollow.Said.BOARDED, walker.hear(ENGINE, State.CHARGING, ENGINE));
        // The walker steps off her in the spin-up: no longer her crew from tick 10, last told at 9, and released
        // once the grace has run from then.
        for (long tick = 10; tick < 9 + WarpAudience.GRACE_TICKS; tick++) {
            send(true, Set.of(PILOT, GUEST), tick);
        }
        assertEquals(List.of(), released, "not before the grace");
        send(true, Set.of(PILOT, GUEST), 9 + WarpAudience.GRACE_TICKS);
        assertEquals(List.of(WALKER), releasedPlayers());
        assertTrue(walker.released(ENGINE), "the walker's client lets her warp go");
        assertEquals(-1, walker.ship());
        // The jump: the two still aboard are watched, the walker is not.
        watch.begin(SHIP, Map.of(PILOT, "bridge", GUEST, "aft"), 60);
        assertFalse(watch.watching(WALKER));
        assertTrue(watch.putBack(SHIP, GUEST, 65, 5_600_000), "one the jump threw is put back");
        for (long tick = 9 + WarpAudience.GRACE_TICKS + 1; tick < 400; tick++) {
            send(true, Set.of(PILOT, GUEST), tick);
        }
        assertEquals(WarpFollow.Said.HERS, pilot.hear(ENGINE, State.TRANSIT, ENGINE));
        assertEquals(List.of(WALKER), releasedPlayers(), "nobody else is released while she is under way");
        // She arrives: her crew have the record that ends it, and nobody else was told she was busy.
        send(false, Set.of(PILOT, GUEST), 400);
        assertEquals(List.of(WALKER), releasedPlayers());
        assertFalse(releasedPlayers().contains(WATCHER), "a watcher outside is never her audience");
        assertEquals(-1, watcher.ship(), "and its client follows no warp of hers");
    }

    @Test
    void oneWhoDisconnectsInTransitIsNotReleasedWhileAwayAndIsHersAgainOnRejoining() {
        for (long tick = 0; tick < 100; tick++) {
            send(true, Set.of(PILOT, GUEST), tick);
        }
        // The guest's client goes: the server forgets it was told, so no release is aimed at nobody.
        audience.disconnected(GUEST);
        WarpFollow guestClient = new WarpFollow();
        for (long tick = 100; tick < 300; tick++) {
            send(true, Set.of(PILOT), tick);
        }
        assertEquals(List.of(), released, "nothing for the one away, and the pilot stays hers");
        assertEquals(1, audience.size(SHIP));
        // Put aboard on rejoining: a new client session hears her record and follows her again.
        for (long tick = 300; tick < 500; tick++) {
            send(true, Set.of(PILOT, GUEST), tick);
        }
        assertEquals(WarpFollow.Said.BOARDED, guestClient.hear(ENGINE, State.TRANSIT, ENGINE));
        assertEquals(2, audience.size(SHIP));
        send(false, Set.of(PILOT, GUEST), 500);
        assertEquals(List.of(), released, "both arrive with her");
    }

    @Test
    void whenSheIsLostEveryoneOnlineIsReleasedAndNeitherStrandedRiderIsPutBack() {
        for (long tick = 0; tick < 100; tick++) {
            send(true, Set.of(PILOT, GUEST), tick);
        }
        watch.begin(SHIP, Map.of(PILOT, "bridge", GUEST, "aft"), 90);
        audience.disconnected(GUEST);
        // WarpRuntime.end: each one in her slot is stranded through putOff, then everyone told she was busy is let go.
        List<String> moved = new ArrayList<>();
        for (UUID rider : List.of(PILOT, GUEST)) {
            assertTrue(watch.putOff(rider, () -> moved.add(rider + " on her lane")));
        }
        watch.end(SHIP);
        released.addAll(audience.ended(SHIP));
        assertEquals(2, moved.size());
        assertFalse(watch.watching(PILOT));
        assertFalse(watch.watching(GUEST));
        assertFalse(watch.putBack(SHIP, PILOT, 95, 8_490_000), "not put back aboard a ship that is gone");
        assertEquals(List.of(PILOT), releasedPlayers(), "the one away is told on rejoining, not now");
        assertEquals(List.of(), audience.ended(SHIP), "released once");
    }
}
