package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.farhull.FarHullBreaches;
import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.domain.farhull.FarHullPalette;
import dev.voidcraft.domain.farhull.FarHullShapes;
import dev.voidcraft.domain.farhull.FarHullSight;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187 D12, the live test of 30 Dec 07:55: from CLOSING the ships of a break-in are shown to each other's crews
 * from the corridor. Not one {@code voidcraft:far_hull_breach} packet left the server in that run. Each link had a
 * test of its own; this one joins them as the server does on a tick: the hulls are real {@link FarHullShapes} scanned
 * from a fake ship world, the break-in is kept by {@link WarpBreakIns}, read through
 * {@link WarpRuntime#breachHulls(WarpBreakIns, long, java.util.function.Function, java.util.function.Function,
 * java.util.function.Function, java.util.function.LongFunction, java.util.function.Function,
 * java.util.function.BiPredicate)}, and planned by {@link FarHullBreaches}, with a player aboard every ship and what
 * leaves {@code FarHullNetworking.sendBreach} recorded for each.
 *
 * <p>As in the live run, every ship was seen in ordinary sight before her warp, so her far hull shape was made then;
 * the warp's move gives her a new incarnation, as {@code dev relocation ... resumed as ship#1@5} logged.
 */
class BreakInHullsTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final FarHullPalette TINTS = type -> 0x777777;
    /** The Movie: CLOSING 340 ticks before the tear, BREAKING_IN 100 before it. */
    private static final int BREAKING_IN_AFTER = 240;
    /** Ticks after CLOSING by which every crew must have been sent every ship it is shown: one second. */
    private static final int SENT_WITHIN = 20;
    private static final long REQUEST = 1;

    private final FakeShipWorld world = new FakeShipWorld();
    private final FarHullShapes shapes = new FarHullShapes(world.directory(), world.blocks(), TINTS, Runnable::run);
    private final FarHullBreaches breaches = new FarHullBreaches(shapes, (ship, player) -> false);
    private final WarpBreakIns breakIns = new WarpBreakIns();
    private final Map<ShipKey, Long> ids = new LinkedHashMap<>();
    private final Map<ShipKey, UUID> crews = new LinkedHashMap<>();
    private final Map<ShipKey, Warp.State> states = new HashMap<>();
    /** What left sendBreach for each player: the update entries, by ship id, with the tick first sent. */
    private final Map<UUID, Map<Long, Integer>> sentAt = new HashMap<>();
    private final Map<UUID, Set<Long>> sentIncarnations = new HashMap<>();
    private long tick;
    /** Whether the players' clients cannot hear the break-in channel yet. */
    private boolean deaf;
    /** The Movie's tear, 340 ticks after CLOSING. */
    private long tearAt = Long.MAX_VALUE;

    {
        world.sectionReads(true); // the server's backend reads resident sections
    }

    private static Map<BlockCell, BlockTypeId> hull(int width, int height, int length) {
        Map<BlockCell, BlockTypeId> blocks = new HashMap<>();
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                for (int z = 0; z < length; z++) {
                    if (x == 0 || x == width - 1 || y == 0 || y == height - 1 || z == 0 || z == length - 1) {
                        blocks.put(new BlockCell(x, y, z), PLATE);
                    }
                }
            }
        }
        return blocks;
    }

    private ShipKey ship(int index, int length) {
        ShipKey key = world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN,
                new WorldPoint(1_000 + 60 * index, 64, 40_000), Rotation.IDENTITY, 1.0),
                new MassProperties(50_000.0, new ModelPoint(6, 3, length / 2.0)), hull(12, 6, length));
        ids.put(key, 100L + key.value());
        crews.put(key, new UUID(7, key.value()));
        states.put(key, Warp.State.READY);
        return key;
    }

    private ShipKey keyOf(long id) {
        return ids.entrySet().stream().filter(e -> e.getValue() == id).map(Map.Entry::getKey).findFirst()
                .orElseThrow();
    }

    /** In ordinary sight before her warp: a viewer far away demands her shape until it is made, as FarHullRuntime's. */
    private void seenInOrdinarySight() {
        for (int i = 0; i < 80; i++) {
            for (ShipKey key : ids.keySet()) {
                shapes.demand(key, false, tick);
            }
            shapes.tick(tick++);
        }
        for (ShipKey key : ids.keySet()) {
            assertTrue(shapes.shape(key).isPresent(), "her far hull was made in ordinary sight: " + key);
        }
    }

    /** The warp's move into her corridor slot: a new incarnation, as on the server. */
    private void warpMove(ShipKey key, int slot) {
        world.moveToDimension(key, FakeShipWorld.DEEP_SPACE, new WorldPoint(5_600_000 + 20_000 * slot, 128,
                5_600_000));
        states.put(key, Warp.State.TRANSIT);
    }

    private Map<Long, FarHullBreaches.Hull> hulls() {
        Map<Long, FarHullBreaches.Hull> hulls = new HashMap<>();
        for (Map.Entry<ShipKey, Long> each : ids.entrySet()) {
            ShipEpoch epoch = world.handleOf(each.getKey()).epoch();
            hulls.put(each.getValue(), new FarHullBreaches.Hull(each.getValue(), each.getKey(), epoch, 25, true,
                    false, true, FarHullBreaches.heldShape(shapes, each.getKey(), epoch)));
        }
        return hulls;
    }

    /** One server tick, as FarHullRuntime.tick runs it: shapes every tick, the break-ins every second tick. */
    private void serverTick(ShipKey host) {
        shapes.tick(tick);
        if (tick % 2 == 0) {
            FarHullSight.BreachView shown = WarpRuntime.breachHulls(breakIns, tick,
                    ship -> WarpRuntime.inWarpOf(states.get(ship), REQUEST),
                    ship -> OptionalLong.of(ids.get(ship)),
                    h -> ids.keySet().stream().filter(k -> !k.equals(h)).filter(k -> states.containsKey(k)).toList(),
                    id -> Optional.of(keyOf(id)), key -> List.of(crews.get(key)), (her, theirs) -> true,
                    chaser -> OptionalLong.of(tearAt));
            long now = tick;
            breaches.plan(tick, shown, hulls(), new FarHullBreaches.Crew() {
                @Override
                public boolean online(UUID player) {
                    return true;
                }

                @Override
                public boolean inCorridor(UUID player) {
                    return true;
                }

                @Override
                public boolean send(UUID player, byte[] motion) {
                    if (deaf) {
                        return false;
                    }
                    for (FarHullEntry entry : FarHullWire.decodeMotion(motion).entries()) {
                        if (entry instanceof FarHullEntry.Update update) {
                            sentAt.computeIfAbsent(player, ignored -> new HashMap<>()).putIfAbsent(update.id(),
                                    (int) now);
                            sentIncarnations.computeIfAbsent(player, ignored -> new HashSet<>())
                                    .add(update.id() * 1_000 + update.incarnation());
                        }
                    }
                    return true;
                }
            }, (key, level) -> FarHullWire.encodeLevel(level));
        }
        tick++;
    }

    /** The levels queued for a player of one ship: her current incarnation's, as {@code id/inc/rev/level}. */
    private Set<Integer> levelsQueued(UUID player, ShipKey ship) {
        long id = ids.get(ship);
        long incarnation = world.handleOf(ship).epoch().value();
        Set<Integer> levels = new TreeSet<>();
        for (String key : breaches.queued(player)) {
            String[] parts = key.split("/");
            if (Long.parseLong(parts[0]) == id && Long.parseLong(parts[1]) == incarnation) {
                levels.add(Integer.parseInt(parts[3]));
            }
        }
        return levels;
    }

    /** What each crew must be shown: the chasers' crews the host and every other chaser, the host's every chaser. */
    private void assertEveryCrewWasSentEveryShip(ShipKey host, List<ShipKey> chasers, long closingTick) {
        List<String> missing = new ArrayList<>();
        for (ShipKey own : ids.keySet()) {
            UUID player = crews.get(own);
            Set<ShipKey> due = new HashSet<>(own.equals(host) ? chasers : List.of(host));
            if (!own.equals(host)) {
                chasers.stream().filter(c -> !c.equals(own)).forEach(due::add);
            }
            for (ShipKey other : due) {
                Integer at = sentAt.getOrDefault(player, Map.of()).get(ids.get(other));
                long incarnation = world.handleOf(other).epoch().value();
                boolean current = sentIncarnations.getOrDefault(player, Set.of())
                        .contains(ids.get(other) * 1_000 + incarnation);
                if (at == null || at - closingTick > SENT_WITHIN || !current) {
                    missing.add("crew of " + own + " not sent " + other + (at == null ? " at all"
                            : " in time (" + (at - closingTick) + " ticks after CLOSING)"));
                } else if (!levelsQueued(player, other).equals(Set.of(0, 1, 2))) {
                    missing.add("crew of " + own + " queued only levels " + levelsQueued(player, other) + " of "
                            + other);
                }
            }
        }
        assertEquals(List.of(), missing, "red if a crew's corridor stayed empty from CLOSING to the tear");
    }

    @Test
    @DisplayName("one chaser: from CLOSING each crew is sent the other ship, whole, well before BREAKING_IN")
    void oneChaserBothCrewsAreSentTheOtherShipFromClosing() {
        ShipKey host = ship(0, 55);
        ShipKey chaser = ship(1, 48);
        seenInOrdinarySight();
        warpMove(host, 0);
        for (int i = 0; i < 240; i++) {
            serverTick(host); // the Kestrel's lead
        }
        warpMove(chaser, 1);
        long closing = tick;
        tearAt = closing + 340;
        breakIns.told(chaser, host, Warp.BreachStage.CLOSING, closing, REQUEST, REQUEST);
        while (tick < closing + BREAKING_IN_AFTER) {
            serverTick(host);
        }
        assertEveryCrewWasSentEveryShip(host, List.of(chaser), closing);
    }

    @Test
    @DisplayName("five chasers, the last still spinning up at CLOSING: every crew is sent every ship of the tear")
    void fiveChasersEveryMateIsSentFromClosing() {
        ShipKey host = ship(0, 55);
        List<ShipKey> chasers = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            chasers.add(ship(i, 48));
        }
        seenInOrdinarySight();
        warpMove(host, 0);
        for (int i = 0; i < 240; i++) {
            serverTick(host);
        }
        for (int i = 0; i < 4; i++) {
            warpMove(chasers.get(i), i + 1);
        }
        // The fifth was solved and staged with them while her drive was still spinning up.
        states.put(chasers.get(4), Warp.State.ENGAGING);
        long closing = tick;
        tearAt = closing + 340;
        for (ShipKey chaser : chasers) {
            breakIns.told(chaser, host, Warp.BreachStage.CLOSING, closing, REQUEST, REQUEST);
        }
        while (tick < closing + BREAKING_IN_AFTER) {
            if (tick == closing + 10) {
                warpMove(chasers.get(4), 5);
            }
            serverTick(host);
        }
        assertEveryCrewWasSentEveryShip(host, chasers, closing);
    }

    @Test
    @DisplayName("a client that could not hear the channel at first is sent her whole once it can")
    void aClientDeafAtFirstIsSentEverythingOnceItHears() {
        ShipKey host = ship(0, 55);
        ShipKey chaser = ship(1, 48);
        warpMove(host, 0);
        warpMove(chaser, 1);
        deaf = true;
        long closing = tick;
        tearAt = closing + 340;
        breakIns.told(chaser, host, Warp.BreachStage.CLOSING, closing, REQUEST, REQUEST);
        while (tick < closing + 60) {
            serverTick(host);
        }
        deaf = false;
        long heard = tick;
        while (tick < closing + BREAKING_IN_AFTER) {
            serverTick(host);
        }
        // Her updates are kept fresh every 2 s; her levels were taken as queued while nothing went.
        assertEveryCrewWasSentEveryShip(host, List.of(chaser), heard);
    }

    @Test
    @DisplayName("a ship nobody saw before her warp is made in the corridor and sent from CLOSING")
    void aShipNeverSeenIsMadeInTheCorridor() {
        ShipKey host = ship(0, 55);
        ShipKey chaser = ship(1, 48);
        warpMove(host, 0);
        warpMove(chaser, 1);
        long closing = tick;
        tearAt = closing + 340;
        breakIns.told(chaser, host, Warp.BreachStage.CLOSING, closing, REQUEST, REQUEST);
        while (tick < closing + BREAKING_IN_AFTER) {
            serverTick(host);
        }
        assertEveryCrewWasSentEveryShip(host, List.of(chaser), closing);
    }
}
