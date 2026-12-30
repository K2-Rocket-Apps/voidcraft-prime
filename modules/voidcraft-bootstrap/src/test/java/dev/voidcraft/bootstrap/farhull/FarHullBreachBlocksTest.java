package dev.voidcraft.bootstrap.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.client.farhull.FarHullBlockStore;
import dev.voidcraft.contract.farhull.FarHullBlocksWire;
import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.domain.farhull.FarHullPalette;
import dev.voidcraft.domain.farhull.FarHullShapes;
import dev.voidcraft.domain.farhull.FarHullSight;
import dev.voidcraft.domain.farhull.HullBlockShells;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import org.junit.jupiter.api.Test;

/**
 * ADR-0182 Amendment 2 (the owner's live test of 30 Dec 12:21: until the tear the other ship of a break-in was a far
 * hull, one colour a cell): to exactly the crews a break-in shows a ship, her outside blocks follow her far hull's
 * levels on {@code voidcraft:far_hull_blocks}, inside the same byte budget, whole before the tear; a cloak stops them,
 * a client that does not listen keeps the far hull, and a ship over the caps is sent none. The shells are real
 * {@link HullBlockShells} read from a fake ship world, planned by {@link FarHullBreaches}, drained by
 * {@link FarHullLane#drain} as {@code FarHullRuntime.sendPieces} drains them, and taken by a real client
 * {@link FarHullBlockStore}.
 */
class FarHullBreachBlocksTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId GLASS = new BlockTypeId("minecraft", "glass");
    private static final BlockTypeId CONSOLE = new BlockTypeId("voidcraft", "helm_console");
    private static final BlockTypeId REACTOR = new BlockTypeId("voidcraft", "reactor_core");
    private static final FarHullPalette TINTS = type -> 0x777777;
    /** The Movie: CLOSING 340 ticks before the tear. */
    private static final int CLOSING_TO_TEAR = 340;
    /** FarHullConfig's defaults. */
    private static final int TOTAL_BYTES = 65_536;
    /** Each player's bytes a tick: FarHullConfig's default, unless a test slows it to watch a send half way. */
    private int playerBytes = 8_192;

    private final FakeShipWorld world = new FakeShipWorld();
    private final FarHullShapes shapes = new FarHullShapes(world.directory(), world.blocks(), TINTS, Runnable::run);
    private final HullBlockShells<List<byte[]>> shells = new HullBlockShells<>(world.directory(), world.blocks(),
            GLASS::equals, Runnable::run, FarHullBlocksWire::bodies);
    private final Set<String> cloaked = new HashSet<>();
    private final BiPredicate<ShipKey, UUID> hidden = (ship, player) -> cloaked.contains(ship + "/" + player);
    private final FarHullBreaches breaches = new FarHullBreaches(shapes, shells, hidden);
    private final Map<ShipKey, Long> ids = new LinkedHashMap<>();
    /** What reached each player, in order: "shape" or "blocks", with the ship id. */
    private final Map<UUID, List<String>> arrived = new HashMap<>();
    private final Map<UUID, FarHullBlockStore> stores = new HashMap<>();
    private final Map<UUID, Long> wholeAt = new HashMap<>();
    /** The players whose client does not listen on the blocks channel. */
    private final Set<UUID> deaf = new HashSet<>();
    private long tick;

    {
        world.sectionReads(true);
        world.blocks().addStructureListener(shells);
    }

    /** A Resolution's size: 12 by 6 by 55, plated, with a window, a console behind it and a reactor inside. */
    private ShipKey ship(int index) {
        Map<BlockCell, BlockTypeId> blocks = new HashMap<>();
        for (int x = 0; x < 12; x++) {
            for (int y = 0; y < 6; y++) {
                for (int z = 0; z < 55; z++) {
                    if (x == 0 || x == 11 || y == 0 || y == 5 || z == 0 || z == 54) {
                        blocks.put(new BlockCell(x, y, z), PLATE);
                    }
                }
            }
        }
        blocks.put(new BlockCell(5, 3, 0), GLASS);
        blocks.put(new BlockCell(5, 3, 1), CONSOLE);
        blocks.put(new BlockCell(6, 2, 27), REACTOR);
        ShipKey key = world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN,
                new WorldPoint(5_600_000 + 20_000 * index, 128, 5_600_000), Rotation.IDENTITY, 1.0),
                new MassProperties(50_000.0, new ModelPoint(6, 3, 27)), blocks);
        ids.put(key, 100L + key.value());
        return key;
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

    /** One server tick, as FarHullRuntime.tick runs it, for players who have no far hull viewer of their own. */
    private void serverTick(Map<UUID, Set<Long>> shown, long tearAt) {
        shapes.tick(tick);
        shells.tick(tick);
        if (tick % 2 == 0) {
            Map<Long, Long> toTear = new HashMap<>();
            ids.values().forEach(id -> toTear.put(id, tearAt - tick));
            breaches.plan(tick, new FarHullSight.BreachView(shown, toTear), hulls(), new FarHullBreaches.Crew() {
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
                    return true;
                }
            }, (key, level) -> FarHullWire.encodeLevel(level));
        }
        for (UUID player : breaches.players()) {
            FarHullBreaches.Lane lane = breaches.lane(player);
            lane.credit = Math.min(lane.credit + playerBytes, playerBytes + FarHullWire.SHAPE_BYTES);
            FarHullLane.drain(lane, lane, 0, TOTAL_BYTES, tick, (piece, bytes) -> {
                if (piece.blocks && deaf.contains(player)) {
                    return false;
                }
                arrived.computeIfAbsent(player, ignored -> new ArrayList<>()).add((piece.blocks ? "blocks "
                        : "shape ") + piece.id);
                if (piece.blocks) {
                    FarHullBlockStore store = stores.computeIfAbsent(player, ignored -> new FarHullBlockStore());
                    store.accept(FarHullBlocksWire.decodePiece(bytes));
                    if (store.shown(piece.id).map(FarHullBlockStore.Shown::complete).orElse(false)) {
                        wholeAt.putIfAbsent(player, tick);
                    }
                }
                return true;
            });
        }
        tick++;
    }

    private static String block(FarHullBlockStore.Blocks blocks, int x, int y, int z) {
        int value = blocks.value(x, y, z);
        return value == 0 ? "air" : blocks.palette().get(value - 1).block();
    }

    @Test
    void eachCrewIsSentTheOtherShipsBlocksAfterHerFarHullAndWholeBeforeTheTear() {
        ShipKey host = ship(0);
        ShipKey chaser = ship(1);
        ship(2); // a ship nobody's break-in shows
        UUID hosts = new UUID(7, 1);
        UUID chasers = new UUID(7, 2);
        UUID bystander = new UUID(7, 3);
        long tearAt = CLOSING_TO_TEAR;
        Map<UUID, Set<Long>> shown = Map.of(hosts, Set.of(ids.get(chaser)), chasers, Set.of(ids.get(host)));
        while (tick < tearAt) {
            serverTick(shown, tearAt);
        }
        for (UUID player : List.of(hosts, chasers)) {
            long other = player.equals(hosts) ? ids.get(chaser) : ids.get(host);
            List<String> got = arrived.get(player);
            assertTrue(got.contains("blocks " + other), () -> player + ": " + got);
            assertTrue(got.lastIndexOf("shape " + other) < got.indexOf("blocks " + other),
                    () -> "her far hull's levels first, then her blocks: " + got);
            assertTrue(got.stream().allMatch(each -> each.endsWith(" " + other)), () -> "only hers: " + got);
            assertTrue(wholeAt.get(player) < tearAt, () -> "whole before the tear: " + wholeAt);
            FarHullBlockStore.Blocks blocks = stores.get(player).shown(other).orElseThrow().blocks();
            assertTrue(blocks.complete());
            assertEquals(world.handleOf(player.equals(hosts) ? chaser : host).epoch().value(), blocks.incarnation());
            assertEquals("minecraft:glass", block(blocks, 5, 3, 0));
            assertEquals("voidcraft:helm_console", block(blocks, 5, 3, 1), "seen through the window");
            assertEquals("air", block(blocks, 6, 2, 27), "nothing inside is sent");
            assertEquals("voidcraft:hull_plate", block(blocks, 0, 0, 0));
        }
        assertFalse(arrived.containsKey(bystander));
        assertFalse(breaches.players().contains(bystander));
        System.out.println("FAR-HULL-BLOCKS a Resolution's size whole " + wholeAt + " ticks after CLOSING");
    }

    @Test
    void aCloakStopsHerBlocksEvenWhenTheyAreHalfWayThere() {
        ship(0);
        ShipKey chaser = ship(1);
        UUID hosts = new UUID(7, 1);
        Map<UUID, Set<Long>> shown = Map.of(hosts, Set.of(ids.get(chaser)));
        playerBytes = 256; // her header goes a tick or more before the rest of her
        long cloakAt = -1;
        while (tick < CLOSING_TO_TEAR) {
            serverTick(shown, CLOSING_TO_TEAR);
            if (cloakAt < 0 && arrived.getOrDefault(hosts, List.of()).contains("blocks " + ids.get(chaser))) {
                cloaked.add(chaser + "/" + hosts);
                cloakAt = tick;
            }
        }
        assertTrue(cloakAt > 0, () -> "her blocks began to go: " + arrived);
        List<String> got = arrived.get(hosts);
        long sentBefore = got.stream().filter(each -> each.startsWith("blocks")).count();
        assertTrue(breaches.queued(hosts).stream().noneMatch(key -> key.contains("/b")),
                () -> "nothing of her is left queued: " + breaches.queued(hosts));
        assertFalse(stores.get(hosts).shown(ids.get(chaser)).map(FarHullBlockStore.Shown::complete).orElse(false),
                () -> "the cloak came before the whole of her: " + sentBefore + " pieces went");
    }

    @Test
    void aShipCloakedFromTheStartSendsNothingOfHerself() {
        ship(0);
        ShipKey chaser = ship(1);
        UUID hosts = new UUID(7, 1);
        cloaked.add(chaser + "/" + hosts);
        Map<UUID, Set<Long>> shown = Map.of(hosts, Set.of(ids.get(chaser)));
        while (tick < CLOSING_TO_TEAR) {
            serverTick(shown, CLOSING_TO_TEAR);
        }
        assertFalse(arrived.containsKey(hosts), () -> "neither her far hull nor her blocks: " + arrived);
        assertTrue(shells.ready(chaser, world.handleOf(chaser).epoch()).isEmpty(), "nor is she read for him");
    }

    @Test
    void aClientThatDoesNotListenKeepsTheFarHullAndIsSentNoBlocks() {
        ShipKey host = ship(0);
        ShipKey chaser = ship(1);
        UUID hosts = new UUID(7, 1);
        deaf.add(hosts);
        Map<UUID, Set<Long>> shown = Map.of(hosts, Set.of(ids.get(chaser)));
        while (tick < CLOSING_TO_TEAR) {
            serverTick(shown, CLOSING_TO_TEAR);
        }
        List<String> got = arrived.get(hosts);
        assertTrue(got.contains("shape " + ids.get(chaser)), got::toString);
        assertFalse(got.contains("blocks " + ids.get(chaser)), got::toString);
        assertTrue(breaches.queued(hosts).stream().noneMatch(key -> key.contains("/b")),
                () -> "asked once, and not again: " + breaches.queued(hosts));
        assertTrue(breaches.lane(hosts).blocksDeaf);
    }

    @Test
    void aShipOverTheCapsKeepsHerFarHull() {
        Map<BlockCell, BlockTypeId> plate = new HashMap<>();
        for (int x = 0; x < 260; x++) {
            for (int z = 0; z < 260; z++) {
                plate.put(new BlockCell(x, 0, z), PLATE);
            }
        }
        ShipKey big = world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN,
                new WorldPoint(5_600_000, 128, 5_600_000), Rotation.IDENTITY, 1.0),
                new MassProperties(500_000.0, new ModelPoint(130, 0, 130)), plate);
        ids.put(big, 100L + big.value());
        UUID hosts = new UUID(7, 1);
        Map<UUID, Set<Long>> shown = Map.of(hosts, Set.of(ids.get(big)));
        while (tick < CLOSING_TO_TEAR) {
            serverTick(shown, CLOSING_TO_TEAR);
        }
        assertTrue(shells.tooLarge(big, world.handleOf(big).epoch()).isPresent(), shells::describe);
        List<String> got = arrived.get(hosts);
        assertTrue(got.contains("shape " + ids.get(big)), got::toString);
        assertFalse(got.contains("blocks " + ids.get(big)), got::toString);
    }
}
